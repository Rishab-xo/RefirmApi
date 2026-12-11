package com.app.refirm.workspace;

import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.service.WorkspacePageEmbeddingService;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.ResultSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class WorkspacePageSearchServiceTest {

    @Test
    @DisplayName("Fuses lexical tsvector + semantic halfvec(512) results scoped strictly to active included workspace documents")
    @SuppressWarnings("unchecked")
    void fusesLexicalAndSemanticChannelsAndFiltersWorkspaceScope() throws Exception {
        UUID wsId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        UUID page1Id = UUID.randomUUID();
        UUID page2Id = UUID.randomUUID();

        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WorkspacePageEmbeddingService embService = mock(WorkspacePageEmbeddingService.class);
        when(embService.embedQuery("dishonour cheque notice")).thenReturn(Optional.of("[0.1,0.2]"));

        ResultSet rsPage2 = mockRow(page2Id, docId, "notice.pdf", "LEGAL_NOTICE", 2, "Dishonour cheque returned unpaid.", "PDFBOX");
        ResultSet rsPage1 = mockRow(page1Id, docId, "notice.pdf", "LEGAL_NOTICE", 1, "Background notice claim.", "DOCAI_OCR");

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    RowMapper<?> mapper = inv.getArgument(2, RowMapper.class);
                    assertThat(sql).contains("wdp.workspace_id = :workspaceId");
                    assertThat(sql).contains("wd.deleted_at IS NULL");
                    assertThat(sql).contains("wd.included_in_case_context = true");
                    assertThat(sql).contains("wd.ingestion_status IN ('READY', 'READY_WITH_WARNINGS')");
                    if (sql.contains("ts_rank_cd")) {
                        return List.of(mapper.mapRow(rsPage2, 0));
                    }
                    return List.of(mapper.mapRow(rsPage2, 0), mapper.mapRow(rsPage1, 1));
                });

        WorkspacePageSearchService searchService = new WorkspacePageSearchService(jdbc, embService);
        List<WorkspacePageSearchService.WorkspacePageHit> hits = searchService.searchWorkspacePages(wsId, "dishonour cheque notice", 5);

        assertThat(hits).hasSize(2);
        assertThat(hits.get(0).pageNumber()).isEqualTo(2); // Fused in both channels -> highest RRF
        assertThat(hits.get(0).fileName()).isEqualTo("notice.pdf");
        assertThat(hits.get(1).pageNumber()).isEqualTo(1);
    }

    @Test
    @DisplayName("Gracefully falls back to lexical channel when embeddings return empty")
    @SuppressWarnings("unchecked")
    void fallsBackCleanlyToLexicalWhenEmbeddingsUnavailable() throws Exception {
        UUID wsId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        UUID pageId = UUID.randomUUID();

        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);
        WorkspacePageEmbeddingService embService = mock(WorkspacePageEmbeddingService.class);
        when(embService.embedQuery(anyString())).thenReturn(Optional.empty());

        ResultSet rs = mockRow(pageId, docId, "plaint.pdf", "EVIDENCE_OTHER", 4, "Breach of contract compensation amount", "PDFBOX");
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    RowMapper<?> mapper = inv.getArgument(2, RowMapper.class);
                    return List.of(mapper.mapRow(rs, 0));
                });

        WorkspacePageSearchService searchService = new WorkspacePageSearchService(jdbc, embService);
        List<WorkspacePageSearchService.WorkspacePageHit> hits = searchService.searchWorkspacePages(wsId, "compensation", 3);

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).pageNumber()).isEqualTo(4);
        assertThat(hits.get(0).documentType()).isEqualTo(DocumentType.EVIDENCE_OTHER);
    }

    private ResultSet mockRow(UUID pageId, UUID docId, String fileName, String docType, int pageNum, String markdown, String source) throws Exception {
        ResultSet rs = mock(ResultSet.class);
        when(rs.getObject("page_id", UUID.class)).thenReturn(pageId);
        when(rs.getObject("document_id", UUID.class)).thenReturn(docId);
        when(rs.getString("file_name")).thenReturn(fileName);
        when(rs.getString("document_type")).thenReturn(docType);
        when(rs.getInt("page_number")).thenReturn(pageNum);
        when(rs.getString("page_markdown")).thenReturn(markdown);
        when(rs.getString("extraction_source")).thenReturn(source);
        return rs;
    }
}
