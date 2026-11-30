package com.zabaan.controller;

import com.zabaan.dto.VoiceTurnRequest;
import com.zabaan.dto.VoiceTurnResponse;
import com.zabaan.dto.VoiceTurnResponse.Intent;
import com.zabaan.dto.VoiceTurnResponse.SaarthiAlert;
import com.zabaan.model.enums.MerchantRole;
import com.zabaan.model.MerchantUser;
import com.zabaan.repository.MerchantUserRepository;
import com.zabaan.service.HinglishVoiceParserService;
import com.zabaan.service.HinglishVoiceParserService.ParsedTurn;
import com.zabaan.service.SaarthiCopilotService;
import com.zabaan.service.SaarthiCopilotService.SaarthiResult;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/voice")
public class VoiceController {

    /** One ready-to-test utterance for the sample endpoint. */
    public record SampleUtterance(String scenario, String transcript, double confidence, boolean requiresActiveEntryId) { }

    private final MerchantUserRepository merchantUserRepository;
    private final HinglishVoiceParserService parserService;
    private final SaarthiCopilotService saarthiService;

    public VoiceController(MerchantUserRepository merchantUserRepository,
                           HinglishVoiceParserService parserService,
                           SaarthiCopilotService saarthiService) {
        this.merchantUserRepository = merchantUserRepository;
        this.parserService = parserService;
        this.saarthiService = saarthiService;
    }

    /** Parser -> LedgerService (inside the parser) -> Saarthi. */
    @PostMapping("/process")
    public VoiceTurnResponse process(@RequestBody VoiceTurnRequest request) {
        if (request == null || request.merchantId() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "merchantId is required");
        }
        MerchantUser merchant = merchantUserRepository.findById(request.merchantId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Merchant not found"));

        ParsedTurn turn = parserService.process(request, merchant);

        if (turn.intent == Intent.CLARIFY) {
            return new VoiceTurnResponse(Intent.CLARIFY, null, null,
                    SaarthiAlert.none("Dobara bolein", turn.spokenReply), null, true);
        }

        SaarthiResult saarthi = saarthiService.evaluate(merchant, turn);
        return new VoiceTurnResponse(turn.intent, turn.entry, saarthi.diagnosticLog(),
                saarthi.alert(), turn.whatsappParchi, false);
    }

    /** Four ready-to-test Hinglish transcripts: normal entry, Saarthi warning, self-correction, verbal lock. */
    @GetMapping("/sample-utterances/{role}")
    public List<SampleUtterance> sampleUtterances(@PathVariable String role) {
        MerchantRole merchantRole;
        try {
            merchantRole = MerchantRole.valueOf(role.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown role '" + role + "'. Use TRADER, CONTRACTOR or TECHNICIAN.");
        }
        return switch (merchantRole) {
            case TRADER -> List.of(
                    new SampleUtterance("Normal entry",
                            "Ramesh ko bees crate tamatar chhabbis rate se diye, paanch sau jama", 0.92, false),
                    new SampleUtterance("Saarthi warning (rate below cost price / old udhaar)",
                            "Ramesh ko das crate tamatar chaubees rate pe diye", 0.92, false),
                    new SampleUtterance("Mid-sentence self-correction",
                            "Chaubees nahi chhabbis karo", 0.92, true),
                    new SampleUtterance("Verbal deal lock", "Done, pakka", 0.95, true));
            case CONTRACTOR -> List.of(
                    new SampleUtterance("Normal entry",
                            "Sharma ji ke site pe paanch bag putty, ek hazaar jama", 0.92, false),
                    new SampleUtterance("Saarthi warning (2 bags putty for 12x14 room)",
                            "Sharma ji ke site pe do bag putty, room barah by chaudah", 0.92, false),
                    new SampleUtterance("Mid-sentence self-correction",
                            "Do nahi teen bag karo", 0.92, true),
                    new SampleUtterance("Verbal deal lock", "Done, pakka", 0.95, true));
            case TECHNICIAN -> List.of(
                    new SampleUtterance("Normal fault entry",
                            "Voltas inverter AC mein E4 error aa raha hai", 0.92, false),
                    new SampleUtterance("Saarthi warning (costly PCB part)",
                            "Samsung AC mein CH05 error aa raha hai", 0.92, false),
                    new SampleUtterance("Mid-sentence self-correction (fault code)",
                            "E4 nahi E1 hai", 0.92, false),
                    new SampleUtterance("Verbal deal lock", "Done, pakka", 0.95, true));
        };
    }
}
