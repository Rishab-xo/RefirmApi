package com.app.refirm.upload.validation;

/**
 * Immutable context passed through each {@link FileValidator} stage.
 */
public record UploadedObjectContext(
        String stagingKey,
        String claimedFilename,
        String claimedContentType,
        long expectedContentLength,
        long actualContentLength,
        String actualContentType,
        byte[] bytes
) {}
