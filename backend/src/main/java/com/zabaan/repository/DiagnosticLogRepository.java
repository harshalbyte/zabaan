package com.zabaan.repository;

import com.zabaan.model.DiagnosticLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface DiagnosticLogRepository extends JpaRepository<DiagnosticLog, UUID> {

    List<DiagnosticLog> findByMerchantIdOrderByCreatedAtDesc(UUID merchantId);

    List<DiagnosticLog> findByMerchantIdAndStatusOrderByCreatedAtDesc(UUID merchantId, String status);
}
