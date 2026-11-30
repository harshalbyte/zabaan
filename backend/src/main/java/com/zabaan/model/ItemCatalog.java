package com.zabaan.model;

import com.zabaan.model.enums.MerchantRole;
import jakarta.persistence.Column;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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

/** Role-specific item master with cost / standard sell price (used by Saarthi margin checks). */
@Entity
@Table(name = "item_catalog")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ItemCatalog {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private MerchantRole role;

    @Column(nullable = false)
    private String itemName;

    /** kg, crate, bag, meter, piece, bucket ... */
    @Column(nullable = false)
    private String unit;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal costPrice;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal standardSellPrice;

    /** Optional (nullable) coverage / usage rule, e.g. how many sq ft one bag of wall putty covers. */
    @Column(columnDefinition = "TEXT")
    private String coverageRule;
}
