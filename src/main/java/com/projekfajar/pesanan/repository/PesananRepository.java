package com.projekfajar.pesanan.repository;

import java.math.BigDecimal;
import com.projekfajar.pesanan.model.OrderStatus;
import com.projekfajar.pesanan.model.Pesanan;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface PesananRepository extends JpaRepository<Pesanan, Long> {
    
    /*
     * Pemetaan pesanan selalu membaca item beserta produknya. Tanpa entity
     * graph, daftar berisi N pesanan memicu query tambahan per pesanan dan per
     * produk — N+1 klasik. Graph ini mengambil semuanya sekali jalan.
     */
    Optional<Pesanan> findByNomorPesanan(String nomorPesanan);

    @Override
    @EntityGraph(attributePaths = { "items", "items.produk", "payment", "user", "alamat" })
    List<Pesanan> findAll();

    @EntityGraph(attributePaths = { "items", "items.produk", "payment", "user", "alamat" })
    List<Pesanan> findByUserId(Long userId);

    /** Dipakai pengiriman email yang berjalan di luar transaksi aslinya. */
    @EntityGraph(attributePaths = { "items", "items.produk", "payment", "user" })
    Optional<Pesanan> findWithItemsById(Long id);
    
    List<Pesanan> findByStatus(OrderStatus status);
    
    List<Pesanan> findByUserIdAndStatus(Long userId, OrderStatus status);
    
    Optional<Pesanan> findByPaymentId(Long paymentId);

    Optional<Pesanan> findByPaymentExternalId(String externalId);
    
    boolean existsByPaymentId(Long paymentId);
    
    Long countByUserId(Long userId);
    
    /*
     * Definisi tunggal "penjualan" untuk semua statistik (Beranda admin, halaman
     * Laporan, ekspor Excel, laporan harian). Jangan membuat query penjualan
     * lain dengan aturan sendiri — dulu Beranda membaca produk_terjual dan
     * Laporan membaca total_harga, sehingga periode yang sama berbeda angka.
     *
     * - Hanya pesanan yang uangnya sudah masuk dan tidak dibatalkan/diretur:
     *   DIKEMAS, DIKIRIM, SELESAI.
     * - Nilainya penjualan bersih barang: subtotal barang dikurangi diskon
     *   voucher, TANPA ongkir. totalHarga = subtotal - diskon + ongkir, jadi
     *   cukup totalHarga - ongkir. Sama dengan akun 4-100 Pendapatan Penjualan
     *   dikurangi 4-300 Potongan Penjualan di jurnal; ongkir punya akun sendiri
     *   (4-200) dan bukan hasil penjualan perhiasan.
     * - Tanggal acuannya createdAt, sama dengan tanggal jurnal penjualan.
     */
    String STATUS_TERBAYAR = "p.status NOT IN (com.projekfajar.pesanan.model.OrderStatus.PENDING, "
            + "com.projekfajar.pesanan.model.OrderStatus.DIBATALKAN, "
            + "com.projekfajar.pesanan.model.OrderStatus.DIKEMBALIKAN)";

    String PENJUALAN_BERSIH = "(p.totalHarga - COALESCE(p.ongkir, 0))";

    /** Rentang setengah terbuka [mulai, sampai) agar pesanan pukul 23:59:59,5 tidak terlewat. */
    String DALAM_PERIODE = "p.createdAt >= :mulai AND p.createdAt < :sampai";

    @Query("SELECT COUNT(p) FROM Pesanan p WHERE " + STATUS_TERBAYAR)
    Long countPesananTerbayar();

    @Query("SELECT COUNT(p) FROM Pesanan p WHERE " + DALAM_PERIODE + " AND " + STATUS_TERBAYAR)
    Long countTerbayarByPeriod(LocalDateTime mulai, LocalDateTime sampai);

    // Count pesanan by period and status
    @Query("SELECT COUNT(p) FROM Pesanan p WHERE p.createdAt BETWEEN :startDate AND :endDate AND p.status = :status")
    Long countByCreatedAtBetweenAndStatus(LocalDateTime startDate, LocalDateTime endDate, OrderStatus status);

    @Query("SELECT COALESCE(SUM" + PENJUALAN_BERSIH + ", 0) FROM Pesanan p "
            + "WHERE " + DALAM_PERIODE + " AND " + STATUS_TERBAYAR)
    BigDecimal sumPenjualanBersihByPeriod(LocalDateTime mulai, LocalDateTime sampai);

    // Rekap harian untuk laporan: definisi status dan nilai sama dengan di atas.
    @Query("SELECT CAST(p.createdAt AS LocalDate) as tanggal, COUNT(p) as pesanan, "
            + "COALESCE(SUM" + PENJUALAN_BERSIH + ", 0) as penjualan "
            + "FROM Pesanan p "
            + "WHERE CAST(p.createdAt AS LocalDate) BETWEEN :startDate AND :endDate "
            + "AND " + STATUS_TERBAYAR + " "
            + "GROUP BY CAST(p.createdAt AS LocalDate) "
            + "ORDER BY CAST(p.createdAt AS LocalDate) ASC")
    List<Object[]> findDailyReportByPeriod(java.time.LocalDate startDate, java.time.LocalDate endDate);
}
