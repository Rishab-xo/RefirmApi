package com.app.refirm.upload.exception;

/**
 * Thrown when an upload session does not exist or does not belong to the authenticated user.
 */
public class UploadSessionNotFoundException extends RuntimeException {

    public UploadSessionNotFoundException(String message) {
        super(message);
    }
}
