package com.app.refirm.upload.model;

/**
 * Command to initiate a staged universal upload session.
 */
public record InitiateUploadCommand(
        String clerkUserId,
        String fileName,
        String contentType,
        Long contentLengthBytes
) {}
