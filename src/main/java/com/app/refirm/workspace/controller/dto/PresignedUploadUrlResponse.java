package com.app.refirm.workspace.controller.dto;

import java.util.Map;
import java.util.UUID;

/**
 * Response returned when initializing an asynchronous R2 document upload.
 */
public record PresignedUploadUrlResponse(
        UUID documentId,
        String uploadUrl,
        String storageObjectKey,
        long expiresInSeconds,
        Map<String, String> requiredHeaders
) {}
