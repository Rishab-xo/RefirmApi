package com.app.refirm.workspace.service;

import java.time.Duration;
import java.util.Map;

/**
 * Storage port for private, tenant-isolated workspace documents in Cloudflare R2.
 */
public interface WorkspaceStoragePort {

    record PresignedUpload(
            String uploadUrl,
            Map<String, String> requiredHeaders,
            long expiresInSeconds
    ) {}

    record StoredObjectHead(
            long contentLengthBytes,
            String contentType
    ) {}

    boolean isConfigured();

    PresignedUpload generatePresignedPutUrl(
            String key,
            String contentType,
            long contentLength,
            Duration expiry
    );

    StoredObjectHead headObject(String key);

    byte[] downloadBytes(String key);

    void deleteObject(String key);

    default void putObjectBytes(String key, String contentType, byte[] bytes) {
        throw new UnsupportedOperationException("putObjectBytes is not implemented by this WorkspaceStoragePort");
    }
}
