package com.zabaan.dto;

import com.zabaan.model.DiagnosticLog;
import com.zabaan.model.LedgerEntry;
import com.zabaan.model.enums.MerchantRole;
import com.zabaan.model.PartyAccount;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class WorkspaceSummaryResponse {

    private UUID merchantId;
    private String merchantName;
    private String businessName;
    private MerchantRole role;

    // Role-tailored Hinglish labels for the UI
    private String roleLabel;
    private String greeting;
    private String salesLabel;
    private String udhaarLabel;

    private BigDecimal todaysTotalSales;
    private BigDecimal totalUdhaarPending;
    private long flaggedAlertsCount;

    private List<LedgerEntry> recentEntries;
    private List<PartyAccount> partyBalances;

    /** Open repair jobs; populated for TECHNICIAN, empty otherwise. */
    private List<DiagnosticLog> activeDiagnostics;
}
