package com.app.refirm.templates.controller.dto;

import com.app.refirm.templates.domain.DraftBlockCommandType;

/**
 * Request payload for surgical AI transformations on a single DocumentBlock.
 * Preview-by-default ({@code applyImmediately == false}) unless explicitly requested.
 */
public record BlockCommandRequest(
        DraftBlockCommandType command,
        String instruction,
        String selectedText,
        Boolean applyImmediately
) {
    public boolean shouldApplyImmediately() {
        return Boolean.TRUE.equals(applyImmediately);
    }
}
