package com.app.refirm.workspace.service;

/**
 * Thrown when an expected object is missing in private object storage (e.g. HTTP 404 / NoSuchKey).
 */
public class StorageObjectNotFoundException extends DocumentStorageException {

    public StorageObjectNotFoundException(String message) {
        super(message);
    }

    public StorageObjectNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
