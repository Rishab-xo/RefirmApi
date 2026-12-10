package com.app.refirm.upload.exception;

/**
 * Thrown when an upload session is in an invalid or expired state for the requested transition.
 */
public class UploadStateException extends RuntimeException {

    public UploadStateException(String message) {
        super(message);
    }
}
