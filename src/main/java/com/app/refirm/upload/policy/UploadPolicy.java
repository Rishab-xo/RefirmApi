package com.app.refirm.upload.policy;

import com.app.refirm.workspace.service.DocumentUploadPolicy;

import java.time.Duration;

/**
 * Policy abstraction governing upload size limits, allowed types, presigned URL TTL,
 * and upload session expiry for {@code UniversalUploadService}.
 */
public interface UploadPolicy {

    long maxFileSizeBytes();

    Duration presignExpiry();

    Duration sessionExpiry();

    DocumentUploadPolicy.ValidatedMetadata validateInitiation(
            String fileName,
            String contentType,
            Long contentLengthBytes
    );
}
