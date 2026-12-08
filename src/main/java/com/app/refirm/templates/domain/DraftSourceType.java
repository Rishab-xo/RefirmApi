package com.app.refirm.templates.domain;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

public enum DraftSourceType {
    TEMPLATE,
    BLANK,
    IMPORTED_DOCX,
    CUSTOM_AI;

    @JsonCreator
    public static DraftSourceType fromStringSafe(String value) {
        if (value == null || value.isBlank()) {
            return TEMPLATE;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (norm) {
            case "IMPORTED_DOCX", "DOCX_IMPORT", "DOCX" -> IMPORTED_DOCX;
            case "BLANK" -> BLANK;
            case "CUSTOM_AI" -> CUSTOM_AI;
            case "TEMPLATE" -> TEMPLATE;
            default -> throw new IllegalArgumentException("Unsupported DraftSourceType: " + value);
        };
    }
}
