package com.zabaan.config;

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
import com.zabaan.service.LedgerService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/** Seeds realistic Indian demo data on first startup (each table only if it is empty). */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataSeeder implements CommandLineRunner {

    private final MerchantUserRepository merchantUserRepository;
    private final PartyAccountRepository partyAccountRepository;
    private final ItemCatalogRepository itemCatalogRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final DiagnosticLogRepository diagnosticLogRepository;
    private final LedgerService ledgerService;

    @Override
    public void run(String... args) {
        List<MerchantUser> existing = merchantUserRepository.findAll();
        MerchantUser trader = ensureMerchant(existing, MerchantRole.TRADER,
                "Suresh Gupta", "9810012345", "Gupta Sabzi Bhandar, Azadpur Mandi");
        MerchantUser technician = ensureMerchant(existing, MerchantRole.TECHNICIAN,
                "Imran Qureshi", "9899023456", "Qureshi Cooling & Appliance Repair");
        MerchantUser contractor = ensureMerchant(existing, MerchantRole.CONTRACTOR,
                "Mohan Lal Sharma", "9811034567", "Sharma Paint & Interiors");

        if (partyAccountRepository.count() == 0) {
            seedParties(trader, technician, contractor);
        }
        if (itemCatalogRepository.count() == 0) {
            seedCatalog();
        }
        if (ledgerEntryRepository.count() == 0) {
            seedLedgerEntries(trader, technician, contractor);
        }
        if (diagnosticLogRepository.count() == 0) {
            seedDiagnostics(technician);
        }
        log.info("Zabaan demo data ready: trader={}, technician={}, contractor={}",
                trader.getId(), technician.getId(), contractor.getId());
    }

    private MerchantUser ensureMerchant(List<MerchantUser> existing, MerchantRole role,
                                        String name, String phone, String businessName) {
        return existing.stream()
                .filter(m -> m.getRole() == role)
                .findFirst()
                .orElseGet(() -> {
                    MerchantUser m = new MerchantUser();
                    m.setName(name);
                    m.setPhone(phone);
                    m.setBusinessName(businessName);
                    m.setRole(role);
                    m.setSaarthiEnabled(true);
                    return merchantUserRepository.save(m);
                });
    }

    private void seedParties(MerchantUser trader, MerchantUser technician, MerchantUser contractor) {
        UUID t = trader.getId();
        UUID tech = technician.getId();
        UUID c = contractor.getId();
        partyAccountRepository.saveAll(List.of(
                party(t, "Ramesh Bhai", "9811122233", "18000.00", 40, "25000.00"),
                party(t, "Hotel Annapurna", "9810455667", "9200.00", 18, "10000.00"),
                party(t, "Sunita Fruit Corner", "9899876501", "6500.00", 12, "15000.00"),
                party(tech, "Sharma ji (Lajpat Nagar)", "9810234890", "2400.00", 9, "5000.00"),
                party(tech, "Kapoor Electronics", "9711002233", "7800.00", 27, "10000.00"),
                party(c, "Verma ji (Dwarka Flat 304)", "9958123456", "45000.00", 22, "60000.00"),
                party(c, "Gupta Builders", "9873321100", "12500.00", 8, "40000.00")
        ));
    }

    private PartyAccount party(UUID merchantId, String name, String phone,
                               String pending, int overdueDays, String limit) {
        return PartyAccount.builder()
                .merchantId(merchantId)
                .partyName(name)
                .partyPhone(phone)
                .totalPendingUdhaar(new BigDecimal(pending))
                .overdueDays(overdueDays)
                .creditLimit(new BigDecimal(limit))
                .build();
    }

    private void seedCatalog() {
        itemCatalogRepository.saveAll(List.of(
                // Trader (mandi)
                item(MerchantRole.TRADER, "Tamatar", "kg", "25.50", "32.00", null),
                item(MerchantRole.TRADER, "Aloo", "kg", "14.00", "19.00", null),
                item(MerchantRole.TRADER, "Pyaz", "kg", "22.00", "30.00", null),
                item(MerchantRole.TRADER, "Shimla Mirch", "crate", "900.00", "1100.00",
                        "1 crate = ~18 kg"),
                // Technician
                item(MerchantRole.TECHNICIAN, "Drain Pump (Washing Machine)", "piece", "520.00", "850.00", null),
                item(MerchantRole.TECHNICIAN, "Split AC Capacitor 35uF", "piece", "180.00", "350.00", null),
                item(MerchantRole.TECHNICIAN, "AC Gas R32 Refill", "kg", "650.00", "1100.00", null),
                // Contractor
                item(MerchantRole.CONTRACTOR, "Wall Putty", "bag", "780.00", "940.00",
                        "1 bag (20 kg) covers ~190 sq ft for 2 coats (approx 10 sq ft per kg). Add 10% wastage."),
                item(MerchantRole.CONTRACTOR, "2.5mm Wire", "meter", "24.00", "28.00",
                        "2.5mm copper wire: 1 coil = 90 meters. Use for power circuits (AC, geyser, plug points)."),
                item(MerchantRole.CONTRACTOR, "Wall Primer", "bucket", "2850.00", "3300.00",
                        "1 bucket (20 L) covers ~2,400 sq ft per coat (approx 120 sq ft per litre).")
        ));
    }

    private ItemCatalog item(MerchantRole role, String name, String unit,
                             String cost, String sell, String coverageRule) {
        return ItemCatalog.builder()
                .role(role)
                .itemName(name)
                .unit(unit)
                .costPrice(new BigDecimal(cost))
                .standardSellPrice(new BigDecimal(sell))
                .coverageRule(coverageRule)
                .build();
    }

    private void seedLedgerEntries(MerchantUser trader, MerchantUser technician, MerchantUser contractor) {
        // 1. Trader: Ramesh Bhai's 40-day overdue account -> Saarthi flags the fresh udhaar
        ledgerEntryRepository.save(entry(trader, "Ramesh Bhai", "Tamatar", "100", "kg", "26.00", "0.00",
                LedgerEntry.STATUS_FLAGGED,
                "Ramesh Bhai ko sau kilo tamatar chhabbis rate se, paisa baad mein dega",
                "⚠️ Saarthi Alert: Ramesh Bhai ka ₹18,000 udhaar 40 din se baaki hai. "
                        + "Naya udhaar dene se pehle purana vasool karein.",
                25));

        // 2. Trader: cash-mostly sale, already locked "pakka" with parchi
        LedgerEntry sunita = entry(trader, "Sunita Fruit Corner", "Aloo", "50", "kg", "19.00", "950.00",
                LedgerEntry.STATUS_CONFIRMED_PAKKA,
                "Sunita Fruit Corner ko pachaas kilo aloo untees rate se, poora cash mil gaya, done pakka",
                null, 70);
        sunita.setWhatsappParchiText(ledgerService.buildParchiText(sunita, trader));
        ledgerEntryRepository.save(sunita);

        // 3. Technician: washing machine repair job, part sold + advance taken
        ledgerEntryRepository.save(entry(technician, "Sharma ji (Lajpat Nagar)",
                "Drain Pump (Washing Machine)", "1", "piece", "850.00", "500.00",
                LedgerEntry.STATUS_DRAFT,
                "Sharma ji ki washing machine mein E4 aa raha tha, drain pump badla, 850 laga, 500 abhi diye baaki baad mein",
                null, 40));

        // 4. Contractor: site estimate for Verma ji's flat
        ledgerEntryRepository.save(entry(contractor, "Verma ji (Dwarka Flat 304)", "Wall Putty", "14", "bag", "940.00", "5000.00",
                LedgerEntry.STATUS_DRAFT,
                "Verma ji ke Dwarka flat ke liye 14 bag wall putty, 940 rate, 5000 advance, baaki baad mein",
                null, 15));
    }

    private LedgerEntry entry(MerchantUser merchant, String party, String item, String qty, String unit,
                              String rate, String paid, String status, String utterance,
                              String warning, int minutesAgo) {
        BigDecimal q = new BigDecimal(qty);
        BigDecimal r = new BigDecimal(rate);
        BigDecimal total = q.multiply(r).setScale(2, RoundingMode.HALF_UP);
        BigDecimal paidAmt = new BigDecimal(paid);
        return LedgerEntry.builder()
                .merchantId(merchant.getId())
                .role(merchant.getRole())
                .partyName(party)
                .itemName(item)
                .quantity(q)
                .unit(unit)
                .unitRate(r)
                .totalAmount(total)
                .paidAmount(paidAmt)
                .udhaarAmount(total.subtract(paidAmt))
                .status(status)
                .rawUtterance(utterance)
                .saarthiWarning(warning)
                .createdAt(LocalDateTime.now().minusMinutes(minutesAgo))
                .build();
    }

    private void seedDiagnostics(MerchantUser technician) {
        UUID id = technician.getId();
        diagnosticLogRepository.saveAll(List.of(
                DiagnosticLog.builder()
                        .merchantId(id)
                        .applianceType("Washing Machine (Front Load)")
                        .errorCode("E4")
                        .symptomSummary("Paani drain nahi ho raha, display par E4 blink kar raha hai")
                        .recommendedSteps("1. Machine band karke plug nikaalein.\n"
                                + "2. Drain filter (neeche front panel) kholkar kachra / sikka saaf karein.\n"
                                + "3. Drain hose mein bend ya choke check karein.\n"
                                + "4. Pump ka resistance / chalna check karein; kharab ho to drain pump badlein.")
                        .estimatedPartCost(new BigDecimal("520.00"))
                        .status("IN_PROGRESS")
                        .createdAt(LocalDateTime.now().minusMinutes(55))
                        .build(),
                DiagnosticLog.builder()
                        .merchantId(id)
                        .applianceType("Split AC 1.5 Ton")
                        .errorCode("E1")
                        .symptomSummary("Thandak nahi de raha, indoor unit par E1 sensor fault dikh raha hai")
                        .recommendedSteps("1. Room temperature sensor ka connector dobara lagayein.\n"
                                + "2. Sensor ka resistance check karein; out of range ho to badlein.\n"
                                + "3. Gas pressure aur capacitor bhi check karein.\n"
                                + "4. Test run karke thandak confirm karein.")
                        .estimatedPartCost(new BigDecimal("350.00"))
                        .status("RESOLVED")
                        .createdAt(LocalDateTime.now().minusDays(1))
                        .build()
        ));
    }
}
