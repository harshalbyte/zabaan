package com.zabaan.dto;

import com.zabaan.model.DiagnosticLog;
import com.zabaan.model.LedgerEntry;

/**
 * Result of one voice turn.
 */
public record VoiceTurnResponse(
        Intent intent,
        LedgerEntry updatedEntry,
        DiagnosticLog diagnosticLog,
        SaarthiAlert saarthiAlert,
        String whatsappParchi,
        boolean needsClarification) {

    public enum Intent {
        LOG_SALE,
        CORRECTION,
        LOCK_PAKKA,
        DIAGNOSE_FAULT,
        ESTIMATE_MATERIAL,
        QUERY_BALANCE,
        CLARIFY
    }

    public enum Severity {
        NONE,
        WARNING,
        CRITICAL
    }

    public record SaarthiAlert(Severity severity, String headline, String spokenReplyHinglish) {

        public static SaarthiAlert none(String headline, String spoken) {
            return new SaarthiAlert(Severity.NONE, headline, spoken);
        }
    }
}
