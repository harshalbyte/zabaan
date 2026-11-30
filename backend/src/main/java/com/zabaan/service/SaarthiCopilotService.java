package com.zabaan.service;

import com.zabaan.dto.VoiceTurnResponse.Intent;
import com.zabaan.dto.VoiceTurnResponse.SaarthiAlert;
import com.zabaan.dto.VoiceTurnResponse.Severity;
import com.zabaan.model.DiagnosticLog;
import com.zabaan.model.ItemCatalog;
import com.zabaan.model.MerchantUser;
import com.zabaan.model.PartyAccount;
import com.zabaan.repository.DiagnosticLogRepository;
import com.zabaan.repository.ItemCatalogRepository;
import com.zabaan.repository.PartyAccountRepository;
import com.zabaan.service.HinglishVoiceParserService.ParsedTurn;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Saarthi ambient co-pilot: rule based, offline, deterministic.
 * Trader: cost-price and udhaar guard. Technician: appliance fault knowledge base. Contractor: material audit.
 */
@Service
public class SaarthiCopilotService {

    public static final String CONFIRM_5_WORDS = "Entry likh li gayi hai";

    private static final BigDecimal OVERDUE_UDHAAR_LIMIT = BigDecimal.valueOf(10_000);
    private static final int OVERDUE_DAYS_LIMIT = 30;

    /** Wall putty: one bag covers about 70 sq ft for 2 coats, so 140 sq-ft-coats per bag. */
    private static final BigDecimal PUTTY_SQFT_COATS_PER_BAG = BigDecimal.valueOf(140);

    public record SaarthiResult(SaarthiAlert alert, DiagnosticLog diagnosticLog) { }

    private record Fault(String title, String cause, List<String> steps, String part,
                         int minPrice, int maxPrice, Severity severity, String spoken) { }

    private static final Map<String, Fault> FAULTS = new HashMap<>();

    static {
        FAULTS.put("AC:E4", new Fault(
                "E4: Outdoor ambient sensor",
                "Outdoor ambient temperature sensor open/short ya connector dheela (Inverter AC)",
                List.of("AC band karke outdoor PCB se ambient sensor ka connector kholein.",
                        "Multimeter ohm mode mein sensor naapein: 25°C par lagbhag 20k ohm hona chahiye (garmi mein kam, thande mein zyada).",
                        "0 ohm ya open (OL) ya bahut alag reading ho to sensor badlein.",
                        "Connector pins aur PCB solder joint check karein, phir test run karein."),
                "Outdoor ambient temperature sensor",
                150, 450, Severity.NONE,
                "Outdoor sensor 20k ohm check karo, kharab ho to badlo."));

        FAULTS.put("AC:E1", new Fault(
                "E1: Communication error",
                "Indoor-outdoor communication toot raha hai: wiring, terminal ya supply issue",
                List.of("AC band karke indoor aur outdoor terminal numbering match karein.",
                        "Interconnect cable mein cut, jale terminal ya dheele screw dekhein.",
                        "Outdoor unit ko supply aa rahi hai ya nahi, MCB aur voltage check karein.",
                        "Sab theek ho to indoor/outdoor PCB ka communication section check karein."),
                "Interconnect cable / terminal block",
                300, 1200, Severity.NONE,
                "Indoor-outdoor wiring aur terminal tight check karo."));

        FAULTS.put("AC:CH5", new Fault(
                "CH05: PCB check",
                "Main PCB ya communication circuit fault; pehle supply aur wiring rule out karein",
                List.of("Supply voltage aur earthing check karein (180-250V ke beech honi chahiye).",
                        "Indoor-outdoor wiring aur connectors dekhein.",
                        "PCB par jale component, dry solder, capacitor bulging ya burn marks dekhein.",
                        "Upar ke sab check theek hon tabhi PCB badlein."),
                "Indoor/outdoor PCB",
                2000, 6500, Severity.WARNING,
                "PCB badalne se pehle wiring aur supply check karo."));

        FAULTS.put("AC:F1", new Fault(
                "F1: Indoor room sensor",
                "Indoor room temperature sensor open/short ya connector dheela",
                List.of("AC band karke indoor PCB se room sensor ka connector kholein.",
                        "Multimeter se sensor ohm naapein aur brand ke resistance chart se match karein.",
                        "Open/short ho to sensor badlein, connector aur wire bhi dekhein."),
                "Indoor room temperature sensor",
                150, 400, Severity.NONE,
                "Indoor room sensor ohm check karo, kharab ho to badlo."));

        FAULTS.put("WATER_HEATER:*", new Fault(
                "Water heater thermostat trip",
                "Thermostat / thermal cut-out trip ho raha hai ya heating element leak kar raha hai",
                List.of("Geyser ka supply band karke plug nikalein.",
                        "Thermostat aur thermal cut-out ki continuity multimeter se check karein; normal mein continuity honi chahiye.",
                        "Heating element ka resistance naapein (2kW element lagbhag 26 ohm) aur body se leakage check karein.",
                        "Earthing aur supply wiring dekhein; thermostat trip bar-bar ho to badlein."),
                "Thermostat / thermal cut-out (heating element kharab ho to ₹400-₹1,200 alag)",
                180, 500, Severity.WARNING,
                "Supply band karke thermostat continuity check karo."));
    }

    private final ItemCatalogRepository itemCatalogRepository;
    private final PartyAccountRepository partyAccountRepository;
    private final DiagnosticLogRepository diagnosticLogRepository;

    public SaarthiCopilotService(ItemCatalogRepository itemCatalogRepository,
                                 PartyAccountRepository partyAccountRepository,
                                 DiagnosticLogRepository diagnosticLogRepository) {
        this.itemCatalogRepository = itemCatalogRepository;
        this.partyAccountRepository = partyAccountRepository;
        this.diagnosticLogRepository = diagnosticLogRepository;
    }

    /** Evaluates the parsed action. Never called for CLARIFY turns. */
    public SaarthiResult evaluate(MerchantUser merchant, ParsedTurn turn) {
        String baseSpoken = turn.spokenReply != null ? turn.spokenReply : CONFIRM_5_WORDS;

        if (!merchant.isSaarthiEnabled()) {
            return new SaarthiResult(SaarthiAlert.none("Entry darj hui", baseSpoken), null);
        }
        return switch (merchant.getRole()) {
            case TRADER -> new SaarthiResult(evaluateTrader(merchant, turn, baseSpoken), null);
            case CONTRACTOR -> new SaarthiResult(evaluateContractor(turn, baseSpoken), null);
            case TECHNICIAN -> evaluateTechnician(merchant, turn, baseSpoken);
        };
    }

    // ------------------------------------------------------------------ trader

    private SaarthiAlert evaluateTrader(MerchantUser merchant, ParsedTurn turn, String baseSpoken) {
        List<String> spoken = new ArrayList<>();
        String headline = null;
        Severity severity = Severity.NONE;

        // Rule 1: quoted rate below cost price
        if (turn.unitRate != null && turn.unitRate.signum() > 0 && turn.itemName != null) {
            Optional<ItemCatalog> item = itemCatalogRepository
                    .findFirstByRoleAndItemNameIgnoreCase(merchant.getRole(), turn.itemName);
            if (item.isPresent() && item.get().getCostPrice() != null) {
                BigDecimal cost = HinglishVoiceParserService.big(item.get().getCostPrice());
                if (turn.unitRate.compareTo(cost) < 0) {
                    severity = Severity.CRITICAL;
                    headline = "Cost price se kam rate";
                    spoken.add("Alert: ₹" + HinglishVoiceParserService.formatAmount(turn.unitRate)
                            + " cost price ₹" + HinglishVoiceParserService.formatAmount(cost)
                            + " se neeche hai, nuksan hoga!");
                }
            }
        }

        // Rule 2: party overdue or too much pending udhaar
        PartyAccount party = turn.party;
        if (party == null && turn.partyName != null) {
            party = partyAccountRepository
                    .findFirstByMerchantIdAndPartyNameContainingIgnoreCase(merchant.getId(), turn.partyName).orElse(null);
        }
        if (party != null) {
            BigDecimal pending = HinglishVoiceParserService.big(party.getTotalPendingUdhaar());
            int overdue = party.getOverdueDays();
            boolean tooOld = overdue > OVERDUE_DAYS_LIMIT;
            boolean tooMuch = pending != null && pending.compareTo(OVERDUE_UDHAAR_LIMIT) > 0;
            if ((tooOld || tooMuch) && pending != null) {
                String name = party.getPartyName() != null ? party.getPartyName() : turn.partyName;
                String amount = HinglishVoiceParserService.formatAmount(pending);
                if (tooOld) {
                    spoken.add("Savdhaan: " + name + " ka ₹" + amount + " " + overdue + " din se baaki hai.");
                } else {
                    spoken.add("Savdhaan: " + name + " ka ₹" + amount + " baaki hai, udhaar limit se zyada.");
                }
                if (severity == Severity.NONE) {
                    severity = Severity.WARNING;
                    headline = "Purana udhaar baaki hai";
                }
            }
        }

        if (severity == Severity.NONE) return SaarthiAlert.none("Sab theek hai", baseSpoken);
        return new SaarthiAlert(severity, headline, String.join(" ", spoken));
    }

    // ------------------------------------------------------------------ contractor

    private SaarthiAlert evaluateContractor(ParsedTurn turn, String baseSpoken) {
        BigDecimal area = turn.roomAreaSqft;
        boolean isPutty = turn.itemName != null && turn.itemName.toLowerCase(Locale.ROOT).contains("putty");
        int coats = Math.max(1, turn.coats);

        if (turn.intent == Intent.ESTIMATE_MATERIAL) {
            if (area == null || !isPutty) return SaarthiAlert.none("Estimate", baseSpoken);
            long bags = bagsNeeded(area, coats);
            return SaarthiAlert.none("Putty ka estimate",
                    HinglishVoiceParserService.formatAmount(area) + " sq ft ke liye " + bags + " bag putty lagega.");
        }

        if (isPutty && area != null && turn.quantity != null
                && (turn.unit == null || turn.unit.equalsIgnoreCase("bag"))) {
            long required = bagsNeeded(area, coats);
            if (turn.quantity.compareTo(BigDecimal.valueOf(required)) < 0) {
                BigDecimal missing = BigDecimal.valueOf(required).subtract(turn.quantity).setScale(0, RoundingMode.CEILING);
                return new SaarthiAlert(Severity.WARNING, "Putty kam order hui",
                        coats + " coats ke liye kam se kam " + required + " bag putty lagenge, "
                                + missing.toPlainString() + " aur add karein?");
            }
        }
        return SaarthiAlert.none("Sab theek hai", baseSpoken);
    }

    private long bagsNeeded(BigDecimal areaSqft, int coats) {
        return areaSqft.multiply(BigDecimal.valueOf(coats))
                .divide(PUTTY_SQFT_COATS_PER_BAG, 0, RoundingMode.CEILING).longValue();
    }

    // ------------------------------------------------------------------ technician

    private SaarthiResult evaluateTechnician(MerchantUser merchant, ParsedTurn turn, String baseSpoken) {
        if (turn.errorCode == null && turn.applianceFamily == null) {
            return new SaarthiResult(SaarthiAlert.none("Entry darj hui", baseSpoken), null);
        }
        String family = turn.applianceFamily != null ? turn.applianceFamily : "AC";
        String label = turn.applianceLabel != null ? turn.applianceLabel : family;
        Fault fault = lookupFault(family, turn.errorCode);

        DiagnosticLog entry = new DiagnosticLog();
        entry.setMerchantId(merchant.getId());
        entry.setApplianceType(label);
        entry.setErrorCode(turn.errorCode);
        entry.setStatus("IN_PROGRESS");

        SaarthiAlert alert;
        if (fault != null) {
            entry.setSymptomSummary(fault.cause());
            entry.setRecommendedSteps(numbered(fault.steps()));
            entry.setEstimatedPartCost(BigDecimal.valueOf(fault.minPrice()));
            alert = new SaarthiAlert(fault.severity(), fault.title(), fault.spoken());
        } else {
            entry.setSymptomSummary("Code is appliance ke liye built-in list mein nahi hai; brand service manual se match karein.");
            entry.setRecommendedSteps(numbered(List.of(
                    "Brand ke service manual mein error code ka matlab dekhein.",
                    "Power supply, earthing aur connectors check karein.",
                    "Sensor aur PCB ki reading multimeter se lein, phir part badalne ka faisla karein.")));
            entry.setEstimatedPartCost(BigDecimal.ZERO);
            String code = turn.errorCode == null ? "Code" : turn.errorCode;
            alert = SaarthiAlert.none(code + ": manual se match karein", "Code brand manual se match karke check karo.");
        }
        return new SaarthiResult(alert, diagnosticLogRepository.save(entry));
    }

    private Fault lookupFault(String family, String errorCode) {
        if (family.equals("WATER_HEATER")) return FAULTS.get("WATER_HEATER:*");
        if (errorCode == null) return null;
        return FAULTS.get(family + ":" + canonicalCode(errorCode));
    }

    /** "CH05" -> "CH5", "e04" -> "E4". */
    static String canonicalCode(String code) {
        String c = code.toUpperCase(Locale.ROOT).trim();
        int i = 0;
        while (i < c.length() && !Character.isDigit(c.charAt(i))) i++;
        if (i == c.length()) return c;
        String digits = c.substring(i).replaceFirst("^0+(?=\\d)", "");
        return c.substring(0, i) + digits;
    }

    private static String numbered(List<String> steps) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < steps.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(i + 1).append(") ").append(steps.get(i));
        }
        return sb.toString();
    }
}
