package com.app.refirm.core.config;

import com.app.refirm.workspace.domain.IngestionStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseSchemaMigrationConfigTest {

    @Test
    @DisplayName("Startup schema migration aligns workspace_documents with V4 statuses, nullable workspace_id, and leaves workspace_document_pages.workspace_id untouched")
    void startupMigrationMatchesV4Schema() throws Exception {
        DataSource dataSource = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        Statement statement = mock(Statement.class);

        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);

        new DatabaseSchemaMigrationConfig(dataSource);

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        verify(statement, atLeastOnce()).execute(sqlCaptor.capture());

        List<String> executedSql = sqlCaptor.getAllValues();
        String allSql = String.join("\n", executedSql);

        assertTrue(allSql.contains("ALTER TABLE workspace_documents ALTER COLUMN workspace_id DROP NOT NULL"),
                "Startup DDL must drop NOT NULL on workspace_documents.workspace_id");
        assertFalse(allSql.contains("ALTER TABLE workspace_document_pages ALTER COLUMN workspace_id DROP NOT NULL"),
                "workspace_document_pages.workspace_id must remain NOT NULL");

        assertTrue(allSql.contains("ADD COLUMN IF NOT EXISTS mime_type VARCHAR(150)"));
        assertTrue(allSql.contains("ADD COLUMN IF NOT EXISTS file_size_bytes BIGINT"));
        assertTrue(allSql.contains("ADD COLUMN IF NOT EXISTS storage_bucket VARCHAR(255)"));
        assertTrue(allSql.contains("ADD COLUMN IF NOT EXISTS deleted_at TIMESTAMPTZ"));
        assertTrue(allSql.contains("ADD COLUMN IF NOT EXISTS storage_delete_pending BOOLEAN NOT NULL DEFAULT FALSE"));

        assertTrue(allSql.contains("idx_doc_user_active_created"));
        assertTrue(allSql.contains("idx_doc_workspace_user_active"));
        assertTrue(allSql.contains("idx_doc_storage_delete_pending"));

        for (IngestionStatus status : IngestionStatus.values()) {
            assertTrue(allSql.contains("'" + status.name() + "'"),
                    "Startup ingestion_status CHECK constraint must allow " + status.name());
        }
    }
}
