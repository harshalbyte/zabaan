package com.zabaan.dto;

import com.zabaan.model.LedgerEntry;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DealLockResponse {

    /** The locked (CONFIRMED_PAKKA) entry. */
    private LedgerEntry entry;

    /** Hinglish, WhatsApp-formatted parchi / quote text. */
    private String whatsappParchiText;

    /** wa.me deep link with the parchi pre-filled (to the party's number when known). */
    private String whatsappShareUrl;

    /** Party's running udhaar balance after this deal. */
    private BigDecimal partyTotalPendingUdhaar;

    private String message;
}
