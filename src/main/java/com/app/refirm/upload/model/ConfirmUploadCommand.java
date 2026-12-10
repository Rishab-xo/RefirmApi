package com.app.refirm.upload.model;

import java.util.UUID;

/**
 * Command to confirm a completed staging upload, validate the actual S3 object,
 * and promote it to the feature-supplied permanent key.
 */
public record ConfirmUploadCommand(
        String clerkUserId,
        UUID uploadSessionId,
        String permanentKey
) {}
