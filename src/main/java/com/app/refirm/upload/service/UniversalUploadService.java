package com.app.refirm.upload.service;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.model.ConfirmUploadCommand;
import com.app.refirm.upload.model.InitiateUploadCommand;
import com.app.refirm.upload.model.UploadInitiationResult;
import com.app.refirm.upload.model.UploadResult;

import java.util.Optional;
import java.util.UUID;

/**
 * Standard infrastructure service for user-uploaded files entering permanent S3 storage.
 * <p>
 * New user-upload features should use {@code UniversalUploadService} rather than implementing
 * direct S3 upload, validation, staging, or promotion logic.
 * <p>
 * {@code UniversalUploadService} validates the uploaded file for storage acceptance only.
 * Feature-specific processing such as OCR, text extraction, embeddings, OKF, and business
 * validation remains outside this service.
 */
public interface UniversalUploadService {

    /**
     * Initiates an upload session and returns a constrained presigned PUT URL targeting
     * {@code staging/{clerkUserId}/{uploadSessionId}/raw}.
     */
    UploadInitiationResult initiate(InitiateUploadCommand command);

    /**
     * Generates a fresh constrained presigned PUT URL for an active {@code INITIATED} session.
     */
    UploadInitiationResult generateUploadUrl(String clerkUserId, UUID uploadSessionId);

    /**
     * Inspects the actual staged S3 object, runs the modular file validation pipeline,
     * and either promotes it to {@code command.permanentKey()} via server-side CopyObject
     * or rejects it and deletes the staging object.
     */
    UploadResult confirmUpload(ConfirmUploadCommand command);

    /**
     * Cancels an active upload session and performs best-effort deletion of the staging object.
     */
    void cancelUpload(String clerkUserId, UUID uploadSessionId);

    /**
     * Retrieves an upload session owned by the given user.
     */
    Optional<UploadSession> getSession(String clerkUserId, UUID uploadSessionId);
}
