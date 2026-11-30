package com.zabaan.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

/** Credit (udhaar) profile of a customer / vendor / client of a merchant. */
@Entity
@Table(name = "party_accounts")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PartyAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private UUID merchantId;

    @Column(nullable = false)
    private String partyName;

    private String partyPhone;

    @Builder.Default
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal totalPendingUdhaar = BigDecimal.ZERO;

    @Builder.Default
    @Column(nullable = false)
    private int overdueDays = 0;

    @Builder.Default
    @Column(nullable = false, precision = 14, scale = 2)
    private BigDecimal creditLimit = new BigDecimal("25000.00");
}
