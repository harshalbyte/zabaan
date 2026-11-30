package com.zabaan.model;

import com.zabaan.model.enums.MerchantRole;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

/** One voice-captured deal: sale, repair job or site estimate. */
@Entity
@Table(name = "ledger_entries")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LedgerEntry {

    public static final String STATUS_DRAFT = "DRAFT";
    public static final String STATUS_CONFIRMED_PAKKA = "CONFIRMED_PAKKA";
    public static final String STATUS_FLAGGED = "FLAGGED";

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID merchantId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MerchantRole role;

    @Column(nullable = false)
    private String partyName;

    @Column(nullable = false)
    private String itemName;

    @Column(nullable = false, precision = 12, scale = 3)
    private BigDecimal quantity;

    private String unit;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal unitRate;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal paidAmount;

    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal udhaarAmount;

    /** DRAFT, CONFIRMED_PAKKA or FLAGGED. */
    @Column(nullable = false)
    private String status;

    @Column(columnDefinition = "TEXT")
    private String rawUtterance;

    @Column(columnDefinition = "TEXT")
    private String saarthiWarning;

    @Column(columnDefinition = "TEXT")
    private String whatsappParchiText;

    private LocalDateTime createdAt;

    @PrePersist
    void onCreate() {
        if (createdAt == null) {
            createdAt = LocalDateTime.now();
        }
    }
}
