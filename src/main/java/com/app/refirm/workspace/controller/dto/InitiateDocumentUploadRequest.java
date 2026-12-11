package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.DocumentType;

import java.util.UUID;

/**
 * Request body for initiating a direct-to-S3 user document upload.
 * {@code workspaceId} is optional (null creates an independent user document).
 */
public record InitiateDocumentUploadRequest(
        String fileName,
        String mimeType,
        Long fileSizeBytes,
        UUID workspaceId,
        DocumentType documentType
) {}
