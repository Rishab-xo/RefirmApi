package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.ContextNoteCategory;

public record UpdateContextNoteRequest(
        ContextNoteCategory category,
        String content,
        Boolean pinnedToDrafting
) {}
