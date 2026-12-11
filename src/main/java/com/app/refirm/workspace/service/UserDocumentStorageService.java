package com.app.refirm.workspace.service;

import com.app.refirm.upload.model.ConfirmUploadCommand;
import com.app.refirm.upload.model.InitiateUploadCommand;
import com.app.refirm.upload.model.UploadInitiationResult;
import com.app.refirm.upload.model.UploadResult;
import com.app.refirm.upload.service.UniversalUploadService;
import com.app.refirm.workspace.controller.dto.DocumentDownloadUrlResponse;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Coordinates authenticated user-document upload initiation and S3 verification/confirmation.
 * Stores original bytes at {@code users/{clerkUserId}/documents/{documentId}/original} in AWS S3
 * and persists metadata, ownership, and optional Matter ({@code workspaceId}) association in PostgreSQL.
 */
@Service
public class UserDocumentStorageService {

    private static final Logger log = LoggerFactory.getLogger(UserDocumentStorageService.class);

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceStoragePort storagePort;
    private final WorkspaceAsyncIngestionService asyncIngestionService;
    private final UniversalUploadService universalUploadService;
    private final DocumentContentDeduplicationService deduplicationService;
    private final TransactionOperations transactionOperations;
    private final long presignExpirySeconds;
    private final long maxFileSizeBytes;

    @Autowired
    public UserDocumentStorageService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            @Autowired(required = false) WorkspaceAsyncIngestionService asyncIngestionService,
            @Autowired(required = false) UniversalUploadService universalUploadService,
            @Autowired(required = false) DocumentContentDeduplicationService deduplicationService,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Value("${app.storage.document.presign-expiry-seconds:900}") long presignExpirySeconds,
            @Value("${refirm.ingestion.max-file-size-bytes:78643200}") long maxFileSizeBytes
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.storagePort = storagePort;
        this.asyncIngestionService = asyncIngestionService;
        this.universalUploadService = universalUploadService;
        this.deduplicationService = deduplicationService != null
                ? deduplicationService
                : new DocumentContentDeduplicationService(documentRepository, storagePort);
        this.transactionOperations = transactionOperations;
        this.presignExpirySeconds = presignExpirySeconds > 0 ? presignExpirySeconds : 900L;
        this.maxFileSizeBytes = maxFileSizeBytes > 0 ? maxFileSizeBytes : 78_643_200L;
    }

    public UserDocumentStorageService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceStoragePort storagePort,
            WorkspaceAsyncIngestionService asyncIngestionService,
            UniversalUploadService universalUploadService,
            TransactionOperations transactionOperations,
            long presignExpirySeconds,
            long maxFileSizeBytes
    ) {
        this(workspaceRepository, documentRepository, storagePort, asyncIngestionService, universalUploadService,
                null, transactionOperations, presignExpirySeconds, maxFileSizeBytes);
    }

    public UserDocumentStorageService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceStoragePort storagePort,
            WorkspaceAsyncIngestionService asyncIngestionService,
            TransactionOperations transactionOperations,
            long presignExpirySeconds,
            long maxFileSizeBytes
    ) {
        this(workspaceRepository, documentRepository, storagePort, asyncIngestionService, null,
                null, transactionOperations, presignExpirySeconds, maxFileSizeBytes);
    }

    /**
     * Initiates a direct-to-S3 user document upload: validates metadata and optional Matter ownership,
     * creates a {@link WorkspaceDocument} in {@code UPLOADING} status, and returns a short-lived presigned PUT URL.
     */
    public InitiateDocumentUploadResponse initiateUpload(
            String clerkUserId,
            InitiateDocumentUploadRequest request
    ) {
        requireClerkUserId(clerkUserId);
        requireStorageConfigured();

        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Upload initiation request body is required");
        }

        DocumentUploadPolicy.ValidatedMetadata validated = DocumentUploadPolicy.validateInitiation(
                request.fileName(),
                request.mimeType(),
                request.fileSizeBytes(),
                maxFileSizeBytes
        );

        UUID workspaceId = request.workspaceId();
        UUID documentId = UUID.randomUUID();
        String permanentStorageKey = DocumentStorageKeys.userDocumentOriginalKey(clerkUserId, documentId);
        DocumentType effectiveType = request.documentType() != null
                ? request.documentType()
                : DocumentType.EVIDENCE_OTHER;

        if (workspaceId != null) {
            executeInTransaction(() -> {
                workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + workspaceId));
                return null;
            });
        }

        if (universalUploadService != null) {
            UploadInitiationResult initResult;
            try {
                initResult = universalUploadService.initiate(new InitiateUploadCommand(
                        clerkUserId,
                        request.fileName(),
                        request.mimeType(),
                        request.fileSizeBytes()
                ));
            } catch (DocumentStorageException e) {
                log.error("Failed to initiate staged upload for document {}: {}", documentId, e.getMessage());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to initiate upload to S3 storage");
            }

            try {
                executeInTransaction(() -> {
                    Instant now = Instant.now();
                    WorkspaceDocument doc = new WorkspaceDocument();
                    doc.setDocumentId(documentId);
                    doc.setWorkspaceId(workspaceId);
                    doc.setClerkUserId(clerkUserId);
                    doc.setFileName(validated.fileName());
                    doc.setMimeType(validated.mimeType());
                    doc.setFileSizeBytes(validated.fileSizeBytes());
                    doc.setDocumentType(effectiveType);
                    doc.setStorageBucket(storagePort.bucketName());
                    doc.setStorageObjectKey(permanentStorageKey);
                    doc.setUploadSessionId(initResult.uploadSessionId());
                    doc.setIngestionStatus(IngestionStatus.UPLOADING);
                    doc.setIncludedInCaseContext(false);
                    doc.setOkfManifest(DocumentOkfManifest.empty());
                    doc.setCreatedAt(now);
                    doc.setUpdatedAt(now);
                    return documentRepository.save(doc);
                });
            } catch (RuntimeException e) {
                cancelStagedUploadQuietly(clerkUserId, initResult.uploadSessionId());
                throw e;
            }

            log.info("User document upload initiated via staging: documentId={}, uploadSessionId={}, userId={}",
                    documentId, initResult.uploadSessionId(), clerkUserId);

            return new InitiateDocumentUploadResponse(
                    documentId,
                    initResult.uploadUrl(),
                    initResult.stagingKey(),
                    initResult.expiresInSeconds(),
                    initResult.requiredHeaders()
            );
        }

        executeInTransaction(() -> {
            Instant now = Instant.now();
            WorkspaceDocument doc = new WorkspaceDocument();
            doc.setDocumentId(documentId);
            doc.setWorkspaceId(workspaceId);
            doc.setClerkUserId(clerkUserId);
            doc.setFileName(validated.fileName());
            doc.setMimeType(validated.mimeType());
            doc.setFileSizeBytes(validated.fileSizeBytes());
            doc.setDocumentType(effectiveType);
            doc.setStorageBucket(storagePort.bucketName());
            doc.setStorageObjectKey(permanentStorageKey);
            doc.setIngestionStatus(IngestionStatus.UPLOADING);
            doc.setIncludedInCaseContext(false);
            doc.setOkfManifest(DocumentOkfManifest.empty());
            doc.setCreatedAt(now);
            doc.setUpdatedAt(now);
            documentRepository.save(doc);
            return doc;
        });

        WorkspaceStoragePort.PresignedUpload presigned;
        try {
            presigned = storagePort.generatePresignedPutUrl(
                    permanentStorageKey,
                    validated.mimeType(),
                    validated.fileSizeBytes(),
                    Duration.ofSeconds(presignExpirySeconds)
            );
        } catch (DocumentStorageException e) {
            log.error("Failed to generate presigned PUT URL for document {}: {}", documentId, e.getMessage());
            markUploadInitiationFailed(documentId);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to initiate upload to S3 storage");
        }

        return new InitiateDocumentUploadResponse(
                documentId,
                presigned.uploadUrl(),
                permanentStorageKey,
                presigned.expiresInSeconds(),
                presigned.requiredHeaders()
        );
    }

    /**
     * Confirms a direct-to-S3 upload by verifying object existence and size in S3,
     * transitioning the document out of {@code UPLOADING}, and enqueuing workspace-linked
     * OCR-eligible files into the existing async ingestion pipeline.
     */
    public UserDocumentResponse confirmUpload(String clerkUserId, UUID documentId) {
        requireClerkUserId(clerkUserId);
        requireStorageConfigured();
        if (documentId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "documentId is required");
        }

        WorkspaceDocument doc = executeInTransaction(() -> {
            WorkspaceDocument existing = documentRepository
                    .findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(documentId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

            if (existing.getWorkspaceId() != null) {
                workspaceRepository.findByWorkspaceIdAndClerkUserId(existing.getWorkspaceId(), clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + existing.getWorkspaceId()));
            }
            return existing;
        });

        IngestionStatus currentStatus = doc.getIngestionStatus();
        if (isAlreadyConfirmed(currentStatus)) {
            return UserDocumentResponse.from(doc);
        }
        if (currentStatus != IngestionStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Document cannot be confirmed in status: " + currentStatus);
        }

        String storageKey = doc.getStorageObjectKey();
        if (storageKey == null || storageKey.isBlank()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Document has no storage object key");
        }

        Long confirmedSizeBytes = null;
        String confirmedMimeType = null;
        String confirmedSha256 = null;

        if (universalUploadService != null && doc.getUploadSessionId() != null) {
            UploadResult uploadResult;
            try {
                uploadResult = universalUploadService.confirmUpload(new ConfirmUploadCommand(
                        clerkUserId,
                        doc.getUploadSessionId(),
                        storageKey
                ));
            } catch (StorageObjectNotFoundException e) {
                throw e;
            } catch (DocumentStorageException e) {
                log.error("Staged upload confirmation failed for document {} (uploadSessionId={}): {}",
                        documentId, doc.getUploadSessionId(), e.getMessage());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to verify uploaded object in S3");
            }
            confirmedSizeBytes = uploadResult.contentLength();
            confirmedMimeType = uploadResult.contentType();
            confirmedSha256 = uploadResult.sha256Hash();
            log.info("User document promoted via UniversalUploadService: documentId={}, uploadSessionId={}, userId={}, permanentKey={}",
                    documentId, doc.getUploadSessionId(), clerkUserId, uploadResult.permanentObjectKey());
        } else {
            WorkspaceStoragePort.StoredObjectHead head;
            try {
                if (!storagePort.exists(storageKey)) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "Uploaded object not found in S3 storage for document: " + documentId);
                }
                head = storagePort.headObject(storageKey);
            } catch (StorageObjectNotFoundException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Uploaded object not found in S3 storage for document: " + documentId);
            } catch (DocumentStorageException e) {
                log.error("S3 verification failed during upload confirmation for document {}: {}", documentId, e.getMessage());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to verify uploaded object in S3");
            }

            long actualBytes = head.contentLengthBytes();
            if (actualBytes <= 0 || actualBytes > maxFileSizeBytes) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Uploaded S3 object size (" + actualBytes + " bytes) is outside allowed bounds (1.." + maxFileSizeBytes + ")");
            }
            if (doc.getFileSizeBytes() != null && !doc.getFileSizeBytes().equals(actualBytes)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Uploaded S3 object size (" + actualBytes + " bytes) does not match declared size (" + doc.getFileSizeBytes() + " bytes)");
            }
            String actualContentType = DocumentUploadPolicy.normalizeMimeType(head.contentType());
            String declaredMimeType = DocumentUploadPolicy.normalizeMimeType(doc.getMimeType());
            if (actualContentType != null && declaredMimeType != null && !declaredMimeType.equals(actualContentType)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Uploaded S3 object content type (" + actualContentType + ") does not match declared mimeType (" + declaredMimeType + ")");
            }
        }

        boolean shouldQueueWorkspaceIngestion = doc.getWorkspaceId() != null
                && DocumentUploadPolicy.isOcrProcessable(doc.getFileName())
                && asyncIngestionService != null;

        final Long finalSizeBytes = confirmedSizeBytes;
        final String finalMimeType = confirmedMimeType;
        final String finalSha256 = confirmedSha256;
        final String[] duplicateKeyToDelete = new String[]{null};
        final String[] reusedKeyRef = new String[]{null};

        WorkspaceDocument updated = deduplicationService.executeUnderContentLock(clerkUserId, finalSha256, () ->
                executeInTransaction(() -> {
                    WorkspaceDocument latest = documentRepository
                            .findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(documentId, clerkUserId)
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

                    if (isAlreadyConfirmed(latest.getIngestionStatus())) {
                        return latest;
                    }
                    if (latest.getIngestionStatus() != IngestionStatus.UPLOADING) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Document cannot be confirmed in status: " + latest.getIngestionStatus());
                    }

                    if (finalSizeBytes != null) {
                        latest.setFileSizeBytes(finalSizeBytes);
                    }
                    if (finalMimeType != null && !finalMimeType.isBlank()) {
                        latest.setMimeType(finalMimeType);
                    }
                    if (finalSha256 != null && !finalSha256.isBlank()) {
                        latest.setSha256Hash(finalSha256);
                        deduplicationService.findReusableStorageKeyInTransaction(clerkUserId, documentId, finalSha256)
                                .ifPresent(reusedKey -> {
                                    String currentKey = latest.getStorageObjectKey();
                                    if (!reusedKey.equals(currentKey)) {
                                        duplicateKeyToDelete[0] = currentKey;
                                        reusedKeyRef[0] = reusedKey;
                                        latest.setStorageObjectKey(reusedKey);
                                    }
                                });
                    }
                    latest.setIngestionStatus(shouldQueueWorkspaceIngestion ? IngestionStatus.PENDING : IngestionStatus.READY);
                    latest.setUpdatedAt(Instant.now());
                    return documentRepository.save(latest);
                })
        );

        if (duplicateKeyToDelete[0] != null) {
            deduplicationService.deleteDuplicatePromotedObjectQuietly(duplicateKeyToDelete[0], reusedKeyRef[0]);
        }

        if (shouldQueueWorkspaceIngestion && updated.getIngestionStatus() == IngestionStatus.PENDING) {
            asyncIngestionService.enqueueConfirmedDocument(updated.getWorkspaceId(), updated.getDocumentId(), clerkUserId);
        }

        return UserDocumentResponse.from(updated);
    }

    /**
     * Lists active (non-deleted) documents owned by the authenticated Clerk user, newest first.
     * When {@code workspaceId} is provided, verifies Matter/workspace ownership and filters to that workspace.
     */
    public List<UserDocumentResponse> listDocuments(String clerkUserId, UUID workspaceId) {
        requireClerkUserId(clerkUserId);

        List<WorkspaceDocument> docs = executeInTransaction(() -> {
            if (workspaceId != null) {
                workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + workspaceId));
                return documentRepository.findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(
                        workspaceId, clerkUserId
                );
            }
            return documentRepository.findByClerkUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(clerkUserId);
        });

        return docs.stream()
                .filter(d -> d.getDeletedAt() == null && d.getIngestionStatus() != IngestionStatus.DELETED)
                .map(UserDocumentResponse::from)
                .toList();
    }

    /**
     * Verifies document ownership, optional Matter access, and S3 object existence,
     * then generates a short-lived presigned GET URL with the original filename.
     */
    public DocumentDownloadUrlResponse getDownloadUrl(String clerkUserId, UUID documentId) {
        requireClerkUserId(clerkUserId);
        requireStorageConfigured();
        if (documentId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "documentId is required");
        }

        WorkspaceDocument doc = executeInTransaction(() -> {
            WorkspaceDocument existing = documentRepository
                    .findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(documentId, clerkUserId)
                    .filter(d -> d.getIngestionStatus() != IngestionStatus.DELETED)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

            if (existing.getWorkspaceId() != null) {
                workspaceRepository.findByWorkspaceIdAndClerkUserId(existing.getWorkspaceId(), clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + existing.getWorkspaceId()));
            }
            return existing;
        });

        String storageKey = doc.getStorageObjectKey();
        if (storageKey == null || storageKey.isBlank()) {
            throw new StorageObjectNotFoundException("Document has no storage object key: " + documentId);
        }

        try {
            if (!storagePort.exists(storageKey)) {
                throw new StorageObjectNotFoundException("Object not found in S3 storage for document: " + documentId);
            }
            WorkspaceStoragePort.PresignedDownload presigned = storagePort.generatePresignedGetUrl(
                    storageKey,
                    doc.getFileName(),
                    doc.getMimeType(),
                    Duration.ofSeconds(presignExpirySeconds)
            );
            return new DocumentDownloadUrlResponse(
                    doc.getDocumentId(),
                    presigned.downloadUrl(),
                    presigned.expiresInSeconds(),
                    doc.getFileName()
            );
        } catch (StorageObjectNotFoundException e) {
            throw e;
        } catch (DocumentStorageException e) {
            log.error("Failed to generate S3 presigned download URL for document {}: {}", documentId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Unable to generate download URL from storage");
        }
    }

    /**
     * Soft-deletes a user document in PostgreSQL (setting {@code deletedAt}, {@code DELETED} status,
     * and {@code includedInCaseContext=false}), then safely deletes the physical S3 object outside the
     * database transaction only when no other active document references the same storage key.
     */
    public void deleteDocument(String clerkUserId, UUID documentId) {
        requireClerkUserId(clerkUserId);
        if (documentId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "documentId is required");
        }

        PendingDeletePlan plan = executeInTransaction(() -> {
            WorkspaceDocument doc = documentRepository
                    .findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(documentId, clerkUserId)
                    .filter(d -> d.getIngestionStatus() != IngestionStatus.DELETED)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

            if (doc.getWorkspaceId() != null) {
                workspaceRepository.findByWorkspaceIdAndClerkUserId(doc.getWorkspaceId(), clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(
                                HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + doc.getWorkspaceId()));
            }

            String storageKey = doc.getStorageObjectKey();
            boolean hasKey = storageKey != null && !storageKey.isBlank();
            if (hasKey) {
                documentRepository.lockActiveDocumentsByStorageObjectKey(storageKey);
            }

            Instant now = Instant.now();
            doc.setDeletedAt(now);
            doc.setIngestionStatus(IngestionStatus.DELETED);
            doc.setIncludedInCaseContext(false);
            doc.setUpdatedAt(now);
            documentRepository.save(doc);

            long remainingActiveRefs = hasKey
                    ? documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(storageKey)
                    : 0L;
            boolean shouldDeleteFromS3 = hasKey && remainingActiveRefs == 0L;

            doc.setStorageDeletePending(shouldDeleteFromS3);
            documentRepository.save(doc);
            return new PendingDeletePlan(doc.getDocumentId(), storageKey, shouldDeleteFromS3);
        });

        if (plan.shouldDeleteFromS3()) {
            attemptS3DeleteAndClearPending(plan.documentId(), plan.storageKey());
        }
    }

    /**
     * Periodically retries physical S3 cleanup for soft-deleted documents with {@code storage_delete_pending = true}.
     */
    @Scheduled(fixedDelayString = "${app.storage.document.delete-retry-interval-ms:300000}")
    public void scheduledRetryPendingStorageDeletions() {
        try {
            int resolved = retryPendingStorageDeletions();
            if (resolved > 0) {
                log.info("Scheduled S3 deletion retry resolved {} pending document(s).", resolved);
            }
        } catch (Exception e) {
            log.warn("Scheduled S3 deletion retry sweep failed: {}", e.getMessage());
        }
    }

    /**
     * Retries physical S3 cleanup for soft-deleted documents with {@code storage_delete_pending = true}.
     * Safe when called concurrently or on shared storage keys.
     *
     * @return number of pending document records resolved
     */
    public int retryPendingStorageDeletions() {
        List<WorkspaceDocument> pendingDocs = documentRepository.findByStorageDeletePendingTrueOrderByDeletedAtAsc();
        if (pendingDocs == null || pendingDocs.isEmpty()) {
            return 0;
        }

        int resolved = 0;
        for (WorkspaceDocument candidate : pendingDocs) {
            try {
                String storageKey = candidate.getStorageObjectKey();
                boolean hasKey = storageKey != null && !storageKey.isBlank();
                if (!hasKey) {
                    clearStorageDeletePending(candidate.getDocumentId());
                    resolved++;
                    continue;
                }

                boolean stillPendingAndUnreferenced = executeInTransaction(() -> {
                    WorkspaceDocument fresh = documentRepository.findById(candidate.getDocumentId()).orElse(null);
                    if (fresh == null || !fresh.isStorageDeletePending()) {
                        return false;
                    }
                    documentRepository.lockActiveDocumentsByStorageObjectKey(storageKey);
                    long activeRefs = documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(storageKey);
                    if (activeRefs > 0L) {
                        fresh.setStorageDeletePending(false);
                        fresh.setUpdatedAt(Instant.now());
                        documentRepository.save(fresh);
                        return false;
                    }
                    return true;
                });

                if (!stillPendingAndUnreferenced) {
                    resolved++;
                    continue;
                }

                if (attemptS3DeleteAndClearPending(candidate.getDocumentId(), storageKey)) {
                    resolved++;
                }
            } catch (Exception e) {
                log.warn("Failed processing pending S3 deletion for document {}: {}",
                        candidate != null ? candidate.getDocumentId() : null, e.getMessage());
            }
        }
        return resolved;
    }

    private boolean attemptS3DeleteAndClearPending(UUID documentId, String storageKey) {
        if (storagePort == null || !storagePort.isConfigured()) {
            log.warn("Deferring S3 deletion for document {} (storage port not configured); storage_delete_pending remains true",
                    documentId);
            return false;
        }

        try {
            storagePort.deleteObject(storageKey);
            clearStorageDeletePending(documentId);
            return true;
        } catch (StorageObjectNotFoundException missing) {
            log.info("S3 object already missing for deleted document {}; clearing storage_delete_pending", documentId);
            clearStorageDeletePending(documentId);
            return true;
        } catch (Exception e) {
            log.warn("S3 deletion failed for soft-deleted document {}; retaining storage_delete_pending=true: {}",
                    documentId, e.getMessage());
            return false;
        }
    }

    private void cancelStagedUploadQuietly(String clerkUserId, UUID uploadSessionId) {
        if (universalUploadService == null || uploadSessionId == null) {
            return;
        }
        try {
            universalUploadService.cancelUpload(clerkUserId, uploadSessionId);
        } catch (Exception e) {
            log.warn("Failed to cancel staged upload session {} after document persistence failure: {}",
                    uploadSessionId, e.getMessage());
        }
    }

    private void markUploadInitiationFailed(UUID documentId) {
        executeInTransaction(() -> {
            documentRepository.findById(documentId).ifPresent(doc -> {
                doc.setIngestionStatus(IngestionStatus.FAILED);
                doc.setFailureReason("Failed to generate S3 presigned upload URL.");
                doc.setUpdatedAt(Instant.now());
                documentRepository.save(doc);
            });
            return null;
        });
    }

    private void clearStorageDeletePending(UUID documentId) {
        executeInTransaction(() -> {
            documentRepository.findById(documentId).ifPresent(doc -> {
                doc.setStorageDeletePending(false);
                doc.setUpdatedAt(Instant.now());
                documentRepository.save(doc);
            });
            return null;
        });
    }

    private record PendingDeletePlan(UUID documentId, String storageKey, boolean shouldDeleteFromS3) {}

    private boolean isAlreadyConfirmed(IngestionStatus status) {
        return status == IngestionStatus.PENDING
                || status == IngestionStatus.PROCESSING
                || status == IngestionStatus.READY
                || status == IngestionStatus.READY_WITH_WARNINGS;
    }

    private void requireClerkUserId(String clerkUserId) {
        if (clerkUserId == null || clerkUserId.isBlank() || "anonymousUser".equalsIgnoreCase(clerkUserId.trim())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authenticated Clerk user is required");
        }
    }

    private void requireStorageConfigured() {
        if (storagePort == null || !storagePort.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "AWS S3 user document storage is not configured");
        }
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }
}
