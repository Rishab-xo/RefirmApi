package com.app.refirm.templates.controller.dto;

import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Lean MVP DTO contracts for Fast Precedent Search, Matter-Ranked Recommendations,
 * Pinning / Counsel-Supplied Citations, and Surgical Block-Level Precedent Weaving.
 */
public final class PrecedentWeaveDTOs {

    private PrecedentWeaveDTOs() {}

    public record PrecedentSearchHitDTO(
            String id,
            String caseTitle,
            String neutralCitation,
            String reportedCitation,
            String decisionDate,
            String oneLineRatio,
            String sourceType
    ) {}

    public record RecommendedPrecedentDTO(
            String id,
            String caseTitle,
            String neutralCitation,
            String reportedCitation,
            String oneLineRatio,
            String postureTag,
            boolean alreadyPinned,
            boolean alreadyCitedInDraft,
            String sourceType,
            boolean readyToWeave
    ) {
        public RecommendedPrecedentDTO(
                String id,
                String caseTitle,
                String neutralCitation,
                String reportedCitation,
                String oneLineRatio,
                String postureTag,
                boolean alreadyPinned,
                boolean alreadyCitedInDraft
        ) {
            this(id, caseTitle, neutralCitation, reportedCitation, oneLineRatio, postureTag,
                    alreadyPinned, alreadyCitedInDraft, "SC_VERIFIED", false);
        }
    }

    /**
     * One authority pinned to the matter ({@code GET /workspaces/{id}/precedents/pinned}).
     * {@code sourceType} is {@code SC_VERIFIED} only when the id resolves against the verified
     * precedent index or corpus, {@code COUNSEL_SUPPLIED} for server-derived {@code counsel:} ids, and
     * {@code SAVED_UNRESOLVED} for any other saved id that no longer resolves (never shown as verified).
     * Draft flags are false when no {@code draftId} is given.
     */
    public record PinnedPrecedentDTO(
            String id,
            String caseTitle,
            String neutralCitation,
            String reportedCitation,
            String oneLineRatio,
            String sourceType,
            Instant pinnedAt,
            boolean alreadyCitedInDraft,
            boolean readyToWeave
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CounselCitationInput(
            String caseTitle,
            String citation,
            String twoLineRatio
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PinPrecedentRequest(
            String authorityId,
            String caseTitle,
            String citation,
            String twoLineRatio,
            UUID draftId
    ) {}

    public record PinPrecedentResponse(
            boolean pinned,
            String authorityId,
            String sourceType,
            String caseTitle,
            String citation,
            String twoLineRatio,
            UUID queuedForDraftId,
            List<String> readyToWeaveAuthorityIds
    ) {}

    public enum WeaveMode {
        SELECTED,
        AI_PICK
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WeavePrecedentsPreviewRequest(
            WeaveMode mode,
            List<String> precedentIds,
            List<CounselCitationInput> customCitations,
            String targetBlockKey,
            String instruction
    ) {}

    public record WovenAuthorityDTO(
            String id,
            String title,
            String citation,
            String sourceType,
            String excerpt
    ) {}

    public record WeavePrecedentsPreviewResponse(
            String targetBlockKey,
            String baseBlockHash,
            String originalContent,
            String proposedContent,
            List<WovenAuthorityDTO> wovenAuthorities,
            String crossReferenceWarning,
            List<String> firewallWarnings
    ) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WeavePrecedentsApplyRequest(
            String targetBlockKey,
            String expectedBaseBlockHash,
            String approvedContent,
            List<String> wovenAuthorityIds,
            List<CounselCitationInput> counselSuppliedCitations
    ) {}

    public record WeavePrecedentsApplyResponse(
            DocumentBlock updatedBlock,
            DraftVerificationReport verificationReport,
            DraftHealthReportDTO healthReport,
            int version,
            String renderedMarkdown
    ) {}
}
