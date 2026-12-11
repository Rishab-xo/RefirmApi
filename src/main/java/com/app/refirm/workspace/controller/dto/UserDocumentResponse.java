package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;

import java.time.Instant;
import java.util.UUID;

/**
 * Metadata representation of a user-uploaded document (Matter-linked or independent).
 */
public record UserDocumentResponse(
        UUID documentId,
        UUID workspaceId,
        String fileName,
        String mimeType,
        Long fileSizeBytes,
        DocumentType documentType,
        IngestionStatus ingestionStatus,
        boolean includedInCaseContext,
        Instant createdAt,
        Instant updatedAt
) {
    public static UserDocumentResponse from(WorkspaceDocument doc) {
        return new UserDocumentResponse(
                doc.getDocumentId(),
                doc.getWorkspaceId(),
                doc.getFileName(),
                doc.getMimeType(),
                doc.getFileSizeBytes(),
                doc.getDocumentType(),
                doc.getIngestionStatus(),
                doc.isIncludedInCaseContext(),
                doc.getCreatedAt(),
                doc.getUpdatedAt()
        );
    }
}
