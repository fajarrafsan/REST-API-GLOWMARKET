package com.projekfajar.pesanan.repository;

import static com.projekfajar.pesanan.repository.PesananRepository.DALAM_PERIODE;
import static com.projekfajar.pesanan.repository.PesananRepository.STATUS_TERBAYAR;

import com.projekfajar.pesanan.model.PesananItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;

/*
 * Query statistik di sini sengaja memakai konstanta status dan periode milik
 * PesananRepository, supaya "unit terjual" dan "jenis produk terjual" dihitung
 * dari pesanan yang sama persis dengan angka penjualan.
 */
@Repository
public interface PesananItemRepository extends JpaRepository<PesananItem, Long> {

        @Query("SELECT COALESCE(SUM(pi.quantity), 0) FROM PesananItem pi JOIN pi.pesanan p "
                        + "WHERE " + DALAM_PERIODE + " AND " + STATUS_TERBAYAR)
        Long sumQuantityTerbayarByPeriod(LocalDateTime mulai, LocalDateTime sampai);

        @Query("SELECT COUNT(DISTINCT pi.produk.id) FROM PesananItem pi JOIN pi.pesanan p "
                        + "WHERE " + DALAM_PERIODE + " AND " + STATUS_TERBAYAR)
        Long countDistinctProdukTerbayarByPeriod(LocalDateTime mulai, LocalDateTime sampai);

        boolean existsByGambarProduk(String gambarProduk);

        // Get daily product sold grouped by date
        @Query("SELECT CAST(p.createdAt AS LocalDate) as tanggal, "
                        + "COALESCE(SUM(pi.quantity), 0) as totalQuantity "
                        + "FROM PesananItem pi JOIN pi.pesanan p "
                        + "WHERE CAST(p.createdAt AS LocalDate) BETWEEN :startDate AND :endDate "
                        + "AND " + STATUS_TERBAYAR + " "
                        + "GROUP BY CAST(p.createdAt AS LocalDate) "
                        + "ORDER BY CAST(p.createdAt AS LocalDate) ASC")
        java.util.List<Object[]> findDailyProductSoldByPeriod(java.time.LocalDate startDate,
                        java.time.LocalDate endDate);
}
