package com.zabaan.dto;

import java.util.UUID;

/**
 * One spoken turn coming from the merchant's phone.
 *
 * @param merchantId     merchant (MerchantUser) speaking
 * @param transcript     ASR transcript, Hinglish in Latin script
 * @param confidence     ASR confidence 0..1 (null is treated as 1.0)
 * @param activeEntryId  ledger entry currently on screen (nullable) - target of corrections / "pakka"
 * @param roomDimensions optional room size such as "12x14" (nullable) - used by the Contractor audit
 */
public record VoiceTurnRequest(
        UUID merchantId,
        String transcript,
        Double confidence,
        UUID activeEntryId,
        String roomDimensions) {
}
