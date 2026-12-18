package com.app.refirm.workspace.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.upload.model.ConfirmUploadCommand;
import com.app.refirm.upload.model.InitiateUploadCommand;
import com.app.refirm.upload.model.UploadInitiationResult;
import com.app.refirm.upload.model.UploadResult;
import com.app.refirm.upload.service.UniversalUploadService;
import com.app.refirm.workspace.controller.dto.CreateUploadUrlRequest;
import com.app.refirm.workspace.controller.dto.PresignedUploadUrlResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentExtractedSnapshot;
import com.app.refirm.workspace.domain.DocumentIngestionTelemetry;
import com.app.refirm.workspace.domain.DocumentOkfManifest;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.ingestion.DocumentExtractionException;
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;

/**
 * Coordinates browser-direct Cloudflare R2 presigned uploads, upload confirmation,
 * asynchronous hybrid extraction/indexing/embedding outside DB transactions,
 * PostgreSQL row-locked {@code fact_ledger} reconciliation, and stale job recovery.
 */
@Service
public class WorkspaceAsyncIngestionService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceAsyncIngestionService.class);
    public static final long MAX_UPLOAD_BYTES = 75L * 1024L * 1024L;
    private static final Set<String> ALLOWED_EXTENSIONS = Set.of("pdf", "jpg", "jpeg", "png", "webp", "txt");
    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            "application/pdf", "image/jpeg", "image/jpg", "image/png", "image/webp", "text/plain"
    );
    private static final List<IngestionStatus> USABLE_STATUSES = List.of(
            IngestionStatus.READY, IngestionStatus.READY_WITH_WARNINGS
    );
    public static final long STALE_PROCESSING_MINUTES = 15L;
    public static final long STALE_UPLOADING_MINUTES = 60L;
    public static final String STALE_PROCESSING_FAILURE_REASON =
            "Processing timed out or server restarted (>15 minutes); retryable.";
    public static final String STALE_UPLOADING_FAILURE_REASON =
            "Presigned upload expired after 60 minutes without confirmation.";

    private final Set<UUID> inFlightDocumentIds = ConcurrentHashMap.newKeySet();

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceDocumentPageRepository pageRepository;
    private final FactReconcilerService factReconcilerService;
    private final DocumentPageExtractor pageExtractor;
    private final OcrQualityGate qualityGate;
    private final DocumentOkfIndexer okfIndexer;
    private final WorkspacePageEmbeddingService pageEmbeddingService;
    private final WorkspaceOrchestratorService orchestratorService;
    private final WorkspaceStoragePort storagePort;
    private final StorageObjectDeleter storageObjectDeleter;
    private final TransactionOperations transactionOperations;
    private final WorkspaceFactProposalService factProposalService;
    private final UniversalUploadService universalUploadService;
    private final DocumentContentDeduplicationService deduplicationService;
    private final long presignExpirySeconds;
    private final ExecutorService ingestionExecutor;
    private final boolean ownsExecutor;

    @Autowired
    public WorkspaceAsyncIngestionService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            @Autowired(required = false) DocumentPageExtractor pageExtractor,
            @Autowired(required = false) OcrQualityGate qualityGate,
            @Autowired(required = false) DocumentOkfIndexer okfIndexer,
            @Autowired(required = false) WorkspacePageEmbeddingService pageEmbeddingService,
            @Autowired(required = false) WorkspaceOrchestratorService orchestratorService,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            @Autowired(required = false) StorageObjectDeleter storageObjectDeleter,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Value("${app.storage.r2.workspace.presign-expiry-seconds:900}") long presignExpirySeconds,
            @Autowired(required = false) WorkspaceFactProposalService factProposalService,
            @Autowired(required = false) UniversalUploadService universalUploadService
    ) {
        this(
                workspaceRepository,
                documentRepository,
                pageRepository,
                factReconcilerService,
                pageExtractor,
                qualityGate,
                okfIndexer,
                pageEmbeddingService,
                orchestratorService,
                storagePort,
                storageObjectDeleter,
                transactionOperations,
                presignExpirySeconds,
                Executors.newFixedThreadPool(4, r -> {
                    Thread t = new Thread(r, "workspace-async-ocr");
                    t.setDaemon(true);
                    return t;
                }),
                true,
                factProposalService,
                universalUploadService
        );
    }

    public WorkspaceAsyncIngestionService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspacePageEmbeddingService pageEmbeddingService,
            WorkspaceOrchestratorService orchestratorService,
            WorkspaceStoragePort storagePort,
            StorageObjectDeleter storageObjectDeleter,
            TransactionOperations transactionOperations,
            long presignExpirySeconds,
            ExecutorService ingestionExecutor,
            boolean ownsExecutor
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                pageExtractor, qualityGate, okfIndexer, pageEmbeddingService, orchestratorService,
                storagePort, storageObjectDeleter, transactionOperations, presignExpirySeconds,
                ingestionExecutor, ownsExecutor, null, null);
    }

    public WorkspaceAsyncIngestionService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspacePageEmbeddingService pageEmbeddingService,
            WorkspaceOrchestratorService orchestratorService,
            WorkspaceStoragePort storagePort,
            StorageObjectDeleter storageObjectDeleter,
            TransactionOperations transactionOperations,
            long presignExpirySeconds,
            ExecutorService ingestionExecutor,
            boolean ownsExecutor,
            WorkspaceFactProposalService factProposalService
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                pageExtractor, qualityGate, okfIndexer, pageEmbeddingService, orchestratorService,
                storagePort, storageObjectDeleter, transactionOperations, presignExpirySeconds,
                ingestionExecutor, ownsExecutor, factProposalService, null);
    }

    public WorkspaceAsyncIngestionService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspacePageEmbeddingService pageEmbeddingService,
            WorkspaceOrchestratorService orchestratorService,
            WorkspaceStoragePort storagePort,
            StorageObjectDeleter storageObjectDeleter,
            TransactionOperations transactionOperations,
            long presignExpirySeconds,
            ExecutorService ingestionExecutor,
            boolean ownsExecutor,
            WorkspaceFactProposalService factProposalService,
            UniversalUploadService universalUploadService
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.pageRepository = pageRepository;
        this.factReconcilerService = factReconcilerService;
        this.pageExtractor = pageExtractor;
        this.qualityGate = qualityGate;
        this.okfIndexer = okfIndexer;
        this.pageEmbeddingService = pageEmbeddingService;
        this.orchestratorService = orchestratorService;
        this.storagePort = storagePort;
        this.storageObjectDeleter = storageObjectDeleter;
        this.transactionOperations = transactionOperations;
        this.factProposalService = factProposalService;
        this.universalUploadService = universalUploadService;
        this.deduplicationService = new DocumentContentDeduplicationService(documentRepository, storagePort);
        this.presignExpirySeconds = presignExpirySeconds > 0 ? presignExpirySeconds : 900L;
        this.ingestionExecutor = ingestionExecutor;
        this.ownsExecutor = ownsExecutor;
    }

    @PreDestroy
    public void shutdownExecutor() {
        if (ownsExecutor && ingestionExecutor != null) {
            ingestionExecutor.shutdownNow();
        }
    }

    public PresignedUploadUrlResponse createPresignedUpload(
            UUID workspaceId,
            String clerkUserId,
            CreateUploadUrlRequest request
    ) {
        requireR2Configured();
        if (request == null || request.fileName() == null || request.fileName().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "fileName is required");
        }
        if (request.fileSizeBytes() == null || request.fileSizeBytes() <= 0 || request.fileSizeBytes() > MAX_UPLOAD_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "fileSizeBytes must be between 1 byte and 75 MB (" + MAX_UPLOAD_BYTES + " bytes)");
        }

        String sanitizedName = sanitizeFileName(request.fileName());
        String ext = extractExtension(sanitizedName);
        String contentType = normalizeContentType(request.contentType(), ext);
        if (!ALLOWED_EXTENSIONS.contains(ext) || !ALLOWED_MIME_TYPES.contains(contentType)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unsupported file type. Allowed: pdf, jpg, jpeg, png, webp, txt");
        }

        executeInTransaction(() -> {
            workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
            return null;
        });

        UUID docId = UUID.randomUUID();
        String permanentStorageKey = "workspaces/" + workspaceId + "/" + docId + "/" + sanitizedName;
        DocumentType effectiveType = request.documentType() != null ? request.documentType() : DocumentType.EVIDENCE_OTHER;

        if (universalUploadService != null) {
            UploadInitiationResult initResult = universalUploadService.initiate(new InitiateUploadCommand(
                    clerkUserId,
                    sanitizedName,
                    contentType,
                    request.fileSizeBytes()
            ));

            try {
                executeInTransaction(() -> {
                    WorkspaceDocument doc = new WorkspaceDocument();
                    doc.setDocumentId(docId);
                    doc.setWorkspaceId(workspaceId);
                    doc.setClerkUserId(clerkUserId);
                    doc.setFileName(sanitizedName);
                    doc.setMimeType(contentType);
                    doc.setFileSizeBytes(request.fileSizeBytes());
                    doc.setDocumentType(effectiveType);
                    doc.setIngestionStatus(IngestionStatus.UPLOADING);
                    doc.setStorageObjectKey(permanentStorageKey);
                    doc.setUploadSessionId(initResult.uploadSessionId());
                    doc.setIncludedInCaseContext(false);
                    doc.setOkfManifest(DocumentOkfManifest.empty());
                    doc.setCreatedAt(Instant.now());
                    doc.setUpdatedAt(Instant.now());
                    return documentRepository.save(doc);
                });
            } catch (RuntimeException e) {
                cancelStagedUploadQuietly(clerkUserId, initResult.uploadSessionId());
                throw e;
            }

            return new PresignedUploadUrlResponse(
                    docId,
                    initResult.uploadUrl(),
                    initResult.stagingKey(),
                    initResult.expiresInSeconds(),
                    initResult.requiredHeaders()
            );
        }

        executeInTransaction(() -> {
            WorkspaceDocument doc = new WorkspaceDocument();
            doc.setDocumentId(docId);
            doc.setWorkspaceId(workspaceId);
            doc.setClerkUserId(clerkUserId);
            doc.setFileName(sanitizedName);
            doc.setMimeType(contentType);
            doc.setFileSizeBytes(request.fileSizeBytes());
            doc.setDocumentType(effectiveType);
            doc.setIngestionStatus(IngestionStatus.UPLOADING);
            doc.setStorageObjectKey(permanentStorageKey);
            doc.setIncludedInCaseContext(false);
            doc.setOkfManifest(DocumentOkfManifest.empty());
            doc.setCreatedAt(Instant.now());
            doc.setUpdatedAt(Instant.now());
            return documentRepository.save(doc);
        });

        WorkspaceStoragePort.PresignedUpload presigned = storagePort.generatePresignedPutUrl(
                permanentStorageKey,
                contentType,
                request.fileSizeBytes(),
                Duration.ofSeconds(presignExpirySeconds)
        );

        return new PresignedUploadUrlResponse(
                docId,
                presigned.uploadUrl(),
                permanentStorageKey,
                presigned.expiresInSeconds(),
                presigned.requiredHeaders()
        );
    }

    public WorkspaceDocumentDTO confirmUploadAndQueue(
            UUID workspaceId,
            UUID documentId,
            String clerkUserId
    ) {
        requireR2Configured();

        WorkspaceDocument doc = executeInTransaction(() -> {
            workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
            return documentRepository
                    .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));
        });

        if (isAlreadyConfirmedOrUsable(doc.getIngestionStatus())) {
            int ledgerVersion = getLedgerVersionSafe(workspaceId, clerkUserId);
            return WorkspaceDocumentDTO.from(doc, ledgerVersion);
        }
        if (doc.getIngestionStatus() != IngestionStatus.UPLOADING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Document is not in UPLOADING state (current: " + doc.getIngestionStatus() + ")");
        }

        Long confirmedSize = null;
        String confirmedContentType = null;
        String confirmedSha256 = null;

        if (universalUploadService != null && doc.getUploadSessionId() != null) {
            UploadResult uploadResult = universalUploadService.confirmUpload(new ConfirmUploadCommand(
                    clerkUserId,
                    doc.getUploadSessionId(),
                    doc.getStorageObjectKey()
            ));
            confirmedSize = uploadResult.contentLength();
            confirmedContentType = uploadResult.contentType();
            confirmedSha256 = uploadResult.sha256Hash();
        } else {
            WorkspaceStoragePort.StoredObjectHead head;
            try {
                head = storagePort.headObject(doc.getStorageObjectKey());
            } catch (Exception e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Uploaded object missing or inaccessible in storage: " + e.getMessage());
            }

            if (head.contentLengthBytes() <= 0 || head.contentLengthBytes() > MAX_UPLOAD_BYTES) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Actual object size (" + head.contentLengthBytes() + " bytes) exceeds bounds (1.." + MAX_UPLOAD_BYTES + ")");
            }
            confirmedSize = head.contentLengthBytes();
            confirmedContentType = head.contentType();
        }

        final Long finalSize = confirmedSize;
        final String finalContentType = confirmedContentType;
        final String finalSha256 = confirmedSha256;
        boolean[] newlyTransitioned = new boolean[]{false};
        String[] duplicateKeyToDelete = new String[]{null};
        String[] reusedKeyRef = new String[]{null};

        WorkspaceDocument queuedDoc = deduplicationService.executeUnderContentLock(clerkUserId, finalSha256, () ->
                executeInTransaction(() -> {
                    WorkspaceDocument current = documentRepository
                            .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));
                    if (isAlreadyConfirmedOrUsable(current.getIngestionStatus())) {
                        return current;
                    }
                    if (current.getIngestionStatus() != IngestionStatus.UPLOADING) {
                        throw new ResponseStatusException(HttpStatus.CONFLICT,
                                "Document is not in UPLOADING state (current: " + current.getIngestionStatus() + ")");
                    }
                    if (finalSize != null) {
                        current.setFileSizeBytes(finalSize);
                    }
                    if (finalContentType != null && !finalContentType.isBlank()) {
                        current.setMimeType(finalContentType);
                    }
                    if (finalSha256 != null && !finalSha256.isBlank()) {
                        current.setSha256Hash(finalSha256);
                        deduplicationService.findReusableStorageKeyInTransaction(clerkUserId, documentId, finalSha256)
                                .ifPresent(reusedKey -> {
                                    String currentKey = current.getStorageObjectKey();
                                    if (!reusedKey.equals(currentKey)) {
                                        duplicateKeyToDelete[0] = currentKey;
                                        reusedKeyRef[0] = reusedKey;
                                        current.setStorageObjectKey(reusedKey);
                                    }
                                });
                    }
                    current.setIngestionStatus(IngestionStatus.PENDING);
                    current.setUpdatedAt(Instant.now());
                    newlyTransitioned[0] = true;
                    return documentRepository.save(current);
                })
        );

        if (duplicateKeyToDelete[0] != null) {
            deduplicationService.deleteDuplicatePromotedObjectQuietly(duplicateKeyToDelete[0], reusedKeyRef[0]);
        }

        if (newlyTransitioned[0]) {
            ingestionExecutor.submit(() -> processAsyncDocument(workspaceId, documentId, clerkUserId));
        }
        int ledgerVersion = getLedgerVersionSafe(workspaceId, clerkUserId);
        return WorkspaceDocumentDTO.from(queuedDoc, ledgerVersion);
    }

    private boolean isAlreadyConfirmedOrUsable(IngestionStatus status) {
        return status == IngestionStatus.PENDING
                || status == IngestionStatus.PROCESSING
                || status == IngestionStatus.READY
                || status == IngestionStatus.READY_WITH_WARNINGS;
    }

    private void cancelStagedUploadQuietly(String clerkUserId, UUID uploadSessionId) {
        if (universalUploadService == null || uploadSessionId == null) {
            return;
        }
        try {
            universalUploadService.cancelUpload(clerkUserId, uploadSessionId);
        } catch (Exception e) {
            log.warn("Failed to cancel staged upload session {} after workspace document save failure: {}",
                    uploadSessionId, e.getMessage());
        }
    }

    /**
     * Enqueues a confirmed workspace-linked document (already transitioned to {@code PENDING})
     * onto the existing async OCR/OKF/embedding executor.
     */
    public void enqueueConfirmedDocument(UUID workspaceId, UUID documentId, String clerkUserId) {
        if (workspaceId == null || documentId == null || clerkUserId == null || clerkUserId.isBlank()) {
            throw new IllegalArgumentException("workspaceId, documentId, and clerkUserId are required for async ingestion");
        }
        ingestionExecutor.submit(() -> processAsyncDocument(workspaceId, documentId, clerkUserId));
    }

    /**
     * Executes full async OCR/indexing/embedding outside DB transactions, then commits atomically
     * under a {@code SELECT ... FOR UPDATE} row lock on {@link LegalWorkspace}.
     */
    public void processAsyncDocument(UUID workspaceId, UUID documentId, String clerkUserId) {
        long startNs = System.nanoTime();
        if (documentId != null) {
            inFlightDocumentIds.add(documentId);
        }
        try {
            WorkspaceDocument processingDoc = executeInTransaction(() -> {
                WorkspaceDocument doc = documentRepository
                        .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                        .orElseThrow(() -> new IllegalStateException("Document missing: " + documentId));
                if (!doc.isActive()) {
                    log.info("Skipping async ingestion for deleted/inactive document {} in workspace {}", documentId, workspaceId);
                    return null;
                }
                doc.setIngestionStatus(IngestionStatus.PROCESSING);
                doc.setUpdatedAt(Instant.now());
                return documentRepository.save(doc);
            });
            if (processingDoc == null) {
                return;
            }

            String storageKey = processingDoc.getStorageObjectKey();
            String fileName = processingDoc.getFileName();
            DocumentType effectiveType = processingDoc.getDocumentType() != null
                    ? processingDoc.getDocumentType()
                    : DocumentType.EVIDENCE_OTHER;

            byte[] fileBytes = storagePort.downloadBytes(storageKey);
            String sha256 = (processingDoc.getSha256Hash() != null && !processingDoc.getSha256Hash().isBlank())
                    ? processingDoc.getSha256Hash()
                    : computeSha256Hex(fileBytes);

            if (sha256 != null) {
                Optional<WorkspaceDocument> cachedOpt = documentRepository
                        .findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                                clerkUserId, sha256, USABLE_STATUSES
                        )
                        .filter(d -> !d.getDocumentId().equals(documentId))
                        .filter(d -> d.getDeletedAt() == null
                                && !d.isStorageDeletePending()
                                && d.getIngestionStatus() != IngestionStatus.DELETED);
                if (cachedOpt.isPresent()) {
                    completeFromSha256CacheHit(workspaceId, documentId, clerkUserId, effectiveType, sha256, storageKey, cachedOpt.get());
                    return;
                }
            }

            if (pageExtractor == null || qualityGate == null || okfIndexer == null) {
                throw new IllegalStateException("Document ingestion pipeline components are unavailable.");
            }

            List<ExtractedPage> pages;
            try {
                pages = pageExtractor.extractPages(fileName, fileBytes);
            } catch (DocumentExtractionException dee) {
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                DocumentIngestionTelemetry tel = orchestratorService != null
                        ? orchestratorService.computeTelemetry(List.of(), elapsedMs)
                        : DocumentIngestionTelemetry.empty();
                markFailed(workspaceId, documentId, clerkUserId, 0, sha256, dee.getFailureStatus(), dee.getMessage(), tel);
                return;
            }

            OcrQualityGate.QualityCheckResult quality = qualityGate.evaluate(pages);
            if (!quality.passed()) {
                long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
                List<ExtractedPage> inspected = quality.sanitizedPages() != null ? quality.sanitizedPages() : pages;
                DocumentIngestionTelemetry tel = orchestratorService != null
                        ? orchestratorService.computeTelemetry(inspected, elapsedMs)
                        : DocumentIngestionTelemetry.empty();
                markFailed(workspaceId, documentId, clerkUserId, pages.size(), sha256, IngestionStatus.FAILED_LOW_QUALITY, quality.failureReason(), tel);
                return;
            }

            List<ExtractedPage> sanitizedPages = quality.sanitizedPages() != null ? quality.sanitizedPages() : List.of();
            DocumentOkfIndexer.IndexingOutput indexingOutput = okfIndexer.indexDocument(fileName, effectiveType, sanitizedPages);

            List<WorkspaceDocumentPage> preparedPages = buildPageEntities(documentId, workspaceId, fileName, sanitizedPages);
            List<String> extraWarnings = new ArrayList<>();
            Map<Integer, String> vectorsByPage = Map.of();
            if (pageEmbeddingService != null && !preparedPages.isEmpty()) {
                WorkspacePageEmbeddingService.EmbeddingBatchOutcome embedOutcome = pageEmbeddingService.embedPages(preparedPages);
                vectorsByPage = embedOutcome.vectorsByPageNumber();
                if (embedOutcome.warning() != null && !embedOutcome.warning().isBlank()) {
                    extraWarnings.add(embedOutcome.warning());
                }
            }

            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            DocumentIngestionTelemetry telemetry = orchestratorService != null
                    ? orchestratorService.computeTelemetry(sanitizedPages, elapsedMs, extraWarnings)
                    : new DocumentIngestionTelemetry(0, 0, 0, 0, 0, "async", elapsedMs);

            IngestionStatus finalStatus = (quality.recommendedStatus() != null && quality.recommendedStatus().isUsable())
                    ? quality.recommendedStatus()
                    : IngestionStatus.READY;

            List<WorkspaceDocumentPage> savedPages = executeInTransaction(() -> {
                LegalWorkspace workspace = lockWorkspaceForUpdate(workspaceId, clerkUserId);
                if (storageKey != null && !storageKey.isBlank()) {
                    documentRepository.lockActiveDocumentsByStorageObjectKey(storageKey);
                }
                WorkspaceDocument doc = documentRepository
                        .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                        .orElseThrow(() -> new IllegalStateException("Document missing during commit: " + documentId));

                if (!doc.isActive()) {
                    log.info("Skipping OCR completion commit for deleted/inactive document {} in workspace {}",
                            documentId, workspaceId);
                    return List.<WorkspaceDocumentPage>of();
                }

                doc.setTotalPages(sanitizedPages.size());
                doc.setProcessedPages(sanitizedPages.size());
                doc.setSha256Hash(sha256);
                doc.setIngestionStatus(finalStatus);
                doc.setFailureReason(finalStatus == IngestionStatus.READY_WITH_WARNINGS ? quality.failureReason() : null);
                doc.setIncludedInCaseContext(true);
                doc.setOkfManifest(indexingOutput != null && indexingOutput.manifest() != null
                        ? indexingOutput.manifest()
                        : DocumentOkfManifest.empty());
                doc.setStructuredSummary(indexingOutput != null ? indexingOutput.summary() : null);
                if (indexingOutput != null && (indexingOutput.extractedFacts() != null || indexingOutput.ruleFacts() != null)) {
                    doc.setExtractedFactsSnapshot(new DocumentExtractedSnapshot(
                            indexingOutput.extractedFacts(),
                            indexingOutput.ruleFacts(),
                            indexingOutput.fieldSourcePages(),
                            indexingOutput.fieldExcerpts()
                    ));
                }
                doc.setIngestionTelemetry(telemetry);
                doc.setUpdatedAt(Instant.now());
                documentRepository.save(doc);

                List<WorkspaceDocumentPage> persisted = (pageRepository != null && !preparedPages.isEmpty())
                        ? pageRepository.saveAll(preparedPages)
                        : List.of();

                if (effectiveType != DocumentType.JUDGMENT_PRECEDENT && indexingOutput != null
                        && (indexingOutput.extractedFacts() != null || indexingOutput.ruleFacts() != null)) {
                    reconcileLockedWorkspace(
                            workspace,
                            doc.getDocumentId(),
                            doc.getFileName(),
                            indexingOutput.extractedFacts(),
                            indexingOutput.ruleFacts(),
                            indexingOutput.fieldSourcePages(),
                            indexingOutput.fieldExcerpts()
                    );
                }
                return persisted;
            });

            if (pageEmbeddingService != null && !savedPages.isEmpty() && !vectorsByPage.isEmpty()) {
                pageEmbeddingService.persistPageEmbeddings(savedPages, vectorsByPage);
            }
        } catch (Exception e) {
            log.error("Async ingestion failed for document {} in workspace {}: {}", documentId, workspaceId, e.getMessage(), e);
            markFailed(
                    workspaceId,
                    documentId,
                    clerkUserId,
                    0,
                    null,
                    IngestionStatus.FAILED,
                    "Async OCR/indexing failed: " + e.getMessage(),
                    DocumentIngestionTelemetry.empty()
            );
        } finally {
            if (documentId != null) {
                inFlightDocumentIds.remove(documentId);
            }
        }
    }

    public boolean isDocumentInFlight(UUID documentId) {
        return documentId != null && inFlightDocumentIds.contains(documentId);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverStaleJobs() {
        try {
            executeInTransaction(() -> {
                Instant now = Instant.now();
                Instant processingCutoff = now.minus(STALE_PROCESSING_MINUTES, ChronoUnit.MINUTES);
                Set<UUID> inFlight = Set.copyOf(inFlightDocumentIds);
                int recoveredProcessing = inFlight.isEmpty()
                        ? documentRepository.markStaleDocumentsFailed(
                                IngestionStatus.PROCESSING,
                                IngestionStatus.FAILED,
                                STALE_PROCESSING_FAILURE_REASON,
                                processingCutoff,
                                now
                        )
                        : documentRepository.markStaleDocumentsFailedExcludingIds(
                                IngestionStatus.PROCESSING,
                                IngestionStatus.FAILED,
                                STALE_PROCESSING_FAILURE_REASON,
                                processingCutoff,
                                now,
                                inFlight
                        );
                if (recoveredProcessing > 0) {
                    log.warn("Recovered {} stale PROCESSING document(s) as retryable FAILED.", recoveredProcessing);
                }

                Instant uploadingCutoff = now.minus(STALE_UPLOADING_MINUTES, ChronoUnit.MINUTES);
                int recoveredUploading = documentRepository.markStaleDocumentsFailed(
                        IngestionStatus.UPLOADING,
                        IngestionStatus.FAILED,
                        STALE_UPLOADING_FAILURE_REASON,
                        uploadingCutoff,
                        now
                );
                if (recoveredUploading > 0) {
                    log.warn("Marked {} abandoned UPLOADING document(s) as FAILED.", recoveredUploading);
                }
                return null;
            });
        } catch (Exception e) {
            log.debug("Skipped stale job watchdog sweep (schema/startup condition): {}", e.getMessage());
        }
    }

    /**
     * Checks an already-loaded list of documents for stale {@code PROCESSING} or {@code UPLOADING}
     * states (excluding documents currently in-flight on this JVM) and conditionally transitions
     * only those IDs to {@code FAILED} in a short transaction.
     *
     * @return number of documents recovered (0 if none were stale or all were already updated)
     */
    public int recoverStaleDocumentsIfNeeded(String clerkUserId, List<WorkspaceDocument> loadedDocuments) {
        if (clerkUserId == null || clerkUserId.isBlank() || loadedDocuments == null || loadedDocuments.isEmpty()) {
            return 0;
        }
        Instant now = Instant.now();
        Instant processingCutoff = now.minus(STALE_PROCESSING_MINUTES, ChronoUnit.MINUTES);
        Instant uploadingCutoff = now.minus(STALE_UPLOADING_MINUTES, ChronoUnit.MINUTES);

        List<UUID> staleProcessingIds = new ArrayList<>();
        List<UUID> staleUploadingIds = new ArrayList<>();
        for (WorkspaceDocument doc : loadedDocuments) {
            if (doc == null || doc.getDocumentId() == null || doc.getDeletedAt() != null) {
                continue;
            }
            Instant ts = doc.getUpdatedAt() != null ? doc.getUpdatedAt() : doc.getCreatedAt();
            if (ts == null) {
                continue;
            }
            if (doc.getIngestionStatus() == IngestionStatus.PROCESSING
                    && !inFlightDocumentIds.contains(doc.getDocumentId())
                    && ts.isBefore(processingCutoff)) {
                staleProcessingIds.add(doc.getDocumentId());
            } else if (doc.getIngestionStatus() == IngestionStatus.UPLOADING
                    && ts.isBefore(uploadingCutoff)) {
                staleUploadingIds.add(doc.getDocumentId());
            }
        }

        if (staleProcessingIds.isEmpty() && staleUploadingIds.isEmpty()) {
            return 0;
        }

        return executeInTransaction(() -> {
            int recovered = 0;
            if (!staleProcessingIds.isEmpty()) {
                recovered += documentRepository.markStaleDocumentsFailedByIdsAndUser(
                        staleProcessingIds,
                        clerkUserId,
                        IngestionStatus.PROCESSING,
                        IngestionStatus.FAILED,
                        STALE_PROCESSING_FAILURE_REASON,
                        processingCutoff,
                        now
                );
            }
            if (!staleUploadingIds.isEmpty()) {
                recovered += documentRepository.markStaleDocumentsFailedByIdsAndUser(
                        staleUploadingIds,
                        clerkUserId,
                        IngestionStatus.UPLOADING,
                        IngestionStatus.FAILED,
                        STALE_UPLOADING_FAILURE_REASON,
                        uploadingCutoff,
                        now
                );
            }
            return recovered;
        });
    }

    private void completeFromSha256CacheHit(
            UUID workspaceId,
            UUID documentId,
            String clerkUserId,
            DocumentType effectiveType,
            String sha256,
            String tempUploadedKey,
            WorkspaceDocument cachedDoc
    ) {
        List<WorkspaceDocumentPage> cachedPages = pageRepository != null
                ? pageRepository.findByDocumentIdOrderByPageNumberAsc(cachedDoc.getDocumentId())
                : List.of();

        String reusedStorageKey = executeInTransaction(() -> {
            LegalWorkspace workspace = lockWorkspaceForUpdate(workspaceId, clerkUserId);
            if (tempUploadedKey != null && !tempUploadedKey.isBlank()) {
                documentRepository.lockActiveDocumentsByStorageObjectKey(tempUploadedKey);
            }
            String candidateKey = cachedDoc.getStorageObjectKey();
            if (candidateKey != null && !candidateKey.isBlank()) {
                documentRepository.lockActiveDocumentsByStorageObjectKey(candidateKey);
            }

            WorkspaceDocument freshCached = documentRepository.findById(cachedDoc.getDocumentId()).orElse(cachedDoc);
            boolean cachedStillActive = freshCached.getDeletedAt() == null
                    && !freshCached.isStorageDeletePending()
                    && freshCached.getIngestionStatus() != null
                    && freshCached.getIngestionStatus().isUsable();
            String effectiveStorageKey = (cachedStillActive && candidateKey != null && !candidateKey.isBlank())
                    ? candidateKey
                    : tempUploadedKey;

            WorkspaceDocument doc = documentRepository
                    .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                    .orElseThrow(() -> new IllegalStateException("Document missing on cache hit: " + documentId));
            if (!doc.isActive()) {
                log.info("Skipping SHA-256 cache-hit commit for deleted/inactive document {} in workspace {}",
                        documentId, workspaceId);
                return null;
            }

            IngestionStatus clonedStatus = (cachedDoc.getIngestionStatus() != null && cachedDoc.getIngestionStatus().isUsable())
                    ? cachedDoc.getIngestionStatus()
                    : IngestionStatus.READY;
            doc.setTotalPages(cachedDoc.getTotalPages());
            doc.setProcessedPages(cachedDoc.getTotalPages());
            doc.setSha256Hash(sha256);
            doc.setStorageObjectKey(effectiveStorageKey);
            doc.setIngestionStatus(clonedStatus);
            doc.setFailureReason(clonedStatus == IngestionStatus.READY_WITH_WARNINGS ? cachedDoc.getFailureReason() : null);
            doc.setIncludedInCaseContext(true);
            doc.setOkfManifest(cachedDoc.getOkfManifest() != null ? cachedDoc.getOkfManifest() : DocumentOkfManifest.empty());
            doc.setStructuredSummary(cachedDoc.getStructuredSummary());
            doc.setExtractedFactsSnapshot(cachedDoc.getExtractedFactsSnapshot());
            doc.setIngestionTelemetry(cachedDoc.getIngestionTelemetry());
            doc.setUpdatedAt(Instant.now());
            documentRepository.save(doc);

            if (pageRepository != null && !cachedPages.isEmpty()) {
                List<WorkspaceDocumentPage> clonedPages = new ArrayList<>(cachedPages.size());
                for (WorkspaceDocumentPage cp : cachedPages) {
                    WorkspaceDocumentPage copy = new WorkspaceDocumentPage();
                    copy.setDocumentId(documentId);
                    copy.setWorkspaceId(workspaceId);
                    copy.setPageNumber(cp.getPageNumber());
                    copy.setPageMarkdown(cp.getPageMarkdown());
                    copy.setExtractionSource(cp.getExtractionSource());
                    copy.setIllegible(cp.isIllegible());
                    clonedPages.add(copy);
                }
                pageRepository.saveAll(clonedPages);
            }

            if (effectiveType != DocumentType.JUDGMENT_PRECEDENT) {
                DocumentExtractedSnapshot snapshot = cachedDoc.getExtractedFactsSnapshot();
                if (snapshot != null && (snapshot.extractedFacts() != null || snapshot.ruleEvaluationFacts() != null)) {
                    reconcileLockedWorkspace(
                            workspace,
                            doc.getDocumentId(),
                            doc.getFileName(),
                            snapshot.extractedFacts(),
                            snapshot.ruleEvaluationFacts(),
                            snapshot.fieldSourcePages(),
                            snapshot.fieldExcerpts()
                    );
                } else if (cachedDoc.getStructuredSummary() != null
                        && cachedDoc.getStructuredSummary().chronologyOfEvents() != null
                        && !cachedDoc.getStructuredSummary().chronologyOfEvents().isEmpty()) {
                    List<ChronologyEvent> chron = cachedDoc.getStructuredSummary().chronologyOfEvents().stream()
                            .filter(Objects::nonNull)
                            .map(String::trim)
                            .filter(s -> !s.isBlank())
                            .map(s -> new ChronologyEvent(null, s, doc.getDocumentId(), doc.getFileName(), null))
                            .toList();
                    if (!chron.isEmpty()) {
                        ExtractedFacts fallback = new ExtractedFacts(
                                workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain() : LegalDomain.UNKNOWN,
                                null, null, List.of(), List.of(), 0.0, chron, List.of(), null, null, null, null
                        );
                        reconcileLockedWorkspace(workspace, doc.getDocumentId(), doc.getFileName(), fallback, null, Map.of(), Map.of());
                    }
                }
            }
            return effectiveStorageKey;
        });

        if (storageObjectDeleter != null && tempUploadedKey != null
                && reusedStorageKey != null
                && !tempUploadedKey.equals(reusedStorageKey)) {
            storageObjectDeleter.deleteObject(tempUploadedKey);
        }
    }

    private void markFailed(
            UUID workspaceId,
            UUID documentId,
            String clerkUserId,
            int totalPages,
            String sha256,
            IngestionStatus status,
            String reason,
            DocumentIngestionTelemetry telemetry
    ) {
        executeInTransaction(() -> {
            documentRepository.findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                    .ifPresent(doc -> {
                        if (!doc.isActive()) {
                            return;
                        }
                        doc.setTotalPages(totalPages);
                        doc.setProcessedPages(0);
                        if (sha256 != null) doc.setSha256Hash(sha256);
                        doc.setIngestionStatus(status != null ? status : IngestionStatus.FAILED);
                        doc.setFailureReason(reason);
                        doc.setIncludedInCaseContext(false);
                        doc.setIngestionTelemetry(telemetry);
                        doc.setUpdatedAt(Instant.now());
                        documentRepository.save(doc);
                    });
            return null;
        });
    }

    private LegalWorkspace lockWorkspaceForUpdate(UUID workspaceId, String clerkUserId) {
        Optional<LegalWorkspace> locked = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalStateException("Workspace missing during commit: " + workspaceId));
    }

    private void reconcileLockedWorkspace(
            LegalWorkspace workspace,
            UUID documentId,
            String fileName,
            ExtractedFacts extractedFacts,
            ExtractedFactsDTO ruleFacts,
            Map<String, Integer> fieldSourcePages,
            Map<String, String> fieldExcerpts
    ) {
        if (factProposalService != null) {
            factProposalService.reconcileAndPersist(
                    workspace,
                    extractedFacts,
                    ruleFacts,
                    new FactReconcilerService.FactSourceContext(documentId, fileName, fieldSourcePages, fieldExcerpts)
            );
            return;
        }
        if (factReconcilerService == null) {
            return;
        }
        CaseFactLedger reconciled = factReconcilerService.reconcile(
                workspace.getFactLedger(),
                extractedFacts,
                ruleFacts
        );
        workspace.setFactLedger(reconciled);
        workspace.setUpdatedAt(Instant.now());
        workspaceRepository.save(workspace);
    }

    private List<WorkspaceDocumentPage> buildPageEntities(
            UUID documentId,
            UUID workspaceId,
            String fileName,
            List<ExtractedPage> sanitizedPages
    ) {
        List<WorkspaceDocumentPage> list = new ArrayList<>(sanitizedPages.size());
        for (ExtractedPage p : sanitizedPages) {
            WorkspaceDocumentPage page = new WorkspaceDocumentPage();
            page.setDocumentId(documentId);
            page.setWorkspaceId(workspaceId);
            page.setPageNumber(p.pageNumber());
            page.setPageMarkdown("# " + fileName + " — Page " + p.pageNumber() + "\n\n" + (p.rawText() != null ? p.rawText() : ""));
            page.setExtractionSource(p.extractionSource() != null ? p.extractionSource() : ExtractedPage.SOURCE_TEXT);
            page.setIllegible(p.illegible());
            list.add(page);
        }
        return list;
    }

    private void requireR2Configured() {
        if (storagePort == null || !storagePort.isConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Private R2 workspace storage is not configured (set R2_WORKSPACE_BUCKET & R2 credentials).");
        }
    }

    private int getLedgerVersionSafe(UUID workspaceId, String clerkUserId) {
        if (orchestratorService != null) {
            return orchestratorService.getFactLedgerVersion(workspaceId, clerkUserId);
        }
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .map(ws -> ws.getFactLedger() != null ? ws.getFactLedger().version() : 1)
                .orElse(1);
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private String sanitizeFileName(String rawName) {
        String clean = rawName.trim().replaceAll("[/\\\\]+", "_").replaceAll("[^A-Za-z0-9._-]", "_");
        return clean.isBlank() ? "document.pdf" : clean;
    }

    private String extractExtension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot < 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private String normalizeContentType(String contentType, String ext) {
        if (contentType != null && !contentType.isBlank()) {
            return contentType.trim().toLowerCase(Locale.ROOT);
        }
        return switch (ext) {
            case "pdf" -> "application/pdf";
            case "jpg", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "txt" -> "text/plain";
            default -> "application/octet-stream";
        };
    }

    private String computeSha256Hex(byte[] bytes) {
        if (bytes == null) return null;
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            return null;
        }
    }
}
