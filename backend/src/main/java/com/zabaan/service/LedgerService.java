package com.zabaan.service;

import com.zabaan.dto.DealLockResponse;
import com.zabaan.dto.LedgerEntryRequest;
import com.zabaan.dto.WorkspaceSummaryResponse;
import com.zabaan.model.DiagnosticLog;
import com.zabaan.model.ItemCatalog;
import com.zabaan.model.LedgerEntry;
import com.zabaan.model.enums.MerchantRole;
import com.zabaan.model.MerchantUser;
import com.zabaan.model.PartyAccount;
import com.zabaan.repository.DiagnosticLogRepository;
import com.zabaan.repository.ItemCatalogRepository;
import com.zabaan.repository.LedgerEntryRepository;
import com.zabaan.repository.MerchantUserRepository;
import com.zabaan.repository.PartyAccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class LedgerService {

    private static final BigDecimal DEFAULT_CREDIT_LIMIT = new BigDecimal("25000.00");
    private static final int OVERDUE_ALERT_DAYS = 30;
    private static final DateTimeFormatter PARCHI_DATE =
            DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.ENGLISH);

    private final MerchantUserRepository merchantUserRepository;
    private final PartyAccountRepository partyAccountRepository;
    private final ItemCatalogRepository itemCatalogRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final DiagnosticLogRepository diagnosticLogRepository;

    // ------------------------------------------------------------------ summary

    @Transactional(readOnly = true)
    public WorkspaceSummaryResponse getSummary(UUID merchantId) {
        MerchantUser merchant = requireMerchant(merchantId);
        MerchantRole role = merchant.getRole();

        LocalDate today = LocalDate.now();
        LocalDateTime start = today.atStartOfDay();
        LocalDateTime end = today.plusDays(1).atStartOfDay();

        BigDecimal sales = ledgerEntryRepository.sumTotalAmountBetween(merchantId, role, start, end);
        if (sales == null) {
            sales = BigDecimal.ZERO;
        }

        List<PartyAccount> parties =
                partyAccountRepository.findByMerchantIdOrderByTotalPendingUdhaarDesc(merchantId);
        BigDecimal pending = parties.stream()
                .map(PartyAccount::getTotalPendingUdhaar)
                .filter(v -> v != null)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        long flagged = ledgerEntryRepository.countByMerchantIdAndRoleAndStatus(
                merchantId, role, LedgerEntry.STATUS_FLAGGED);
        List<LedgerEntry> recent =
                ledgerEntryRepository.findTop10ByMerchantIdAndRoleOrderByCreatedAtDesc(merchantId, role);

        List<DiagnosticLog> diagnostics = role == MerchantRole.TECHNICIAN
                ? diagnosticLogRepository.findByMerchantIdAndStatusOrderByCreatedAtDesc(merchantId, "IN_PROGRESS")
                : List.of();

        String firstName = merchant.getName() == null ? "" : merchant.getName().trim().split("\\s+")[0];
        String roleLabel;
        String salesLabel;
        String udhaarLabel;
        String greeting;
        switch (role) {
            case TECHNICIAN -> {
                roleLabel = "Technician";
                salesLabel = "Aaj ki Repair Kamai";
                udhaarLabel = "Customers ka baaki (udhaar)";
                greeting = "Namaste " + firstName + " ji! Aaj ke repair jobs aur baaki ek nazar mein.";
            }
            case CONTRACTOR -> {
                roleLabel = "Contractor";
                salesLabel = "Aaj ka Billing / Estimate";
                udhaarLabel = "Clients ka baaki payment";
                greeting = "Namaste " + firstName + " ji! Aapke sites ke estimate aur payments ek jagah.";
            }
            default -> {
                roleLabel = "Trader";
                salesLabel = "Aaj ki Bikri";
                udhaarLabel = "Bazaar mein baaki udhaar";
                greeting = "Namaste " + firstName + " ji! Aaj ki mandi bikri aur udhaar ka hisaab.";
            }
        }

        return WorkspaceSummaryResponse.builder()
                .merchantId(merchantId)
                .merchantName(merchant.getName())
                .businessName(merchant.getBusinessName())
                .role(role)
                .roleLabel(roleLabel)
                .greeting(greeting)
                .salesLabel(salesLabel)
                .udhaarLabel(udhaarLabel)
                .todaysTotalSales(money(sales))
                .totalUdhaarPending(money(pending))
                .flaggedAlertsCount(flagged)
                .recentEntries(recent)
                .partyBalances(parties)
                .activeDiagnostics(diagnostics)
                .build();
    }

    // ------------------------------------------------------------------ parties

    @Transactional(readOnly = true)
    public List<PartyAccount> getParties(UUID merchantId) {
        requireMerchant(merchantId);
        return partyAccountRepository.findByMerchantIdOrderByTotalPendingUdhaarDesc(merchantId);
    }

    // ------------------------------------------------------------------ create

    @Transactional
    public LedgerEntry createEntry(UUID merchantId, LedgerEntryRequest req) {
        MerchantUser merchant = requireMerchant(merchantId);
        MerchantRole role = merchant.getRole();

        String partyName = requireText(req.getPartyName(), "partyName");
        String itemName = requireText(req.getItemName(), "itemName");
        BigDecimal qty = requirePositive(req.getQuantity(), "quantity");
        BigDecimal rate = req.getUnitRate() == null ? BigDecimal.ZERO : money(req.getUnitRate());
        if (rate.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "unitRate cannot be negative");
        }
        String unit = resolveUnit(req.getUnit(), role, itemName);

        BigDecimal total = qty.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal paid = req.getPaidAmount() == null ? BigDecimal.ZERO : money(req.getPaidAmount());
        validatePaid(paid, total);
        BigDecimal udhaar = total.subtract(paid);

        String warning = saarthiWarning(merchant, partyName, itemName, unit, qty, rate, udhaar);

        LedgerEntry entry = LedgerEntry.builder()
                .merchantId(merchantId)
                .role(role)
                .partyName(partyName)
                .itemName(itemName)
                .quantity(qty)
                .unit(unit)
                .unitRate(money(rate))
                .totalAmount(total)
                .paidAmount(paid)
                .udhaarAmount(udhaar)
                .status(warning != null ? LedgerEntry.STATUS_FLAGGED : LedgerEntry.STATUS_DRAFT)
                .rawUtterance(req.getRawUtterance())
                .saarthiWarning(warning)
                .build();
        LedgerEntry saved = ledgerEntryRepository.save(entry);

        if (udhaar.signum() > 0) {
            adjustUdhaar(merchantId, partyName, req.getPartyPhone(), udhaar);
        }
        return saved;
    }

    // ------------------------------------------------------------------ update

    /** In-place correction (e.g. "rate 28 nahi, 26 kar do"). Only non-null request fields are applied. */
    @Transactional
    public LedgerEntry updateEntry(UUID entryId, LedgerEntryRequest req) {
        LedgerEntry entry = requireEntry(entryId);
        if (LedgerEntry.STATUS_CONFIRMED_PAKKA.equals(entry.getStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Deal already pakka ho chuki hai, ab badal nahi sakte.");
        }
        MerchantUser merchant = requireMerchant(entry.getMerchantId());

        // 1. take the old udhaar back out of the party's balance
        adjustUdhaar(entry.getMerchantId(), entry.getPartyName(), null, entry.getUdhaarAmount().negate());

        // 2. apply the corrections
        String partyName = hasText(req.getPartyName()) ? req.getPartyName().trim() : entry.getPartyName();
        String itemName = hasText(req.getItemName()) ? req.getItemName().trim() : entry.getItemName();
        BigDecimal qty = req.getQuantity() != null ? requirePositive(req.getQuantity(), "quantity") : entry.getQuantity();
        BigDecimal rate = req.getUnitRate() != null ? money(req.getUnitRate()) : entry.getUnitRate();
        String unit = hasText(req.getUnit()) ? req.getUnit().trim().toLowerCase(Locale.ROOT) : entry.getUnit();
        BigDecimal paid = req.getPaidAmount() != null ? money(req.getPaidAmount()) : entry.getPaidAmount();

        // 3. recalculate totals and udhaar
        BigDecimal total = qty.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        validatePaid(paid, total);
        BigDecimal udhaar = total.subtract(paid);

        String warning = saarthiWarning(merchant, partyName, itemName, unit, qty, rate, udhaar);

        entry.setPartyName(partyName);
        entry.setItemName(itemName);
        entry.setQuantity(qty);
        entry.setUnit(unit);
        entry.setUnitRate(money(rate));
        entry.setTotalAmount(total);
        entry.setPaidAmount(paid);
        entry.setUdhaarAmount(udhaar);
        entry.setSaarthiWarning(warning);
        entry.setStatus(warning != null ? LedgerEntry.STATUS_FLAGGED : LedgerEntry.STATUS_DRAFT);
        if (hasText(req.getRawUtterance())) {
            entry.setRawUtterance(req.getRawUtterance());
        }
        entry.setWhatsappParchiText(null);
        LedgerEntry saved = ledgerEntryRepository.save(entry);

        // 4. put the new udhaar into the (possibly different) party's balance
        if (udhaar.signum() > 0) {
            adjustUdhaar(saved.getMerchantId(), partyName, req.getPartyPhone(), udhaar);
        }
        return saved;
    }

    // ------------------------------------------------------------------ lock ("Done, pakka")

    @Transactional
    public DealLockResponse lockEntry(UUID entryId) {
        LedgerEntry entry = requireEntry(entryId);
        MerchantUser merchant = requireMerchant(entry.getMerchantId());

        entry.setStatus(LedgerEntry.STATUS_CONFIRMED_PAKKA);
        String parchi = buildParchiText(entry, merchant);
        entry.setWhatsappParchiText(parchi);
        LedgerEntry saved = ledgerEntryRepository.save(entry);

        Optional<PartyAccount> party = partyAccountRepository
                .findByMerchantIdAndPartyNameIgnoreCase(saved.getMerchantId(), saved.getPartyName());
        BigDecimal partyPending = party.map(PartyAccount::getTotalPendingUdhaar).orElse(BigDecimal.ZERO);

        return DealLockResponse.builder()
                .entry(saved)
                .whatsappParchiText(parchi)
                .whatsappShareUrl(buildShareUrl(parchi, party.map(PartyAccount::getPartyPhone).orElse(null)))
                .partyTotalPendingUdhaar(partyPending)
                .message("Deal pakka ho gayi ✅")
                .build();
    }

    // ------------------------------------------------------------------ parchi text

    /** Crisp WhatsApp-ready Hinglish receipt / quote (WhatsApp *bold* and _italic_ markup). */
    public String buildParchiText(LedgerEntry e, MerchantUser merchant) {
        MerchantRole role = e.getRole() != null ? e.getRole() : merchant.getRole();

        String title = switch (role) {
            case TECHNICIAN -> "Repair Bill (Pakka)";
            case CONTRACTOR -> "Quote / Estimate (Pakka)";
            default -> "Pakka Parchi";
        };
        String itemLabel = switch (role) {
            case TECHNICIAN -> "🔧 Kaam / Part";
            case CONTRACTOR -> "🏗️ Kaam / Saamaan";
            default -> "📦 Maal";
        };
        String closing = switch (role) {
            case TECHNICIAN -> "🔧 Service ke baad koi dikkat ho to turant call karein. Dhanyavaad! 🙏";
            case CONTRACTOR -> "📝 Yeh estimate 7 din ke liye valid hai. Kaam shuru karne ke liye bas 'haan' bol dein. 🙏";
            default -> "🤝 Deal pakka. Dhanyavaad, phir milenge! 🙏";
        };

        LocalDateTime when = e.getCreatedAt() != null ? e.getCreatedAt() : LocalDateTime.now();
        String unit = hasText(e.getUnit()) ? e.getUnit() : "unit";
        String bar = "━━━━━━━━━━━━━━";

        List<String> lines = new ArrayList<>();
        lines.add("🧾 *" + (hasText(merchant.getBusinessName()) ? merchant.getBusinessName() : merchant.getName()) + "*");
        lines.add("_" + title + "_ ✅");
        lines.add("📅 " + when.format(PARCHI_DATE));
        lines.add("👤 Party: " + e.getPartyName());
        lines.add(bar);
        lines.add(itemLabel + ": " + e.getItemName() + " — " + plain(e.getQuantity()) + " " + unit
                + " × " + inr(e.getUnitRate()) + " = " + inr(e.getTotalAmount()));
        lines.add(bar);
        lines.add("💰 Kul Raqam: *" + inr(e.getTotalAmount()) + "*");
        lines.add("✅ Jama (mila): " + inr(e.getPaidAmount()));
        lines.add("📒 Baaki udhaar: *" + inr(e.getUdhaarAmount()) + "*");

        partyAccountRepository.findByMerchantIdAndPartyNameIgnoreCase(e.getMerchantId(), e.getPartyName())
                .filter(p -> p.getTotalPendingUdhaar() != null && p.getTotalPendingUdhaar().signum() > 0)
                .ifPresent(p -> {
                    lines.add("📊 Aapka kul baaki: " + inr(p.getTotalPendingUdhaar()));
                    if (p.getOverdueDays() > 0) {
                        lines.add("⏰ Purana baaki " + p.getOverdueDays() + " din se pending hai, kripya jaldi clear karein.");
                    }
                });

        lines.add(bar);
        lines.add(closing);
        lines.add("_Zabaan se banaya gaya_");
        return String.join("\n", lines);
    }

    private String buildShareUrl(String parchi, String phone) {
        String encoded = URLEncoder.encode(parchi, StandardCharsets.UTF_8).replace("+", "%20");
        String digits = phone == null ? "" : phone.replaceAll("\\D", "");
        if (digits.length() == 10) {
            digits = "91" + digits;
        }
        return digits.length() >= 11
                ? "https://wa.me/" + digits + "?text=" + encoded
                : "https://wa.me/?text=" + encoded;
    }

    // ------------------------------------------------------------------ Saarthi guardrails

    /** Returns a Hinglish warning (joined with " | ") or null when the deal looks safe / Saarthi is off. */
    private String saarthiWarning(MerchantUser merchant, String partyName, String itemName, String unit,
                                  BigDecimal qty, BigDecimal rate, BigDecimal udhaar) {
        if (!merchant.isSaarthiEnabled()) {
            return null;
        }
        List<String> warnings = new ArrayList<>();

        Optional<ItemCatalog> item = itemCatalogRepository
                .findFirstByRoleAndItemNameIgnoreCase(merchant.getRole(), itemName);
        if (item.isPresent() && rate.compareTo(item.get().getCostPrice()) < 0) {
            BigDecimal loss = item.get().getCostPrice().subtract(rate).multiply(qty).setScale(2, RoundingMode.HALF_UP);
            warnings.add("⚠️ Saarthi Alert: Rate " + inr(rate) + "/" + unit + " aapki kharid " + inr(item.get().getCostPrice())
                    + "/" + unit + " se kam hai — is deal mein " + inr(loss) + " ka nuksaan hoga.");
        }

        if (udhaar.signum() > 0) {
            Optional<PartyAccount> party = partyAccountRepository
                    .findByMerchantIdAndPartyNameIgnoreCase(merchant.getId(), partyName);
            if (party.isPresent()) {
                PartyAccount p = party.get();
                BigDecimal current = p.getTotalPendingUdhaar() == null ? BigDecimal.ZERO : p.getTotalPendingUdhaar();
                if (p.getOverdueDays() > OVERDUE_ALERT_DAYS && current.signum() > 0) {
                    warnings.add("⚠️ Saarthi Alert: " + p.getPartyName() + " ka " + inr(current) + " udhaar "
                            + p.getOverdueDays() + " din se baaki hai. Naya udhaar dene se pehle purana vasool karein.");
                }
                if (p.getCreditLimit() != null && current.add(udhaar).compareTo(p.getCreditLimit()) > 0) {
                    warnings.add("⚠️ Saarthi Alert: Is udhaar ke baad " + p.getPartyName() + " ka baaki "
                            + inr(current.add(udhaar)) + " ho jayega, jo credit limit " + inr(p.getCreditLimit()) + " se zyada hai.");
                }
            }
        }
        return warnings.isEmpty() ? null : String.join(" | ", warnings);
    }

    // ------------------------------------------------------------------ party balance upkeep

    /** Adds (delta > 0) or removes (delta < 0) udhaar on a party, creating the party on first udhaar. */
    private void adjustUdhaar(UUID merchantId, String partyName, String phone, BigDecimal delta) {
        if (delta == null || delta.signum() == 0) {
            return;
        }
        Optional<PartyAccount> found =
                partyAccountRepository.findByMerchantIdAndPartyNameIgnoreCase(merchantId, partyName);

        if (found.isEmpty()) {
            if (delta.signum() > 0) {
                partyAccountRepository.save(PartyAccount.builder()
                        .merchantId(merchantId)
                        .partyName(partyName)
                        .partyPhone(hasText(phone) ? phone.trim() : null)
                        .totalPendingUdhaar(money(delta))
                        .overdueDays(0)
                        .creditLimit(DEFAULT_CREDIT_LIMIT)
                        .build());
            }
            return;
        }

        PartyAccount party = found.get();
        BigDecimal current = party.getTotalPendingUdhaar() == null ? BigDecimal.ZERO : party.getTotalPendingUdhaar();
        BigDecimal updated = current.add(delta);
        if (updated.signum() < 0) {
            updated = BigDecimal.ZERO;
        }
        party.setTotalPendingUdhaar(money(updated));
        if (updated.signum() == 0) {
            party.setOverdueDays(0);
        }
        if (hasText(phone) && !hasText(party.getPartyPhone())) {
            party.setPartyPhone(phone.trim());
        }
        partyAccountRepository.save(party);
    }

    // ------------------------------------------------------------------ helpers

    private MerchantUser requireMerchant(UUID merchantId) {
        return merchantUserRepository.findById(merchantId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Merchant nahi mila: " + merchantId));
    }

    private LedgerEntry requireEntry(UUID entryId) {
        return ledgerEntryRepository.findById(entryId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Ledger entry nahi mili: " + entryId));
    }

    private String resolveUnit(String requested, MerchantRole role, String itemName) {
        if (hasText(requested)) {
            return requested.trim().toLowerCase(Locale.ROOT);
        }
        return itemCatalogRepository.findFirstByRoleAndItemNameIgnoreCase(role, itemName)
                .map(ItemCatalog::getUnit)
                .orElse("unit");
    }

    private void validatePaid(BigDecimal paid, BigDecimal total) {
        if (paid.signum() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "paidAmount negative nahi ho sakta.");
        }
        if (paid.compareTo(total) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "paidAmount (" + inr(paid) + ") kul raqam (" + inr(total) + ") se zyada hai.");
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }

    private static String requireText(String value, String field) {
        if (!hasText(value)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " zaroori hai.");
        }
        return value.trim();
    }

    private static BigDecimal requirePositive(BigDecimal value, String field) {
        if (value == null || value.signum() <= 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, field + " zero se zyada hona chahiye.");
        }
        return value;
    }

    private static BigDecimal money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    /** Formats rupees with Indian digit grouping, e.g. ₹1,23,456 or ₹25.50. */
    static String inr(BigDecimal value) {
        BigDecimal s = value.setScale(2, RoundingMode.HALF_UP);
        boolean negative = s.signum() < 0;
        String[] parts = s.abs().toPlainString().split("\\.");
        String intPart = parts[0];
        String grouped = intPart;
        if (intPart.length() > 3) {
            String last3 = intPart.substring(intPart.length() - 3);
            String rest = intPart.substring(0, intPart.length() - 3);
            StringBuilder sb = new StringBuilder();
            int count = 0;
            for (int i = rest.length() - 1; i >= 0; i--) {
                if (count > 0 && count % 2 == 0) {
                    sb.append(',');
                }
                sb.append(rest.charAt(i));
                count++;
            }
            grouped = sb.reverse() + "," + last3;
        }
        String out = "₹" + grouped + ("00".equals(parts[1]) ? "" : "." + parts[1]);
        return negative ? "-" + out : out;
    }
}
