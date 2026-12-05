package com.app.refirm.workspace.service;

import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Generates compact 512-dimension {@code text-embedding-3-small} embeddings for workspace
 * document pages outside DB transactions, and persists them as {@code halfvec(512)} without
 * an HNSW index so Neon stays within storage limits.
 */
@Service
public class WorkspacePageEmbeddingService {

    private static final Logger log = LoggerFactory.getLogger(WorkspacePageEmbeddingService.class);
    public static final int EXPECTED_DIMENSIONS = 512;
    private static final int BATCH_SIZE = 20;
    private static final int MAX_CHARS_PER_PAGE = 6000;

    public record EmbeddingBatchOutcome(
            Map<Integer, String> vectorsByPageNumber,
            String warning
    ) {}

    private final EmbeddingModel embeddingModel;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    @Autowired
    public WorkspacePageEmbeddingService(
            @Qualifier("primaryEmbeddingModel") @Autowired(required = false) EmbeddingModel embeddingModel,
            @Autowired(required = false) NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
        this.embeddingModel = embeddingModel;
        this.namedJdbcTemplate = namedJdbcTemplate;
    }

    public EmbeddingBatchOutcome embedPages(List<WorkspaceDocumentPage> pages) {
        Map<Integer, String> vectors = new LinkedHashMap<>();
        if (pages == null || pages.isEmpty()) {
            return new EmbeddingBatchOutcome(vectors, null);
        }
        if (embeddingModel == null) {
            return new EmbeddingBatchOutcome(vectors, "EmbeddingModel unavailable; lexical search remains active.");
        }

        List<WorkspaceDocumentPage> eligible = new ArrayList<>();
        for (WorkspaceDocumentPage page : pages) {
            if (isEmbeddable(page)) {
                eligible.add(page);
            }
        }
        if (eligible.isEmpty()) {
            return new EmbeddingBatchOutcome(vectors, null);
        }

        String warning = null;
        for (int start = 0; start < eligible.size(); start += BATCH_SIZE) {
            List<WorkspaceDocumentPage> chunk = eligible.subList(start, Math.min(start + BATCH_SIZE, eligible.size()));
            List<String> inputs = chunk.stream()
                    .map(p -> truncateNormalized(p.getPageMarkdown()))
                    .toList();
            try {
                OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                        .model("text-embedding-3-small")
                        .dimensions(EXPECTED_DIMENSIONS)
                        .build();
                EmbeddingResponse response = embeddingModel.call(new EmbeddingRequest(inputs, options));
                if (response == null || response.getResults() == null) {
                    warning = "Page embedding returned empty response; lexical search active.";
                    break;
                }
                List<Embedding> results = response.getResults();
                for (int i = 0; i < Math.min(chunk.size(), results.size()); i++) {
                    float[] vec = results.get(i).getOutput();
                    if (vec != null && vec.length == EXPECTED_DIMENSIONS) {
                        vectors.put(chunk.get(i).getPageNumber(), toPgVectorLiteral(vec));
                    }
                }
            } catch (Exception e) {
                log.warn("Page embedding batch failed gracefully (lexical search still active): {}", e.getMessage());
                warning = "Page embeddings degraded (" + e.getClass().getSimpleName() + "); lexical search remains active.";
                break;
            }
        }
        return new EmbeddingBatchOutcome(vectors, warning);
    }

    public Optional<String> embedQuery(String queryText) {
        if (embeddingModel == null || queryText == null || queryText.isBlank()) {
            return Optional.empty();
        }
        try {
            OpenAiEmbeddingOptions options = OpenAiEmbeddingOptions.builder()
                    .model("text-embedding-3-small")
                    .dimensions(EXPECTED_DIMENSIONS)
                    .build();
            EmbeddingResponse response = embeddingModel.call(
                    new EmbeddingRequest(List.of(truncateNormalized(queryText)), options)
            );
            if (response == null || response.getResult() == null || response.getResult().getOutput() == null) {
                return Optional.empty();
            }
            float[] vec = response.getResult().getOutput();
            if (vec.length != EXPECTED_DIMENSIONS) {
                return Optional.empty();
            }
            return Optional.of(toPgVectorLiteral(vec));
        } catch (Exception e) {
            log.warn("Query embedding degraded gracefully to lexical search: {}", e.getMessage());
            return Optional.empty();
        }
    }

    /**
     * Persists vector literals after page rows have committed so missing vector extensions or
     * transient column mismatches never roll back document or page storage.
     */
    public void persistPageEmbeddings(List<WorkspaceDocumentPage> savedPages, Map<Integer, String> vectorsByPageNumber) {
        if (namedJdbcTemplate == null || savedPages == null || savedPages.isEmpty()
                || vectorsByPageNumber == null || vectorsByPageNumber.isEmpty()) {
            return;
        }
        String sql = """
                UPDATE workspace_document_pages
                SET embedding = CAST(:vec AS halfvec(512))
                WHERE page_id = :pageId
                """;

        List<MapSqlParameterSource> batchParams = new ArrayList<>();
        for (WorkspaceDocumentPage page : savedPages) {
            String literal = vectorsByPageNumber.get(page.getPageNumber());
            if (literal != null && page.getPageId() != null) {
                batchParams.add(new MapSqlParameterSource()
                        .addValue("vec", literal)
                        .addValue("pageId", page.getPageId()));
            }
        }
        if (batchParams.isEmpty()) {
            return;
        }

        try {
            namedJdbcTemplate.batchUpdate(sql, batchParams.toArray(new MapSqlParameterSource[0]));
        } catch (Exception e) {
            log.warn("Skipped halfvec(512) persistence (lexical tsvector remains intact): {}", e.getMessage());
        }
    }

    static String toPgVectorLiteral(float[] vector) {
        StringBuilder sb = new StringBuilder(vector.length * 9);
        sb.append('[');
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vector[i]);
        }
        sb.append(']');
        return sb.toString();
    }

    private boolean isEmbeddable(WorkspaceDocumentPage page) {
        if (page == null || page.isIllegible()) {
            return false;
        }
        String src = page.getExtractionSource();
        if (ExtractedPage.SOURCE_BLANK_SKIPPED.equals(src)
                || ExtractedPage.SOURCE_ILLEGIBLE.equals(src)
                || ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED.equals(src)) {
            return false;
        }
        return page.getPageMarkdown() != null && !page.getPageMarkdown().isBlank();
    }

    private String truncateNormalized(String text) {
        String normalized = text.trim().replaceAll("\\s+", " ");
        return normalized.length() > MAX_CHARS_PER_PAGE
                ? normalized.substring(0, MAX_CHARS_PER_PAGE)
                : normalized;
    }
}
