package com.app.refirm.workspace.service;

import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * High-performance Page-OKF section retriever.
 * Employs lightweight DocumentOkfManifest metadata plus bilingual deep page-content search
 * to pinpoint exact 1-based page numbers across 1–250+ page case evidence,
 * strictly enforcing a 5-page ceiling to prevent LLM context bloat.
 */
@Service
public class CaseDocumentOkfRetriever {

    private static final Logger log = LoggerFactory.getLogger(CaseDocumentOkfRetriever.class);

    public static final int MAX_PINNED_PAGES_PER_QUERY = 5;
    private static final int MAX_DEEP_SEARCH_TOKENS = 4;

    private static final Pattern TOKEN_PATTERN = Pattern.compile(
            "[\\p{L}\\p{M}\\p{N}]+(?:[,.\\-/][\\p{L}\\p{M}\\p{N}]+)*"
    );
    private static final Pattern GROUPING_COMMA_PATTERN = Pattern.compile("(?<=\\d),(?=\\d)");
    private static final Pattern PURE_ZERO_NOISE_PATTERN = Pattern.compile("^0+$");

    private static final Set<String> CAUSE_TITLE_QUERY_TERMS = Set.of(
            "party", "parties", "petitioner", "respondent", "plaintiff", "defendant",
            "complainant", "appellant", "title", "cause", "summary", "overview", "gist"
    );

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "with", "this", "that", "from", "are", "was",
            "been", "have", "has", "had", "they", "them", "their", "into", "onto",
            "said", "such", "were", "what", "when", "where", "which", "who", "whom",
            "about", "please", "show", "tell", "give", "find", "does", "explain"
    );

    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceDocumentPageRepository pageRepository;

    public CaseDocumentOkfRetriever(
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository
    ) {
        this.documentRepository = documentRepository;
        this.pageRepository = pageRepository;
    }

    /**
     * Retrieves the top pinned document pages relevant to the advocate's query or dispute issue.
     * Supports English and Hindi (Devanagari) / regional Unicode queries and deep page-content fallback.
     *
     * @param workspaceId Target workspace
     * @param clerkUserId Authenticated user tenant ID
     * @param query       Search query, dispute narrative snippet, or evidence keyword
     * @return List of exact WorkspaceDocumentPage records (up to 5 maximum)
     */
    public List<WorkspaceDocumentPage> retrievePinnedPages(UUID workspaceId, String clerkUserId, String query) {
        if (workspaceId == null || clerkUserId == null || query == null || query.isBlank()) {
            return List.of();
        }
        String normalizedQuery = Normalizer.normalize(query, Normalizer.Form.NFC);

        List<WorkspaceDocument> documents = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId)
                .stream()
                .filter(WorkspaceDocument::isActive)
                .filter(doc -> doc.getIngestionStatus() != null && doc.getIngestionStatus().isUsable())
                .toList();

        if (documents.isEmpty()) {
            log.debug("No active READY documents in workspace {}", workspaceId);
            return List.of();
        }

        List<String> queryTokens = tokenizeBilingualQuery(normalizedQuery);
        Map<String, PageCandidate> candidateMap = new LinkedHashMap<>();
        Map<String, WorkspaceDocumentPage> directPageLookup = new LinkedHashMap<>();

        scoreManifestCandidates(documents, queryTokens, candidateMap);
        runDeepContentFallback(workspaceId, documents, queryTokens, candidateMap, directPageLookup);
        applyDefaultPageFallbackIfEmpty(documents, candidateMap);

        List<PageCandidate> topCandidates = candidateMap.values().stream()
                .sorted(Comparator.comparingInt(PageCandidate::score).reversed()
                        .thenComparingInt(PageCandidate::pageNumber))
                .limit(MAX_PINNED_PAGES_PER_QUERY)
                .toList();

        Map<String, WorkspaceDocumentPage> pageLookup = hydratePages(topCandidates, directPageLookup);
        List<WorkspaceDocumentPage> result = assembleTopPages(topCandidates, pageLookup);

        log.info("Retrieved {} pinned pages for workspace {} (max: {})",
                result.size(), workspaceId, MAX_PINNED_PAGES_PER_QUERY);

        return result;
    }

    private void scoreManifestCandidates(
            List<WorkspaceDocument> documents,
            List<String> queryTokens,
            Map<String, PageCandidate> candidateMap
    ) {
        for (WorkspaceDocument doc : documents) {
            DocumentOkfManifest manifest = doc.getOkfManifest();
            if (manifest == null) continue;

            scoreTopicPins(doc.getDocumentId(), manifest.topicPagePins(), queryTokens, candidateMap);

            int metaScore = scoreMetadataList(manifest.keyEntities(), queryTokens, 4)
                    + scoreMetadataList(manifest.monetaryAmounts(), queryTokens, 3)
                    + scoreMetadataList(manifest.importantDates(), queryTokens, 3)
                    + scoreDocumentName(doc.getFileName(), queryTokens);

            if (metaScore > 0 && (doc.getTotalPages() <= 1 || isCauseTitleOrMetadataQuery(queryTokens))) {
                addCandidateScore(candidateMap, doc.getDocumentId(), 1, metaScore);
            }
        }
    }

    private boolean isCauseTitleOrMetadataQuery(List<String> queryTokens) {
        for (String token : queryTokens) {
            if (CAUSE_TITLE_QUERY_TERMS.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private void scoreTopicPins(
            UUID documentId,
            Map<String, List<Integer>> topicPagePins,
            List<String> queryTokens,
            Map<String, PageCandidate> candidateMap
    ) {
        if (topicPagePins == null) return;
        for (Map.Entry<String, List<Integer>> entry : topicPagePins.entrySet()) {
            String topicKey = entry.getKey() != null ? entry.getKey().toLowerCase(Locale.ROOT) : "";
            List<Integer> pages = entry.getValue();
            if (pages == null || pages.isEmpty()) continue;

            int topicScore = 0;
            for (String token : queryTokens) {
                if (topicKey.contains(token)) {
                    topicScore += 10;
                }
            }
            if (topicScore > 0) {
                for (Integer pageNum : pages) {
                    if (pageNum != null && pageNum >= 1) {
                        addCandidateScore(candidateMap, documentId, pageNum, topicScore);
                    }
                }
            }
        }
    }

    private int scoreMetadataList(List<String> items, List<String> queryTokens, int weight) {
        if (items == null || items.isEmpty() || queryTokens.isEmpty()) {
            return 0;
        }
        int score = 0;
        for (String item : items) {
            if (item == null) continue;
            String itemLower = Normalizer.normalize(item, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
            String itemCompact = GROUPING_COMMA_PATTERN.matcher(itemLower).replaceAll("");
            for (String token : queryTokens) {
                String tokenCompact = GROUPING_COMMA_PATTERN.matcher(token).replaceAll("");
                if (itemLower.contains(token) || (!tokenCompact.isEmpty() && itemCompact.contains(tokenCompact))) {
                    score += weight;
                }
            }
        }
        return score;
    }

    private int scoreDocumentName(String fileName, List<String> queryTokens) {
        if (fileName == null || queryTokens.isEmpty()) {
            return 0;
        }
        String docNameLower = fileName.toLowerCase(Locale.ROOT);
        int score = 0;
        for (String token : queryTokens) {
            if (docNameLower.contains(token)) {
                score += 2;
            }
        }
        return score;
    }

    private void runDeepContentFallback(
            UUID workspaceId,
            List<WorkspaceDocument> documents,
            List<String> queryTokens,
            Map<String, PageCandidate> candidateMap,
            Map<String, WorkspaceDocumentPage> directPageLookup
    ) {
        if (candidateMap.size() >= MAX_PINNED_PAGES_PER_QUERY || queryTokens.isEmpty()) {
            return;
        }
        List<UUID> readyDocIds = documents.stream()
                .map(WorkspaceDocument::getDocumentId)
                .filter(Objects::nonNull)
                .toList();
        if (readyDocIds.isEmpty()) {
            return;
        }

        for (String token : selectSpecificTokens(queryTokens)) {
            List<WorkspaceDocumentPage> matchedPages = pageRepository
                    .findTop10ByWorkspaceIdAndDocumentIdInAndPageMarkdownContainingIgnoreCaseOrderByPageNumberAsc(
                            workspaceId, readyDocIds, token
                    );
            if (matchedPages == null) continue;

            for (WorkspaceDocumentPage matchedPage : matchedPages) {
                if (matchedPage == null || matchedPage.getDocumentId() == null) continue;
                String key = matchedPage.getDocumentId() + ":" + matchedPage.getPageNumber();
                directPageLookup.putIfAbsent(key, matchedPage);
                addCandidateScore(candidateMap, matchedPage.getDocumentId(), matchedPage.getPageNumber(), 5);
            }
        }
    }

    private void applyDefaultPageFallbackIfEmpty(
            List<WorkspaceDocument> documents,
            Map<String, PageCandidate> candidateMap
    ) {
        if (!candidateMap.isEmpty()) {
            return;
        }
        for (WorkspaceDocument doc : documents) {
            candidateMap.put(doc.getDocumentId() + ":1", new PageCandidate(doc.getDocumentId(), 1, 1));
            if (candidateMap.size() >= MAX_PINNED_PAGES_PER_QUERY) break;
        }
    }

    private Map<String, WorkspaceDocumentPage> hydratePages(
            List<PageCandidate> topCandidates,
            Map<String, WorkspaceDocumentPage> directPageLookup
    ) {
        Map<UUID, List<Integer>> pagesToFetchByDoc = new LinkedHashMap<>();
        for (PageCandidate candidate : topCandidates) {
            String key = candidate.documentId() + ":" + candidate.pageNumber();
            if (!directPageLookup.containsKey(key)) {
                pagesToFetchByDoc.computeIfAbsent(candidate.documentId(), k -> new ArrayList<>())
                        .add(candidate.pageNumber());
            }
        }

        Map<String, WorkspaceDocumentPage> pageLookup = new LinkedHashMap<>(directPageLookup);
        for (Map.Entry<UUID, List<Integer>> entry : pagesToFetchByDoc.entrySet()) {
            List<WorkspaceDocumentPage> fetched = pageRepository.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(
                    entry.getKey(), entry.getValue()
            );
            if (fetched != null) {
                for (WorkspaceDocumentPage p : fetched) {
                    if (p != null) {
                        pageLookup.putIfAbsent(p.getDocumentId() + ":" + p.getPageNumber(), p);
                    }
                }
            }
        }
        return pageLookup;
    }

    private List<WorkspaceDocumentPage> assembleTopPages(
            List<PageCandidate> topCandidates,
            Map<String, WorkspaceDocumentPage> pageLookup
    ) {
        List<WorkspaceDocumentPage> result = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (PageCandidate c : topCandidates) {
            String key = c.documentId() + ":" + c.pageNumber();
            if (!seenKeys.add(key)) continue;
            WorkspaceDocumentPage page = pageLookup.get(key);
            if (page != null) {
                result.add(page);
                if (result.size() >= MAX_PINNED_PAGES_PER_QUERY) break;
            }
        }
        return result;
    }

    private static void addCandidateScore(
            Map<String, PageCandidate> candidateMap,
            UUID documentId,
            int pageNumber,
            int delta
    ) {
        String key = documentId + ":" + pageNumber;
        int currentScore = candidateMap.containsKey(key) ? candidateMap.get(key).score() : 0;
        candidateMap.put(key, new PageCandidate(documentId, pageNumber, currentScore + delta));
    }

    private record PageCandidate(UUID documentId, int pageNumber, int score) {}

    /**
     * Tokenizes query preserving English, Hindi (Devanagari), Kannada, Tamil, Marathi,
     * comma-grouped Indian currency amounts (e.g., {@code 84,50,000}), and slash/hyphen
     * legal identifiers (e.g., {@code 142/2}, {@code 218/A}, {@code KAR/2291/2014}),
     * normalized to Unicode NFC.
     */
    public static List<String> tokenizeBilingualQuery(String query) {
        if (query == null || query.isBlank()) {
            return List.of();
        }
        String normalized = Normalizer.normalize(query, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
        Matcher matcher = TOKEN_PATTERN.matcher(normalized);
        List<String> tokens = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        while (matcher.find()) {
            String rawToken = matcher.group();
            if (rawToken == null) continue;
            String cleaned = rawToken.replaceAll("^[.,\\-/]+|[.,\\-/]+$", "").trim();
            if (cleaned.length() < 3 || STOP_WORDS.contains(cleaned) || PURE_ZERO_NOISE_PATTERN.matcher(cleaned).matches()) {
                continue;
            }
            if (seen.add(cleaned)) {
                tokens.add(cleaned);
            }
        }
        return tokens;
    }

    /**
     * Selects the top 2-3 most specific query tokens (preferring numeric IDs/dates,
     * non-ASCII Unicode legal terms, and longer words).
     */
    private static List<String> selectSpecificTokens(List<String> queryTokens) {
        return queryTokens.stream()
                .sorted(Comparator
                        .comparingInt((String t) -> tokenSpecificityRank(t)).reversed()
                        .thenComparing(Comparator.comparingInt(String::length).reversed()))
                .limit(MAX_DEEP_SEARCH_TOKENS)
                .toList();
    }

    private static int tokenSpecificityRank(String token) {
        boolean hasDigit = token.chars().anyMatch(Character::isDigit);
        if (hasDigit) return 2;
        boolean hasNonAscii = token.chars().anyMatch(c -> c > 127);
        if (hasNonAscii) return 1;
        return 0;
    }
}
