package com.app.refirm.workspace.service;

import com.app.refirm.workspace.domain.DocumentIngestionTelemetry;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Formats a single, zero-waste {@code [EVIDENCE INTEGRITY & OCR WARNINGS]} prompt block
 * for usable workspace documents that have unreadable pages, inline {@code [ILLEGIBLE]} spans,
 * {@code [REDACTED]} bars, or fallback OCR usage.
 * <p>
 * Returns {@code ""} (zero extra tokens) when all documents in scope are completely clean.
 */
@Component
public class DocumentIntegrityPromptFormatter {

    private static final String HEADER = "[EVIDENCE INTEGRITY & OCR WARNINGS]";
    private static final String GUARDRAIL_INSTRUCTION =
            "Instruction: Never guess or fabricate text from unreadable, partial [ILLEGIBLE], or [REDACTED] pages; "
                    + "explicitly cite any missing or [ILLEGIBLE]/[REDACTED] page numbers if relevant.";

    public String formatIntegrityHeader(List<WorkspaceDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return "";
        }

        List<String> flaggedLines = new ArrayList<>();
        for (WorkspaceDocument doc : documents) {
            if (doc == null || doc.getIngestionStatus() == null || !doc.getIngestionStatus().isUsable()) {
                continue;
            }
            DocumentIngestionTelemetry telemetry = doc.getIngestionTelemetry();
            if (telemetry == null) {
                continue;
            }

            List<String> details = new ArrayList<>(4);
            if (!telemetry.illegiblePageNumbers().isEmpty()) {
                details.add("Unreadable pages (NOT searchable): " + telemetry.illegiblePageNumbers());
            }
            if (!telemetry.partialIllegiblePageNumbers().isEmpty()) {
                details.add("Partial [ILLEGIBLE] ink on pages: " + telemetry.partialIllegiblePageNumbers());
            }
            if (!telemetry.redactedPageNumbers().isEmpty()) {
                details.add("Redacted pages: " + telemetry.redactedPageNumbers());
            }
            if (telemetry.usedFallbackOcr()) {
                details.add("Fallback OCR used: true");
            }

            if (!details.isEmpty()) {
                String fileName = doc.getFileName() != null ? doc.getFileName() : "Document";
                flaggedLines.add(String.format("- %s (%d pages, %s): %s",
                        fileName,
                        doc.getTotalPages(),
                        doc.getIngestionStatus().name(),
                        String.join(" | ", details)));
            }
        }

        if (flaggedLines.isEmpty()) {
            return "";
        }

        return HEADER + "\n" + String.join("\n", flaggedLines) + "\n" + GUARDRAIL_INSTRUCTION;
    }
}
