package com.app.refirm.workspace.entity;

import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Private tactical or verbal note authored by an advocate inside a workspace.
 * Strictly isolated from {@code fact_ledger} so AI re-extraction can never overwrite advocate notes.
 */
@Entity
@Table(name = "workspace_context_notes", indexes = {
        @Index(name = "idx_wcn_workspace_created", columnList = "workspace_id, created_at")
})
@Getter
@Setter
public class WorkspaceContextNote implements Persistable<UUID> {

    @Id
    @Column(name = "note_id")
    private UUID noteId = UUID.randomUUID();

    @Column(name = "workspace_id", nullable = false)
    private UUID workspaceId;

    @Column(name = "clerk_user_id", nullable = false, length = 128)
    private String clerkUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "category", nullable = false, length = 32)
    private ContextNoteCategory category = ContextNoteCategory.GENERAL;

    @Column(name = "content", nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "pinned_to_drafting", nullable = false)
    private boolean pinnedToDrafting = true;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Transient
    private boolean isNew = true;

    @Override
    @Transient
    public UUID getId() {
        return noteId;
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
