package com.app.refirm.templates.controller.dto;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;

import java.util.List;

/**
 * Full-document TipTap block-array synchronization payload for PUT .../drafts/{draftId}/blocks.
 */
public record ReplaceDocumentBlocksRequest(
        List<DocumentBlock> blocks,
        String title,
        CourtFormatProfile courtFormatProfile
) {}
