package com.app.refirm.upload.service;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.exception.UploadSessionNotFoundException;
import com.app.refirm.upload.exception.UploadStateException;
import com.app.refirm.upload.exception.UploadValidationException;
import com.app.refirm.upload.model.ConfirmUploadCommand;
import com.app.refirm.upload.model.InitiateUploadCommand;
import com.app.refirm.upload.model.UploadInitiationResult;
import com.app.refirm.upload.model.UploadResult;
import com.app.refirm.upload.model.UploadSessionStatus;
import com.app.refirm.upload.policy.UploadPolicy;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.upload.validation.UploadValidationPipeline;
import com.app.refirm.upload.validation.UploadedObjectContext;
import com.app.refirm.upload.validation.ValidationErrorCode;
import com.app.refirm.upload.validation.ValidationResult;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.DocumentUploadPolicy;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Default implementation of {@link UniversalUploadService}.
 * <p>
 * Coordinates staged S3 upload initiation, actual S3 object inspection, modular validation,
 * server-side {@code CopyObject} promotion, idempotent confirmation, and best-effort staging cleanup.
 */
@Service
public class DefaultUniversalUploadService implements UniversalUploadService {

    private static final Logger log = LoggerFactory.getLogger(DefaultUniversalUploadService.class);

    private final UploadSessionRepository sessionRepository;
    private final WorkspaceStoragePort storagePort;
    private final UploadPolicy uploadPolicy;
    private final UploadValidationPipeline validationPipeline;
    private final TransactionOperations transactionOperations;

    @Autowired
    public DefaultUniversalUploadService(
            UploadSessionRepository sessionRepository,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            UploadPolicy uploadPolicy,
            UploadValidationPipeline validationPipeline,
            @Autowired(required = false) TransactionOperations transactionOperations
    ) {
        this.sessionRepository = sessionRepository;
        this.storagePort = storagePort;
        this.uploadPolicy = uploadPolicy;
        this.validationPipeline = validationPipeline;
        this.transactionOperations = transactionOperations;
    }

    @Override
    public UploadInitiationResult initiate(InitiateUploadCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("InitiateUploadCommand must not be null");
        }
        String clerkUserId = requireClerkUserId(command.clerkUserId());
        requireStorageConfigured();

        DocumentUploadPolicy.ValidatedMetadata validated = uploadPolicy.validateInitiation(
                command.fileName(),
                command.contentType(),
                command.contentLengthBytes()
        );

        UUID sessionId = UUID.randomUUID();
        String stagingKey = DocumentStorageKeys.stagingRawKey(clerkUserId, sessionId);
        Instant now = Instant.now();
        Instant expiresAt = now.plus(uploadPolicy.sessionExpiry());

        UploadSession session = new UploadSession();
        session.setUploadSessionId(sessionId);
        session.setClerkUserId(clerkUserId);
        session.setOriginalFilename(validated.fileName());
        session.setContentType(validated.mimeType());
        session.setExpectedContentLength(validated.fileSizeBytes());
        session.setStagingKey(stagingKey);
        session.setStatus(UploadSessionStatus.INITIATED);
        session.setCreatedAt(now);
        session.setUpdatedAt(now);
        session.setExpiresAt(expiresAt);

        executeInTransaction(() -> sessionRepository.save(session));

        log.info("Upload session created: uploadSessionId={}, userId={}, contentType={}, expectedSize={}, status={}",
                sessionId, clerkUserId, validated.mimeType(), validated.fileSizeBytes(), UploadSessionStatus.INITIATED);

        return presignStagingUpload(session);
    }

    @Override
    public UploadInitiationResult generateUploadUrl(String clerkUserId, UUID uploadSessionId) {
        String cleanUserId = requireClerkUserId(clerkUserId);
        requireStorageConfigured();
        UploadSession session = requireOwnedSession(cleanUserId, uploadSessionId);

        if (session.getStatus() != UploadSessionStatus.INITIATED) {
            throw new UploadStateException("Cannot generate upload URL for session in status: " + session.getStatus());
        }
        if (isExpired(session)) {
            markExpiredAndCleanup(session);
            throw new UploadStateException("Upload session has expired: " + uploadSessionId);
        }

        return presignStagingUpload(session);
    }

    @Override
    public UploadResult confirmUpload(ConfirmUploadCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("ConfirmUploadCommand must not be null");
        }
        String clerkUserId = requireClerkUserId(command.clerkUserId());
        requireStorageConfigured();
        String permanentKey = validatePermanentDestinationKey(command.permanentKey());

        UploadSession session = requireOwnedSession(clerkUserId, command.uploadSessionId());

        if (session.getStatus() == UploadSessionStatus.PROMOTED) {
            if (!permanentKey.equals(session.getPermanentKey())) {
                throw new UploadStateException("Upload session already promoted to a different destination key.");
            }
            return buildPromotedResult(session);
        }

        if (session.getStatus() != UploadSessionStatus.INITIATED) {
            throw new UploadStateException("Cannot confirm upload session in status: " + session.getStatus());
        }

        if (isExpired(session)) {
            markExpiredAndCleanup(session);
            throw new UploadStateException("Upload session has expired: " + session.getUploadSessionId());
        }

        WorkspaceStoragePort.StoredObjectHead head = storagePort.headObject(session.getStagingKey());
        long actualLength = head.contentLengthBytes();
        String actualContentType = resolveEffectiveContentType(head.contentType(), session.getContentType());

        log.info("Staging upload confirmed: uploadSessionId={}, userId={}, actualSize={}, actualContentType={}",
                session.getUploadSessionId(), clerkUserId, actualLength, actualContentType);

        ValidationResult preCheck = preCheckObjectMetadata(session, actualLength);
        if (!preCheck.valid()) {
            return rejectUpload(session, preCheck);
        }

        log.info("Validation started: uploadSessionId={}, userId={}, fileType={}, size={}",
                session.getUploadSessionId(), clerkUserId, session.getContentType(), actualLength);

        byte[] bytes = storagePort.downloadBytes(session.getStagingKey());
        UploadedObjectContext context = new UploadedObjectContext(
                session.getStagingKey(),
                session.getOriginalFilename(),
                session.getContentType(),
                session.getExpectedContentLength(),
                actualLength,
                head.contentType(),
                bytes
        );

        ValidationResult validationResult = validationPipeline.validate(context);
        if (!validationResult.valid()) {
            return rejectUpload(session, validationResult);
        }

        String sha256Hash = computeSha256Hex(bytes);

        log.info("Promotion started: uploadSessionId={}, userId={}, permanentKey={}",
                session.getUploadSessionId(), clerkUserId, permanentKey);

        try {
            storagePort.copyObject(session.getStagingKey(), permanentKey);
        } catch (RuntimeException e) {
            log.error("Promotion failed: uploadSessionId={}, userId={}, permanentKey={}, reason={}",
                    session.getUploadSessionId(), clerkUserId, permanentKey, e.getMessage());
            session.setStatus(UploadSessionStatus.FAILED);
            executeInTransaction(() -> sessionRepository.save(session));
            throw e;
        }

        session.setStatus(UploadSessionStatus.PROMOTED);
        session.setPermanentKey(permanentKey);
        session.setActualContentLength(actualLength);
        session.setActualContentType(actualContentType);
        session.setETag(head.eTag());
        session.setSha256Hash(sha256Hash);

        boolean cleanupFailed = !deleteStagingBestEffort(session);
        session.setStagingCleanupPending(cleanupFailed);
        executeInTransaction(() -> sessionRepository.save(session));

        log.info("Promotion succeeded: uploadSessionId={}, userId={}, permanentKey={}, size={}, status={}",
                session.getUploadSessionId(), clerkUserId, permanentKey, actualLength, UploadSessionStatus.PROMOTED);

        return buildPromotedResult(session);
    }

    @Override
    public void cancelUpload(String clerkUserId, UUID uploadSessionId) {
        String cleanUserId = requireClerkUserId(clerkUserId);
        UploadSession session = requireOwnedSession(cleanUserId, uploadSessionId);

        if (session.getStatus() == UploadSessionStatus.PROMOTED) {
            throw new UploadStateException("Cannot cancel an already promoted upload session.");
        }
        if (session.getStatus() == UploadSessionStatus.CANCELLED) {
            return;
        }

        boolean cleanupFailed = false;
        if (storagePort != null && storagePort.isConfigured()) {
            cleanupFailed = !deleteStagingBestEffort(session);
        }
        session.setStatus(UploadSessionStatus.CANCELLED);
        session.setStagingCleanupPending(cleanupFailed);
        executeInTransaction(() -> sessionRepository.save(session));
    }

    @Override
    public Optional<UploadSession> getSession(String clerkUserId, UUID uploadSessionId) {
        if (clerkUserId == null || clerkUserId.isBlank() || uploadSessionId == null) {
            return Optional.empty();
        }
        return sessionRepository.findByUploadSessionIdAndClerkUserId(uploadSessionId, clerkUserId.trim());
    }

    private UploadInitiationResult presignStagingUpload(UploadSession session) {
        WorkspaceStoragePort.PresignedUpload presigned = storagePort.generatePresignedPutUrl(
                session.getStagingKey(),
                session.getContentType(),
                session.getExpectedContentLength(),
                uploadPolicy.presignExpiry()
        );
        return new UploadInitiationResult(
                session.getUploadSessionId(),
                session.getStagingKey(),
                presigned.uploadUrl(),
                presigned.requiredHeaders(),
                presigned.expiresInSeconds(),
                session.getExpiresAt()
        );
    }

    private ValidationResult preCheckObjectMetadata(UploadSession session, long actualLength) {
        if (actualLength <= 0L) {
            return ValidationResult.reject(ValidationErrorCode.EMPTY_FILE, "Uploaded file is empty (0 bytes).");
        }
        long maxBytes = uploadPolicy.maxFileSizeBytes();
        if (actualLength > maxBytes) {
            return ValidationResult.reject(
                    ValidationErrorCode.FILE_TOO_LARGE,
                    "Uploaded file exceeds maximum allowed size of " + maxBytes + " bytes."
            );
        }
        if (session.getExpectedContentLength() > 0L && actualLength != session.getExpectedContentLength()) {
            return ValidationResult.reject(
                    ValidationErrorCode.SIZE_MISMATCH,
                    "Uploaded object size does not match expected upload size."
            );
        }
        return ValidationResult.ok();
    }

    private UploadResult rejectUpload(UploadSession session, ValidationResult validationResult) {
        log.warn("Validation rejected: uploadSessionId={}, userId={}, errorCode={}, status={}",
                session.getUploadSessionId(), session.getClerkUserId(),
                validationResult.errorCode(), UploadSessionStatus.REJECTED);

        boolean cleanupFailed = !deleteStagingBestEffort(session);
        session.setStatus(UploadSessionStatus.REJECTED);
        session.setRejectionCode(validationResult.errorCode().name());
        session.setRejectionMessage(truncateMessage(validationResult.message()));
        session.setStagingCleanupPending(cleanupFailed);
        executeInTransaction(() -> sessionRepository.save(session));

        throw new UploadValidationException(validationResult.errorCode(), validationResult.message());
    }

    private void markExpiredAndCleanup(UploadSession session) {
        boolean cleanupFailed = !deleteStagingBestEffort(session);
        session.setStatus(UploadSessionStatus.EXPIRED);
        session.setStagingCleanupPending(cleanupFailed);
        executeInTransaction(() -> sessionRepository.save(session));
    }

    private boolean deleteStagingBestEffort(UploadSession session) {
        try {
            storagePort.deleteObject(session.getStagingKey());
            return true;
        } catch (StorageObjectNotFoundException missing) {
            return true;
        } catch (Exception e) {
            log.warn("Staging cleanup failed: uploadSessionId={}, userId={}, stagingKey={}, reason={}",
                    session.getUploadSessionId(), session.getClerkUserId(), session.getStagingKey(), e.getMessage());
            return false;
        }
    }

    private UploadSession requireOwnedSession(String clerkUserId, UUID uploadSessionId) {
        if (uploadSessionId == null) {
            throw new IllegalArgumentException("uploadSessionId must not be null");
        }
        return sessionRepository.findByUploadSessionIdAndClerkUserId(uploadSessionId, clerkUserId)
                .orElseThrow(() -> new UploadSessionNotFoundException("Upload session not found: " + uploadSessionId));
    }

    private String validatePermanentDestinationKey(String permanentKey) {
        if (permanentKey == null || permanentKey.isBlank()) {
            throw new IllegalArgumentException("permanentKey must not be blank");
        }
        String trimmed = permanentKey.trim();
        if (!DocumentStorageKeys.isValidStorageKey(trimmed) || DocumentStorageKeys.isStagingRawKey(trimmed)) {
            throw new IllegalArgumentException("Invalid permanent destination storage key");
        }
        return trimmed;
    }

    private String requireClerkUserId(String clerkUserId) {
        if (clerkUserId == null || clerkUserId.isBlank()) {
            throw new IllegalArgumentException("clerkUserId must not be blank");
        }
        return clerkUserId.trim();
    }

    private void requireStorageConfigured() {
        if (storagePort == null || !storagePort.isConfigured()) {
            throw new DocumentStorageException("Private S3 workspace storage is not configured.");
        }
    }

    private boolean isExpired(UploadSession session) {
        return session.getExpiresAt() != null && session.getExpiresAt().isBefore(Instant.now());
    }

    private String resolveEffectiveContentType(String headContentType, String sessionContentType) {
        if (headContentType != null && !headContentType.isBlank()) {
            return headContentType.trim();
        }
        return sessionContentType;
    }

    private UploadResult buildPromotedResult(UploadSession session) {
        long size = session.getActualContentLength() != null
                ? session.getActualContentLength()
                : session.getExpectedContentLength();
        String contentType = session.getActualContentType() != null
                ? session.getActualContentType()
                : session.getContentType();
        return new UploadResult(
                session.getUploadSessionId(),
                session.getPermanentKey(),
                size,
                contentType,
                session.getETag(),
                session.getSha256Hash()
        );
    }

    private static String computeSha256Hex(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private String truncateMessage(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 500 ? message : message.substring(0, 500);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }
}
