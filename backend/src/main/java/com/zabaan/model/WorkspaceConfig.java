package com.zabaan.dto;

import com.zabaan.model.enums.MerchantRole;

import java.util.List;

/**
 * Role-specific workspace metadata that drives the frontend ledger UI.
 */
public record WorkspaceConfig(
        MerchantRole role,
        String roleLabel,
        String workspaceTitle,
        String currency,
        List<String> units,
        List<QuickPrompt> quickVoicePrompts,
        List<LedgerColumn> ledgerColumns
) {

    /** A one-tap example utterance the user can speak or tap. */
    public record QuickPrompt(String id, String label, String utterance) {
    }

    /** A ledger table column. type is one of: date, text, number, currency. */
    public record LedgerColumn(String key, String label, String type) {
    }
}
