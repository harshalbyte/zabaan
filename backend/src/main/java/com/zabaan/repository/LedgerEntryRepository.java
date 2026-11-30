package com.zabaan.repository;

import com.zabaan.model.LedgerEntry;
import com.zabaan.model.enums.MerchantRole;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

@Repository
public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, UUID> {

    List<LedgerEntry> findTop10ByMerchantIdAndRoleOrderByCreatedAtDesc(UUID merchantId, MerchantRole role);

    long countByMerchantIdAndRoleAndStatus(UUID merchantId, MerchantRole role, String status);

    /** Returns null when there are no rows in the window. */
    @Query("select sum(e.totalAmount) from LedgerEntry e "
            + "where e.merchantId = :merchantId and e.role = :role "
            + "and e.createdAt >= :start and e.createdAt < :end")
    BigDecimal sumTotalAmountBetween(@Param("merchantId") UUID merchantId,
                                     @Param("role") MerchantRole role,
                                     @Param("start") LocalDateTime start,
                                     @Param("end") LocalDateTime end);
}
