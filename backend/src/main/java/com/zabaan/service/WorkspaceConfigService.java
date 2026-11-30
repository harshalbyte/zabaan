package com.zabaan.service;

import com.zabaan.dto.WorkspaceConfig;
import com.zabaan.dto.WorkspaceConfig.LedgerColumn;
import com.zabaan.dto.WorkspaceConfig.QuickPrompt;
import com.zabaan.model.enums.MerchantRole;
import org.springframework.stereotype.Service;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@Service
public class WorkspaceConfigService {

    private static final String CURRENCY = "INR";

    private final Map<MerchantRole, WorkspaceConfig> configs = new EnumMap<>(MerchantRole.class);

    public WorkspaceConfigService() {
        configs.put(MerchantRole.TRADER, new WorkspaceConfig(
                MerchantRole.TRADER,
                "Trader",
                "Trade Ledger",
                CURRENCY,
                List.of("kg", "quintal", "bag", "piece", "dozen", "litre", "carton"),
                List.of(
                        new QuickPrompt("sale", "Record a sale",
                                "Sold 50 kg rice to Sharma ji at 42 rupees per kg"),
                        new QuickPrompt("purchase", "Record a purchase",
                                "Bought 20 bags of wheat from Gupta Traders at 1800 per bag"),
                        new QuickPrompt("payment", "Payment received",
                                "Received 5000 rupees from Sharma ji"),
                        new QuickPrompt("balance", "Check dues",
                                "How much does Sharma ji owe me?"),
                        new QuickPrompt("stock", "Check stock",
                                "How much rice do I have in stock?")
                ),
                List.of(
                        new LedgerColumn("date", "Date", "date"),
                        new LedgerColumn("party", "Party", "text"),
                        new LedgerColumn("item", "Item", "text"),
                        new LedgerColumn("quantity", "Qty", "number"),
                        new LedgerColumn("rate", "Rate", "currency"),
                        new LedgerColumn("amount", "Amount", "currency"),
                        new LedgerColumn("paid", "Paid", "currency"),
                        new LedgerColumn("balance", "Balance", "currency")
                )));

        configs.put(MerchantRole.TECHNICIAN, new WorkspaceConfig(
                MerchantRole.TECHNICIAN,
                "Technician",
                "Service Ledger",
                CURRENCY,
                List.of("visit", "hour", "piece", "set", "meter", "job"),
                List.of(
                        new QuickPrompt("job", "Log a job",
                                "AC repair at Verma ji's house, 800 labour and 1200 for parts"),
                        new QuickPrompt("parts", "Log parts used",
                                "Used 2 capacitors and 1 meter copper pipe at Mehta ji's shop"),
                        new QuickPrompt("payment", "Payment received",
                                "Received 1500 rupees from Verma ji"),
                        new QuickPrompt("pending", "Pending payments",
                                "Which customers have pending payments?"),
                        new QuickPrompt("visit", "Schedule a visit",
                                "Remind me to visit Khanna ji tomorrow at 11 for fridge service")
                ),
                List.of(
                        new LedgerColumn("date", "Date", "date"),
                        new LedgerColumn("customer", "Customer", "text"),
                        new LedgerColumn("service", "Service", "text"),
                        new LedgerColumn("parts", "Parts", "currency"),
                        new LedgerColumn("labour", "Labour", "currency"),
                        new LedgerColumn("total", "Total", "currency"),
                        new LedgerColumn("received", "Received", "currency"),
                        new LedgerColumn("due", "Due", "currency")
                )));

        configs.put(MerchantRole.CONTRACTOR, new WorkspaceConfig(
                MerchantRole.CONTRACTOR,
                "Contractor",
                "Site Ledger",
                CURRENCY,
                List.of("sq ft", "sq m", "cu m", "day", "labour-day", "trip", "lump sum"),
                List.of(
                        new QuickPrompt("wages", "Log labour wages",
                                "Paid 8 labourers 700 rupees each for today at Sector 21 site"),
                        new QuickPrompt("material", "Log material",
                                "Bought 100 bags of cement at 380 per bag for Rohini site"),
                        new QuickPrompt("advance", "Advance received",
                                "Received 50000 advance from Mr. Kapoor for the Dwarka project"),
                        new QuickPrompt("work", "Log work done",
                                "Completed 1200 sq ft of flooring at Dwarka site at 65 per sq ft"),
                        new QuickPrompt("site", "Site summary",
                                "Show total spend on Rohini site this month")
                ),
                List.of(
                        new LedgerColumn("date", "Date", "date"),
                        new LedgerColumn("site", "Site", "text"),
                        new LedgerColumn("work", "Work / Item", "text"),
                        new LedgerColumn("quantity", "Qty", "number"),
                        new LedgerColumn("rate", "Rate", "currency"),
                        new LedgerColumn("amount", "Amount", "currency"),
                        new LedgerColumn("advance", "Advance", "currency"),
                        new LedgerColumn("balance", "Balance", "currency")
                )));
    }

    public WorkspaceConfig forRole(MerchantRole role) {
        return configs.get(role);
    }
}
