package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.DocumentType;

/**
 * Request body for generating a browser-direct R2 presigned PUT URL.
 */
public record CreateUploadUrlRequest(
        String fileName,
        String contentType,
        Long fileSizeBytes,
        DocumentType documentType
) {}
