package com.zabaan.controller;

import com.zabaan.dto.DealLockResponse;
import com.zabaan.dto.LedgerEntryRequest;
import com.zabaan.dto.WorkspaceSummaryResponse;
import com.zabaan.model.LedgerEntry;
import com.zabaan.model.PartyAccount;
import com.zabaan.service.LedgerService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/ledger")
@RequiredArgsConstructor
@CrossOrigin(origins = "*")
public class LedgerController {

    private final LedgerService ledgerService;

    @GetMapping("/{merchantId}/summary")
    public WorkspaceSummaryResponse getSummary(@PathVariable UUID merchantId) {
        return ledgerService.getSummary(merchantId);
    }

    @PostMapping("/{merchantId}/entries")
    public ResponseEntity<LedgerEntry> createEntry(@PathVariable UUID merchantId,
                                                   @RequestBody LedgerEntryRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(ledgerService.createEntry(merchantId, request));
    }

    @PutMapping("/entries/{entryId}")
    public LedgerEntry updateEntry(@PathVariable UUID entryId,
                                   @RequestBody LedgerEntryRequest request) {
        return ledgerService.updateEntry(entryId, request);
    }

    @PostMapping("/entries/{entryId}/lock")
    public DealLockResponse lockEntry(@PathVariable UUID entryId) {
        return ledgerService.lockEntry(entryId);
    }

    @GetMapping("/{merchantId}/parties")
    public List<PartyAccount> getParties(@PathVariable UUID merchantId) {
        return ledgerService.getParties(merchantId);
    }
}
