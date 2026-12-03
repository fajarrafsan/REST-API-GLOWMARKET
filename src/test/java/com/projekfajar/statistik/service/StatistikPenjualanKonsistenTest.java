package com.projekfajar.statistik.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;

import com.projekfajar.pesanan.repository.PesananItemRepository;
import com.projekfajar.pesanan.repository.PesananRepository;
import com.projekfajar.statistik.dto.GrafikPenjualan12BulanResponse;
import com.projekfajar.statistik.dto.GrafikPenjualanBulananResponse;
import com.projekfajar.statistik.dto.LaporanHarianResponse;

import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;

/**
 * Membuktikan bahwa Beranda admin (grafik 12 bulan + kartu bulan ini), halaman
 * Laporan (grafik bulanan/tahunan + tabel harian), dan ekspor Excel
 * menghasilkan angka penjualan yang sama untuk periode yang sama.
 *
 * Query dijalankan sungguhan ke PostgreSQL lokal (seperti
 * ProjekFajarApplicationTests), memakai data tahun 2099 agar tidak bercampur
 * dengan data asli. @DataJpaTest membungkus tiap tes dalam transaksi yang
 * di-rollback, jadi tidak ada baris yang tertinggal.
 */
@DataJpaTest(properties = "spring.flyway.enabled=false")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class StatistikPenjualanKonsistenTest {

    private static final int TAHUN = 2099;

    @Autowired
    private EntityManager em;
    @Autowired
    private PesananRepository pesananRepository;
    @Autowired
    private PesananItemRepository pesananItemRepository;

    private StatistikService service;
    private long userId;
    private long cincin;
    private long kalung;
    private int urutan;

    @BeforeEach
    void siapkanData() {
        service = new StatistikService(pesananItemRepository, pesananRepository);
        ZoneId zona = ZoneId.systemDefault();
        service.clock = Clock.fixed(LocalDateTime.of(TAHUN, 9, 15, 10, 0).atZone(zona).toInstant(), zona);

        userId = insertId("INSERT INTO users (email, nama_lengkap, role, email_terverifikasi) "
                + "VALUES ('statistik-uji@example.invalid', 'Pembeli Uji', 'USER', false) RETURNING id");
        cincin = produk("Cincin uji statistik");
        kalung = produk("Kalung uji statistik");

        // --- Agustus 2099: dua pesanan terbayar ---
        long pesananA = pesanan("DIKEMAS", LocalDateTime.of(TAHUN, 8, 10, 9, 0),
                "30000", "0", item(cincin, 1, "4000000"));
        // Diskon voucher 100 rb, dibuat pukul 23:59:59,5 di hari terakhir bulan.
        pesanan("SELESAI", LocalDateTime.of(TAHUN, 8, 31, 23, 59, 59, 500_000_000),
                "8000", "100000", item(kalung, 2, "1000000"));

        // Bukan penjualan: belum dibayar, dibatalkan, diretur.
        pesanan("PENDING", LocalDateTime.of(TAHUN, 8, 12, 9, 0), "10000", "0", item(cincin, 1, "7000000"));
        pesanan("DIBATALKAN", LocalDateTime.of(TAHUN, 8, 13, 9, 0), "10000", "0", item(cincin, 1, "7000000"));
        pesanan("DIKEMBALIKAN", LocalDateTime.of(TAHUN, 8, 14, 9, 0), "10000", "0", item(kalung, 1, "7000000"));

        // Catatan produk_terjual dobel untuk pesanan A (seperti kasus ORD-...A9C674).
        // Statistik tidak boleh terpengaruh karena tidak lagi membaca tabel ini.
        produkTerjual(pesananA, cincin, LocalDateTime.of(TAHUN, 8, 10, 9, 1));
        produkTerjual(pesananA, cincin, LocalDateTime.of(TAHUN, 8, 10, 9, 1));

        // --- September 2099 (bulan ini menurut clock), tepat tengah malam ---
        pesanan("DIKIRIM", LocalDateTime.of(TAHUN, 9, 1, 0, 0), "15000", "0", item(cincin, 1, "1000000"));
    }

    @Test
    @DisplayName("Penjualan = subtotal - diskon, tanpa ongkir, hanya pesanan terbayar")
    void definisiPenjualanBersih() {
        LocalDateTime agustus = LocalDateTime.of(TAHUN, 8, 1, 0, 0);
        LocalDateTime september = LocalDateTime.of(TAHUN, 9, 1, 0, 0);

        // 4.000.000 + (2.000.000 - 100.000). Bukan 5.938.000 (dengan ongkir),
        // bukan 6.000.000 (sebelum diskon), dan bukan 10.000.000 (dobel produk_terjual).
        assertThat(pesananRepository.sumPenjualanBersihByPeriod(agustus, september))
                .isEqualByComparingTo("5900000");
        assertThat(pesananRepository.countTerbayarByPeriod(agustus, september)).isEqualTo(2L);
        assertThat(pesananItemRepository.sumQuantityTerbayarByPeriod(agustus, september)).isEqualTo(3L);
        assertThat(pesananItemRepository.countDistinctProdukTerbayarByPeriod(agustus, september)).isEqualTo(2L);
    }

    @Test
    @DisplayName("Beranda, Laporan, laporan harian, dan Excel menghasilkan angka yang sama per bulan")
    void semuaHalamanSama() throws Exception {
        List<GrafikPenjualanBulananResponse> laporanBulanan = service.getGrafikPenjualanBulanan(TAHUN);
        List<GrafikPenjualanBulananResponse> laporanTahunan = service.getGrafikPenjualanTahunan(TAHUN);
        List<GrafikPenjualan12BulanResponse> beranda = service.getGrafik12BulanTerakhir();

        assertThat(laporanBulanan.get(7).getTotalPenjualan()).isEqualByComparingTo("5900000");
        assertThat(laporanBulanan.get(8).getTotalPenjualan()).isEqualByComparingTo("1000000");

        // Grafik Beranda (Okt 2098 - Sep 2099) vs grafik Laporan tahun 2099
        assertThat(beranda).hasSize(12);
        int bulanTahunIniDiBeranda = 0;
        for (GrafikPenjualan12BulanResponse bulanBeranda : beranda) {
            if (bulanBeranda.getTahun() != TAHUN) {
                continue;
            }
            bulanTahunIniDiBeranda++;
            GrafikPenjualanBulananResponse bulanLaporan = laporanBulanan.get(bulanBeranda.getBulan() - 1);
            assertThat(bulanBeranda.getTotalPenjualan())
                    .as("penjualan %s/%d", bulanBeranda.getNamaBulan(), TAHUN)
                    .isEqualByComparingTo(bulanLaporan.getTotalPenjualan());
        }
        assertThat(bulanTahunIniDiBeranda).isEqualTo(9);

        // Grafik tahunan (dipakai Excel) identik dengan grafik bulanan
        for (int i = 0; i < 12; i++) {
            assertThat(laporanTahunan.get(i).getTotalPenjualan())
                    .isEqualByComparingTo(laporanBulanan.get(i).getTotalPenjualan());
            assertThat(laporanTahunan.get(i).getTotalPesanan()).isEqualTo(laporanBulanan.get(i).getTotalPesanan());
            assertThat(laporanTahunan.get(i).getTotalProdukTerjual())
                    .isEqualTo(laporanBulanan.get(i).getTotalProdukTerjual());
        }

        // Kartu "bulan ini" (Beranda & Laporan) = September di kedua grafik
        assertThat(service.getStatistikBulanIni().getTotalPenjualan())
                .isEqualByComparingTo(laporanBulanan.get(8).getTotalPenjualan())
                .isEqualByComparingTo(beranda.get(11).getTotalPenjualan());
        assertThat(service.getTotalPesanan().getTotalPesanan()).isEqualTo(laporanBulanan.get(8).getTotalPesanan());
        assertThat(service.getTotalProdukTerjual().getTotalJenisProduk())
                .isEqualTo(laporanBulanan.get(8).getTotalProdukTerjual());

        // Tabel harian Agustus dijumlahkan = baris Agustus di grafik bulanan,
        // termasuk pesanan pukul 23:59:59,5 tanggal 31.
        List<LaporanHarianResponse> harian = service.getLaporanHarian(
                LocalDate.of(TAHUN, 8, 1), LocalDate.of(TAHUN, 8, 31));
        GrafikPenjualanBulananResponse agustus = laporanBulanan.get(7);
        assertThat(harian.stream().map(LaporanHarianResponse::getPenjualan).reduce(BigDecimal.ZERO, BigDecimal::add))
                .isEqualByComparingTo(agustus.getTotalPenjualan());
        assertThat(harian.stream().mapToLong(LaporanHarianResponse::getPesanan).sum())
                .isEqualTo(agustus.getTotalPesanan());
        assertThat(harian.stream().mapToLong(LaporanHarianResponse::getProdukTerjual).sum())
                .isEqualTo(agustus.getTotalProdukTerjual());

        // Ekspor Excel: baris per bulan dan baris TOTAL
        byte[] excel = service.exportGrafikTahunanToExcel(TAHUN);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(excel))) {
            Sheet sheet = workbook.getSheetAt(0);
            BigDecimal totalSetahun = BigDecimal.ZERO;
            for (int i = 0; i < 12; i++) {
                BigDecimal nilai = laporanBulanan.get(i).getTotalPenjualan();
                assertThat(sheet.getRow(3 + i).getCell(4).getNumericCellValue()).isEqualTo(nilai.doubleValue());
                totalSetahun = totalSetahun.add(nilai);
            }
            assertThat(totalSetahun).isEqualByComparingTo("6900000");
            assertThat(sheet.getRow(15).getCell(4).getNumericCellValue()).isEqualTo(totalSetahun.doubleValue());
        }
    }

    // ------------------------------------------------------------------ data

    private record Item(long produkId, int qty, BigDecimal harga) {
        BigDecimal subtotal() {
            return harga.multiply(BigDecimal.valueOf(qty));
        }
    }

    private static Item item(long produkId, int qty, String harga) {
        return new Item(produkId, qty, new BigDecimal(harga));
    }

    private long produk(String nama) {
        return insertId("INSERT INTO produk (nama, harga, berat_gram, karat_emas, status, stock) "
                + "VALUES (?, 1000000, 2.5, 22, 'TERSEDIA', 10) RETURNING id", nama);
    }

    /** totalHarga dihitung seperti XenditService: subtotal + ongkir - diskon. */
    private long pesanan(String status, LocalDateTime createdAt, String ongkir, String diskon, Item item) {
        urutan++;
        BigDecimal ongkirRp = new BigDecimal(ongkir);
        BigDecimal diskonRp = new BigDecimal(diskon);
        BigDecimal total = item.subtotal().add(ongkirRp).subtract(diskonRp);
        String kode = "STATUJI-" + urutan;

        long paymentId = insertId("INSERT INTO payments (amount, created_at, customer_email, customer_name, "
                + "expired_at, external_id, invoice_url, status, xendit_invoice_id) "
                + "VALUES (?, ?, 'statistik-uji@example.invalid', 'Pembeli Uji', ?, ?, 'https://invoice.invalid', "
                + "'PAID', ?) RETURNING id",
                total, createdAt, createdAt.plusDays(1), kode, kode);

        long pesananId = insertId("INSERT INTO pesanan (nomor_pesanan, user_id, payment_id, total_harga, ongkir, "
                + "diskon, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?) RETURNING id",
                kode, userId, paymentId, total, ongkirRp, diskonRp, status, createdAt);

        insertId("INSERT INTO pesanan_item (pesanan_id, produk_id, quantity, harga_satuan, subtotal) "
                + "VALUES (?, ?, ?, ?, ?) RETURNING id",
                pesananId, item.produkId(), item.qty(), item.harga(), item.subtotal());
        return pesananId;
    }

    private void produkTerjual(long pesananId, long produkId, LocalDateTime tanggal) {
        insertId("INSERT INTO produk_terjual (produk_id, user_id, qty, harga_saat_beli, total, tanggal_beli, "
                + "pesanan_id, is_success) VALUES (?, ?, 1, 4000000, 4000000, ?, ?, true) RETURNING id",
                produkId, userId, tanggal, pesananId);
    }

    private long insertId(String sql, Object... params) {
        Query query = em.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) {
            query.setParameter(i + 1, params[i]);
        }
        return ((Number) query.getSingleResult()).longValue();
    }
}
