package com.app.refirm.workspace.service;

import java.time.Duration;
import java.util.Map;

/**
 * Storage port for private, tenant-isolated user and workspace documents.
 */
public interface WorkspaceStoragePort {

    record PresignedUpload(
            String uploadUrl,
            Map<String, String> requiredHeaders,
            long expiresInSeconds
    ) {}

    record PresignedDownload(
            String downloadUrl,
            long expiresInSeconds
    ) {}

    record StoredObjectHead(
            long contentLengthBytes,
            String contentType,
            String eTag
    ) {
        public StoredObjectHead(long contentLengthBytes, String contentType) {
            this(contentLengthBytes, contentType, null);
        }
    }

    boolean isConfigured();

    default String bucketName() {
        return "";
    }

    PresignedUpload generatePresignedPutUrl(
            String key,
            String contentType,
            long contentLength,
            Duration expiry
    );

    default PresignedDownload generatePresignedGetUrl(String key, Duration expiry) {
        throw new UnsupportedOperationException("Presigned GET URL generation is not supported by this storage adapter.");
    }

    default PresignedDownload generatePresignedGetUrl(
            String key,
            String downloadFileName,
            String contentType,
            Duration expiry
    ) {
        return generatePresignedGetUrl(key, expiry);
    }

    default boolean exists(String key) {
        try {
            headObject(key);
            return true;
        } catch (StorageObjectNotFoundException e) {
            return false;
        }
    }

    StoredObjectHead headObject(String key);

    byte[] downloadBytes(String key);

    void deleteObject(String key);

    default void copyObject(String sourceKey, String destinationKey) {
        throw new UnsupportedOperationException("copyObject is not implemented by this WorkspaceStoragePort");
    }

    default void putObjectBytes(String key, String contentType, byte[] bytes) {
        throw new UnsupportedOperationException("putObjectBytes is not implemented by this WorkspaceStoragePort");
    }
}
