package com.app.refirm.workspace.controller.dto;

import java.util.UUID;

/**
 * Short-lived S3 presigned GET download response for an authenticated user document.
 */
public record DocumentDownloadUrlResponse(
        UUID documentId,
        String downloadUrl,
        long expiresInSeconds,
        String fileName
) {}
