package com.app.refirm.upload.model;

import java.util.UUID;

/**
 * Result returned after a staged object has been validated and promoted to permanent S3.
 */
public record UploadResult(
        UUID uploadSessionId,
        String permanentObjectKey,
        long contentLength,
        String contentType,
        String eTag,
        String sha256Hash
) {
    public UploadResult(
            UUID uploadSessionId,
            String permanentObjectKey,
            long contentLength,
            String contentType,
            String eTag
    ) {
        this(uploadSessionId, permanentObjectKey, contentLength, contentType, eTag, null);
    }
}
