package com.app.refirm.workspace.ingestion;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.*;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.ingestion.OpenAiDocumentOkfIndexer.DocumentAnalysisDto;
import com.app.refirm.workspace.ingestion.OpenAiDocumentOkfIndexer.FactDto;
import com.app.refirm.workspace.ingestion.OpenAiDocumentOkfIndexer.IracDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.Normalizer;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Deterministic Map-Reduce reducer merging batch-level {@link DocumentAnalysisDto} results
 * into a unified {@link DocumentOkfIndexer.IndexingOutput}, enforcing page bounds and the
 * Precedent Contamination Guardrail.
 */
final class DocumentOkfBatchMerger {

    private static final Logger log = LoggerFactory.getLogger(DocumentOkfBatchMerger.class);

    private static final Set<String> PLACEHOLDER_STRINGS = Set.of(
            "not stated", "not specified", "n/a", "na", "none", "unknown", "null", "-", "--", "nil"
    );

    private static final Set<Character.UnicodeScript> INDIC_SCRIPTS = EnumSet.of(
            Character.UnicodeScript.DEVANAGARI,
            Character.UnicodeScript.BENGALI,
            Character.UnicodeScript.GURMUKHI,
            Character.UnicodeScript.GUJARATI,
            Character.UnicodeScript.ORIYA,
            Character.UnicodeScript.TAMIL,
            Character.UnicodeScript.TELUGU,
            Character.UnicodeScript.KANNADA,
            Character.UnicodeScript.MALAYALAM
    );

    private DocumentOkfBatchMerger() {}

    static void sanitizeAnalysisDto(DocumentAnalysisDto dto) {
        if (dto == null) {
            return;
        }
        dto.executiveGist = sanitizeNullableString(dto.executiveGist);
        dto.keyEntities = sanitizeEntityList(dto.keyEntities);
        dto.importantDates = sanitizeStringList(dto.importantDates);
        dto.monetaryAmounts = sanitizeStringList(dto.monetaryAmounts);
        dto.chronologyOfEvents = sanitizeStringList(dto.chronologyOfEvents);
        dto.keyPartiesAndRoles = sanitizeEntityList(dto.keyPartiesAndRoles);
        dto.financialAndReliefFigures = sanitizeStringList(dto.financialAndReliefFigures);

        if (dto.iracBrief != null) {
            dto.iracBrief.facts = sanitizeNullableString(dto.iracBrief.facts);
            dto.iracBrief.issuesFramed = sanitizeStringList(dto.iracBrief.issuesFramed);
            dto.iracBrief.provisionsCited = sanitizeStringList(dto.iracBrief.provisionsCited);
            dto.iracBrief.ratioDecidendi = sanitizeNullableString(dto.iracBrief.ratioDecidendi);
            dto.iracBrief.finalOrderHeld = sanitizeNullableString(dto.iracBrief.finalOrderHeld);
        }
        if (dto.extractedFacts != null) {
            dto.extractedFacts.domain = sanitizeNullableString(dto.extractedFacts.domain);
            dto.extractedFacts.claimantName = sanitizeNullableString(dto.extractedFacts.claimantName);
            dto.extractedFacts.oppositeParties = sanitizeStringList(dto.extractedFacts.oppositeParties);
            dto.extractedFacts.location = sanitizeNullableString(dto.extractedFacts.location);
            dto.extractedFacts.firNumber = sanitizeNullableString(dto.extractedFacts.firNumber);
            dto.extractedFacts.policeStation = sanitizeNullableString(dto.extractedFacts.policeStation);
            dto.extractedFacts.caseNumber = sanitizeNullableString(dto.extractedFacts.caseNumber);
            dto.extractedFacts.courtForum = sanitizeNullableString(dto.extractedFacts.courtForum);
            dto.extractedFacts.cnrNumber = sanitizeNullableString(dto.extractedFacts.cnrNumber);
        }
    }

    static String sanitizeNullableString(String raw) {
        if (raw == null) {
            return null;
        }
        String normalized = Normalizer.normalize(raw, Normalizer.Form.NFC).trim();
        if (normalized.isEmpty()) {
            return null;
        }
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (PLACEHOLDER_STRINGS.contains(lower)) {
            return null;
        }
        return normalized;
    }

    private static List<String> sanitizeStringList(List<String> list) {
        if (list == null) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>(list.size());
        for (String item : list) {
            String safe = sanitizeNullableString(item);
            if (safe != null) {
                cleaned.add(safe);
            }
        }
        return cleaned;
    }

    private static List<String> sanitizeEntityList(List<String> list) {
        if (list == null) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>(list.size());
        for (String item : list) {
            String safe = sanitizeNullableString(item);
            if (safe != null) {
                String pure = stripMixedIndicScriptBlend(safe);
                if (pure != null) {
                    cleaned.add(pure);
                }
            }
        }
        return cleaned;
    }

    /**
     * Prevents hybrid blending of two distinct Indic scripts inside a single entity string
     * (e.g., Kannada + Tamil inside one entity), retaining the dominant Indic script along
     * with clean Latin/ASCII/punctuation while Unicode NFC normalizing the result.
     */
    static String stripMixedIndicScriptBlend(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String nfc = Normalizer.normalize(value, Normalizer.Form.NFC).trim();
        Map<Character.UnicodeScript, Integer> counts = new LinkedHashMap<>();
        for (int i = 0; i < nfc.length(); ) {
            int cp = nfc.codePointAt(i);
            i += Character.charCount(cp);
            if (Character.isLetter(cp)) {
                Character.UnicodeScript script = Character.UnicodeScript.of(cp);
                if (INDIC_SCRIPTS.contains(script)) {
                    counts.merge(script, 1, Integer::sum);
                }
            }
        }
        if (counts.size() <= 1) {
            return nfc;
        }

        Character.UnicodeScript dominant = counts.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .map(Map.Entry::getKey)
                .orElse(null);

        StringBuilder filtered = new StringBuilder(nfc.length());
        for (int i = 0; i < nfc.length(); ) {
            int cp = nfc.codePointAt(i);
            i += Character.charCount(cp);
            Character.UnicodeScript script = Character.UnicodeScript.of(cp);
            if (!INDIC_SCRIPTS.contains(script) || script == dominant) {
                filtered.appendCodePoint(cp);
            }
        }

        String result = filtered.toString()
                .replaceAll("\\(\\s*\\)", "")
                .replaceAll("\\s{2,}", " ")
                .replaceAll("^[\\s—\\-/,;:]+|[\\s—\\-/,;:]+$", "")
                .trim();
        return result.isEmpty() ? null : Normalizer.normalize(result, Normalizer.Form.NFC);
    }

    static DocumentOkfIndexer.IndexingOutput mergeBatchResults(
            String fileName,
            DocumentType requestedType,
            int totalPages,
            List<DocumentAnalysisDto> batchDtos
    ) {
        if (batchDtos == null || batchDtos.isEmpty()) {
            return buildHeuristicFallback(fileName, requestedType, totalPages);
        }
        batchDtos.forEach(DocumentOkfBatchMerger::sanitizeAnalysisDto);

        List<String> mergedKeyEntities = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.keyEntities).toList());
        List<String> mergedImportantDates = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.importantDates).toList());
        List<String> mergedMonetaryAmounts = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.monetaryAmounts).toList());
        List<String> mergedChronology = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.chronologyOfEvents).toList());
        List<String> mergedPartiesAndRoles = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.keyPartiesAndRoles).toList());
        List<String> mergedFinancialFigures = mergeDeduplicatedLists(batchDtos.stream().map(d -> d.financialAndReliefFigures).toList());

        Map<String, List<Integer>> mergedPins = mergeTopicPagePins(batchDtos);
        String mergedGist = mergeExecutiveGist(batchDtos, totalPages);

        DocumentOkfManifest rawManifest = new DocumentOkfManifest(
                mergedGist,
                mergedKeyEntities,
                mergedImportantDates,
                mergedMonetaryAmounts,
                mergedPins
        );
        DocumentOkfManifest sanitizedManifest = sanitizeManifestBounds(rawManifest, totalPages);

        IracBrief mergedIrac = null;
        if (requestedType == DocumentType.JUDGMENT_PRECEDENT || requestedType == DocumentType.IMPUGNED_ORDER) {
            mergedIrac = mergeIracBriefs(batchDtos);
        }

        StructuredDocumentSummary summary = new StructuredDocumentSummary(
                requestedType,
                fileName,
                sanitizedManifest.executiveGist(),
                mergedChronology,
                mergedPartiesAndRoles,
                mergedFinancialFigures,
                mergedIrac
        );

        // Precedent Contamination Guardrail
        if (requestedType == DocumentType.JUDGMENT_PRECEDENT) {
            log.info("Document '{}' is JUDGMENT_PRECEDENT. Suppressing fact ledger updates.", fileName);
            return new DocumentOkfIndexer.IndexingOutput(sanitizedManifest, summary, null, null);
        }

        MergedDisputeFacts mergedFacts = mergeExtractedFacts(batchDtos, fileName, totalPages, sanitizedManifest.topicPagePins());
        return new DocumentOkfIndexer.IndexingOutput(
                sanitizedManifest,
                summary,
                mergedFacts.extractedFacts(),
                mergedFacts.ruleFacts(),
                mergedFacts.fieldSourcePages(),
                Map.of()
        );
    }

    static DocumentOkfIndexer.IndexingOutput buildHeuristicFallback(String fileName, DocumentType requestedType, int totalPages) {
        DocumentOkfManifest fallbackManifest = sanitizeManifestBounds(
                new DocumentOkfManifest(
                        "Document content analyzed across " + totalPages + " pages.",
                        List.of(),
                        List.of(),
                        List.of(),
                        Map.of("general_substance", List.of(1))
                ),
                totalPages
        );

        StructuredDocumentSummary fallbackSummary = StructuredDocumentSummary.empty(requestedType, fileName);
        return new DocumentOkfIndexer.IndexingOutput(fallbackManifest, fallbackSummary, null, null);
    }

    static DocumentOkfManifest sanitizeManifestBounds(DocumentOkfManifest raw, int totalPages) {
        if (raw == null) {
            return DocumentOkfManifest.empty();
        }

        int maxPage = Math.max(1, totalPages);
        Map<String, List<Integer>> cleanPins = new LinkedHashMap<>();

        if (raw.topicPagePins() != null) {
            for (Map.Entry<String, List<Integer>> entry : raw.topicPagePins().entrySet()) {
                String key = entry.getKey() != null ? entry.getKey().trim() : "";
                if (key.isBlank()) continue;

                List<Integer> validPages = entry.getValue() != null
                        ? entry.getValue().stream()
                        .filter(Objects::nonNull)
                        .filter(p -> p >= 1 && p <= maxPage)
                        .distinct()
                        .sorted()
                        .collect(Collectors.toList())
                        : List.of();

                if (!validPages.isEmpty()) {
                    cleanPins.put(key, validPages);
                }
            }
        }

        if (cleanPins.isEmpty() && totalPages >= 1) {
            cleanPins.put("general_substance", List.of(1));
        }

        return new DocumentOkfManifest(
                raw.executiveGist(),
                raw.keyEntities(),
                raw.importantDates(),
                raw.monetaryAmounts(),
                cleanPins
        );
    }

    private static List<String> mergeDeduplicatedLists(List<List<String>> lists) {
        Map<String, String> unique = new LinkedHashMap<>();
        if (lists != null) {
            for (List<String> list : lists) {
                if (list == null) continue;
                for (String item : list) {
                    if (item == null) continue;
                    String trimmed = item.trim();
                    if (trimmed.isEmpty()) continue;
                    unique.putIfAbsent(trimmed.toLowerCase(Locale.ROOT), trimmed);
                }
            }
        }
        return List.copyOf(unique.values());
    }

    private static Map<String, List<Integer>> mergeTopicPagePins(List<DocumentAnalysisDto> batchDtos) {
        Map<String, Set<Integer>> aggregated = new LinkedHashMap<>();
        for (DocumentAnalysisDto dto : batchDtos) {
            if (dto == null || dto.topicPagePins == null) continue;
            for (Map.Entry<String, List<Integer>> entry : dto.topicPagePins.entrySet()) {
                String normalizedKey = normalizeTopicKey(entry.getKey());
                if (normalizedKey.isEmpty() || entry.getValue() == null) continue;

                Set<Integer> pageSet = aggregated.computeIfAbsent(normalizedKey, k -> new TreeSet<>());
                for (Integer page : entry.getValue()) {
                    if (page != null && page >= 1) {
                        pageSet.add(page);
                    }
                }
            }
        }

        Map<String, List<Integer>> result = new LinkedHashMap<>();
        for (Map.Entry<String, Set<Integer>> entry : aggregated.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                result.put(entry.getKey(), List.copyOf(entry.getValue()));
            }
        }
        return result;
    }

    private static String normalizeTopicKey(String rawKey) {
        if (rawKey == null) return "";
        String trimmed = rawKey.trim().toLowerCase(Locale.ROOT);
        if (trimmed.isEmpty()) return "";
        String normalized = trimmed
                .replaceAll("[\\s-]+", "_")
                .replaceAll("^_+|_+$", "");
        return normalized.isEmpty() ? trimmed : normalized;
    }

    private static String mergeExecutiveGist(List<DocumentAnalysisDto> batchDtos, int totalPages) {
        List<String> gists = batchDtos.stream()
                .filter(Objects::nonNull)
                .map(d -> d.executiveGist)
                .filter(g -> g != null && !g.isBlank())
                .map(String::trim)
                .toList();

        if (gists.isEmpty()) {
            return "Document content analyzed across " + totalPages + " pages.";
        }
        if (gists.size() == 1) {
            return gists.get(0);
        }

        String openingGist = gists.get(0);
        String closingGist = gists.get(gists.size() - 1);
        if (openingGist.equalsIgnoreCase(closingGist)) {
            return openingGist;
        }
        return openingGist + "\n" + closingGist;
    }

    private static IracBrief mergeIracBriefs(List<DocumentAnalysisDto> batchDtos) {
        List<IracDto> iracDtos = batchDtos.stream()
                .filter(Objects::nonNull)
                .map(d -> d.iracBrief)
                .filter(Objects::nonNull)
                .toList();

        if (iracDtos.isEmpty()) {
            return null;
        }

        String facts = iracDtos.stream()
                .map(i -> i.facts)
                .filter(f -> f != null && !f.isBlank())
                .map(String::trim)
                .findFirst()
                .orElse("");

        List<String> issuesFramed = mergeDeduplicatedLists(iracDtos.stream().map(i -> i.issuesFramed).toList());
        List<String> provisionsCited = mergeDeduplicatedLists(iracDtos.stream().map(i -> i.provisionsCited).toList());

        String ratioDecidendi = "";
        String finalOrderHeld = "";
        for (int i = iracDtos.size() - 1; i >= 0; i--) {
            IracDto dto = iracDtos.get(i);
            if (ratioDecidendi.isEmpty() && dto.ratioDecidendi != null && !dto.ratioDecidendi.isBlank()) {
                ratioDecidendi = dto.ratioDecidendi.trim();
            }
            if (finalOrderHeld.isEmpty() && dto.finalOrderHeld != null && !dto.finalOrderHeld.isBlank()) {
                finalOrderHeld = dto.finalOrderHeld.trim();
            }
            if (!ratioDecidendi.isEmpty() && !finalOrderHeld.isEmpty()) {
                break;
            }
        }

        return new IracBrief(facts, issuesFramed, provisionsCited, ratioDecidendi, finalOrderHeld);
    }

    private static MergedDisputeFacts mergeExtractedFacts(
            List<DocumentAnalysisDto> batchDtos,
            String fileName,
            int totalPages,
            Map<String, List<Integer>> topicPagePins
    ) {
        List<FactDto> factDtos = batchDtos.stream()
                .filter(Objects::nonNull)
                .map(d -> d.extractedFacts)
                .filter(Objects::nonNull)
                .toList();

        List<ChronologyEvent> chronology = buildChronologyEvents(batchDtos, fileName, totalPages, topicPagePins);
        Map<String, Integer> fieldSourcePages = collectFieldSourcePages(batchDtos, totalPages);

        if (factDtos.isEmpty() && chronology.isEmpty()) {
            return new MergedDisputeFacts(null, null, fieldSourcePages);
        }

        String claimantName = factDtos.stream()
                .map(f -> sanitizeNullableString(f.claimantName))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        List<String> uniqueOppositeNames = mergeDeduplicatedLists(
                factDtos.stream().map(f -> sanitizeStringList(f.oppositeParties)).toList()
        );

        String location = factDtos.stream()
                .map(f -> sanitizeNullableString(f.location))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);

        String firNumber = firstNonNullSanitized(factDtos.stream().map(f -> f.firNumber).toList());
        String policeStation = firstNonNullSanitized(factDtos.stream().map(f -> f.policeStation).toList());
        String courtForum = firstNonNullSanitized(factDtos.stream().map(f -> f.courtForum).toList());
        String cnrNumber = firstNonNullSanitized(factDtos.stream().map(f -> f.cnrNumber).toList());

        List<String> firOrCaseNumbers = mergeDeduplicatedLists(List.of(
                factDtos.stream().map(f -> sanitizeNullableString(f.firNumber)).filter(Objects::nonNull).toList(),
                factDtos.stream().map(f -> sanitizeNullableString(f.caseNumber)).filter(Objects::nonNull).toList()
        ));

        LegalDomain resolvedDomain = null;
        String rawDomainString = null;
        for (FactDto f : factDtos) {
            if (f.domain == null || f.domain.isBlank()) continue;
            LegalDomain candidate = LegalDomain.fromStringSafe(f.domain.trim());
            if (rawDomainString == null) {
                rawDomainString = f.domain.trim();
                resolvedDomain = candidate;
            }
            if (candidate != LegalDomain.UNKNOWN) {
                rawDomainString = f.domain.trim();
                resolvedDomain = candidate;
                break;
            }
        }
        if (resolvedDomain == null) {
            resolvedDomain = LegalDomain.UNKNOWN;
        }

        double maxLoss = 0.0;
        for (FactDto f : factDtos) {
            if (f.estimatedFinancialLoss != null && Double.isFinite(f.estimatedFinancialLoss) && f.estimatedFinancialLoss > maxLoss) {
                maxLoss = f.estimatedFinancialLoss;
            }
        }

        PartyEntity claimant = claimantName != null
                ? new PartyEntity(claimantName, EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE)
                : null;

        List<PartyEntity> oppParties = new ArrayList<>(uniqueOppositeNames.size());
        for (String opp : uniqueOppositeNames) {
            oppParties.add(new PartyEntity(opp, EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE));
        }

        ExtractedFacts extractedFacts = new ExtractedFacts(
                resolvedDomain,
                claimant,
                null,
                oppParties,
                List.of(),
                maxLoss,
                chronology,
                firOrCaseNumbers,
                courtForum,
                firNumber,
                policeStation,
                cnrNumber
        );

        com.app.refirm.rules.model.LegalDomain ruleDomain = rawDomainString != null
                ? com.app.refirm.rules.model.LegalDomain.fromStringSafe(rawDomainString)
                : null;

        ExtractedFactsDTO ruleFacts = new ExtractedFactsDTO(
                ruleDomain,
                maxLoss > 0.0 ? Math.round(maxLoss) : null,
                location,
                !oppParties.isEmpty() ? oppParties.get(0).name() : null,
                null
        );

        return new MergedDisputeFacts(extractedFacts, ruleFacts, fieldSourcePages);
    }

    private static String firstNonNullSanitized(List<String> values) {
        if (values == null) return null;
        for (String v : values) {
            String safe = sanitizeNullableString(v);
            if (safe != null) return safe;
        }
        return null;
    }

    private static Map<String, Integer> collectFieldSourcePages(List<DocumentAnalysisDto> batchDtos, int totalPages) {
        if (batchDtos == null || batchDtos.isEmpty() || totalPages < 1) {
            return Map.of();
        }
        Map<String, Integer> pages = new LinkedHashMap<>();
        for (DocumentAnalysisDto dto : batchDtos) {
            if (dto == null || dto.extractedFacts == null) continue;
            FactDto f = dto.extractedFacts;
            if (f.fieldSourcePages != null) {
                for (Map.Entry<String, Integer> entry : f.fieldSourcePages.entrySet()) {
                    String key = entry.getKey() != null ? entry.getKey().trim() : null;
                    Integer rawPage = entry.getValue();
                    if (key != null && !key.isBlank() && rawPage != null && rawPage >= 1 && rawPage <= totalPages) {
                        pages.putIfAbsent(key, rawPage);
                    }
                }
            }
            Integer singlePage = (dto.unambiguousSinglePage != null
                    && dto.unambiguousSinglePage >= 1
                    && dto.unambiguousSinglePage <= totalPages)
                    ? dto.unambiguousSinglePage
                    : null;
            if (singlePage != null) {
                if (sanitizeNullableString(f.claimantName) != null) pages.putIfAbsent("claimant", singlePage);
                if (f.oppositeParties != null && !f.oppositeParties.isEmpty()) pages.putIfAbsent("oppositeParties", singlePage);
                if (f.estimatedFinancialLoss != null && f.estimatedFinancialLoss > 0.0) pages.putIfAbsent("estimatedFinancialLoss", singlePage);
                if (sanitizeNullableString(f.firNumber) != null) pages.putIfAbsent("firNumber", singlePage);
                if (sanitizeNullableString(f.policeStation) != null) pages.putIfAbsent("policeStation", singlePage);
                if (sanitizeNullableString(f.caseNumber) != null) pages.putIfAbsent("caseNumber", singlePage);
                if (sanitizeNullableString(f.courtForum) != null) pages.putIfAbsent("courtForum", singlePage);
                if (sanitizeNullableString(f.cnrNumber) != null) pages.putIfAbsent("cnrNumber", singlePage);
            }
        }
        return pages.isEmpty() ? Map.of() : Collections.unmodifiableMap(pages);
    }

    private static List<ChronologyEvent> buildChronologyEvents(
            List<DocumentAnalysisDto> batchDtos,
            String fileName,
            int totalPages,
            Map<String, List<Integer>> topicPagePins
    ) {
        if (batchDtos == null || batchDtos.isEmpty()) {
            return List.of();
        }
        Integer unambiguousTopicPage = resolveUnambiguousPinPage(topicPagePins, totalPages);
        Map<String, ChronologyEvent> dedup = new LinkedHashMap<>();
        for (DocumentAnalysisDto dto : batchDtos) {
            if (dto == null || dto.chronologyOfEvents == null) continue;
            Integer batchSinglePage = (dto.unambiguousSinglePage != null
                    && dto.unambiguousSinglePage >= 1
                    && dto.unambiguousSinglePage <= totalPages)
                    ? dto.unambiguousSinglePage
                    : unambiguousTopicPage;

            for (String rawEntry : dto.chronologyOfEvents) {
                String safe = sanitizeNullableString(rawEntry);
                if (safe == null) continue;
                ChronologyEvent parsed = parseChronologyString(safe, fileName, batchSinglePage);
                String fp = ((parsed.date() != null ? parsed.date() : "") + "|" + parsed.event()).toLowerCase(Locale.ROOT);
                dedup.putIfAbsent(fp, parsed);
            }
        }
        return dedup.isEmpty() ? List.of() : List.copyOf(dedup.values());
    }

    private static Integer resolveUnambiguousPinPage(Map<String, List<Integer>> pins, int totalPages) {
        if (pins == null || pins.isEmpty() || totalPages < 1) {
            return null;
        }
        for (String key : List.of("chronology", "chronology_of_events", "important_dates")) {
            List<Integer> pages = pins.get(key);
            if (pages != null && pages.size() == 1) {
                Integer p = pages.get(0);
                if (p != null && p >= 1 && p <= totalPages) {
                    return p;
                }
            }
        }
        return null;
    }

    private static ChronologyEvent parseChronologyString(String text, String fileName, Integer sourcePage) {
        String date = null;
        String event = text;
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("^(\\d{1,2}[./-]\\d{1,2}[./-]\\d{2,4}|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}\\s+[A-Za-z]{3,9}\\s+\\d{4})\\s*(?:[:\\-—–]+)\\s*(.+)$")
                .matcher(text);
        if (m.matches()) {
            date = m.group(1).trim();
            event = m.group(2).trim();
        }
        return new ChronologyEvent(date, event, null, fileName, sourcePage);
    }

    private record MergedDisputeFacts(
            ExtractedFacts extractedFacts,
            ExtractedFactsDTO ruleFacts,
            Map<String, Integer> fieldSourcePages
    ) {}
}
