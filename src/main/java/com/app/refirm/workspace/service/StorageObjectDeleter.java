package com.app.refirm.workspace.service;

/**
 * Abstraction for deleting stored raw document blobs (e.g., Cloudflare R2 / MinIO)
 * only after reference-count verification confirms no other document record shares the key.
 */
@FunctionalInterface
public interface StorageObjectDeleter {

    /**
     * Permanently deletes the object at the given storage key.
     *
     * @param storageObjectKey Object key in R2 / MinIO storage
     */
    void deleteObject(String storageObjectKey);
}
