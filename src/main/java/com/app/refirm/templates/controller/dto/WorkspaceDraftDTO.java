package com.app.refirm.templates.controller.dto;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.entity.WorkspaceDraft;

import java.time.Instant;
import java.util.*;

/**
 * Court-ready versioned WorkspaceDraft DTO (Wireframe 2A + Pillar 3A DocumentBlock contract).
 */
public record WorkspaceDraftDTO(
        UUID draftId,
        UUID workspaceId,
        String templateId,
        String title,
        int version,
        String versionChangeSummary,
        List<String> lastModifiedKeys,
        Map<String, String> filledParticulars,
        Map<String, String> generatedAiBlocks,
        Set<String> lockedAiBlockKeys,
        List<String> missingParticularKeys,
        String renderedMarkdown,
        int wordCount,
        Instant updatedAt,
        DraftSourceType sourceType,
        CourtFormatProfile courtFormatProfile,
        DraftPopulationStatus populationStatus,
        String populationError,
        Integer sourceFactLedgerVersion,
        Integer sourceArgumentSheetVersion,
        boolean stale,
        List<DocumentBlock> documentBlocks,
        DraftVerificationReport verificationReport,
        String sourceStorageObjectKey
) {
    public WorkspaceDraftDTO(
            UUID draftId,
            UUID workspaceId,
            String templateId,
            String title,
            int version,
            String versionChangeSummary,
            List<String> lastModifiedKeys,
            Map<String, String> filledParticulars,
            Map<String, String> generatedAiBlocks,
            Set<String> lockedAiBlockKeys,
            List<String> missingParticularKeys,
            String renderedMarkdown,
            int wordCount,
            Instant updatedAt,
            DraftSourceType sourceType,
            CourtFormatProfile courtFormatProfile,
            DraftPopulationStatus populationStatus,
            String populationError,
            Integer sourceFactLedgerVersion,
            Integer sourceArgumentSheetVersion,
            boolean stale,
            List<DocumentBlock> documentBlocks,
            DraftVerificationReport verificationReport
    ) {
        this(
                draftId, workspaceId, templateId, title, version, versionChangeSummary,
                lastModifiedKeys, filledParticulars, generatedAiBlocks, lockedAiBlockKeys,
                missingParticularKeys, renderedMarkdown, wordCount, updatedAt,
                sourceType, courtFormatProfile, populationStatus, populationError,
                sourceFactLedgerVersion, sourceArgumentSheetVersion, stale,
                documentBlocks, verificationReport, null
        );
    }

    public WorkspaceDraftDTO(
            UUID draftId,
            UUID workspaceId,
            String templateId,
            String title,
            int version,
            String versionChangeSummary,
            List<String> lastModifiedKeys,
            Map<String, String> filledParticulars,
            Map<String, String> generatedAiBlocks,
            Set<String> lockedAiBlockKeys,
            List<String> missingParticularKeys,
            String renderedMarkdown,
            int wordCount,
            Instant updatedAt
    ) {
        this(
                draftId, workspaceId, templateId, title, version, versionChangeSummary,
                lastModifiedKeys, filledParticulars, generatedAiBlocks, lockedAiBlockKeys,
                missingParticularKeys, renderedMarkdown, wordCount, updatedAt,
                DraftSourceType.TEMPLATE, CourtFormatProfile.DISTRICT_STANDARD,
                DraftPopulationStatus.IDLE, null, null, null, false,
                Collections.emptyList(), null, null
        );
    }

    public static WorkspaceDraftDTO from(WorkspaceDraft draft, String changeSummary, List<String> modifiedKeys) {
        return from(draft, changeSummary, modifiedKeys, false);
    }

    public static WorkspaceDraftDTO from(
            WorkspaceDraft draft,
            String changeSummary,
            List<String> modifiedKeys,
            boolean stale
    ) {
        int words = draft.getRenderedMarkdown() != null && !draft.getRenderedMarkdown().isBlank()
                ? draft.getRenderedMarkdown().trim().split("\\s+").length
                : 0;

        return new WorkspaceDraftDTO(
                draft.getDraftId(),
                draft.getWorkspaceId(),
                draft.getTemplateId(),
                draft.getTitle(),
                draft.getVersion(),
                changeSummary != null ? changeSummary : ("v" + draft.getVersion() + " initialized"),
                modifiedKeys != null ? modifiedKeys : Collections.emptyList(),
                draft.getFilledParticulars() != null ? draft.getFilledParticulars() : Collections.emptyMap(),
                draft.getGeneratedAiBlocks() != null ? draft.getGeneratedAiBlocks() : Collections.emptyMap(),
                draft.getLockedAiBlockKeys() != null ? draft.getLockedAiBlockKeys() : Collections.emptySet(),
                draft.getMissingParticularKeys() != null ? draft.getMissingParticularKeys() : Collections.emptyList(),
                draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "",
                words,
                draft.getUpdatedAt(),
                draft.getSourceType() != null ? draft.getSourceType() : DraftSourceType.TEMPLATE,
                draft.getCourtFormatProfile() != null ? draft.getCourtFormatProfile() : CourtFormatProfile.DISTRICT_STANDARD,
                draft.getPopulationStatus() != null ? draft.getPopulationStatus() : DraftPopulationStatus.IDLE,
                draft.getPopulationError(),
                draft.getSourceFactLedgerVersion(),
                draft.getSourceArgumentSheetVersion(),
                stale,
                draft.getDocumentBlocks() != null ? draft.getDocumentBlocks() : Collections.emptyList(),
                draft.getVerificationReport(),
                draft.getSourceStorageObjectKey()
        );
    }
}
