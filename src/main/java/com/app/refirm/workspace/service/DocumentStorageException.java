package com.app.refirm.workspace.service;

/**
 * Storage-abstraction exception shielding callers from provider-specific SDK exceptions.
 * Extends {@link IllegalStateException} to preserve existing service/test error contracts.
 */
public class DocumentStorageException extends IllegalStateException {

    public DocumentStorageException(String message) {
        super(message);
    }

    public DocumentStorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
