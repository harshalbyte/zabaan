package com.zabaan.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * Body for creating an entry (POST) and for in-place voice corrections (PUT).
 * On PUT every field is optional: only non-null fields are applied.
 * On POST, an omitted paidAmount means 0 (the whole amount is udhaar).
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class LedgerEntryRequest {

    private String partyName;
    private String partyPhone;
    private String itemName;
    private BigDecimal quantity;
    private String unit;
    private BigDecimal unitRate;
    private BigDecimal paidAmount;
    private String rawUtterance;
}
