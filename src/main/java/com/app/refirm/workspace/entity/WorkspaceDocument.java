package com.app.refirm.workspace.entity;

import com.app.refirm.workspace.domain.DocumentExtractedSnapshot;
import com.app.refirm.workspace.domain.DocumentIngestionTelemetry;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.UUID;

/**
 * Metadata record for a single case document uploaded into a workspace document vault.
 * Contains the lightweight DocumentOkfManifest for instant section-targeted page retrieval.
 */
@Entity
@Table(name = "workspace_documents", indexes = {
        @Index(name = "idx_doc_workspace_user_included", columnList = "workspace_id, clerk_user_id, included_in_case_context"),
        @Index(name = "idx_doc_workspace_id", columnList = "workspace_id"),
        @Index(name = "idx_doc_user_sha256", columnList = "clerk_user_id, sha256_hash"),
        @Index(name = "idx_doc_user_active_created", columnList = "clerk_user_id, deleted_at, created_at"),
        @Index(name = "idx_doc_workspace_user_active", columnList = "workspace_id, clerk_user_id, deleted_at")
})
@Getter
@Setter
public class WorkspaceDocument implements Persistable<UUID> {

    @Id
    @Column(name = "document_id")
    private UUID documentId = UUID.randomUUID();

    @Column(name = "workspace_id")
    private UUID workspaceId;

    @Column(name = "clerk_user_id", nullable = false)
    private String clerkUserId;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    @Enumerated(EnumType.STRING)
    @Column(name = "document_type", nullable = false)
    private DocumentType documentType = DocumentType.EVIDENCE_OTHER;

    @Column(name = "total_pages", nullable = false)
    private int totalPages = 0;

    @Column(name = "processed_pages", nullable = false, columnDefinition = "integer default 0")
    private Integer processedPages = 0;

    @Column(name = "sha256_hash", length = 64)
    private String sha256Hash;

    @Enumerated(EnumType.STRING)
    @Column(name = "ingestion_status", nullable = false)
    private IngestionStatus ingestionStatus = IngestionStatus.PENDING;

    @Column(name = "failure_reason", columnDefinition = "TEXT")
    private String failureReason;

    @Column(name = "storage_object_key", length = 512)
    private String storageObjectKey;

    @Column(name = "upload_session_id")
    private UUID uploadSessionId;

    @Column(name = "mime_type", length = 150)
    private String mimeType;

    @Column(name = "file_size_bytes")
    private Long fileSizeBytes;

    @Column(name = "storage_bucket", length = 255)
    private String storageBucket;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "storage_delete_pending", nullable = false, columnDefinition = "boolean default false")
    private boolean storageDeletePending = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "ingestion_telemetry", columnDefinition = "jsonb")
    private DocumentIngestionTelemetry ingestionTelemetry;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "okf_manifest", columnDefinition = "jsonb")
    private DocumentOkfManifest okfManifest = DocumentOkfManifest.empty();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "structured_summary", columnDefinition = "jsonb")
    private com.app.refirm.workspace.domain.StructuredDocumentSummary structuredSummary;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "extracted_facts_snapshot", columnDefinition = "jsonb")
    private DocumentExtractedSnapshot extractedFactsSnapshot;

    @Column(name = "included_in_case_context", nullable = false)
    private boolean includedInCaseContext = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at")
    private Instant updatedAt = Instant.now();

    @PrePersist
    void touchOnCreate() {
        Instant now = Instant.now();
        if (this.createdAt == null) {
            this.createdAt = now;
        }
        this.updatedAt = now;
    }

    @PreUpdate
    void touchOnUpdate() {
        this.updatedAt = Instant.now();
    }

    // ─── PERSISTABLE CONFIGURATION FOR PRE-ASSIGNED UUIDS ───

    @Transient
    private boolean isNew = true;

    @Override
    @Transient
    public UUID getId() {
        return documentId;
    }

    @Override
    @Transient
    @JsonIgnore
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }

    /**
     * Canonical active-document check: a document is active only when it has not been soft-deleted.
     */
    @Transient
    @JsonIgnore
    public boolean isActive() {
        return deletedAt == null && ingestionStatus != IngestionStatus.DELETED;
    }
}
