package com.app.refirm.workspace.service;

import com.app.refirm.workspace.domain.DocumentType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Hybrid search service over {@code workspace_document_pages} combining PostgreSQL
 * {@code tsvector} lexical ranking and exact single-workspace {@code halfvec(512)}
 * cosine scan fused via Reciprocal Rank Fusion (RRF, k=20).
 * <p>
 * Strictly scoped to {@code workspace_id}, {@code included_in_case_context = true}, and
 * usable ingestion statuses ({@code READY}, {@code READY_WITH_WARNINGS}).
 */
@Service
public class WorkspacePageSearchService {

    private static final Logger log = LoggerFactory.getLogger(WorkspacePageSearchService.class);
    private static final double RRF_K = 20.0;
    private static final int DEFAULT_TOP_K = 5;
    private static final int MAX_TOP_K = 50;
    private static final int SNIPPET_CHARS = 320;

    public record WorkspacePageHit(
            UUID documentId,
            String fileName,
            DocumentType documentType,
            int pageNumber,
            String snippet,
            String pageMarkdown,
            double score,
            String extractionSource
    ) {}

    private record ChannelRow(
            UUID pageId,
            UUID documentId,
            String fileName,
            DocumentType documentType,
            int pageNumber,
            String pageMarkdown,
            String extractionSource
    ) {}

    private final NamedParameterJdbcTemplate namedJdbcTemplate;
    private final WorkspacePageEmbeddingService embeddingService;

    @Autowired
    public WorkspacePageSearchService(
            @Autowired(required = false) NamedParameterJdbcTemplate namedJdbcTemplate,
            @Autowired(required = false) WorkspacePageEmbeddingService embeddingService
    ) {
        this.namedJdbcTemplate = namedJdbcTemplate;
        this.embeddingService = embeddingService;
    }

    public List<WorkspacePageHit> searchWorkspacePages(UUID workspaceId, String query, int topK) {
        if (workspaceId == null || query == null || query.isBlank() || namedJdbcTemplate == null) {
            return List.of();
        }

        int effectiveTopK = topK <= 0 ? DEFAULT_TOP_K : Math.min(topK, MAX_TOP_K);
        int poolLimit = Math.max(effectiveTopK * 4, 20);
        String trimmedQuery = query.trim();

        List<ChannelRow> lexicalRows = queryLexicalChannel(workspaceId, trimmedQuery, poolLimit);
        List<ChannelRow> semanticRows = querySemanticChannel(workspaceId, trimmedQuery, poolLimit);

        if (lexicalRows.isEmpty() && semanticRows.isEmpty()) {
            return List.of();
        }

        Map<UUID, ChannelRow> rowById = new LinkedHashMap<>();
        Map<UUID, Double> rrfScores = new LinkedHashMap<>();

        accumulateRrf(lexicalRows, rowById, rrfScores);
        accumulateRrf(semanticRows, rowById, rrfScores);

        return rrfScores.entrySet().stream()
                .sorted(Map.Entry.<UUID, Double>comparingByValue().reversed()
                        .thenComparingInt(e -> rowById.get(e.getKey()).pageNumber()))
                .limit(effectiveTopK)
                .map(entry -> {
                    ChannelRow row = rowById.get(entry.getKey());
                    return new WorkspacePageHit(
                            row.documentId(),
                            row.fileName(),
                            row.documentType(),
                            row.pageNumber(),
                            extractSnippet(row.pageMarkdown(), trimmedQuery),
                            row.pageMarkdown(),
                            entry.getValue(),
                            row.extractionSource()
                    );
                })
                .toList();
    }

    private List<ChannelRow> queryLexicalChannel(UUID workspaceId, String query, int poolLimit) {
        String sql = """
                SELECT wdp.page_id,
                       wdp.document_id,
                       wd.file_name,
                       wd.document_type,
                       wdp.page_number,
                       wdp.page_markdown,
                       wdp.extraction_source
                FROM workspace_document_pages wdp
                JOIN workspace_documents wd ON wd.document_id = wdp.document_id
                WHERE wdp.workspace_id = :workspaceId
                  AND wd.deleted_at IS NULL
                  AND wd.included_in_case_context = true
                  AND wd.ingestion_status IN ('READY', 'READY_WITH_WARNINGS')
                  AND wdp.search_vector @@ websearch_to_tsquery('english', :query)
                ORDER BY ts_rank_cd(wdp.search_vector, websearch_to_tsquery('english', :query)) DESC,
                         wdp.page_number ASC
                LIMIT :poolLimit
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("workspaceId", workspaceId)
                .addValue("query", query)
                .addValue("poolLimit", poolLimit);

        try {
            return namedJdbcTemplate.query(sql, params, (rs, rowNum) -> mapRow(rs));
        } catch (Exception e) {
            log.warn("Lexical workspace page search failed for workspace {}: {}", workspaceId, e.getMessage());
            return List.of();
        }
    }

    private List<ChannelRow> querySemanticChannel(UUID workspaceId, String query, int poolLimit) {
        if (embeddingService == null) {
            return List.of();
        }
        Optional<String> queryVecOpt = embeddingService.embedQuery(query);
        if (queryVecOpt.isEmpty()) {
            return List.of();
        }

        String sql = """
                SELECT wdp.page_id,
                       wdp.document_id,
                       wd.file_name,
                       wd.document_type,
                       wdp.page_number,
                       wdp.page_markdown,
                       wdp.extraction_source
                FROM workspace_document_pages wdp
                JOIN workspace_documents wd ON wd.document_id = wdp.document_id
                WHERE wdp.workspace_id = :workspaceId
                  AND wd.deleted_at IS NULL
                  AND wd.included_in_case_context = true
                  AND wd.ingestion_status IN ('READY', 'READY_WITH_WARNINGS')
                  AND wdp.embedding IS NOT NULL
                ORDER BY (wdp.embedding <=> CAST(:queryVec AS halfvec(512))) ASC,
                         wdp.page_number ASC
                LIMIT :poolLimit
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("workspaceId", workspaceId)
                .addValue("queryVec", queryVecOpt.get())
                .addValue("poolLimit", poolLimit);

        try {
            return namedJdbcTemplate.query(sql, params, (rs, rowNum) -> mapRow(rs));
        } catch (Exception e) {
            log.warn("Semantic workspace page search degraded gracefully to lexical only for workspace {}: {}",
                    workspaceId, e.getMessage());
            return List.of();
        }
    }

    private ChannelRow mapRow(java.sql.ResultSet rs) throws java.sql.SQLException {
        String rawType = rs.getString("document_type");
        DocumentType docType = DocumentType.EVIDENCE_OTHER;
        if (rawType != null && !rawType.isBlank()) {
            try {
                docType = DocumentType.valueOf(rawType.trim());
            } catch (IllegalArgumentException ignored) {
                docType = DocumentType.EVIDENCE_OTHER;
            }
        }
        return new ChannelRow(
                rs.getObject("page_id", UUID.class),
                rs.getObject("document_id", UUID.class),
                rs.getString("file_name"),
                docType,
                rs.getInt("page_number"),
                rs.getString("page_markdown"),
                rs.getString("extraction_source")
        );
    }

    private void accumulateRrf(
            List<ChannelRow> rows,
            Map<UUID, ChannelRow> rowById,
            Map<UUID, Double> scores
    ) {
        for (int rank = 0; rank < rows.size(); rank++) {
            ChannelRow row = rows.get(rank);
            rowById.putIfAbsent(row.pageId(), row);
            double contribution = 1.0 / (RRF_K + rank + 1);
            scores.merge(row.pageId(), contribution, Double::sum);
        }
    }

    static String extractSnippet(String markdown, String query) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String clean = markdown.replaceAll("\\s+", " ").trim();
        if (clean.length() <= SNIPPET_CHARS) {
            return clean;
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        for (String term : query.toLowerCase(Locale.ROOT).split("\\s+")) {
            if (term.length() >= 3) {
                int idx = lower.indexOf(term);
                if (idx >= 0) {
                    int start = Math.max(0, idx - 80);
                    int end = Math.min(clean.length(), start + SNIPPET_CHARS);
                    String prefix = start > 0 ? "..." : "";
                    String suffix = end < clean.length() ? "..." : "";
                    return prefix + clean.substring(start, end).trim() + suffix;
                }
            }
        }
        return clean.substring(0, SNIPPET_CHARS).trim() + "...";
    }
}
