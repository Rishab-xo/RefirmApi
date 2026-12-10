package com.app.refirm.workspace.ingestion;

import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.util.JsonFenceSanitizer;
import com.app.refirm.workspace.util.LlmJsonCoercers.CoercingStringDeserializer;
import com.app.refirm.workspace.util.LlmJsonCoercers.CoercingStringListDeserializer;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * Sliding-window Map-Reduce Page-OKF Indexer synthesizing documents from 1 to 250+ pages
 * into a unified manifest, rich structured summary (with IRAC for precedents), and dispute facts,
 * supporting bilingual English and Hindi (Devanagari) Indian legal records.
 */
@Service
public class OpenAiDocumentOkfIndexer implements DocumentOkfIndexer {

    private static final Logger log = LoggerFactory.getLogger(OpenAiDocumentOkfIndexer.class);

    public static final int MAX_PAGES_PER_BATCH = 15;
    public static final int BATCH_OVERLAP_PAGES = 1;

    private static final Pattern DELETED_SPAN_PATTERN = Pattern.compile("(?is)<del>.*?</del>");
    private static final Pattern INSERTED_TAG_PATTERN = Pattern.compile("(?is)</?ins>");

    private static final ExecutorService DEFAULT_BATCH_EXECUTOR = Executors.newFixedThreadPool(4, runnable -> {
        Thread thread = new Thread(runnable, "okf-indexer-batch");
        thread.setDaemon(true);
        return thread;
    });

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final Executor batchExecutor;

    @Autowired
    public OpenAiDocumentOkfIndexer(
            @Qualifier("extractionChatClient") ChatClient chatClient,
            ObjectMapper objectMapper
    ) {
        this(chatClient, objectMapper, DEFAULT_BATCH_EXECUTOR);
    }

    public OpenAiDocumentOkfIndexer(ChatClient.Builder builder, ObjectMapper objectMapper) {
        this(builder != null ? builder.build() : null, objectMapper, DEFAULT_BATCH_EXECUTOR);
    }

    OpenAiDocumentOkfIndexer(ChatClient chatClient, ObjectMapper objectMapper, Executor batchExecutor) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper != null ? objectMapper : new ObjectMapper();
        this.batchExecutor = batchExecutor != null ? batchExecutor : DEFAULT_BATCH_EXECUTOR;
    }

    @Override
    public IndexingOutput indexDocument(String fileName, DocumentType requestedType, List<ExtractedPage> pages) {
        if (pages == null || pages.isEmpty()) {
            return new IndexingOutput(
                    DocumentOkfManifest.empty(),
                    StructuredDocumentSummary.empty(requestedType, fileName),
                    null,
                    null
            );
        }

        DocumentType effectiveType = requestedType != null ? requestedType : DocumentType.EVIDENCE_OTHER;
        int maxPageNumber = pages.stream().mapToInt(ExtractedPage::pageNumber).max().orElse(pages.size());
        int totalPages = Math.max(pages.size(), maxPageNumber);

        List<List<ExtractedPage>> batches = createSlidingWindows(pages);
        int totalBatches = batches.size();

        List<CompletableFuture<BatchResult>> futures = new ArrayList<>(totalBatches);
        for (int i = 0; i < totalBatches; i++) {
            final int batchIdx = i;
            final List<ExtractedPage> batchPages = batches.get(i);

            if (batchPages.stream().allMatch(p -> p.illegible()
                    || ExtractedPage.SOURCE_BLANK_SKIPPED.equals(p.extractionSource()))) {
                log.debug("Skipping batch {}/{} for '{}' — all {} pages blank or illegible.",
                        batchIdx + 1, totalBatches, fileName, batchPages.size());
                futures.add(CompletableFuture.completedFuture(BatchResult.skipped(batchIdx)));
                continue;
            }

            futures.add(CompletableFuture.supplyAsync(
                    () -> analyzeBatch(fileName, effectiveType, totalPages, batchIdx, totalBatches, batchPages),
                    batchExecutor
            ));
        }

        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();

        List<DocumentAnalysisDto> successfulDtos = new ArrayList<>();
        for (CompletableFuture<BatchResult> future : futures) {
            BatchResult result = future.join();
            if (result.succeeded() && result.dto() != null) {
                successfulDtos.add(result.dto());
            }
        }

        if (successfulDtos.isEmpty()) {
            log.warn("All {} batch(es) skipped or failed for '{}'. Returning heuristic fallback.",
                    totalBatches, fileName);
            return DocumentOkfBatchMerger.buildHeuristicFallback(fileName, effectiveType, totalPages);
        }

        return mergeBatchResults(fileName, effectiveType, totalPages, successfulDtos);
    }

    static List<List<ExtractedPage>> createSlidingWindows(List<ExtractedPage> pages) {
        if (pages == null || pages.isEmpty()) {
            return List.of();
        }
        int step = Math.max(1, MAX_PAGES_PER_BATCH - BATCH_OVERLAP_PAGES);
        List<List<ExtractedPage>> windows = new ArrayList<>();
        int start = 0;
        while (start < pages.size()) {
            int end = Math.min(start + MAX_PAGES_PER_BATCH, pages.size());
            windows.add(pages.subList(start, end));
            if (end >= pages.size()) {
                break;
            }
            start += step;
        }
        return windows;
    }

    private BatchResult analyzeBatch(
            String fileName,
            DocumentType requestedType,
            int totalPages,
            int batchIdx,
            int totalBatches,
            List<ExtractedPage> batchPages
    ) {
        if (chatClient == null) {
            return BatchResult.failed(batchIdx);
        }

        int firstPage = batchPages.get(0).pageNumber();
        int lastPage = batchPages.get(batchPages.size() - 1).pageNumber();

        StringBuilder formattedPages = new StringBuilder();
        for (ExtractedPage page : batchPages) {
            if (ExtractedPage.SOURCE_BLANK_SKIPPED.equals(page.extractionSource())) {
                continue;
            }
            String source = (page.extractionSource() != null && !page.extractionSource().isBlank())
                    ? page.extractionSource()
                    : ExtractedPage.SOURCE_TEXT;
            String activeText = stripVoidedDelSpans(page.rawText());
            formattedPages.append(String.format("=== [PAGE %d OF %d] (Source: %s) ===\n%s\n\n",
                    page.pageNumber(), totalPages, source, activeText));
        }

        if (formattedPages.isEmpty()) {
            return BatchResult.skipped(batchIdx);
        }

        String systemPrompt = buildBilingualSystemPrompt(requestedType, totalPages, batchIdx + 1, totalBatches, firstPage, lastPage);

        try {
            String rawJson = chatClient.prompt()
                    .system(systemPrompt)
                    .user(formattedPages.toString())
                    .call()
                    .content();

            String cleanJson = JsonFenceSanitizer.sanitizeJson(rawJson);
            DocumentAnalysisDto parsed = objectMapper.readValue(cleanJson, DocumentAnalysisDto.class);
            if (parsed == null) {
                return BatchResult.failed(batchIdx);
            }
            List<Integer> activePageNums = batchPages.stream()
                    .filter(p -> !ExtractedPage.SOURCE_BLANK_SKIPPED.equals(p.extractionSource()))
                    .map(ExtractedPage::pageNumber)
                    .filter(n -> n >= 1 && n <= totalPages)
                    .toList();
            if (activePageNums.size() == 1) {
                parsed.unambiguousSinglePage = activePageNums.get(0);
            }
            DocumentOkfBatchMerger.sanitizeAnalysisDto(parsed);
            return BatchResult.success(batchIdx, parsed);
        } catch (Exception e) {
            log.warn("Batch {}/{} (pages {}-{}) indexing via ChatClient failed ({})",
                    batchIdx + 1, totalBatches, firstPage, lastPage, e.getClass().getSimpleName());
            return BatchResult.failed(batchIdx);
        }
    }

    static String stripVoidedDelSpans(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return "";
        }
        String withoutDeleted = DELETED_SPAN_PATTERN.matcher(rawText).replaceAll(" ");
        String unwrapped = INSERTED_TAG_PATTERN.matcher(withoutDeleted).replaceAll("");
        String collapsed = unwrapped.replaceAll("[ \\t]{2,}", " ").trim();
        return Normalizer.normalize(collapsed, Normalizer.Form.NFC);
    }

    private String buildBilingualSystemPrompt(
            DocumentType requestedType,
            int totalPages,
            int batchNumber,
            int totalBatches,
            int firstPage,
            int lastPage
    ) {
        return """
            You are Refirm's Senior Judicial Document Indexer and Evidence Analyst.
            Analyze the provided multilingual Indian legal document pages and extract structured JSON state.

            Document Type: %s
            Total Document Pages: %d
            Current Window: Batch %d of %d (Pages %d to %d)

            Language & Indian Legal Formatting Rules:
            - Process English, Hindi (Devanagari), Marathi, Kannada, Tamil, Telugu, Malayalam, Gujarati, Bengali, and code-mixed Indian legal records seamlessly.
            - CRITICAL SCRIPT RETENTION: In keyEntities and keyPartiesAndRoles, ALWAYS preserve original native Unicode script names (e.g., Kannada "ಬಸವರಾಜ ಪಾಟೀಲ್", Tamil "வேளச்சேரி", Marathi "हिंजवडी", Hindi "राम कुमार") alongside English transliterations where present (e.g., "ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil)"). Never drop native-script court, party, or place names.
            - PURE-SCRIPT ENTITY RULE (NO HYBRID WORDS): NEVER mix or concatenate two different Indic scripts inside a single entity string or word in keyEntities or keyPartiesAndRoles (for example, NEVER emit a Kannada+Tamil hybrid like "ಚೆನ್ನೈ உயர் நீதிமன்றம்"). Keep each entity in its own pure native Unicode script and/or clean Latin/English transliteration (Unicode NFC normalized).
            - Recognize Indian legal party roles across languages: वादी / प्रतिवादी, अपीलार्थी / प्रत्यर्थी, आवेदक / अनावेदक, अर्जदार / प्रतिवादी, ಫಿರ್ಯಾದಿ / ಅರ್ಜಿದಾರರು / ಪ್ರತಿವಾದಿಗಳು, விற்பனையாளர் / வாங்குபவர், Petitioner / Respondent, Complainant / Opposite Party, Appellant / Defendant.
            - Recognize Indian date formats (DD/MM/YYYY, DD-MM-YYYY, DD.MM.YYYY, ISO YYYY-MM-DD) and Indian currency formats (₹, Rs., INR, Lakhs, Crores).

            Amendments, Redactions & Anti-Hallucination Rules:
            - ACTIVE TERMS ONLY: If a clause has struck-out/crossed-out/superseded figures alongside handwritten or initialed amendments (or a note stating older figures were superseded), extract ONLY the active, binding amended figures in monetaryAmounts, importantDates, financialAndReliefFigures, and extractedFacts. NEVER include struck-out or superseded amounts in monetaryAmounts.
            - REDACTIONS: For [REDACTED] or [ILLEGIBLE] PII fields (Aadhaar, PAN, Bank A/c), NEVER infer, reconstruct, or fabricate digits.
            - MISSING SCALARS: If claimantName, location, domain, or estimatedFinancialLoss is not clearly stated, output JSON null (NEVER output placeholder strings like "Not stated", "Not specified", "N/A", "Unknown", or "None").

            Extraction Schema Rules:
            1. Extract a 2-line executiveGist summarizing the substance of this window.
            2. Extract keyEntities (courts, tribunals, companies, banks, authorities, locations, and parties—preserving native Indian scripts alongside English).
            3. Extract importantDates (preserving exact active dates found in this window).
            4. Extract monetaryAmounts (ONLY active, binding fees, principal claims, rent, security deposits, charges, compensation, interest with currency—exclude struck-out/superseded figures).
            5. In topicPagePins, map specific evidence/legal topics in snake_case (e.g., "pos_receipt", "denial_email", "defective_invoice", "arbitration_clause", "prayer_relief") to the EXACT 1-based page numbers shown in the `=== [PAGE X OF Y] (Source: ...) ===` headers (1..%d).
            6. For chronologyOfEvents, list significant chronological events with dates where present.
            7. Populate keyPartiesAndRoles and financialAndReliefFigures.
            8. If Document Type is JUDGMENT_PRECEDENT or IMPUGNED_ORDER, populate iracBrief:
               {"facts": "...", "issuesFramed": [...], "provisionsCited": [...], "ratioDecidendi": "...", "finalOrderHeld": "..."}.
            9. Domain & Role Classification for extractedFacts (when Document Type is NOT JUDGMENT_PRECEDENT):
               - Canonical `domain` values ONLY: BANKING, CIVIL_PROPERTY, CONSTITUTIONAL, CONSUMER, CORPORATE, CRIMINAL, CYBER, EMPLOYMENT, ENVIRONMENTAL, FAMILY, IP, REAL_ESTATE, TAXATION, TENANCY, UNKNOWN.
               - Domain Disambiguation: Classify dishonoured cheques, NI Act S.138 complaints/summonses, cheque bounce recovery, bank passbooks/statements, loan recovery, and postal/banking notices as BANKING (or CORPORATE for commercial entity/IBC insolvency disputes). Use TENANCY for lease deeds, leave-and-licence, rent arrears, or eviction disputes. Reserve CIVIL_PROPERTY strictly for immovable property title, partition, easements, or non-commercial land suits.
               - ACTIVE DISPUTE vs. STANDALONE NON-DISPUTE DOCUMENTS: Populate `claimantName`, `oppositeParties`, and `estimatedFinancialLoss` ONLY when the document itself evidences an active legal dispute, breach/default claim, unpaid demand, dishonoured cheque/payment, court summons/plaint, legal notice, or impugned order. If the document is a standalone neutral contract/lease or routine bank passbook/receipt showing NO breach, default, demand, or litigation claim, list contracting or transacting parties neutrally ONLY inside `keyEntities` and `keyPartiesAndRoles` (e.g., "Lessor", "Lessee", "Account Holder", "Remitter"), keep `extractedFacts.domain` accurate, and set `claimantName: null`, `oppositeParties: []`, and `estimatedFinancialLoss: null` (NEVER place contracting parties or routine payees into `oppositeParties`).
               - OPTIONAL PROCEDURAL & PAGE PROVENANCE METADATA: Populate `firNumber`, `policeStation`, `caseNumber`, `courtForum`, and `cnrNumber` ONLY if explicitly stated in this window (else JSON `null`). In `fieldSourcePages`, map field keys (`claimant`, `oppositeParties`, `estimatedFinancialLoss`, `firNumber`, `policeStation`, `caseNumber`, `courtForum`, `cnrNumber`) ONLY to the exact 1-based page number (`1..%d`) where clearly observed; omit unknown pages rather than guessing `1`.
               Format: {"domain": "...", "claimantName": <string or null>, "oppositeParties": [...], "estimatedFinancialLoss": <numeric INR value or null>, "location": <string or null>, "firNumber": <string or null>, "policeStation": <string or null>, "caseNumber": <string or null>, "courtForum": <string or null>, "cnrNumber": <string or null>, "fieldSourcePages": {"claimant": 1}}.
            10. Output pure JSON matching the requested schema. Do not output markdown code fences.
                Use FLAT strings for text fields and FLAT string arrays (["..."]) for list fields — NEVER return arrays for executiveGist and NEVER return nested objects inside string arrays.
                Example shape:
                {
                  "executiveGist": "Concise 2-line summary as a single string.",
                  "keyEntities": ["ಬಸವರಾಜ ಪಾಟೀಲ್ (Basavaraj Patil) — Petitioner", "Hon'ble High Court"],
                  "importantDates": ["14/12/2023 — Incident date"],
                  "monetaryAmounts": ["INR 1,66,050 — Claimed loss"],
                  "topicPagePins": {"prayer_relief": [1, 4]},
                  "chronologyOfEvents": ["14/12/2023: Complaint filed"],
                  "keyPartiesAndRoles": ["Ram Kumar — Complainant / वादी"],
                  "financialAndReliefFigures": ["Rs. 50,000 compensation sought"],
                  "iracBrief": {"facts": "...", "issuesFramed": ["..."], "provisionsCited": ["..."], "ratioDecidendi": "...", "finalOrderHeld": "..."},
                  "extractedFacts": {"domain": "...", "claimantName": null, "oppositeParties": ["..."], "estimatedFinancialLoss": 166050, "location": "...", "firNumber": null, "policeStation": null, "caseNumber": null, "courtForum": null, "cnrNumber": null, "fieldSourcePages": {}}
                }
            """.formatted(requestedType.name(), totalPages, batchNumber, totalBatches, firstPage, lastPage, totalPages, totalPages);
    }

    /**
     * Deterministically reduces batch-level {@link DocumentAnalysisDto} results into a single
     * unified {@link IndexingOutput}.
     */
    static IndexingOutput mergeBatchResults(
            String fileName,
            DocumentType requestedType,
            int totalPages,
            List<DocumentAnalysisDto> batchDtos
    ) {
        return DocumentOkfBatchMerger.mergeBatchResults(fileName, requestedType, totalPages, batchDtos);
    }

    /**
     * Sanitizes topicPagePins to ensure all page numbers are strictly within 1..totalPages.
     */
    public static DocumentOkfManifest sanitizeManifestBounds(DocumentOkfManifest raw, int totalPages) {
        return DocumentOkfBatchMerger.sanitizeManifestBounds(raw, totalPages);
    }

    private record BatchResult(int batchIndex, boolean succeeded, DocumentAnalysisDto dto) {
        static BatchResult success(int idx, DocumentAnalysisDto dto) {
            return new BatchResult(idx, true, dto);
        }

        static BatchResult failed(int idx) {
            return new BatchResult(idx, false, null);
        }

        static BatchResult skipped(int idx) {
            return new BatchResult(idx, false, null);
        }
    }

    // ─── INTERNAL DESERIALIZATION DTOS ───

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class DocumentAnalysisDto {
        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String executiveGist;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> keyEntities;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> importantDates;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> monetaryAmounts;

        public Map<String, List<Integer>> topicPagePins;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> chronologyOfEvents;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> keyPartiesAndRoles;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> financialAndReliefFigures;

        public IracDto iracBrief;
        public FactDto extractedFacts;

        @com.fasterxml.jackson.annotation.JsonIgnore
        public Integer unambiguousSinglePage;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class IracDto {
        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String facts;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> issuesFramed;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> provisionsCited;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String ratioDecidendi;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String finalOrderHeld;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    static class FactDto {
        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String domain;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String claimantName;

        @JsonDeserialize(using = CoercingStringListDeserializer.class)
        public List<String> oppositeParties;

        public Double estimatedFinancialLoss;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String location;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String firNumber;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String policeStation;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String caseNumber;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String courtForum;

        @JsonDeserialize(using = CoercingStringDeserializer.class)
        public String cnrNumber;

        public Map<String, Integer> fieldSourcePages;
    }
}
