package com.app.refirm.templates.domain;

import com.fasterxml.jackson.annotation.JsonCreator;

import java.util.Locale;

public enum CourtFormatProfile {
    SC_A4,
    HC_A4,
    HC_LEGAL,
    DISTRICT_STANDARD,
    LEGAL_NOTICE;

    @JsonCreator
    public static CourtFormatProfile fromStringSafe(String value) {
        if (value == null || value.isBlank()) {
            return DISTRICT_STANDARD;
        }
        String norm = value.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        return switch (norm) {
            case "SC_A4", "SUPREME_COURT_AOR", "SUPREME_COURT" -> SC_A4;
            case "HC_A4", "HIGH_COURT" -> HC_A4;
            case "HC_LEGAL", "HIGH_COURT_LEGAL" -> HC_LEGAL;
            case "LEGAL_NOTICE", "NOTICE" -> LEGAL_NOTICE;
            case "DISTRICT_STANDARD", "DISTRICT" -> DISTRICT_STANDARD;
            default -> throw new IllegalArgumentException("Unsupported CourtFormatProfile: " + value);
        };
    }
}
