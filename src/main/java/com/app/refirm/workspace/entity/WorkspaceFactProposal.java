package com.app.refirm.workspace.entity;

import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.domain.ProposalType;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only Diff Inbox proposal generated when incoming document or chat extraction conflicts
 * with an existing/locked ledger field or discovers a new entry for a populated list field.
 */
@Entity
@Table(name = "workspace_fact_proposals", indexes = {
        @Index(name = "idx_wfp_ws_status", columnList = "workspace_id, status, created_at"),
        @Index(name = "idx_wfp_dedup", columnList = "workspace_id, field_key, normalized_fingerprint")
})
@Getter
@Setter
public class WorkspaceFactProposal implements Persistable<UUID> {

    @Id
    @Column(name = "proposal_id")
    private UUID proposalId = UUID.randomUUID();

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "clerk_user_id", nullable = false, length = 128)
    private String clerkUserId;

    @Column(name = "source_document_id")
    private UUID sourceDocumentId;

    @Column(name = "source_file_name", length = 255)
    private String sourceFileName;

    @Column(name = "source_page")
    private Integer sourcePage;

    @Column(name = "source_excerpt", columnDefinition = "TEXT")
    private String sourceExcerpt;

    @Column(name = "field_key", nullable = false, length = 64)
    private String fieldKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "proposal_type", nullable = false, length = 32)
    private ProposalType proposalType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "current_value_json", columnDefinition = "jsonb")
    private JsonNode currentValueJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "proposed_value_json", nullable = false, columnDefinition = "jsonb")
    private JsonNode proposedValueJson;

    @Column(name = "normalized_fingerprint", nullable = false, length = 255)
    private String normalizedFingerprint;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 24)
    private ProposalStatus status = ProposalStatus.PENDING;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Transient
    private boolean isNew = true;

    @Override
    @Transient
    public UUID getId() {
        return proposalId;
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
}
