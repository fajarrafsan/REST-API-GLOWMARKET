package com.projekfajar.statistik.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.projekfajar.statistik.dto.GrafikPenjualan12BulanResponse;
import com.projekfajar.statistik.dto.GrafikPenjualanBulananResponse;
import com.projekfajar.statistik.dto.LaporanHarianResponse;
import com.projekfajar.statistik.dto.StatistikPenjualanResponse;
import com.projekfajar.statistik.dto.TotalPesananResponse;
import com.projekfajar.statistik.dto.TotalProdukTerjualResponse;
import com.projekfajar.pesanan.repository.PesananItemRepository;
import com.projekfajar.pesanan.repository.PesananRepository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

@Service
@RequiredArgsConstructor
@Slf4j
public class StatistikService {

    private static final Locale INDONESIA = Locale.of("id", "ID");

    private final PesananItemRepository pesananItemRepository;
    private final PesananRepository pesananRepository;

    /** Diganti di tes agar "bulan ini" bisa ditentukan. */
    Clock clock = Clock.systemDefaultZone();

    /*
     * Semua angka di service ini — kartu "bulan ini", grafik 12 bulan Beranda,
     * grafik bulanan/tahunan Laporan, dan ekspor Excel — dibaca lewat empat
     * helper per bulan di bawah. Definisi penjualan ada di PesananRepository
     * (STATUS_TERBAYAR dan PENJUALAN_BERSIH), dan setiap bulan selalu memakai
     * rentang yang sama, jadi periode yang sama tidak bisa menghasilkan angka
     * berbeda di halaman yang berbeda.
     */

    /** Penjualan bersih barang (Rp): subtotal - diskon, tanpa ongkir, pesanan terbayar. */
    private BigDecimal penjualanBersih(YearMonth bulan) {
        BigDecimal nilai = pesananRepository.sumPenjualanBersihByPeriod(awalBulan(bulan), awalBulanBerikutnya(bulan));
        return nilai != null ? nilai : BigDecimal.ZERO;
    }

    private long pesananTerbayar(YearMonth bulan) {
        return nol(pesananRepository.countTerbayarByPeriod(awalBulan(bulan), awalBulanBerikutnya(bulan)));
    }

    /** Jumlah unit (quantity) barang terjual. */
    private long unitTerjual(YearMonth bulan) {
        return nol(pesananItemRepository.sumQuantityTerbayarByPeriod(awalBulan(bulan), awalBulanBerikutnya(bulan)));
    }

    /** Jumlah jenis produk berbeda yang terjual — dipakai grafik Beranda. */
    private long jenisProdukTerjual(YearMonth bulan) {
        return nol(pesananItemRepository.countDistinctProdukTerbayarByPeriod(
                awalBulan(bulan), awalBulanBerikutnya(bulan)));
    }

    private static LocalDateTime awalBulan(YearMonth bulan) {
        return bulan.atDay(1).atStartOfDay();
    }

    /** Batas atas eksklusif, jadi pesanan pukul 23:59:59,5 di hari terakhir tetap terhitung. */
    private static LocalDateTime awalBulanBerikutnya(YearMonth bulan) {
        return bulan.plusMonths(1).atDay(1).atStartOfDay();
    }

    private static long nol(Long nilai) {
        return nilai != null ? nilai : 0L;
    }

    private YearMonth bulanIni() {
        return YearMonth.now(clock);
    }

    private static String namaBulan(YearMonth bulan) {
        return bulan.getMonth().getDisplayName(TextStyle.FULL, INDONESIA);
    }

    @Transactional(readOnly = true)
    public StatistikPenjualanResponse getStatistikBulanIni() {
        YearMonth bulan = bulanIni();
        BigDecimal totalPenjualan = penjualanBersih(bulan);
        BigDecimal totalPenjualanBulanLalu = penjualanBersih(bulan.minusMonths(1));
        Double persenPenjualan = calculatePercentageChange(totalPenjualanBulanLalu, totalPenjualan);

        log.info("Penjualan bersih {}: {} ({}%)", bulan, totalPenjualan, persenPenjualan);

        return StatistikPenjualanResponse.builder()
                .totalPenjualan(totalPenjualan)
                .bulan(bulan.getMonthValue())
                .tahun(bulan.getYear())
                .persenPenjualan(persenPenjualan)
                .build();
    }

    @Transactional(readOnly = true)
    public TotalProdukTerjualResponse getTotalProdukTerjual() {
        YearMonth bulan = bulanIni();
        long totalUnit = unitTerjual(bulan);
        long totalUnitBulanLalu = unitTerjual(bulan.minusMonths(1));
        Double persenProduk = calculatePercentageChange(totalUnitBulanLalu, totalUnit);

        log.info("Unit terjual {}: {} ({}%)", bulan, totalUnit, persenProduk);

        // Nama field totalJenisProduk dipertahankan demi frontend; isinya jumlah unit.
        return TotalProdukTerjualResponse.builder()
                .totalJenisProduk(totalUnit)
                .bulan(bulan.getMonthValue())
                .tahun(bulan.getYear())
                .persenProduk(persenProduk)
                .build();
    }

    @Transactional(readOnly = true)
    public TotalPesananResponse getTotalPesanan() {
        YearMonth bulan = bulanIni();
        long totalPesanan = pesananTerbayar(bulan);
        long totalPesananBulanLalu = pesananTerbayar(bulan.minusMonths(1));
        Double persenPesanan = calculatePercentageChange(totalPesananBulanLalu, totalPesanan);

        log.info("Pesanan terbayar {}: {} ({}%)", bulan, totalPesanan, persenPesanan);

        return TotalPesananResponse.builder()
                .totalPesanan(totalPesanan)
                .bulan(bulan.getMonthValue())
                .tahun(bulan.getYear())
                .persenPesanan(persenPesanan)
                .build();
    }

    @Transactional(readOnly = true)
    public List<GrafikPenjualan12BulanResponse> getGrafik12BulanTerakhir() {
        List<GrafikPenjualan12BulanResponse> grafikList = new ArrayList<>();
        YearMonth sekarang = bulanIni();

        // Dari 11 bulan lalu sampai bulan ini (total 12 bulan)
        for (int i = 11; i >= 0; i--) {
            YearMonth bulan = sekarang.minusMonths(i);
            grafikList.add(GrafikPenjualan12BulanResponse.builder()
                    .bulan(bulan.getMonthValue())
                    .tahun(bulan.getYear())
                    .namaBulan(namaBulan(bulan))
                    .totalProdukTerjual(jenisProdukTerjual(bulan))
                    .totalPenjualan(penjualanBersih(bulan))
                    .build());
        }

        log.info("Grafik 12 bulan terakhir sampai {}: {} baris", sekarang, grafikList.size());
        return grafikList;
    }

    private Double calculatePercentageChange(Long oldValue, Long newValue) {
        if (oldValue == 0) {
            return newValue > 0 ? 100.0 : 0.0;
        }
        return ((newValue - oldValue) * 100.0) / oldValue;
    }

    /**
     * Persentase perubahan tetap Double karena ini rasio untuk ditampilkan,
     * bukan nilai uang yang harus presisi.
     */
    private Double calculatePercentageChange(BigDecimal oldValue, BigDecimal newValue) {
        BigDecimal lama = oldValue != null ? oldValue : BigDecimal.ZERO;
        BigDecimal baru = newValue != null ? newValue : BigDecimal.ZERO;

        if (lama.signum() == 0) {
            return baru.signum() > 0 ? 100.0 : 0.0;
        }

        return baru.subtract(lama)
                .multiply(BigDecimal.valueOf(100))
                .divide(lama, 4, RoundingMode.HALF_UP)
                .doubleValue();
    }

    @Transactional(readOnly = true)
    public List<GrafikPenjualanBulananResponse> getGrafikPenjualanBulanan(Integer tahun) {
        return rekapPerBulan(tahunAtauSekarang(tahun));
    }

    /** Sama persis dengan grafik bulanan; dipertahankan karena endpoint dan ekspor Excel memakainya. */
    @Transactional(readOnly = true)
    public List<GrafikPenjualanBulananResponse> getGrafikPenjualanTahunan(Integer tahun) {
        return rekapPerBulan(tahunAtauSekarang(tahun));
    }

    private int tahunAtauSekarang(Integer tahun) {
        return tahun != null ? tahun : bulanIni().getYear();
    }

    private List<GrafikPenjualanBulananResponse> rekapPerBulan(int tahun) {
        List<GrafikPenjualanBulananResponse> grafikList = new ArrayList<>();

        for (int nomorBulan = 1; nomorBulan <= 12; nomorBulan++) {
            YearMonth bulan = YearMonth.of(tahun, nomorBulan);
            grafikList.add(GrafikPenjualanBulananResponse.builder()
                    .bulan(nomorBulan)
                    .tahun(tahun)
                    .namaBulan(namaBulan(bulan))
                    .totalPesanan(pesananTerbayar(bulan))
                    .totalProdukTerjual(unitTerjual(bulan))
                    .totalPenjualan(penjualanBersih(bulan))
                    .build());
        }

        log.info("Rekap penjualan per bulan tahun {}: {} baris", tahun, grafikList.size());
        return grafikList;
    }

    public byte[] exportGrafikTahunanToExcel(Integer tahun) throws IOException {
        tahun = tahunAtauSekarang(tahun);
        log.info("Exporting yearly sales chart to Excel for year: {}", tahun);

        // Get data
        List<GrafikPenjualanBulananResponse> grafikList = getGrafikPenjualanTahunan(tahun);

        // Create workbook and sheet
        XSSFWorkbook workbook = new XSSFWorkbook();
        XSSFSheet sheet = workbook.createSheet("Laporan Penjualan " + tahun);

        // Fonts
        XSSFFont titleFont = workbook.createFont();
        titleFont.setFontName("Calibri");
        titleFont.setFontHeightInPoints((short) 18);
        titleFont.setBold(true);
        titleFont.setColor(IndexedColors.WHITE.getIndex());

        XSSFFont headerFont = workbook.createFont();
        headerFont.setFontName("Calibri");
        headerFont.setFontHeightInPoints((short) 11);
        headerFont.setBold(true);
        headerFont.setColor(IndexedColors.WHITE.getIndex());

        XSSFFont bodyFont = workbook.createFont();
        bodyFont.setFontName("Calibri");
        bodyFont.setFontHeightInPoints((short) 11);

        XSSFFont totalFont = workbook.createFont();
        totalFont.setFontName("Calibri");
        totalFont.setFontHeightInPoints((short) 12);
        totalFont.setBold(true);
        totalFont.setColor(IndexedColors.WHITE.getIndex());

        // Cell Styles
        XSSFCellStyle titleStyle = workbook.createCellStyle();
        titleStyle.setFont(titleFont);
        titleStyle.setAlignment(HorizontalAlignment.CENTER);
        titleStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        titleStyle.setFillForegroundColor(new XSSFColor(new java.awt.Color(184, 134, 11), null)); // Dark Golden
        titleStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);

        XSSFCellStyle headerStyle = workbook.createCellStyle();
        headerStyle.setFont(headerFont);
        headerStyle.setAlignment(HorizontalAlignment.CENTER);
        headerStyle.setVerticalAlignment(VerticalAlignment.CENTER);
        headerStyle.setFillForegroundColor(new XSSFColor(new java.awt.Color(218, 165, 32), null)); // Goldenrod
        headerStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        headerStyle.setBorderTop(BorderStyle.THIN);
        headerStyle.setBorderBottom(BorderStyle.THIN);
        headerStyle.setBorderLeft(BorderStyle.THIN);
        headerStyle.setBorderRight(BorderStyle.THIN);

        XSSFCellStyle rowStyleEven = workbook.createCellStyle();
        rowStyleEven.setFont(bodyFont);
        rowStyleEven.setFillForegroundColor(new XSSFColor(new java.awt.Color(255, 253, 248), null)); // Very light gold
        rowStyleEven.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        rowStyleEven.setBorderTop(BorderStyle.THIN);
        rowStyleEven.setBorderBottom(BorderStyle.THIN);
        rowStyleEven.setBorderLeft(BorderStyle.THIN);
        rowStyleEven.setBorderRight(BorderStyle.THIN);

        XSSFCellStyle rowStyleOdd = workbook.createCellStyle();
        rowStyleOdd.setFont(bodyFont);
        rowStyleOdd.setBorderTop(BorderStyle.THIN);
        rowStyleOdd.setBorderBottom(BorderStyle.THIN);
        rowStyleOdd.setBorderLeft(BorderStyle.THIN);
        rowStyleOdd.setBorderRight(BorderStyle.THIN);

        XSSFCellStyle currencyStyle = workbook.createCellStyle();
        currencyStyle.cloneStyleFrom(rowStyleOdd);
        DataFormat format = workbook.createDataFormat();
        currencyStyle.setDataFormat(format.getFormat("Rp #,##0"));

        XSSFCellStyle numberStyle = workbook.createCellStyle();
        numberStyle.cloneStyleFrom(rowStyleOdd);
        numberStyle.setDataFormat(format.getFormat("#,##0"));
        numberStyle.setAlignment(HorizontalAlignment.RIGHT);

        XSSFCellStyle totalStyle = workbook.createCellStyle();
        totalStyle.setFont(totalFont);
        totalStyle.setAlignment(HorizontalAlignment.RIGHT);
        totalStyle.setFillForegroundColor(new XSSFColor(new java.awt.Color(139, 69, 19), null)); // Saddle Brown
        totalStyle.setFillPattern(FillPatternType.SOLID_FOREGROUND);
        totalStyle.setBorderTop(BorderStyle.MEDIUM);
        totalStyle.setBorderBottom(BorderStyle.MEDIUM);

        // Title Row
        Row titleRow = sheet.createRow(0);
        titleRow.setHeightInPoints(40);
        Cell titleCell = titleRow.createCell(0);
        titleCell.setCellValue("LAPORAN PENJUALAN TAHUNAN " + tahun);
        titleCell.setCellStyle(titleStyle);
        sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, 4));

        // Keterangan definisi, supaya angka di file ini tidak dibaca sebagai kas diterima
        Row noteRow = sheet.createRow(1);
        noteRow.createCell(0).setCellValue("Penjualan bersih = subtotal barang dikurangi diskon voucher, "
                + "tanpa ongkir; hanya pesanan terbayar (Dikemas, Dikirim, Selesai), menurut tanggal pesanan.");
        sheet.addMergedRegion(new CellRangeAddress(1, 1, 0, 4));

        // Header Row
        Row headerRow = sheet.createRow(2);
        headerRow.setHeightInPoints(30);
        String[] headers = { "No", "Bulan", "Nama Bulan", "Total Pesanan", "Penjualan Bersih (Rp)" };
        for (int i = 0; i < headers.length; i++) {
            Cell cell = headerRow.createCell(i);
            cell.setCellValue(headers[i]);
            cell.setCellStyle(headerStyle);
        }

        // Data Rows
        int rowNum = 3;
        long totalPesananSum = 0;
        BigDecimal totalPenjualanSum = BigDecimal.ZERO;

        for (GrafikPenjualanBulananResponse grafik : grafikList) {
            Row row = sheet.createRow(rowNum++);
            row.setHeightInPoints(25);

            XSSFCellStyle currentRowStyle = (rowNum % 2 == 0) ? rowStyleEven : rowStyleOdd;

            // No
            Cell cell0 = row.createCell(0);
            cell0.setCellValue(rowNum - 3);
            cell0.setCellStyle(currentRowStyle);
            cell0.setCellStyle(numberStyle);

            // Bulan Number
            Cell cell1 = row.createCell(1);
            cell1.setCellValue(grafik.getBulan());
            cell1.setCellStyle(currentRowStyle);
            cell1.setCellStyle(numberStyle);

            // Nama Bulan
            Cell cell2 = row.createCell(2);
            cell2.setCellValue(grafik.getNamaBulan());
            cell2.setCellStyle(currentRowStyle);

            // Total Pesanan
            Cell cell3 = row.createCell(3);
            long pesanan = grafik.getTotalPesanan() != null ? grafik.getTotalPesanan() : 0;
            cell3.setCellValue(pesanan);
            cell3.setCellStyle(currentRowStyle);
            cell3.setCellStyle(numberStyle);
            totalPesananSum += pesanan;

            // Total Penjualan — Excel hanya menerima double, tapi totalnya dijumlahkan
            // sebagai BigDecimal supaya tidak ada selisih receh di baris TOTAL.
            Cell cell4 = row.createCell(4);
            BigDecimal penjualan = grafik.getTotalPenjualan() != null
                    ? grafik.getTotalPenjualan()
                    : BigDecimal.ZERO;
            cell4.setCellValue(penjualan.doubleValue());
            XSSFCellStyle currCurrency = workbook.createCellStyle();
            currCurrency.cloneStyleFrom(currentRowStyle);
            currCurrency.setDataFormat(format.getFormat("Rp #,##0"));
            currCurrency.setAlignment(HorizontalAlignment.RIGHT);
            currCurrency.setBorderTop(BorderStyle.THIN);
            currCurrency.setBorderBottom(BorderStyle.THIN);
            currCurrency.setBorderLeft(BorderStyle.THIN);
            currCurrency.setBorderRight(BorderStyle.THIN);
            cell4.setCellStyle(currCurrency);
            totalPenjualanSum = totalPenjualanSum.add(penjualan);
        }

        // Total Row
        Row totalRow = sheet.createRow(rowNum);
        totalRow.setHeightInPoints(35);

        Cell totalLabel = totalRow.createCell(2);
        totalLabel.setCellValue("TOTAL TAHUN " + tahun);
        totalLabel.setCellStyle(totalStyle);

        Cell totalPesananCell = totalRow.createCell(3);
        totalPesananCell.setCellValue(totalPesananSum);
        totalPesananCell.setCellStyle(totalStyle);
        totalPesananCell.setCellStyle(numberStyle);

        Cell totalPenjualanCell = totalRow.createCell(4);
        totalPenjualanCell.setCellValue(totalPenjualanSum.doubleValue());
        XSSFCellStyle totalCurrency = workbook.createCellStyle();
        totalCurrency.cloneStyleFrom(totalStyle);
        totalCurrency.setDataFormat(format.getFormat("Rp #,##0"));
        totalCurrency.setAlignment(HorizontalAlignment.RIGHT);
        totalPenjualanCell.setCellStyle(totalCurrency);

        // Auto-size columns with padding
        for (int i = 0; i < headers.length; i++) {
            sheet.autoSizeColumn(i);
            int width = sheet.getColumnWidth(i);
            sheet.setColumnWidth(i, width + 1500); // Tambah padding
        }

        // Tambah border luar tabel
        for (int i = 2; i <= rowNum; i++) {
            Row r = sheet.getRow(i);
            if (r != null) {
                for (int j = 0; j < 5; j++) {
                    Cell c = r.getCell(j);
                    if (c == null)
                        c = r.createCell(j);
                    XSSFCellStyle borderStyle = workbook.createCellStyle();
                    borderStyle.cloneStyleFrom(c.getCellStyle());
                    borderStyle.setBorderTop(BorderStyle.THIN);
                    borderStyle.setBorderBottom(BorderStyle.THIN);
                    borderStyle.setBorderLeft(BorderStyle.THIN);
                    borderStyle.setBorderRight(BorderStyle.THIN);
                    c.setCellStyle(borderStyle);
                }
            }
        }

        // Write to byte array
        ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
        workbook.write(outputStream);
        workbook.close();

        log.info("Excel export completed for year {}", tahun);
        return outputStream.toByteArray();
    }
    
    @Transactional(readOnly = true)
    public List<LaporanHarianResponse> getLaporanHarian(LocalDate startDate, LocalDate endDate) {
        log.info("Getting daily report from {} to {}", startDate, endDate);
        
        // Validate dates
        if (startDate == null || endDate == null) {
            log.error("Start date and end date cannot be null");
            throw new IllegalArgumentException("Tanggal mulai dan tanggal akhir tidak boleh kosong");
        }
        
        if (startDate.isAfter(endDate)) {
            log.error("Start date cannot be after end date");
            throw new IllegalArgumentException("Tanggal mulai tidak boleh lebih besar dari tanggal akhir");
        }
        
        // Get daily report data from pesanan
        List<Object[]> pesananData = pesananRepository.findDailyReportByPeriod(startDate, endDate);
        
        // Get daily product sold data
        List<Object[]> produkData = pesananItemRepository.findDailyProductSoldByPeriod(startDate, endDate);
        
        // Create a map for product data for easier lookup
        Map<LocalDate, Long> produkMap = new HashMap<>();
        for (Object[] row : produkData) {
            LocalDate tanggal = (LocalDate) row[0];
            Long quantity = ((Number) row[1]).longValue();
            produkMap.put(tanggal, quantity);
        }
        
        // Build response list
        List<LaporanHarianResponse> laporanList = new ArrayList<>();
        
        for (Object[] row : pesananData) {
            LocalDate tanggal = (LocalDate) row[0];
            Long pesanan = ((Number) row[1]).longValue();
            BigDecimal penjualan;
            if (row[2] instanceof BigDecimal bd) {
                penjualan = bd;
            } else if (row[2] != null) {
                penjualan = new BigDecimal(row[2].toString());
            } else {
                penjualan = BigDecimal.ZERO;
            }
            Long produkTerjual = produkMap.getOrDefault(tanggal, 0L);
            
            LaporanHarianResponse laporan = LaporanHarianResponse.builder()
                    .tanggal(tanggal)
                    .pesanan(pesanan)
                    .penjualan(penjualan)
                    .produkTerjual(produkTerjual)
                    .build();
            
            laporanList.add(laporan);
        }
        
        log.info("Generated daily report: {} entries", laporanList.size());
        return laporanList;
    }
}
