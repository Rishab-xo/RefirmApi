package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.DocumentIngestionTelemetry;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record WorkspaceDocumentSummary(
        UUID documentId,
        String fileName,
        DocumentType documentType,
        int totalPages,
        IngestionStatus ingestionStatus,
        boolean includedInCaseContext,
        DocumentOkfManifest okfManifest,
        Instant createdAt,
        List<Integer> illegiblePageNumbers,
        List<Integer> partialIllegiblePageNumbers,
        List<Integer> redactedPageNumbers,
        boolean usedFallbackOcr
) {
    public WorkspaceDocumentSummary(
            UUID documentId,
            String fileName,
            DocumentType documentType,
            int totalPages,
            IngestionStatus ingestionStatus,
            boolean includedInCaseContext,
            DocumentOkfManifest okfManifest,
            Instant createdAt
    ) {
        this(documentId, fileName, documentType, totalPages, ingestionStatus,
                includedInCaseContext, okfManifest, createdAt,
                List.of(), List.of(), List.of(), false);
    }

    public static WorkspaceDocumentSummary fromEntity(WorkspaceDocument doc) {
        DocumentIngestionTelemetry telemetry = doc.getIngestionTelemetry();
        return new WorkspaceDocumentSummary(
                doc.getDocumentId(),
                doc.getFileName(),
                doc.getDocumentType(),
                doc.getTotalPages(),
                doc.getIngestionStatus(),
                doc.isIncludedInCaseContext(),
                doc.getOkfManifest(),
                doc.getCreatedAt(),
                telemetry != null ? telemetry.illegiblePageNumbers() : List.of(),
                telemetry != null ? telemetry.partialIllegiblePageNumbers() : List.of(),
                telemetry != null ? telemetry.redactedPageNumbers() : List.of(),
                telemetry != null && telemetry.usedFallbackOcr()
        );
    }
}
