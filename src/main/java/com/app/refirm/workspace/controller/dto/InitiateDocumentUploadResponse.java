package com.app.refirm.workspace.controller.dto;

import java.util.Map;
import java.util.UUID;

/**
 * Response returned when initiating a direct-to-S3 user document upload.
 */
public record InitiateDocumentUploadResponse(
        UUID documentId,
        String uploadUrl,
        String storageKey,
        long expiresInSeconds,
        Map<String, String> requiredHeaders
) {}
