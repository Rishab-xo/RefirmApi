package com.app.refirm.templates.controller.dto;

import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DraftSourceType;

import java.util.Map;

/**
 * Payload to initialize a new versioned draft from an OKF template or as a Blank A4 document.
 */
public record InitializeDraftRequest(
        String templateId,
        Map<String, String> userProvidedOverrides,
        DraftSourceType sourceType,
        String title,
        CourtFormatProfile courtFormatProfile
) {
    public InitializeDraftRequest(String templateId, Map<String, String> userProvidedOverrides) {
        this(templateId, userProvidedOverrides, DraftSourceType.TEMPLATE, null, null);
    }
}
