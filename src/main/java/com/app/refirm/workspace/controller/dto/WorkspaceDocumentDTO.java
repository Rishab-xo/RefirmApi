package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.DocumentIngestionTelemetry;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.entity.WorkspaceDocument;

import java.util.List;
import java.util.UUID;

/**
 * Full WorkspaceDocument DTO returned on document upload and vault inspection.
 */
public record WorkspaceDocumentDTO(
        UUID documentId,
        UUID workspaceId,
        String fileName,
        DocumentType documentType,
        int totalPages,
        IngestionStatus ingestionStatus,
        String failureReason,
        boolean includedInCaseContext,
        DocumentOkfManifest okfManifest,
        StructuredDocumentSummary structuredSummary,
        DocumentIngestionTelemetry ingestionTelemetry,
        int updatedFactLedgerVersion,
        List<Integer> illegiblePageNumbers,
        List<Integer> partialIllegiblePageNumbers,
        List<Integer> redactedPageNumbers,
        boolean usedFallbackOcr
) {
    public WorkspaceDocumentDTO(
            UUID documentId,
            UUID workspaceId,
            String fileName,
            DocumentType documentType,
            int totalPages,
            IngestionStatus ingestionStatus,
            String failureReason,
            boolean includedInCaseContext,
            DocumentOkfManifest okfManifest,
            StructuredDocumentSummary structuredSummary,
            DocumentIngestionTelemetry ingestionTelemetry,
            int updatedFactLedgerVersion
    ) {
        this(
                documentId, workspaceId, fileName, documentType, totalPages, ingestionStatus,
                failureReason, includedInCaseContext, okfManifest, structuredSummary,
                ingestionTelemetry, updatedFactLedgerVersion,
                ingestionTelemetry != null ? ingestionTelemetry.illegiblePageNumbers() : List.of(),
                ingestionTelemetry != null ? ingestionTelemetry.partialIllegiblePageNumbers() : List.of(),
                ingestionTelemetry != null ? ingestionTelemetry.redactedPageNumbers() : List.of(),
                ingestionTelemetry != null && ingestionTelemetry.usedFallbackOcr()
        );
    }

    public static WorkspaceDocumentDTO from(WorkspaceDocument doc, int factLedgerVersion) {
        DocumentIngestionTelemetry telemetry = doc.getIngestionTelemetry();
        return new WorkspaceDocumentDTO(
                doc.getDocumentId(),
                doc.getWorkspaceId(),
                doc.getFileName(),
                doc.getDocumentType(),
                doc.getTotalPages(),
                doc.getIngestionStatus(),
                doc.getFailureReason(),
                doc.isIncludedInCaseContext(),
                doc.getOkfManifest(),
                doc.getStructuredSummary(),
                telemetry,
                factLedgerVersion,
                telemetry != null ? telemetry.illegiblePageNumbers() : List.of(),
                telemetry != null ? telemetry.partialIllegiblePageNumbers() : List.of(),
                telemetry != null ? telemetry.redactedPageNumbers() : List.of(),
                telemetry != null && telemetry.usedFallbackOcr()
        );
    }
}
