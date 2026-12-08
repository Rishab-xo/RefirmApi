package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.ContextNoteCategory;
import com.app.refirm.workspace.entity.WorkspaceContextNote;

import java.time.Instant;
import java.util.UUID;

public record ContextNoteDTO(
        UUID noteId,
        UUID workspaceId,
        ContextNoteCategory category,
        String content,
        boolean pinnedToDrafting,
        Instant createdAt,
        Instant updatedAt
) {
    public static ContextNoteDTO from(WorkspaceContextNote entity) {
        return new ContextNoteDTO(
                entity.getNoteId(),
                entity.getWorkspaceId(),
                entity.getCategory(),
                entity.getContent(),
                entity.isPinnedToDrafting(),
                entity.getCreatedAt(),
                entity.getUpdatedAt()
        );
    }
}
