package com.app.refirm.templates.domain;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Canonical editor-agnostic structured block contract for Refirm Drafts.
 * Preserves {@code rawContent} (including inline {@code {{FACT:key}}} placeholders)
 * separately from {@code resolvedContent} so particular updates never wipe advocate edits.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DocumentBlock(
        String blockId,
        BlockType type,
        BlockRole role,
        String aiBlockKey,
        String title,
        BlockAlign align,
        boolean locked,
        BlockStatus status,
        String rawContent,
        String resolvedContent,
        List<String> citationsUsed,
        List<BlockProvenanceRef> provenanceRefs,
        Map<String, Object> meta
) {
    public enum BlockType {
        CAUSE_TITLE,
        PARTY_BLOCK,
        SUBJECT_TITLE,
        HEADING,
        PARAGRAPH,
        TABLE,
        AI_SECTION,
        VERIFICATION,
        AFFIDAVIT,
        SIGNATURE
    }

    public enum BlockRole {
        HEADER,
        PARTIES,
        AI_BODY,
        BOILERPLATE,
        CLOSING
    }

    public enum BlockAlign {
        LEFT,
        CENTER,
        RIGHT,
        JUSTIFY
    }

    public enum BlockStatus {
        STATIC,
        PENDING_AI,
        POPULATING,
        READY,
        FAILED
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record BlockProvenanceRef(
            UUID documentId,
            String fileName,
            Integer pageNumber
    ) {
        public BlockProvenanceRef {
            pageNumber = (pageNumber != null && pageNumber >= 1) ? pageNumber : null;
        }
    }

    public DocumentBlock {
        type = type != null ? type : BlockType.PARAGRAPH;
        role = role != null ? role : BlockRole.BOILERPLATE;
        align = align != null ? align : BlockAlign.LEFT;
        status = status != null ? status : BlockStatus.STATIC;
        rawContent = rawContent != null ? rawContent : "";
        resolvedContent = resolvedContent != null ? resolvedContent : rawContent;
        citationsUsed = citationsUsed != null ? Collections.unmodifiableList(citationsUsed) : Collections.emptyList();
        provenanceRefs = provenanceRefs != null ? Collections.unmodifiableList(provenanceRefs) : Collections.emptyList();
        meta = meta != null ? Collections.unmodifiableMap(meta) : Collections.emptyMap();
    }

    public DocumentBlock withResolvedContent(String newResolvedContent) {
        return new DocumentBlock(
                blockId, type, role, aiBlockKey, title, align, locked, status,
                rawContent, newResolvedContent, citationsUsed, provenanceRefs, meta
        );
    }

    public DocumentBlock withAiUpdate(
            String newRawAndResolved,
            BlockStatus newStatus,
            boolean newLocked,
            List<String> newCitations,
            List<BlockProvenanceRef> newProvenance
    ) {
        return new DocumentBlock(
                blockId,
                type,
                role,
                aiBlockKey,
                title,
                align,
                newLocked,
                newStatus != null ? newStatus : status,
                newRawAndResolved,
                newRawAndResolved,
                newCitations != null ? newCitations : citationsUsed,
                newProvenance != null ? newProvenance : provenanceRefs,
                meta
        );
    }

    public DocumentBlock withManualEdit(String newRawContent, String newResolvedContent, boolean newLocked) {
        BlockStatus nextStatus = type == BlockType.AI_SECTION
                ? (newRawContent != null && !newRawContent.isBlank() ? BlockStatus.READY : BlockStatus.PENDING_AI)
                : status;
        return new DocumentBlock(
                blockId, type, role, aiBlockKey, title, align, newLocked, nextStatus,
                newRawContent, newResolvedContent, citationsUsed, provenanceRefs, meta
        );
    }

    public DocumentBlock withCitations(List<String> newCitations, String newContent) {
        return new DocumentBlock(
                blockId, type, role, aiBlockKey, title, align, locked, status,
                newContent, newContent, newCitations, provenanceRefs, meta
        );
    }
}
