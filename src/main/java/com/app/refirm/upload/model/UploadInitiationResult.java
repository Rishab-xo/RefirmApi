package com.app.refirm.upload.model;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * Result returned when initiating or refreshing a staged upload session.
 */
public record UploadInitiationResult(
        UUID uploadSessionId,
        String stagingKey,
        String uploadUrl,
        Map<String, String> requiredHeaders,
        long expiresInSeconds,
        Instant expiresAt
) {}
