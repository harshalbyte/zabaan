package com.zabaan.service;

import com.zabaan.dto.DealLockResponse;
import com.zabaan.dto.LedgerEntryRequest;
import com.zabaan.dto.VoiceTurnRequest;
import com.zabaan.dto.VoiceTurnResponse.Intent;
import com.zabaan.model.LedgerEntry;
import com.zabaan.model.enums.MerchantRole;
import com.zabaan.model.MerchantUser;
import com.zabaan.model.PartyAccount;
import com.zabaan.repository.PartyAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic Hinglish voice parser (works fully offline / keyless).
 *
 * <p>Pipeline: normalise (Indian number words, code-mixed vocabulary, error codes) -> low-confidence guard ->
 * correction / lock / balance / role-specific extraction. If the environment variable {@code LLM_API_KEY} is
 * non-empty, an OpenAI or Gemini call is used ONLY to fill trade fields the rules could not extract; every LLM
 * failure silently falls back to the deterministic result.
 */
@Service
public class HinglishVoiceParserService {

    private static final Logger log = LoggerFactory.getLogger(HinglishVoiceParserService.class);

    public static final double MIN_CONFIDENCE = 0.70;
    private static final int CORRECTION_MAX_TOKENS = 9;
    private static final int CI = Pattern.CASE_INSENSITIVE;

    // ------------------------------------------------------------------ transfer object

    /** Parser output handed to Saarthi and the controller. Plain mutable holder, one instance per voice turn. */
    public static final class ParsedTurn {
        public Intent intent = Intent.CLARIFY;
        /** Concise confirmation / question produced by the parser itself (nullable). */
        public String spokenReply;
        public String whatsappParchi;
        public LedgerEntry entry;
        public PartyAccount party;
        public String partyName;
        public String itemName;
        public String unit;
        public String applianceFamily;
        public String applianceLabel;
        public String errorCode;
        public String normalizedTranscript;
        public BigDecimal quantity;
        public BigDecimal unitRate;
        public BigDecimal paidAmount;
        public BigDecimal roomAreaSqft;
        public BigDecimal balance;
        public int coats = 2;

        public boolean needsClarification() {
            return intent == Intent.CLARIFY;
        }
    }

    private enum CorrectionField { RATE, QUANTITY, PAID }

    private record Correction(CorrectionField field, BigDecimal value) { }

    // ------------------------------------------------------------------ number word tables

    private static final String[] HINDI_1_TO_99 = {
            "ek", "do", "teen", "chaar", "paanch", "chhe", "saat", "aath", "nau", "das",
            "gyaarah", "baarah", "terah", "chaudah", "pandrah", "solah", "satrah", "atharah", "unnees", "bees",
            "ikkees", "baaees", "teis", "chaubees", "pachchees", "chhabbees", "sattaees", "atthaaees", "unatees", "tees",
            "ikatees", "battees", "tentees", "chauntees", "paintees", "chhattees", "saintees", "adtees", "untaalees", "chaalees",
            "iktaalees", "bayaalees", "tentaalees", "chauvaalees", "paintaalees", "chhiyaalees", "saintaalees", "adtaalees", "unchaas", "pachaas",
            "ikyaavan", "baavan", "tirpan", "chauvan", "pachpan", "chhappan", "sattaavan", "atthaavan", "unsath", "saath",
            "iksath", "baasath", "tirsath", "chausath", "painsath", "chhiyaasath", "sadsath", "adsath", "unhattar", "sattar",
            "ikhattar", "bahattar", "tihattar", "chauhattar", "pachhattar", "chhihattar", "satattar", "athattar", "unyaasi", "assi",
            "ikyaasi", "bayaasi", "tiraasi", "chauraasi", "pachaasi", "chhiyaasi", "sattaasi", "atthaasi", "nauaasi", "nabbe",
            "ikyaanave", "baanave", "tiraanave", "chauraanave", "pachaanave", "chhiyaanave", "sattaanave", "atthaanave", "ninyaanave"
    };

    private static final Map<String, BigDecimal> NUMBER_WORDS = new HashMap<>();
    private static final Map<String, BigDecimal> SPECIAL_VALUES = new HashMap<>();
    private static final Map<String, BigDecimal> FRACTION_MODIFIERS = new HashMap<>();
    private static final Map<String, BigDecimal> MULTIPLIERS = new HashMap<>();
    private static final Map<String, String> VOCAB = new HashMap<>();

    /** Words after which a spoken "do" is the verb ("kar do") and not the number two. */
    private static final Set<String> DO_VERB_PREV = new HashSet<>(Arrays.asList(
            "kar", "karo", "de", "dena", "likh", "likho", "laga", "lagao", "rakh", "rakho", "bhej", "le", "lo",
            "daal", "dal", "bana", "rok", "mat", "bata", "dikha", "pakka", "done", "final", "ab", "bas"));

    /** Words after which "saath" means "with" and not sixty. */
    private static final Set<String> SAATH_WITH_PREV = new HashSet<>(Arrays.asList(
            "ke", "mere", "uske", "unke", "hamare", "tumhare", "iske", "inke"));

    static {
        for (int i = 0; i < HINDI_1_TO_99.length; i++) {
            NUMBER_WORDS.put(fold(HINDI_1_TO_99[i]), BigDecimal.valueOf(i + 1L));
        }
        for (String w : new String[]{"pachees", "pachis", "pacchis"}) NUMBER_WORDS.put(fold(w), BigDecimal.valueOf(25));
        for (String w : new String[]{"pandra", "pandrah"}) NUMBER_WORDS.put(fold(w), BigDecimal.valueOf(15));
        String[] english = {"zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten"};
        for (int i = 0; i < english.length; i++) NUMBER_WORDS.put(fold(english[i]), BigDecimal.valueOf(i));

        for (String w : new String[]{"dhai", "dhaai"}) SPECIAL_VALUES.put(fold(w), new BigDecimal("2.5"));
        for (String w : new String[]{"dedh", "derh", "deodh"}) SPECIAL_VALUES.put(fold(w), new BigDecimal("1.5"));
        for (String w : new String[]{"aadha", "adha"}) SPECIAL_VALUES.put(fold(w), new BigDecimal("0.5"));

        for (String w : new String[]{"sawa", "sava"}) FRACTION_MODIFIERS.put(fold(w), new BigDecimal("0.25"));
        for (String w : new String[]{"paune", "pauna"}) FRACTION_MODIFIERS.put(fold(w), new BigDecimal("-0.25"));
        for (String w : new String[]{"sadhe", "saadhe", "sade"}) FRACTION_MODIFIERS.put(fold(w), new BigDecimal("0.5"));

        for (String w : new String[]{"sau", "sao", "hundred"}) MULTIPLIERS.put(fold(w), BigDecimal.valueOf(100));
        for (String w : new String[]{"hazaar", "hazar", "hajar", "hajaar", "thousand"}) MULTIPLIERS.put(fold(w), BigDecimal.valueOf(1000));
        for (String w : new String[]{"lakh", "lakhs", "lac"}) MULTIPLIERS.put(fold(w), BigDecimal.valueOf(100000));
        for (String w : new String[]{"crore", "karod"}) MULTIPLIERS.put(fold(w), BigDecimal.valueOf(10000000));

        vocab("kg", "kilo", "kilos", "kilogram", "kilograms", "kgs", "kilu");
        vocab("gram", "gm", "gms", "grams");
        vocab("crate", "crates", "kret", "kreet");
        vocab("bag", "bags", "bori", "boriyan", "bora", "thaila", "thaili");
        vocab("piece", "pieces", "pcs", "pc", "nag", "pis");
        vocab("litre", "liter", "litres", "liters", "ltr", "lit");
        vocab("dozen", "dozens", "darjan", "darjen");
        vocab("box", "boxes", "peti", "dabba");
        vocab("meter", "metre", "meters", "mtr");
        vocab("rate", "rates", "bhaav", "bhav", "bhao", "bhaw", "daam", "reit", "rait");
        vocab("jama", "jamaa", "jmaa", "advance", "received", "paid");
        vocab("cash", "naqad", "nagad", "naghad", "nakad");
        vocab("udhaar", "udhar", "udhari", "udhaari", "baaki", "baki", "baqi", "bakaya", "bakaaya", "credit", "ujhar");
        vocab("mistri", "mistry", "mistree", "mestri", "mechanic");
        vocab("helper", "helpar", "halper", "majdoor", "mazdoor", "majdur");
        vocab("putty", "puti", "putti", "puty");
        vocab("pakka", "pakkaa", "pakki", "pakke", "pucca", "pukka", "final", "confirm", "lock");
        vocab("nahi", "nahin", "nai", "nhi", "nahee", "nahiin", "no");
        vocab("x", "by", "bai", "baai", "cross", "gunaa");
        vocab("coat", "coats");
        vocab("kar do", "kardo", "krdo", "karado");
    }

    private static void vocab(String canonical, String... variants) {
        VOCAB.put(canonical, canonical);
        for (String v : variants) VOCAB.put(v, canonical);
    }

    /** Phonetic fold so that "chhabbis", "chhabbees" and "chabbis" all meet at the same key. */
    static String fold(String s) {
        String r = s.toLowerCase(Locale.ROOT).replace("chh", "ch").replace("aa", "a")
                .replace("ee", "i").replace("oo", "u").replace("ii", "i");
        StringBuilder sb = new StringBuilder(r.length());
        for (int i = 0; i < r.length(); i++) {
            char c = r.charAt(i);
            if (sb.length() == 0 || sb.charAt(sb.length() - 1) != c) sb.append(c);
        }
        return sb.toString();
    }

    private enum Kind { VALUE, MOD, MULT }

    private record NumToken(Kind kind, BigDecimal value, boolean digits) { }

    private static final Pattern DIGITS = Pattern.compile("\\d+(?:\\.\\d+)?");

    private static NumToken classify(String tok, String prev) {
        if (DIGITS.matcher(tok).matches()) {
            // "05" in "CH 05" must keep its zero, so leading-zero tokens are not treated as numbers
            if (tok.length() > 1 && tok.charAt(0) == '0' && !tok.contains(".")) return null;
            return new NumToken(Kind.VALUE, new BigDecimal(tok), true);
        }
        if (tok.equals("tin")) return null; // an oil "tin", not "teen"
        if (tok.equals("do") && prev != null && DO_VERB_PREV.contains(prev)) return null;
        String f = fold(tok);
        if (f.equals("sath") && prev != null && SAATH_WITH_PREV.contains(prev)) return null;
        BigDecimal v = NUMBER_WORDS.get(f);
        if (v != null) return new NumToken(Kind.VALUE, v, false);
        v = SPECIAL_VALUES.get(f);
        if (v != null) return new NumToken(Kind.VALUE, v, false);
        v = FRACTION_MODIFIERS.get(f);
        if (v != null) return new NumToken(Kind.MOD, v, false);
        v = MULTIPLIERS.get(f);
        if (v != null) return new NumToken(Kind.MULT, v, false);
        return null;
    }

    private static String flush(BigDecimal total, BigDecimal current, BigDecimal mod) {
        BigDecimal v = total.add(current);
        if (mod != null) v = v.add(BigDecimal.ONE).add(mod); // "sawa" alone = 1.25, "paune" alone = 0.75
        return v.stripTrailingZeros().toPlainString();
    }

    /** Converts runs of Hindi/Hinglish number words into digits: "dhai sau" -> 250, "paune do sau" -> 175. */
    private static List<String> convertNumbers(List<String> tokens) {
        List<String> out = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal current = BigDecimal.ZERO;
        BigDecimal mod = null;
        boolean inGroup = false;
        boolean lastMult = false;
        String prev = null;

        for (String tok : tokens) {
            NumToken nt = classify(tok, prev);
            if (nt == null) {
                if (inGroup) {
                    out.add(flush(total, current, mod));
                    total = BigDecimal.ZERO;
                    current = BigDecimal.ZERO;
                    mod = null;
                    inGroup = false;
                    lastMult = false;
                }
                out.add(tok);
            } else {
                switch (nt.kind()) {
                    case VALUE -> {
                        if (inGroup && nt.digits() && current.signum() != 0 && !lastMult) {
                            out.add(flush(total, current, mod));
                            total = BigDecimal.ZERO;
                            current = BigDecimal.ZERO;
                            mod = null;
                        }
                        current = current.add(nt.value());
                        if (mod != null) {
                            current = current.add(mod);
                            mod = null;
                        }
                        inGroup = true;
                        lastMult = false;
                    }
                    case MOD -> {
                        if (inGroup && current.signum() != 0 && !lastMult) {
                            out.add(flush(total, current, mod));
                            total = BigDecimal.ZERO;
                            current = BigDecimal.ZERO;
                        }
                        mod = nt.value();
                        inGroup = true;
                        lastMult = false;
                    }
                    case MULT -> {
                        if (mod != null) {
                            current = current.add(BigDecimal.ONE).add(mod);
                            mod = null;
                        } else if (current.signum() == 0) {
                            current = BigDecimal.ONE;
                        }
                        if (nt.value().compareTo(BigDecimal.valueOf(100)) == 0) {
                            current = current.multiply(nt.value());
                        } else {
                            total = total.add(current.multiply(nt.value()));
                            current = BigDecimal.ZERO;
                        }
                        inGroup = true;
                        lastMult = true;
                    }
                }
            }
            prev = tok;
        }
        if (inGroup) out.add(flush(total, current, mod));
        return out;
    }

    // ------------------------------------------------------------------ patterns

    private static final Pattern DIGIT_COMMA = Pattern.compile("(?<=\\d),(?=\\d)");
    private static final Pattern CURRENCY_WORDS = Pattern.compile("\\b(?:rs|rupaye|rupees|rupee|rupiye|rupiya|rupay|inr)\\b");
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9.\\s]");
    private static final Pattern STRAY_DOT = Pattern.compile("(?<!\\d)\\.|\\.(?!\\d)");
    private static final Pattern UNIT_GLUE = Pattern.compile(
            "(\\d)(kg|kgs|kilo|gram|crate|crates|piece|pcs|bag|bags|litre|ltr|dozen|box|bori|sqft|mtr|meter|coat|coats|hazaar|hazar|sau|lakh)\\b");
    private static final Pattern SQFT = Pattern.compile(
            "\\b(?:sq\\s*ft|sq\\s*feet|square\\s*(?:feet|foot|ft)|varg\\s*(?:foot|feet|fit))\\b");
    private static final Pattern ERR_CODE_COLLAPSE = Pattern.compile("(?<![a-z0-9])(ch|e|f|h|p|u)\\s?-?\\s?(\\d{1,2})(?![a-z0-9.])");
    private static final Pattern ERR_CODE = Pattern.compile("(?<![A-Za-z0-9])(CH|E|F|H|P|U)(\\d{1,2})(?![A-Za-z0-9])");

    private static final String UNITS = "kg|gram|quintal|ton|crate|piece|bag|litre|dozen|box|meter|bundle|tin";
    private static final String NUM = "(\\d+(?:\\.\\d+)?)";
    private static final String HONORIFIC = "(?:\\s+(?:ji|bhai|sahab|sahib|seth|bhaiya|lala|babu))?";

    private static final Pattern LOCK = Pattern.compile(
            "\\b(?:done\\s+pakka|pakka\\s+done|pakka\\s+(?:kar|karo)(?:\\s+do)?|deal\\s+(?:done|pakka)|done\\s+deal)\\b", CI);
    private static final Pattern CORR_BEFORE = Pattern.compile(NUM + "\\s+nahi\\s+" + NUM, CI);
    private static final Pattern CORR_AFTER = Pattern.compile("\\bnahi\\s+" + NUM, CI);
    private static final Pattern CORR_UNIT_AFTER = Pattern.compile("^\\s*(?:" + UNITS + ")\\b", CI);
    private static final Pattern TECH_CORR_BEFORE = Pattern.compile("\\b([a-z]{1,2}\\d{1,2})\\s+nahi\\s+([a-z]{1,2}\\d{1,2})\\b", CI);
    private static final Pattern TECH_CORR_AFTER = Pattern.compile("\\bnahi\\s+([a-z]{1,2}\\d{1,2})\\b", CI);

    private static final Pattern BAL_TRIGGER = Pattern.compile(
            "kitna\\s+(?:udhaar|dena|lena|bacha|hisaab)|(?:udhaar|hisaab|balance|khata)\\s+(?:kitna|batao|bolo|dikhao)", CI);
    private static final Pattern NAME_KA = Pattern.compile(
            "(?:^|\\s)([a-z]+)" + HONORIFIC + "\\s+(?:ka|ki|ke|se|ko)(?=\\s|$)", CI);

    private static final Pattern ESTIMATE = Pattern.compile(
            "kitn[aei]\\s+(?:lagega|lagegi|lagenge|chahiye|chahiyega)|estimate|andaaz|andaza|requirement|kitna\\s+maal", CI);

    private static final Pattern RATE_A = Pattern.compile("\\brate\\s*(?:hai|se|pe|par|of)?\\s*" + NUM, CI);
    private static final Pattern RATE_B = Pattern.compile(NUM + "\\s*(?:ke\\s+|ka\\s+|ki\\s+)?(?:rate|hisaab|bhaav)\\b", CI);
    private static final Pattern RATE_C = Pattern.compile(NUM + "\\s*(?:per|ka|ki|ke)\\s*(?:" + UNITS + ")\\b", CI);
    private static final Pattern[] RATE_PATTERNS = {RATE_A, RATE_B, RATE_C};
    private static final Pattern PAID_A = Pattern.compile(NUM + "\\s*jama\\b", CI);
    private static final Pattern PAID_B = Pattern.compile("\\bjama\\s*(?:kiye|kiya|kare|hai|mile|diye|se)?\\s*" + NUM, CI);
    private static final Pattern FULL_PAID = Pattern.compile("\\b(?:(?:pura|poora|sab|saara|sara|full)\\s+jama|cash)\\b", CI);
    private static final Pattern QTY = Pattern.compile(NUM + "\\s*(" + UNITS + ")\\b", CI);
    private static final Pattern NUM_WORD = Pattern.compile(NUM + "\\s+([a-z]+)", CI);
    private static final Pattern COATS = Pattern.compile("(\\d+)\\s*coat\\b", CI);
    private static final Pattern DIMS_TEXT = Pattern.compile(NUM + "\\s*x\\s*" + NUM, CI);
    private static final Pattern DIMS_REQUEST = Pattern.compile(NUM + "\\s*[x\u00d7*]\\s*" + NUM, CI);
    private static final Pattern AREA_TEXT = Pattern.compile(NUM + "\\s*sqft\\b", CI);
    private static final Pattern PARTY_SITE = Pattern.compile(
            "(?:^|\\s)([a-z]+)" + HONORIFIC + "\\s+ke\\s+(?:site|ghar|yahan|dukaan|godown)\\b", CI);
    private static final Pattern PARTY_KO = Pattern.compile(
            "(?:^|\\s)([a-z]+)" + HONORIFIC + "\\s+(?:ko|se|ne|ke\\s+liye)(?=\\s|$)", CI);
    private static final Pattern ANY_NUMBER = Pattern.compile(NUM);

    private static final Set<String> UNIT_WORDS = new HashSet<>(Arrays.asList(UNITS.split("\\|")));
    private static final Set<String> HONORIFIC_WORDS = new HashSet<>(Arrays.asList(
            "ji", "bhai", "sahab", "sahib", "seth", "bhaiya", "lala", "babu"));
    private static final Set<String> FILLER_AFTER_QTY = new HashSet<>(Arrays.asList("ka", "ke", "ki", "of", "wala", "wale", "wali"));
    private static final Set<String> STOP = new HashSet<>(Arrays.asList(
            "aaj", "kal", "abhi", "mujhe", "humne", "maine", "hum", "ye", "wo", "yeh", "woh", "party", "customer", "aur", "ya",
            "rate", "jama", "udhaar", "cash", "bhaav", "kuch", "sab", "sabhi", "wahan", "yahan", "site", "ghar", "room", "maal",
            "saman", "order", "bech", "becha", "bheja", "bhej", "bheji", "diye", "diya", "kiya", "kar", "karo", "do", "de", "hai",
            "hain", "tha", "thi", "the", "nahi", "per", "pe", "par", "mein", "me", "ka", "ki", "ke", "ko", "se", "ne", "ji", "bhai",
            "sahab", "sahib", "seth", "bhaiya", "lala", "babu", "x", "coat", "sqft", "pakka", "done", "likho", "likh", "lagao",
            "laga", "wala", "wale", "wali", "of", "the", "ek", "kitna", "kitni", "lagega", "lagegi", "chahiye", "mistri", "helper",
            "dena", "lena", "bacha", "hisaab", "balance", "khata", "baaki", "sale", "bika", "bik",
            "pura", "poora", "saara", "sara", "full"));

    private static final String[] BRANDS = {
            "voltas", "lg", "samsung", "daikin", "hitachi", "bluestar", "blue star", "carrier", "whirlpool", "godrej",
            "panasonic", "lloyd", "haier", "havells", "bajaj", "crompton", "racold", "ifb", "bosch", "orient",
            "mitsubishi", "sansui", "midea", "o general"};
    private static final Pattern BRAND_PATTERN = Pattern.compile("\\b(" + String.join("|", BRANDS) + ")\\b", CI);

    // ------------------------------------------------------------------ dependencies

    private final LedgerService ledgerService;
    private final PartyAccountRepository partyAccountRepository;

    public HinglishVoiceParserService(LedgerService ledgerService, PartyAccountRepository partyAccountRepository) {
        this.ledgerService = ledgerService;
        this.partyAccountRepository = partyAccountRepository;
    }

    // ------------------------------------------------------------------ normalisation

    /**
     * Normalises a raw Hinglish transcript: lower-case, punctuation stripped, Indian number words converted to
     * digits (sau, hazaar, dhai, paune ...), code-mixed vocabulary canonicalised (kilo -> kg, bhaav -> rate,
     * baaki -> udhaar ...), and for technicians appliance error codes collapsed to e.g. {@code E4} / {@code CH05}.
     */
    public String normalize(String transcript, MerchantRole role) {
        if (transcript == null) return "";
        String s = transcript.toLowerCase(Locale.ROOT).trim();
        s = s.replace("/", " per ").replace("\u20b9", " ").replace("\u00d7", " x ").replace("*", " x ");
        s = DIGIT_COMMA.matcher(s).replaceAll("");
        s = CURRENCY_WORDS.matcher(s).replaceAll(" ");
        s = NON_WORD.matcher(s).replaceAll(" ");
        s = STRAY_DOT.matcher(s).replaceAll(" ");
        s = UNIT_GLUE.matcher(s).replaceAll("$1 $2");
        s = SQFT.matcher(s).replaceAll("sqft");
        s = s.trim();
        if (s.isEmpty()) return "";

        List<String> tokens = convertNumbers(new ArrayList<>(Arrays.asList(s.split("\\s+"))));
        List<String> mapped = new ArrayList<>(tokens.size());
        for (String t : tokens) mapped.add(VOCAB.getOrDefault(t, t));
        String out = String.join(" ", mapped).replaceAll("\\s+", " ").trim();

        if (role == MerchantRole.TECHNICIAN) {
            Matcher m = ERR_CODE_COLLAPSE.matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement((m.group(1) + m.group(2)).toUpperCase(Locale.ROOT)));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    // ------------------------------------------------------------------ main entry

    /**
     * Parses one voice turn and performs the ledger side effects (create / correct / lock).
     * Saarthi evaluation is deliberately NOT done here; the controller calls it afterwards.
     */
    public ParsedTurn process(VoiceTurnRequest req, MerchantUser merchant) {
        try {
            return doProcess(req, merchant);
        } catch (NoSuchElementException | IllegalArgumentException | IllegalStateException ex) {
            log.warn("Voice turn could not be applied to the ledger: {}", ex.toString());
            ParsedTurn t = new ParsedTurn();
            return clarify(t, "Entry update nahi ho paayi.");
        }
    }

    private ParsedTurn doProcess(VoiceTurnRequest req, MerchantUser merchant) {
        ParsedTurn t = new ParsedTurn();
        MerchantRole role = merchant.getRole();
        boolean technician = role == MerchantRole.TECHNICIAN;
        String text = normalize(req.transcript(), role);
        t.normalizedTranscript = text;
        if (text.isBlank()) return clarify(t, "Dobara bolein, kya likhoon?");

        extractRoomAndCoats(t, text, req.roomDimensions());
        if (technician) extractTechnician(t, text); else extractTrade(t, text);

        // 1. Low-confidence guard
        double confidence = req.confidence() == null ? 1.0 : req.confidence();
        if (confidence < MIN_CONFIDENCE) return clarify(t, lowConfidenceQuestion(t, text, role));

        int tokenCount = text.split("\\s+").length;
        boolean lock = isLockPhrase(text);

        // 2a. Technician: "E4 nahi E1" fault-code correction
        if (technician) {
            String corrected = detectTechCorrection(text);
            if (corrected != null) {
                t.errorCode = corrected;
                if (t.applianceFamily == null) setAppliance(t, "AC", text);
                t.intent = Intent.CORRECTION;
                t.spokenReply = "Error code " + corrected + " kar diya gaya";
                return t;
            }
        }

        // 2b. Mid-sentence self-correction on the active ledger entry
        Correction correction = tokenCount <= CORRECTION_MAX_TOKENS ? detectNumericCorrection(text) : null;
        boolean correctionWithoutEntry = correction != null && req.activeEntryId() == null;
        if (correction != null && req.activeEntryId() != null) {
            applyCorrection(t, req.activeEntryId(), correction);
            if (lock) lockEntry(t, req.activeEntryId());
            return t;
        }

        // 3. Verbal deal lock
        if (lock) {
            if (req.activeEntryId() == null) return clarify(t, "Kaunsi entry pakka karoon?");
            lockEntry(t, req.activeEntryId());
            return t;
        }

        // 4. Balance query
        if (BAL_TRIGGER.matcher(text).find()) return balanceQuery(t, text, merchant);

        // 5. Role-specific extraction
        if (technician) {
            if (t.errorCode == null && t.applianceFamily == null) return clarify(t, "Appliance aur error code?");
            t.intent = Intent.DIAGNOSE_FAULT;
            return t;
        }

        if (role == MerchantRole.CONTRACTOR && ESTIMATE.matcher(text).find()) {
            if (t.roomAreaSqft == null) return clarify(t, "Room ka naap bolein?");
            if (text.contains("putty")) t.itemName = "Putty";
            t.intent = Intent.ESTIMATE_MATERIAL;
            return t;
        }

        if (t.partyName == null || t.itemName == null || t.quantity == null) {
            enhanceWithLlm(t, req.transcript(), role);
        }
        if (t.partyName == null) {
            return clarify(t, correctionWithoutEntry ? "Kaunsi entry badalni hai?" : "Party ka naam bolein?");
        }
        if (t.itemName == null || t.quantity == null) {
            return clarify(t, correctionWithoutEntry ? "Kaunsi entry badalni hai?" : "Item aur matra bolein?");
        }

        BigDecimal paid = t.paidAmount;
        if (paid == null && FULL_PAID.matcher(text).find() && t.unitRate != null) {
            paid = t.quantity.multiply(t.unitRate);
            t.paidAmount = paid;
        }
        if (t.unit == null) t.unit = "piece";
        LedgerEntryRequest entryReq = LedgerEntryRequest.builder()
                .partyName(t.partyName)
                .itemName(t.itemName)
                .quantity(t.quantity)
                .unit(t.unit)
                .unitRate(t.unitRate == null ? BigDecimal.ZERO : t.unitRate)
                .paidAmount(paid == null ? BigDecimal.ZERO : paid)
                .build();
        LedgerEntry created = ledgerService.createEntry(merchant.getId(), entryReq);
        t.entry = created;
        t.intent = Intent.LOG_SALE;
        return t;
    }

    private ParsedTurn clarify(ParsedTurn t, String question) {
        t.intent = Intent.CLARIFY;
        t.spokenReply = question;
        return t;
    }

    // ------------------------------------------------------------------ low confidence question

    private String lowConfidenceQuestion(ParsedTurn t, String text, MerchantRole role) {
        if (role == MerchantRole.TECHNICIAN) return "Error code dobara bolein?";
        if (t.unitRate != null) return "Rate " + fmt(t.unitRate) + " ya " + fmt(confusable(t.unitRate)) + "?";
        if (t.quantity != null) return "Matra " + fmt(t.quantity) + " ya " + fmt(confusable(t.quantity)) + "?";
        BigDecimal last = null;
        Matcher m = ANY_NUMBER.matcher(text);
        while (m.find()) last = new BigDecimal(m.group(1));
        if (last != null) return "Rate " + fmt(last) + " ya " + fmt(confusable(last)) + "?";
        return "Dobara bolein, kya likhoon?";
    }

    /** The number most often misheard for v in Hindi: 26/36, 15/50, 13/30 ... */
    static BigDecimal confusable(BigDecimal v) {
        int n = v.setScale(0, RoundingMode.HALF_UP).intValue();
        int alt;
        if (n >= 13 && n <= 19) alt = (n - 10) * 10;
        else if (n >= 30 && n <= 90 && n % 10 == 0) alt = n / 10 + 10;
        else if (n >= 20 && n < 30) alt = n + 10;
        else if (n >= 30 && n < 40) alt = n - 10;
        else alt = n + 10;
        return BigDecimal.valueOf(alt);
    }

    // ------------------------------------------------------------------ correction / lock

    private boolean isLockPhrase(String text) {
        return LOCK.matcher(text).find() || text.equals("pakka") || text.equals("done");
    }

    private String detectTechCorrection(String text) {
        Matcher m = TECH_CORR_BEFORE.matcher(text);
        if (m.find()) return m.group(2).toUpperCase(Locale.ROOT);
        m = TECH_CORR_AFTER.matcher(text);
        if (m.find()) return m.group(1).toUpperCase(Locale.ROOT);
        return null;
    }

    private Correction detectNumericCorrection(String text) {
        BigDecimal value = null;
        int restFrom = -1;
        Matcher m = CORR_BEFORE.matcher(text);
        if (m.find()) {
            value = new BigDecimal(m.group(2));
            restFrom = m.end();
        } else {
            m = CORR_AFTER.matcher(text);
            if (m.find()) {
                value = new BigDecimal(m.group(1));
                restFrom = m.end();
            }
        }
        if (value == null) return null;
        String rest = text.substring(restFrom);
        CorrectionField field;
        if (text.contains("jama")) field = CorrectionField.PAID;
        else if (CORR_UNIT_AFTER.matcher(rest).find()) field = CorrectionField.QUANTITY;
        else if (!text.contains("rate") && (text.contains("matra") || text.contains("quantity") || text.contains("qty") || text.contains("maal"))) {
            field = CorrectionField.QUANTITY;
        } else field = CorrectionField.RATE;
        return new Correction(field, value);
    }

    private void applyCorrection(ParsedTurn t, UUID entryId, Correction c) {
        LedgerEntryRequest req = switch (c.field()) {
            case RATE -> LedgerEntryRequest.builder().unitRate(c.value()).build();
            case QUANTITY -> LedgerEntryRequest.builder().quantity(c.value()).build();
            case PAID -> LedgerEntryRequest.builder().paidAmount(c.value()).build();
        };
        LedgerEntry e = ledgerService.updateEntry(entryId, req);
        fillFromEntry(t, e);
        t.intent = Intent.CORRECTION;
        t.spokenReply = switch (c.field()) {
            case RATE -> "Rate " + fmt(c.value()) + " kar diya gaya";
            case QUANTITY -> "Matra " + fmt(c.value()) + " kar di gayi";
            case PAID -> "Jama " + fmt(c.value()) + " kar diya gaya";
        };
    }

    private void lockEntry(ParsedTurn t, UUID entryId) {
        DealLockResponse lockRes = ledgerService.lockEntry(entryId);
        LedgerEntry locked = lockRes.getEntry();
        fillFromEntry(t, locked);
        t.whatsappParchi = lockRes.getWhatsappParchiText();
        t.intent = Intent.LOCK_PAKKA;
        t.spokenReply = "Entry pakka ho gayi hai";
    }

    private void fillFromEntry(ParsedTurn t, LedgerEntry e) {
        t.entry = e;
        t.partyName = e.getPartyName();
        t.itemName = e.getItemName();
        t.quantity = big(e.getQuantity());
        t.unit = str(e.getUnit());
        t.unitRate = big(e.getUnitRate());
        t.paidAmount = big(e.getPaidAmount());
    }

    // ------------------------------------------------------------------ balance query

    private ParsedTurn balanceQuery(ParsedTurn t, String text, MerchantUser merchant) {
        String name = null;
        Matcher m = NAME_KA.matcher(text);
        while (m.find()) {
            String c = m.group(1).toLowerCase(Locale.ROOT);
            if (!STOP.contains(c) && !UNIT_WORDS.contains(c)) {
                name = c;
                break;
            }
        }
        if (name == null) return clarify(t, "Kiska hisaab? Naam bolein.");

        t.intent = Intent.QUERY_BALANCE;
        t.partyName = titleCase(name);
        Optional<PartyAccount> account = partyAccountRepository
                .findFirstByMerchantIdAndPartyNameContainingIgnoreCase(merchant.getId(), name);
        if (account.isEmpty()) {
            t.spokenReply = t.partyName + " ka khata nahi mila.";
            return t;
        }
        PartyAccount p = account.get();
        t.party = p;
        t.balance = big(p.getTotalPendingUdhaar());
        String display = p.getPartyName() == null ? t.partyName : p.getPartyName();
        if (t.balance != null && t.balance.signum() > 0) {
            t.spokenReply = display + " ka \u20b9" + formatAmount(t.balance) + " baaki hai.";
        } else {
            t.spokenReply = display + " ka kuch baaki nahi hai.";
        }
        return t;
    }

    // ------------------------------------------------------------------ extraction

    private void extractRoomAndCoats(ParsedTurn t, String text, String roomDimensions) {
        BigDecimal area = null;
        if (roomDimensions != null && !roomDimensions.isBlank()) {
            Matcher m = DIMS_REQUEST.matcher(roomDimensions);
            if (m.find()) area = new BigDecimal(m.group(1)).multiply(new BigDecimal(m.group(2)));
        }
        if (area == null) {
            Matcher m = DIMS_TEXT.matcher(text);
            if (m.find()) area = new BigDecimal(m.group(1)).multiply(new BigDecimal(m.group(2)));
        }
        if (area == null) {
            Matcher m = AREA_TEXT.matcher(text);
            if (m.find()) area = new BigDecimal(m.group(1));
        }
        t.roomAreaSqft = area;
        Matcher c = COATS.matcher(text);
        if (c.find()) {
            int coats = Integer.parseInt(c.group(1));
            if (coats >= 1 && coats <= 6) t.coats = coats;
        }
    }

    private void extractTechnician(ParsedTurn t, String text) {
        Matcher m = ERR_CODE.matcher(text);
        if (m.find()) t.errorCode = m.group(1) + m.group(2);
        String family = detectFamily(text);
        if (family != null) setAppliance(t, family, text);
        else if (t.errorCode != null) setAppliance(t, "AC", text);
    }

    private String detectFamily(String text) {
        String s = " " + text + " ";
        if (Pattern.compile("\\b(?:geyser|water heater|heater)\\b", CI).matcher(s).find()) return "WATER_HEATER";
        if (Pattern.compile("\\b(?:washing machine|washer)\\b", CI).matcher(s).find()) return "WASHING_MACHINE";
        if (Pattern.compile("\\b(?:fridge|refrigerator|frij)\\b", CI).matcher(s).find()) return "REFRIGERATOR";
        if (Pattern.compile("\\bmicrowave\\b", CI).matcher(s).find()) return "MICROWAVE";
        if (Pattern.compile("\\b(?:ac|a c|split|air conditioner|inverter)\\b", CI).matcher(s).find()) return "AC";
        return null;
    }

    private void setAppliance(ParsedTurn t, String family, String text) {
        t.applianceFamily = family;
        String type = switch (family) {
            case "AC" -> Pattern.compile("\\binverter\\b", CI).matcher(text).find() ? "Inverter AC" : "AC";
            case "WATER_HEATER" -> "Water Heater";
            case "WASHING_MACHINE" -> "Washing Machine";
            case "REFRIGERATOR" -> "Refrigerator";
            default -> "Microwave";
        };
        Matcher b = BRAND_PATTERN.matcher(text);
        t.applianceLabel = b.find() ? titleCase(b.group(1)) + " " + type : type;
    }

    /** Trader / Contractor extraction: party, item, quantity, unit, rate, paid amount. */
    private void extractTrade(ParsedTurn t, String text) {
        String work = text;
        work = blank(work, DIMS_TEXT);
        work = blank(work, AREA_TEXT);
        work = blank(work, COATS);

        for (Pattern p : RATE_PATTERNS) {
            Matcher m = p.matcher(work);
            if (m.find()) {
                t.unitRate = new BigDecimal(m.group(1));
                work = blankSpan(work, m.start(), m.end());
                break;
            }
        }
        for (Pattern p : new Pattern[]{PAID_A, PAID_B}) {
            Matcher m = p.matcher(work);
            if (m.find()) {
                t.paidAmount = new BigDecimal(m.group(1));
                work = blankSpan(work, m.start(), m.end());
                break;
            }
        }

        t.partyName = extractParty(work);
        Set<String> partyWords = new HashSet<>(HONORIFIC_WORDS);
        if (t.partyName != null) partyWords.add(t.partyName.toLowerCase(Locale.ROOT));

        int itemFrom = -1;
        int qtyStart = -1;
        Matcher q = QTY.matcher(work);
        if (q.find()) {
            t.quantity = new BigDecimal(q.group(1));
            t.unit = q.group(2).toLowerCase(Locale.ROOT);
            itemFrom = q.end();
            qtyStart = q.start();
        } else {
            Matcher nw = NUM_WORD.matcher(work);
            while (nw.find()) {
                String w = nw.group(2).toLowerCase(Locale.ROOT);
                if (STOP.contains(w) || UNIT_WORDS.contains(w) || partyWords.contains(w)) continue;
                t.quantity = new BigDecimal(nw.group(1));
                t.unit = "piece";
                itemFrom = nw.start(2);
                qtyStart = nw.start();
                break;
            }
        }
        if (itemFrom >= 0) t.itemName = extractItem(work, itemFrom, qtyStart, partyWords);
        if (t.itemName == null && text.contains("putty")) t.itemName = "Putty";

        // Labour accounts: "mistri ko 500 jama"
        if (t.itemName == null && t.partyName != null
                && (t.partyName.equalsIgnoreCase("mistri") || t.partyName.equalsIgnoreCase("helper"))) {
            t.itemName = "Labour";
            if (t.quantity == null) {
                t.quantity = BigDecimal.ONE;
                t.unit = "piece";
            }
        }
    }

    private String extractParty(String work) {
        for (Pattern p : new Pattern[]{PARTY_SITE, PARTY_KO}) {
            Matcher m = p.matcher(work);
            while (m.find()) {
                String c = m.group(1).toLowerCase(Locale.ROOT);
                if (!STOP.contains(c) && !UNIT_WORDS.contains(c)) return titleCase(c);
            }
        }
        return null;
    }

    private String extractItem(String work, int from, int qtyStart, Set<String> partyWords) {
        List<String> items = new ArrayList<>();
        String tail = work.substring(from).trim();
        if (!tail.isEmpty()) {
            for (String tok : tail.split("\\s+")) {
                if (items.isEmpty() && FILLER_AFTER_QTY.contains(tok)) continue;
                if (STOP.contains(tok) || partyWords.contains(tok) || UNIT_WORDS.contains(tok)
                        || !tok.matches("[a-z]+") || items.size() >= 3) break;
                items.add(tok);
            }
        }
        if (items.isEmpty()) {
            String head = work.substring(0, qtyStart).trim();
            if (!head.isEmpty()) {
                String[] ht = head.split("\\s+");
                String last = ht[ht.length - 1];
                if (last.matches("[a-z]+") && !STOP.contains(last) && !partyWords.contains(last) && !UNIT_WORDS.contains(last)) {
                    items.add(last);
                }
            }
        }
        return items.isEmpty() ? null : titleCase(String.join(" ", items));
    }

    private static String blank(String s, Pattern p) {
        Matcher m = p.matcher(s);
        if (!m.find()) return s;
        return blankSpan(s, m.start(), m.end());
    }

    private static String blankSpan(String s, int start, int end) {
        return s.substring(0, start) + " ".repeat(end - start) + s.substring(end);
    }

    // ------------------------------------------------------------------ optional LLM enhancement

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    private static String env(String name, String fallback) {
        String v = System.getenv(name);
        return v == null || v.isBlank() ? fallback : v.trim();
    }

    /** Fills ONLY the missing trade fields. Active only when LLM_API_KEY is non-empty; never throws. */
    private void enhanceWithLlm(ParsedTurn t, String rawTranscript, MerchantRole role) {
        String key = System.getenv("LLM_API_KEY");
        if (key == null || key.isBlank() || rawTranscript == null) return;
        try {
            String prompt = "Extract the ledger fields from this Hinglish " + role + " voice note. Reply with ONE JSON object only, "
                    + "keys: party (string|null), item (string|null), quantity (number|null), unit (kg|crate|piece|bag|litre|dozen|box|null), "
                    + "rate (number|null, price per unit in rupees), paid (number|null, amount received in rupees). Voice note: "
                    + rawTranscript;
            String provider = env("LLM_PROVIDER", key.startsWith("AIza") ? "gemini" : "openai").toLowerCase(Locale.ROOT);
            String content = provider.equals("gemini") ? callGemini(key.trim(), prompt) : callOpenAi(key.trim(), prompt);
            if (content == null) return;
            int a = content.indexOf('{');
            int b = content.lastIndexOf('}');
            if (a < 0 || b <= a) return;
            Object parsed = MiniJson.parse(content.substring(a, b + 1));
            if (!(parsed instanceof Map<?, ?> m)) return;

            if (t.partyName == null) t.partyName = cleanText(m.get("party"));
            if (t.itemName == null) t.itemName = cleanText(m.get("item"));
            if (t.quantity == null) t.quantity = asBig(m.get("quantity"));
            if (t.unit == null) {
                String u = cleanText(m.get("unit"));
                if (u != null) t.unit = u.toLowerCase(Locale.ROOT);
            }
            if (t.unitRate == null) t.unitRate = asBig(m.get("rate"));
            if (t.paidAmount == null) t.paidAmount = asBig(m.get("paid"));
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.warn("LLM enhancement skipped: {}", ex.toString());
        }
    }

    private String callOpenAi(String key, String prompt) throws Exception {
        String model = env("LLM_MODEL", "gpt-4o-mini");
        String url = env("LLM_BASE_URL", "https://api.openai.com/v1/chat/completions");
        String body = "{\"model\":" + js(model) + ",\"temperature\":0,\"response_format\":{\"type\":\"json_object\"},"
                + "\"messages\":[{\"role\":\"system\",\"content\":" + js("You extract structured data from Indian Hinglish voice notes. Output JSON only.")
                + "},{\"role\":\"user\",\"content\":" + js(prompt) + "}]}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + key)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) return null;
        Object c = dig(MiniJson.parse(response.body()), "choices", 0, "message", "content");
        return c instanceof String s ? s : null;
    }

    private String callGemini(String key, String prompt) throws Exception {
        String model = env("LLM_MODEL", "gemini-2.0-flash");
        String url = env("LLM_BASE_URL", "https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        String body = "{\"contents\":[{\"parts\":[{\"text\":" + js(prompt) + "}]}],"
                + "\"generationConfig\":{\"temperature\":0,\"responseMimeType\":\"application/json\"}}";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(6))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", key)
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() / 100 != 2) return null;
        Object c = dig(MiniJson.parse(response.body()), "candidates", 0, "content", "parts", 0, "text");
        return c instanceof String s ? s : null;
    }

    private static Object dig(Object node, Object... path) {
        Object cur = node;
        for (Object p : path) {
            if (cur instanceof Map<?, ?> m && p instanceof String s) cur = m.get(s);
            else if (cur instanceof List<?> l && p instanceof Integer i && i < l.size()) cur = l.get(i);
            else return null;
        }
        return cur;
    }

    private static String js(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }

    private static String cleanText(Object o) {
        if (!(o instanceof String s)) return null;
        String v = s.trim();
        if (v.isEmpty() || v.equalsIgnoreCase("null")) return null;
        return titleCase(v);
    }

    private static BigDecimal asBig(Object o) {
        if (o instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        if (o instanceof String s) {
            try {
                return new BigDecimal(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** Minimal JSON reader (maps, lists, strings, numbers, booleans, null) so the LLM path needs no extra library. */
    private static final class MiniJson {
        private final String s;
        private int i;

        private MiniJson(String s) {
            this.s = s;
        }

        static Object parse(String text) {
            MiniJson p = new MiniJson(text);
            return p.value();
        }

        private void ws() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private Object value() {
            ws();
            if (i >= s.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = s.charAt(i);
            switch (c) {
                case '{':
                    return object();
                case '[':
                    return array();
                case '"':
                    return string();
                case 't':
                    expect("true");
                    return Boolean.TRUE;
                case 'f':
                    expect("false");
                    return Boolean.FALSE;
                case 'n':
                    expect("null");
                    return null;
                default:
                    return number();
            }
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw new IllegalArgumentException("Bad JSON literal at " + i);
            i += word.length();
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++; // {
            ws();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return map;
            }
            while (true) {
                ws();
                String k = string();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw new IllegalArgumentException("Expected ':' at " + i);
                i++;
                map.put(k, value());
                ws();
                if (i >= s.length()) throw new IllegalArgumentException("Unterminated object");
                char c = s.charAt(i++);
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("Expected ',' at " + (i - 1));
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++; // [
            ws();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return list;
            }
            while (true) {
                list.add(value());
                ws();
                if (i >= s.length()) throw new IllegalArgumentException("Unterminated array");
                char c = s.charAt(i++);
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("Expected ',' at " + (i - 1));
            }
        }

        private String string() {
            if (i >= s.length() || s.charAt(i) != '"') throw new IllegalArgumentException("Expected string at " + i);
            i++;
            StringBuilder sb = new StringBuilder();
            while (i < s.length()) {
                char c = s.charAt(i++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (i >= s.length()) break;
                    char e = s.charAt(i++);
                    switch (e) {
                        case 'n' -> sb.append('\n');
                        case 't' -> sb.append('\t');
                        case 'r' -> sb.append('\r');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw new IllegalArgumentException("Bad unicode escape");
                            sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        private Double number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalArgumentException("Unexpected character at " + i);
            return Double.parseDouble(s.substring(start, i));
        }
    }

    // ------------------------------------------------------------------ shared helpers

    /** Accepts any numeric type (BigDecimal, Double, Integer ...) so it works with whatever the entities use. */
    static BigDecimal big(Number n) {
        if (n == null) return null;
        if (n instanceof BigDecimal b) return b;
        if (n instanceof Integer || n instanceof Long || n instanceof Short || n instanceof Byte) {
            return BigDecimal.valueOf(n.longValue());
        }
        return BigDecimal.valueOf(n.doubleValue());
    }

    static String str(Object o) {
        return o == null ? null : o.toString();
    }

    static String titleCase(String s) {
        if (s == null || s.isBlank()) return s;
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().split("\\s+")) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1).toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    /** 24 -> "24", 25.5 -> "25.50", 18000 -> "18,000", 150000 -> "1,50,000". */
    public static String formatAmount(BigDecimal v) {
        if (v == null) return "0";
        boolean negative = v.signum() < 0;
        BigDecimal abs = v.abs();
        String body;
        if (abs.stripTrailingZeros().scale() <= 0) {
            body = groupIndian(abs.setScale(0, RoundingMode.HALF_UP).toPlainString());
        } else {
            String[] parts = abs.setScale(2, RoundingMode.HALF_UP).toPlainString().split("\\.");
            body = groupIndian(parts[0]) + "." + parts[1];
        }
        return negative ? "-" + body : body;
    }

    private static String groupIndian(String digits) {
        if (digits.length() <= 3) return digits;
        String last3 = digits.substring(digits.length() - 3);
        String rest = digits.substring(0, digits.length() - 3).replaceAll("(\\d)(?=(\\d{2})+$)", "$1,");
        return rest + "," + last3;
    }

    /** Plain number for speech: no grouping, no trailing zeros. */
    static String fmt(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
