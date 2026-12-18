package com.app.refirm.workspace.service;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.triage.domain.TriagePipelineResult;
import com.app.refirm.triage.entities.ConversationTurn;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.dto.CreateCaseProjectRequest;
import com.app.refirm.workspace.controller.dto.DocumentDetailSummaryResponse;
import com.app.refirm.workspace.controller.dto.UpdateWorkspaceFactsRequest;
import com.app.refirm.workspace.controller.dto.UpdateWorkspaceMetadataRequest;
import com.app.refirm.workspace.controller.dto.WorkspaceDetailResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentSummary;
import com.app.refirm.workspace.controller.dto.WorkspaceSummaryItemDTO;
import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.ingestion.DocumentExtractionException;
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrProviderUnavailableException;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.ingestion.PageOcrProvider;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Core orchestrator managing the lifecycle of Refirm LegalWorkspaces.
 * Coordinates mode promotion, strategic triage runs, document ingestion, and fact ledger reconciliation.
 */
@Service
public class WorkspaceOrchestratorService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceOrchestratorService.class);
    private static final List<IngestionStatus> USABLE_INGESTION_STATUSES = List.of(
            IngestionStatus.READY,
            IngestionStatus.READY_WITH_WARNINGS
    );

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceDocumentPageRepository pageRepository;
    private final FactReconcilerService factReconcilerService;
    private final TriagePipelineOrchestrator triagePipelineOrchestrator;
    private final DocumentPageExtractor pageExtractor;
    private final OcrQualityGate qualityGate;
    private final DocumentOkfIndexer okfIndexer;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final TransactionOperations transactionOperations;
    private final PageOcrProvider pageOcrProvider;
    private final StorageObjectDeleter storageObjectDeleter;
    private final WorkspaceFactProposalService factProposalService;
    private final com.app.refirm.workspace.repository.WorkspaceFactProposalRepository factProposalRepository;
    private final com.app.refirm.workspace.repository.WorkspaceContextNoteRepository contextNoteRepository;

    @Autowired
    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator,
            @Autowired(required = false) DocumentPageExtractor pageExtractor,
            @Autowired(required = false) OcrQualityGate qualityGate,
            @Autowired(required = false) DocumentOkfIndexer okfIndexer,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) WorkspaceDraftRepository draftRepository,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Autowired(required = false) PageOcrProvider pageOcrProvider,
            @Autowired(required = false) StorageObjectDeleter storageObjectDeleter,
            @Autowired(required = false) WorkspaceFactProposalService factProposalService,
            @Autowired(required = false) com.app.refirm.workspace.repository.WorkspaceFactProposalRepository factProposalRepository,
            @Autowired(required = false) com.app.refirm.workspace.repository.WorkspaceContextNoteRepository contextNoteRepository
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.pageRepository = pageRepository;
        this.factReconcilerService = factReconcilerService;
        this.triagePipelineOrchestrator = triagePipelineOrchestrator;
        this.pageExtractor = pageExtractor;
        this.qualityGate = qualityGate;
        this.okfIndexer = okfIndexer;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.draftRepository = draftRepository;
        this.argumentSheetRepository = argumentSheetRepository;
        this.transactionOperations = transactionOperations;
        this.pageOcrProvider = pageOcrProvider;
        this.storageObjectDeleter = storageObjectDeleter;
        this.factProposalService = factProposalService;
        this.factProposalRepository = factProposalRepository;
        this.contextNoteRepository = contextNoteRepository;
    }

    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            TransactionOperations transactionOperations,
            PageOcrProvider pageOcrProvider,
            StorageObjectDeleter storageObjectDeleter
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                triagePipelineOrchestrator, pageExtractor, qualityGate, okfIndexer,
                savedAuthorityRepository, draftRepository, argumentSheetRepository,
                transactionOperations, pageOcrProvider, storageObjectDeleter, null, null, null);
    }

    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            TransactionOperations transactionOperations
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                triagePipelineOrchestrator, pageExtractor, qualityGate, okfIndexer,
                savedAuthorityRepository, draftRepository, argumentSheetRepository,
                transactionOperations, null, null);
    }

    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                triagePipelineOrchestrator, pageExtractor, qualityGate, okfIndexer,
                savedAuthorityRepository, draftRepository, argumentSheetRepository, null, null, null);
    }

    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDocumentPageRepository pageRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator,
            DocumentPageExtractor pageExtractor,
            OcrQualityGate qualityGate,
            DocumentOkfIndexer okfIndexer
    ) {
        this(workspaceRepository, documentRepository, pageRepository, factReconcilerService,
                triagePipelineOrchestrator, pageExtractor, qualityGate, okfIndexer,
                null, null, null, null, null, null);
    }

    public WorkspaceOrchestratorService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            FactReconcilerService factReconcilerService,
            TriagePipelineOrchestrator triagePipelineOrchestrator
    ) {
        this(workspaceRepository, documentRepository, null, factReconcilerService,
                triagePipelineOrchestrator, null, null, null, null, null, null, null, null, null);
    }

    /**
     * Cleanly and permanently deletes a workspace and all cascading child records from the database.
     * Enforces user authorization (clerkUserId check).
     */
    @Transactional
    public void deleteWorkspace(UUID workspaceId, String clerkUserId) {
        log.info("Permanently deleting workspace {} for clerk user {}", workspaceId, clerkUserId);

        // Lock the workspace row first (workspace -> children), matching pin/apply/ingestion lock order.
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found or access denied: " + workspaceId));

        Set<String> candidateBlobKeys = new LinkedHashSet<>();
        if (storageObjectDeleter != null && documentRepository != null) {
            for (WorkspaceDocument doc : documentRepository.findAllByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId)) {
                if (doc.getStorageObjectKey() != null && !doc.getStorageObjectKey().isBlank()) {
                    candidateBlobKeys.add(doc.getStorageObjectKey());
                }
            }
        }

        // 1. Delete granular document pages
        if (pageRepository != null) {
            pageRepository.deleteByWorkspaceId(workspaceId);
        }

        // 2. Delete workspace documents
        if (documentRepository != null) {
            documentRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }

        // 3. Delete saved authorities
        if (savedAuthorityRepository != null) {
            savedAuthorityRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }

        // 4. Delete drafts
        if (draftRepository != null) {
            draftRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }

        // 5. Delete courtroom argument sheets
        if (argumentSheetRepository != null) {
            argumentSheetRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }

        // 5B. Delete Pillar 2 Diff Inbox proposals & Context Notes
        if (factProposalRepository != null) {
            factProposalRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }
        if (contextNoteRepository != null) {
            contextNoteRepository.deleteByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId);
        }

        // 6. Delete parent workspace
        workspaceRepository.delete(workspace);

        // 7. Delete unreferenced storage blobs (safe for cross-workspace SHA-256 clones)
        if (storageObjectDeleter != null && documentRepository != null) {
            for (String blobKey : candidateBlobKeys) {
                if (documentRepository.countByStorageObjectKey(blobKey) == 0) {
                    storageObjectDeleter.deleteObject(blobKey);
                }
            }
        }

        log.info("Workspace {} and all associated records successfully purged from DB", workspaceId);
    }

    /**
     * Deletes a single document from a workspace, removing any underlying storage blob only if
     * no other {@link WorkspaceDocument} (e.g., cross-workspace SHA-256 clone) still references it.
     */
    @Transactional
    public void deleteDocument(UUID workspaceId, UUID documentId, String clerkUserId) {
        WorkspaceDocument doc = documentRepository
                .findByDocumentIdAndWorkspaceIdAndClerkUserId(documentId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

        String storageKey = doc.getStorageObjectKey();

        if (pageRepository != null) {
            pageRepository.deleteByDocumentIdAndWorkspaceId(documentId, workspaceId);
        }
        documentRepository.delete(doc);

        if (storageObjectDeleter != null && storageKey != null && !storageKey.isBlank()
                && !documentRepository.existsByStorageObjectKeyAndDocumentIdNot(storageKey, documentId)) {
            storageObjectDeleter.deleteObject(storageKey);
        }
    }

    /**
     * Lists non-temporary workspaces for a user, optionally filtered by {@link WorkspaceMode}.
     */
    @Transactional(readOnly = true)
    public List<WorkspaceSummaryItemDTO> listWorkspaces(String clerkUserId, WorkspaceMode mode) {
        requireNonBlankUser(clerkUserId);
        List<LegalWorkspace> workspaces = (mode != null)
                ? workspaceRepository.findByClerkUserIdAndModeAndTemporaryFalseOrderByUpdatedAtDesc(clerkUserId, mode)
                : workspaceRepository.findByClerkUserIdAndTemporaryFalseOrderByUpdatedAtDesc(clerkUserId);

        return workspaces.stream()
                .map(ws -> {
                    String linkedTitle = (ws.getMode() == WorkspaceMode.QUICK_CONSULT && ws.getClientName() != null)
                            ? ws.getClientName()
                            : null;
                    boolean hasArgs = argumentSheetRepository != null
                            && argumentSheetRepository.existsByWorkspaceId(ws.getWorkspaceId());
                    return WorkspaceSummaryItemDTO.from(ws, linkedTitle, hasArgs);
                })
                .toList();
    }

    /**
     * Loads a workspace and its document catalog for the authenticated tenant.
     */
    @Transactional(readOnly = true)
    public WorkspaceDetailResponse getWorkspaceDetail(UUID workspaceId, String clerkUserId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        List<WorkspaceDocument> docs = documentRepository
                .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId);

        List<WorkspaceDocumentSummary> docSummaries = docs.stream()
                .filter(WorkspaceDocument::isActive)
                .map(WorkspaceDocumentSummary::fromEntity)
                .toList();

        return new WorkspaceDetailResponse(workspace, docSummaries);
    }

    /**
     * Atomically applies manual lawyer overrides and field locks to a workspace's {@link CaseFactLedger}.
     */
    @Transactional
    public CaseFactLedger updateFactLedger(UUID workspaceId, String clerkUserId, UpdateWorkspaceFactsRequest request) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        if (request == null) {
            return workspace.getFactLedger();
        }

        if (request.partyPerspective() != null) {
            workspace.setPartyPerspective(request.partyPerspective());
        }

        CaseFactLedger updatedLedger = factReconcilerService.applyLawyerOverride(
                workspace.getFactLedger(),
                request.updatedFacts(),
                request.updatedRuleFacts(),
                request.fieldsToLock()
        );

        workspace.setFactLedger(updatedLedger);
        workspace.setUpdatedAt(Instant.now());
        workspaceRepository.save(workspace);
        return updatedLedger;
    }

    /**
     * Loads the manifest and structured summary for a tenant-scoped workspace document.
     */
    @Transactional(readOnly = true)
    public DocumentDetailSummaryResponse getDocumentSummary(UUID workspaceId, UUID documentId, String clerkUserId) {
        WorkspaceDocument doc = documentRepository
                .findByDocumentIdAndWorkspaceIdAndClerkUserIdAndDeletedAtIsNull(documentId, workspaceId, clerkUserId)
                .filter(WorkspaceDocument::isActive)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Document not found: " + documentId));

        return new DocumentDetailSummaryResponse(
                doc.getDocumentId(),
                doc.getFileName(),
                doc.getOkfManifest(),
                doc.getStructuredSummary()
        );
    }

    /**
     * Returns the current canonical {@link CaseFactLedger} version for a workspace.
     */
    @Transactional(readOnly = true)
    public int getFactLedgerVersion(UUID workspaceId, String clerkUserId) {
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .map(ws -> ws.getFactLedger() != null ? ws.getFactLedger().version() : 1)
                .orElse(1);
    }

    /**
     * Initializes a fast Quick Consult workspace ("Normal Usage").
     */
    @Transactional
    public LegalWorkspace createQuickConsult(String clerkUserId, PartyPerspective perspective) {
        requireNonBlankUser(clerkUserId);
        log.info("Creating Quick Consult workspace for user: {}", clerkUserId);

        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(UUID.randomUUID());
        workspace.setClerkUserId(clerkUserId);
        workspace.setMode(WorkspaceMode.QUICK_CONSULT);
        workspace.setPartyPerspective(perspective != null ? perspective : PartyPerspective.CLAIMANT_PETITIONER);
        workspace.setTitle("Quick Consult");
        workspace.setFactLedger(CaseFactLedger.empty());
        workspace.setCreatedAt(Instant.now());
        workspace.setUpdatedAt(Instant.now());

        return workspaceRepository.save(workspace);
    }

    /**
     * Directly creates a formal Case Project workspace ("Case Related").
     */
    @Transactional
    public LegalWorkspace createCaseProject(String clerkUserId, String caseTitle, String clientName, PartyPerspective perspective) {
        return createCaseProject(clerkUserId, new CreateCaseProjectRequest(caseTitle, clientName, perspective));
    }

    /**
     * Unified Matter creation supporting all Pillar 2 entry paths ({@code BULK_RECORD_DUMP},
     * {@code MANUAL_METADATA}, {@code QUICK_FACTS_ONLY}, {@code EXISTING_MATTER_NEXT_STAGE})
     * and optional structured metadata, initial narrative triage, and context notes.
     */
    @Transactional
    public LegalWorkspace createCaseProject(String clerkUserId, CreateCaseProjectRequest request) {
        requireNonBlankUser(clerkUserId);
        String caseTitle = request != null ? request.caseTitle() : null;
        String clientName = request != null ? request.clientName() : null;
        PartyPerspective perspective = request != null ? request.resolvedPerspective() : PartyPerspective.CLAIMANT_PETITIONER;

        log.info("Creating Case Project workspace '{}' for client '{}'", caseTitle, clientName);

        Instant now = Instant.now();
        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(UUID.randomUUID());
        workspace.setClerkUserId(clerkUserId);
        workspace.setMode(WorkspaceMode.CASE_PROJECT);
        workspace.setTitle(caseTitle != null && !caseTitle.isBlank() ? caseTitle.trim() : "Untitled Case Matter");
        workspace.setClientName(clientName != null && !clientName.isBlank() ? clientName.trim() : null);
        workspace.setPartyPerspective(perspective);
        workspace.setFactLedger(CaseFactLedger.empty());
        workspace.setCreatedAt(now);
        workspace.setUpdatedAt(now);
        workspace.setPromotedAt(now);

        if (request != null) {
            workspace.setEntryPath(request.entryPath());
            workspace.setOutputGoal(request.outputGoal());
            boolean hasManualMeta = applyManualMetadataFields(
                    workspace,
                    request.cnrNumber(),
                    request.courtName(),
                    request.caseNumber(),
                    request.nextHearingDate(),
                    request.litigationStage()
            );
            if (hasManualMeta) {
                workspace.setMetadataSource(com.app.refirm.workspace.domain.MatterMetadataSource.MANUAL);
            }
        }

        LegalWorkspace saved = workspaceRepository.save(workspace);

        if (request != null && request.initialContextNote() != null && !request.initialContextNote().isBlank()
                && contextNoteRepository != null) {
            com.app.refirm.workspace.entity.WorkspaceContextNote note = new com.app.refirm.workspace.entity.WorkspaceContextNote();
            note.setNoteId(UUID.randomUUID());
            note.setWorkspaceId(saved.getWorkspaceId());
            note.setClerkUserId(clerkUserId);
            note.setCategory(com.app.refirm.workspace.domain.ContextNoteCategory.GENERAL);
            note.setContent(request.initialContextNote().trim());
            note.setPinnedToDrafting(true);
            note.setCreatedAt(now);
            note.setUpdatedAt(now);
            contextNoteRepository.save(note);
        }

        if (request != null && request.initialNarrative() != null && !request.initialNarrative().isBlank()
                && triagePipelineOrchestrator != null) {
            return runStrategicTriageInWorkspace(
                    saved.getWorkspaceId(),
                    clerkUserId,
                    request.initialNarrative().trim(),
                    ""
            );
        }

        return saved;
    }

    /**
     * Updates advocate-entered structured court/case metadata and marks {@code metadataSource = MANUAL}
     * so automated PDF extraction never overwrites manual court entries.
     */
    @Transactional
    public LegalWorkspace updateWorkspaceMetadata(
            UUID workspaceId,
            String clerkUserId,
            UpdateWorkspaceMetadataRequest request
    ) {
        LegalWorkspace workspace = requireOwnedWorkspaceForUpdate(workspaceId, clerkUserId, null);
        if (request != null) {
            if (request.entryPath() != null) {
                workspace.setEntryPath(request.entryPath());
            }
            if (request.outputGoal() != null) {
                workspace.setOutputGoal(request.outputGoal());
            }
            applyManualMetadataFields(
                    workspace,
                    request.cnrNumber(),
                    request.courtName(),
                    request.caseNumber(),
                    request.nextHearingDate(),
                    request.litigationStage()
            );
            workspace.setMetadataSource(com.app.refirm.workspace.domain.MatterMetadataSource.MANUAL);
            workspace.setUpdatedAt(Instant.now());
        }
        return workspaceRepository.save(workspace);
    }

    private boolean applyManualMetadataFields(
            LegalWorkspace workspace,
            String cnrNumber,
            String courtName,
            String caseNumber,
            java.time.LocalDate nextHearingDate,
            String litigationStage
    ) {
        boolean any = false;
        if (cnrNumber != null && !cnrNumber.isBlank()) {
            workspace.setCnrNumber(cnrNumber.trim());
            any = true;
        }
        if (courtName != null && !courtName.isBlank()) {
            workspace.setCourtName(courtName.trim());
            any = true;
        }
        if (caseNumber != null && !caseNumber.isBlank()) {
            workspace.setCaseNumber(caseNumber.trim());
            any = true;
        }
        if (nextHearingDate != null) {
            workspace.setNextHearingDate(nextHearingDate);
            any = true;
        }
        if (litigationStage != null && !litigationStage.isBlank()) {
            workspace.setLitigationStage(litigationStage.trim());
            any = true;
        }
        return any;
    }

    /**
     * Promotes an existing Quick Consult workspace to a formal Case Project.
     * Atomically locks the case parameters and sets inclusion flags for uploaded evidence.
     */
    @Transactional
    public LegalWorkspace promoteToCaseProject(
            UUID workspaceId,
            String clerkUserId,
            String caseTitle,
            String clientName,
            PartyPerspective perspective,
            List<UUID> excludedDocumentIds
    ) {
        log.info("Promoting workspace {} to CASE_PROJECT. Title: '{}', Client: '{}'", workspaceId, caseTitle, clientName);

        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found or access denied: " + workspaceId));

        workspace.setMode(WorkspaceMode.CASE_PROJECT);
        workspace.setTemporary(false);
        if (caseTitle != null && !caseTitle.isBlank()) {
            workspace.setTitle(caseTitle);
        }
        if (clientName != null) {
            workspace.setClientName(clientName);
        }
        if (perspective != null) {
            workspace.setPartyPerspective(perspective);
        }
        workspace.setPromotedAt(Instant.now());
        workspace.setUpdatedAt(Instant.now());

        // Process excluded documents if specified
        if (excludedDocumentIds != null && !excludedDocumentIds.isEmpty()) {
            List<WorkspaceDocument> docs = documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId);
            for (WorkspaceDocument doc : docs) {
                if (doc.isActive() && excludedDocumentIds.contains(doc.getDocumentId())) {
                    doc.setIncludedInCaseContext(false);
                    documentRepository.save(doc);
                    log.info("Document {} excluded from case context in workspace {}", doc.getDocumentId(), workspaceId);
                }
            }
        }

        return workspaceRepository.save(workspace);
    }

    /**
     * Runs the strategic two-pass triage pipeline inside an existing workspace.
     * Reconciles extracted facts against the workspace fact ledger, strictly respecting lawyer locks.
     */
    public LegalWorkspace runStrategicTriageInWorkspace(
            UUID workspaceId,
            String clerkUserId,
            String userNarrative,
            String userLocation
    ) {
        log.info("Running strategic triage in workspace {} for narrative length {}",
                workspaceId, userNarrative != null ? userNarrative.length() : 0);

        LegalWorkspace initialWorkspace = executeInTransaction(() -> requireOwnedWorkspace(workspaceId, clerkUserId));

        // 1. Execute deterministic pipeline with context retention outside DB transaction
        TriagePipelineResult result = triagePipelineOrchestrator.executeWithContext(userNarrative, userLocation);

        ExtractedFacts extractedFacts = result.draftingContext() != null ? result.draftingContext().facts() : null;

        // 2. Synthesize lightweight rule facts from extracted facts
        ExtractedFactsDTO ruleFacts = synthesizeRuleFacts(extractedFacts, userLocation);

        // 3. Atomically reconcile and persist updated workspace state
        return executeInTransaction(() -> {
            LegalWorkspace workspace = requireOwnedWorkspaceForUpdate(workspaceId, clerkUserId, initialWorkspace);

            if (factProposalService != null) {
                factProposalService.reconcileAndPersist(
                        workspace,
                        extractedFacts,
                        ruleFacts,
                        FactReconcilerService.FactSourceContext.empty()
                );
            } else {
                CaseFactLedger reconciledLedger = factReconcilerService.reconcile(
                        workspace.getFactLedger(),
                        extractedFacts,
                        ruleFacts
                );
                workspace.setFactLedger(reconciledLedger);
                boolean isDomainLocked = reconciledLedger != null
                        && reconciledLedger.lawyerLockedFields() != null
                        && reconciledLedger.lawyerLockedFields().contains("domain");

                if (!isDomainLocked && extractedFacts != null && extractedFacts.domain() != null) {
                    workspace.setPrimaryDomain(extractedFacts.domain());
                }
            }
            workspace.setLatestDraftingContext(result.draftingContext());
            workspace.setLatestBriefMarkdown(result.briefMarkdown());
            workspace.setUpdatedAt(Instant.now());

            workspace.getChatHistory().add(new ConversationTurn("USER", userNarrative, Instant.now()));
            workspace.getChatHistory().add(new ConversationTurn("AI", result.briefMarkdown(), Instant.now()));

            return workspaceRepository.save(workspace);
        });
    }

    /**
     * Ingests a raw file (PDF, image, TXT, MD) into a workspace document vault.
     * Supports SHA-256 duplicate caching per user, hybrid PDFBox + Vision OCR extraction,
     * per-page quality validation, Map-Reduce OKF indexing, and safe fact reconciliation
     * (strictly avoiding Precedent Contamination).
     */
    public WorkspaceDocument ingestDocument(
            UUID workspaceId,
            String clerkUserId,
            String fileName,
            DocumentType documentType,
            byte[] fileBytes
    ) {
        return ingestDocument(workspaceId, clerkUserId, fileName, documentType, fileBytes, null);
    }

    /**
     * Ingests a raw file (PDF, image, TXT, MD) with optional pre-uploaded object storage key
     * so temporary orphan blobs can be cleaned up cleanly upon upstream OCR outage.
     */
    public WorkspaceDocument ingestDocument(
            UUID workspaceId,
            String clerkUserId,
            String fileName,
            DocumentType documentType,
            byte[] fileBytes,
            String storageObjectKey
    ) {
        long ingestStartNs = System.nanoTime();
        log.info("Ingesting document (workspace={}, type={}, bytes={})",
                workspaceId, documentType, fileBytes != null ? fileBytes.length : 0);

        if (pageExtractor == null || qualityGate == null || okfIndexer == null) {
            throw new IllegalStateException("Document ingestion pipeline components are not configured");
        }

        DocumentType effectiveType = documentType != null ? documentType : DocumentType.EVIDENCE_OTHER;

        // 0a. Fast 0-byte guard before SHA-256 hashing, cache lookups, PDFBox, or Vision OCR
        if (fileBytes == null || fileBytes.length == 0) {
            return executeInTransaction(() -> {
                requireOwnedWorkspace(workspaceId, clerkUserId);
                long elapsedMs = (System.nanoTime() - ingestStartNs) / 1_000_000L;
                DocumentIngestionTelemetry telemetry = new DocumentIngestionTelemetry(
                        0, 0, 0, 0, 0, resolveOcrModelName(), elapsedMs
                );
                WorkspaceDocument emptyDoc = persistFailedDocument(
                        workspaceId,
                        clerkUserId,
                        fileName,
                        effectiveType,
                        0,
                        null,
                        IngestionStatus.FAILED_EMPTY_FILE,
                        "Uploaded file is empty (0 bytes).",
                        telemetry
                );
                logIngestionTelemetry(workspaceId, emptyDoc, telemetry);
                return emptyDoc;
            });
        }

        String sha256Hash = computeSha256Hex(fileBytes);

        // 0b. Check tenant access, same-workspace duplicate idempotency, and cross-workspace SHA-256 cache
        InitialIngestCheck initialCheck = executeInTransaction(() -> {
            LegalWorkspace workspace = requireOwnedWorkspace(workspaceId, clerkUserId);
            if (sha256Hash != null) {
                Optional<WorkspaceDocument> sameWorkspaceOpt = documentRepository
                        .findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                                workspaceId,
                                clerkUserId,
                                sha256Hash,
                                USABLE_INGESTION_STATUSES
                        )
                        .filter(d -> d.getDeletedAt() == null && !d.isStorageDeletePending());
                if (sameWorkspaceOpt.isPresent()) {
                    log.info("Same-workspace SHA-256 idempotent hit (workspace={}, docId={})",
                            workspaceId, sameWorkspaceOpt.get().getDocumentId());
                    return new InitialIngestCheck(workspace, sameWorkspaceOpt.get());
                }

                Optional<WorkspaceDocument> cachedOpt = documentRepository
                        .findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                                clerkUserId,
                                sha256Hash,
                                USABLE_INGESTION_STATUSES
                        )
                        .filter(d -> d.getDeletedAt() == null && !d.isStorageDeletePending());
                if (cachedOpt.isPresent()) {
                    WorkspaceDocument cloned = cloneFromCachedDocument(
                            workspace, workspaceId, clerkUserId, fileName, effectiveType, sha256Hash, cachedOpt.get()
                    );
                    return new InitialIngestCheck(workspace, cloned);
                }
            }
            return new InitialIngestCheck(workspace, null);
        });

        if (initialCheck.cachedOrExistingDoc() != null) {
            return initialCheck.cachedOrExistingDoc();
        }

        // 1. Extract raw text page-by-page (Hybrid PDFBox + Vision OCR) outside DB transaction
        List<ExtractedPage> pages;
        try {
            pages = pageExtractor.extractPages(fileName, fileBytes);
        } catch (OcrProviderUnavailableException outage) {
            log.warn("Vision OCR provider chain unavailable during ingestion (workspace={}, retryAfterSeconds={}, attemptedModels={}); persisting zero DB rows",
                    workspaceId, outage.getRetryAfterSeconds(), outage.getAttemptedModels());
            cleanupOrphanStorageBlobIfUnused(storageObjectKey);
            throw outage;
        } catch (DocumentExtractionException dee) {
            long elapsedMs = (System.nanoTime() - ingestStartNs) / 1_000_000L;
            DocumentIngestionTelemetry telemetry = new DocumentIngestionTelemetry(
                    0, 0, 0, 0, 0, resolveOcrModelName(), elapsedMs
            );
            log.warn("Document intake/extraction failed cleanly (workspace={}, status={})",
                    workspaceId, dee.getFailureStatus());
            return executeInTransaction(() -> {
                WorkspaceDocument failedDoc = persistFailedDocument(
                        workspaceId,
                        clerkUserId,
                        fileName,
                        effectiveType,
                        0,
                        sha256Hash,
                        dee.getFailureStatus(),
                        dee.getMessage(),
                        telemetry
                );
                logIngestionTelemetry(workspaceId, failedDoc, telemetry);
                return failedDoc;
            });
        }

        // 2. Evaluate OCR & document legibility
        OcrQualityGate.QualityCheckResult quality = qualityGate.evaluate(pages);

        if (!quality.passed()) {
            long elapsedMs = (System.nanoTime() - ingestStartNs) / 1_000_000L;
            List<ExtractedPage> inspectedPages = quality.sanitizedPages() != null && !quality.sanitizedPages().isEmpty()
                    ? quality.sanitizedPages()
                    : (pages != null ? pages : List.of());
            DocumentIngestionTelemetry telemetry = computeTelemetry(inspectedPages, elapsedMs);
            int totalPagesCount = pages != null ? pages.size() : 0;

            return executeInTransaction(() -> {
                WorkspaceDocument failedDoc = persistFailedDocument(
                        workspaceId,
                        clerkUserId,
                        fileName,
                        effectiveType,
                        totalPagesCount,
                        sha256Hash,
                        IngestionStatus.FAILED_LOW_QUALITY,
                        quality.failureReason(),
                        telemetry
                );
                logIngestionTelemetry(workspaceId, failedDoc, telemetry);
                return failedDoc;
            });
        }

        List<ExtractedPage> sanitizedPages = quality.sanitizedPages() != null ? quality.sanitizedPages() : List.of();

        // 3. Index Page-OKF manifest, rich summary, and facts via Map-Reduce LLM outside DB transaction
        DocumentOkfIndexer.IndexingOutput indexingOutput = okfIndexer.indexDocument(
                fileName,
                effectiveType,
                sanitizedPages
        );

        long elapsedMs = (System.nanoTime() - ingestStartNs) / 1_000_000L;
        DocumentIngestionTelemetry telemetry = computeTelemetry(sanitizedPages, elapsedMs);

        // 4–6. Atomically persist document, pages, and reconciled CaseFactLedger under row lock
        return executeInTransaction(() -> {
            LegalWorkspace workspace = (transactionOperations != null)
                    ? requireOwnedWorkspaceForUpdate(workspaceId, clerkUserId)
                    : requireOwnedWorkspaceForUpdate(workspaceId, clerkUserId, initialCheck.workspace());
            WorkspaceDocument savedDoc = persistReadyDocumentAndReconcile(
                    workspace, workspaceId, clerkUserId, fileName, effectiveType,
                    sha256Hash, sanitizedPages, indexingOutput, telemetry,
                    quality.recommendedStatus(), quality.failureReason()
            );
            logIngestionTelemetry(workspaceId, savedDoc, telemetry);
            return savedDoc;
        });
    }

    private WorkspaceDocument persistFailedDocument(
            UUID workspaceId,
            String clerkUserId,
            String fileName,
            DocumentType effectiveType,
            int totalPages,
            String sha256Hash,
            IngestionStatus failureStatus,
            String failureReason,
            DocumentIngestionTelemetry telemetry
    ) {
        WorkspaceDocument failedDoc = new WorkspaceDocument();
        failedDoc.setWorkspaceId(workspaceId);
        failedDoc.setClerkUserId(clerkUserId);
        failedDoc.setFileName(fileName);
        failedDoc.setDocumentType(effectiveType);
        failedDoc.setTotalPages(totalPages);
        failedDoc.setProcessedPages(0);
        failedDoc.setSha256Hash(sha256Hash);
        failedDoc.setIngestionStatus(failureStatus != null ? failureStatus : IngestionStatus.FAILED_LOW_QUALITY);
        failedDoc.setFailureReason(failureReason);
        failedDoc.setIncludedInCaseContext(false);
        failedDoc.setOkfManifest(DocumentOkfManifest.empty());
        failedDoc.setIngestionTelemetry(telemetry);
        failedDoc.setCreatedAt(Instant.now());

        return documentRepository.save(failedDoc);
    }

    private WorkspaceDocument persistReadyDocumentAndReconcile(
            LegalWorkspace workspace,
            UUID workspaceId,
            String clerkUserId,
            String fileName,
            DocumentType effectiveType,
            String sha256Hash,
            List<ExtractedPage> sanitizedPages,
            DocumentOkfIndexer.IndexingOutput indexingOutput,
            DocumentIngestionTelemetry telemetry,
            IngestionStatus finalStatus,
            String warningReason
    ) {
        IngestionStatus effectiveStatus = (finalStatus != null && finalStatus.isUsable())
                ? finalStatus
                : IngestionStatus.READY;
        WorkspaceDocument doc = new WorkspaceDocument();
        doc.setWorkspaceId(workspaceId);
        doc.setClerkUserId(clerkUserId);
        doc.setFileName(fileName);
        doc.setDocumentType(effectiveType);
        doc.setTotalPages(sanitizedPages.size());
        doc.setProcessedPages(sanitizedPages.size());
        doc.setSha256Hash(sha256Hash);
        doc.setIngestionStatus(effectiveStatus);
        doc.setFailureReason(effectiveStatus == IngestionStatus.READY_WITH_WARNINGS ? warningReason : null);
        doc.setIncludedInCaseContext(true);
        doc.setOkfManifest(indexingOutput != null && indexingOutput.manifest() != null
                ? indexingOutput.manifest()
                : DocumentOkfManifest.empty());
        doc.setStructuredSummary(indexingOutput != null ? indexingOutput.summary() : null);
        if (indexingOutput != null && (indexingOutput.extractedFacts() != null || indexingOutput.ruleFacts() != null)) {
            doc.setExtractedFactsSnapshot(new com.app.refirm.workspace.domain.DocumentExtractedSnapshot(
                    indexingOutput.extractedFacts(),
                    indexingOutput.ruleFacts(),
                    indexingOutput.fieldSourcePages(),
                    indexingOutput.fieldExcerpts()
            ));
        }
        doc.setIngestionTelemetry(telemetry);
        doc.setCreatedAt(Instant.now());

        WorkspaceDocument savedDoc = documentRepository.save(doc);

        if (pageRepository != null && !sanitizedPages.isEmpty()) {
            List<WorkspaceDocumentPage> pageEntities = new ArrayList<>(sanitizedPages.size());
            for (ExtractedPage p : sanitizedPages) {
                pageEntities.add(buildPageEntity(
                        savedDoc.getDocumentId(),
                        workspaceId,
                        p.pageNumber(),
                        "# " + fileName + " — Page " + p.pageNumber() + "\n\n" + (p.rawText() != null ? p.rawText() : ""),
                        p.extractionSource(),
                        p.illegible()
                ));
            }
            pageRepository.saveAll(pageEntities);
        }

        // Safe Fact Reconciliation (strictly blocked for JUDGMENT_PRECEDENT to prevent contamination)
        if (effectiveType != DocumentType.JUDGMENT_PRECEDENT && indexingOutput != null
                && (indexingOutput.extractedFacts() != null || indexingOutput.ruleFacts() != null)) {
            reconcileFactLedgerForDocument(
                    workspace,
                    savedDoc.getDocumentId(),
                    savedDoc.getFileName(),
                    indexingOutput.extractedFacts(),
                    indexingOutput.ruleFacts(),
                    indexingOutput.fieldSourcePages(),
                    indexingOutput.fieldExcerpts()
            );
        }

        return savedDoc;
    }

    /**
     * Lists all documents and ingestion statuses for a tenant-owned workspace.
     */
    @Transactional(readOnly = true)
    public List<com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO> listWorkspaceDocuments(
            UUID workspaceId,
            String clerkUserId
    ) {
        requireOwnedWorkspace(workspaceId, clerkUserId);
        int ledgerVersion = getFactLedgerVersion(workspaceId, clerkUserId);
        return documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId)
                .stream()
                .filter(WorkspaceDocument::isActive)
                .map(doc -> com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO.from(doc, ledgerVersion))
                .toList();
    }

    /**
     * Lists all documents and ingestion statuses for a tenant-owned workspace, performing
     * request-time conditional stale recovery (in a separate short transaction) only when the
     * already-loaded rows contain stale {@code PROCESSING} or {@code UPLOADING} documents.
     */
    public List<com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO> listWorkspaceDocuments(
            UUID workspaceId,
            String clerkUserId,
            WorkspaceAsyncIngestionService asyncIngestionService
    ) {
        record LoadedWorkspaceDocuments(int ledgerVersion, List<WorkspaceDocument> docs) {}

        LoadedWorkspaceDocuments initial = executeInTransaction(() -> {
            requireOwnedWorkspace(workspaceId, clerkUserId);
            int ledgerVersion = getFactLedgerVersion(workspaceId, clerkUserId);
            List<WorkspaceDocument> docs = documentRepository
                    .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId);
            return new LoadedWorkspaceDocuments(ledgerVersion, docs);
        });

        List<WorkspaceDocument> docs = initial.docs();
        int ledgerVersion = initial.ledgerVersion();
        if (asyncIngestionService != null
                && asyncIngestionService.recoverStaleDocumentsIfNeeded(clerkUserId, docs) > 0) {
            docs = executeInTransaction(() ->
                    documentRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtAsc(workspaceId, clerkUserId));
        }

        final int finalLedgerVersion = ledgerVersion;
        return docs.stream()
                .filter(WorkspaceDocument::isActive)
                .map(doc -> com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO.from(doc, finalLedgerVersion))
                .toList();
    }

    public DocumentIngestionTelemetry computeTelemetry(List<ExtractedPage> pages, long elapsedMs) {
        return computeTelemetry(pages, elapsedMs, List.of());
    }

    public DocumentIngestionTelemetry computeTelemetry(List<ExtractedPage> pages, long elapsedMs, List<String> extraWarnings) {
        int pdfbox = 0;
        int vision = 0;
        int blankSkipped = 0;
        int illegible = 0;
        int retries = 0;
        int fallbackCount = 0;
        boolean ocrQuotaExceeded = false;
        Set<String> modelsUsed = new LinkedHashSet<>();
        List<Integer> illegiblePageNumbers = new ArrayList<>();
        List<Integer> partialIllegiblePageNumbers = new ArrayList<>();
        List<Integer> redactedPageNumbers = new ArrayList<>();
        if (pages != null) {
            for (ExtractedPage p : pages) {
                retries += Math.max(0, p.ocrRetries());
                if (p.ocrModelUsed() != null && !p.ocrModelUsed().isBlank()) {
                    modelsUsed.add(p.ocrModelUsed());
                }
                if (p.usedFallbackOcr()) {
                    fallbackCount++;
                }
                if (ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED.equals(p.extractionSource())) {
                    ocrQuotaExceeded = true;
                }
                if (ExtractedPage.SOURCE_BLANK_SKIPPED.equals(p.extractionSource())) {
                    blankSkipped++;
                } else if (p.illegible()
                        || ExtractedPage.SOURCE_ILLEGIBLE.equals(p.extractionSource())
                        || ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED.equals(p.extractionSource())) {
                    illegible++;
                    illegiblePageNumbers.add(p.pageNumber());
                } else {
                    if (OcrQualityGate.containsPartialIllegibleMarker(p.rawText())) {
                        partialIllegiblePageNumbers.add(p.pageNumber());
                    }
                    if (OcrQualityGate.containsRedactedMarker(p.rawText())) {
                        redactedPageNumbers.add(p.pageNumber());
                    }
                    if (ExtractedPage.SOURCE_VISION_LLM.equals(p.extractionSource())
                            || ExtractedPage.SOURCE_DOCAI_OCR.equals(p.extractionSource())) {
                        vision++;
                    } else {
                        pdfbox++;
                    }
                }
            }
        }
        String effectiveModel = modelsUsed.isEmpty()
                ? resolveOcrModelName()
                : String.join(",", modelsUsed);
        return new DocumentIngestionTelemetry(
                pdfbox,
                vision,
                blankSkipped,
                illegible,
                retries,
                effectiveModel,
                elapsedMs,
                List.copyOf(modelsUsed),
                fallbackCount,
                fallbackCount > 0,
                illegiblePageNumbers,
                partialIllegiblePageNumbers,
                redactedPageNumbers,
                ocrQuotaExceeded,
                extraWarnings != null ? extraWarnings : List.of()
        );
    }

    private void cleanupOrphanStorageBlobIfUnused(String storageObjectKey) {
        if (storageObjectDeleter == null || storageObjectKey == null || storageObjectKey.isBlank()) {
            return;
        }
        try {
            long references = documentRepository != null
                    ? documentRepository.countByStorageObjectKey(storageObjectKey)
                    : 0L;
            if (references == 0L) {
                storageObjectDeleter.deleteObject(storageObjectKey);
            }
        } catch (Exception e) {
            log.warn("Failed to delete orphan storage object '{}': {}", storageObjectKey, e.getClass().getSimpleName());
        }
    }

    private String resolveOcrModelName() {
        return pageOcrProvider != null ? pageOcrProvider.getProviderModelName() : "none";
    }

    private void logIngestionTelemetry(UUID workspaceId, WorkspaceDocument doc, DocumentIngestionTelemetry telemetry) {
        log.info("Ingestion telemetry: workspaceId={}, documentId={}, status={}, pdfboxPages={}, visionOcrPages={}, "
                        + "blankSkippedPages={}, illegiblePages={}, ocrRetries={}, ocrModel={}, durationMs={}",
                workspaceId,
                doc != null ? doc.getDocumentId() : null,
                doc != null ? doc.getIngestionStatus() : null,
                telemetry.pdfboxPages(),
                telemetry.visionOcrPages(),
                telemetry.blankSkippedPages(),
                telemetry.illegiblePages(),
                telemetry.ocrRetries(),
                telemetry.ocrModel(),
                telemetry.ingestionDurationMs());
    }

    private WorkspaceDocumentPage buildPageEntity(
            UUID documentId,
            UUID workspaceId,
            int pageNumber,
            String pageMarkdown,
            String extractionSource,
            boolean illegible
    ) {
        WorkspaceDocumentPage pageEntity = new WorkspaceDocumentPage();
        pageEntity.setDocumentId(documentId);
        pageEntity.setWorkspaceId(workspaceId);
        pageEntity.setPageNumber(pageNumber);
        pageEntity.setPageMarkdown(pageMarkdown);
        pageEntity.setExtractionSource(
                extractionSource != null && !extractionSource.isBlank()
                        ? extractionSource
                        : ExtractedPage.SOURCE_TEXT
        );
        pageEntity.setIllegible(illegible);
        return pageEntity;
    }

    private LegalWorkspace requireOwnedWorkspaceForUpdate(UUID workspaceId, String clerkUserId) {
        return requireOwnedWorkspaceForUpdate(workspaceId, clerkUserId, null);
    }

    private LegalWorkspace requireOwnedWorkspaceForUpdate(UUID workspaceId, String clerkUserId, LegalWorkspace fallbackWorkspace) {
        Optional<LegalWorkspace> locked = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        if (fallbackWorkspace != null) {
            return fallbackWorkspace;
        }
        return requireOwnedWorkspace(workspaceId, clerkUserId);
    }

    private LegalWorkspace requireOwnedWorkspace(UUID workspaceId, String clerkUserId) {
        return workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found or access denied: " + workspaceId));
    }

    private void requireNonBlankUser(String clerkUserId) {
        if (clerkUserId == null || clerkUserId.isBlank()) {
            throw new IllegalArgumentException("clerkUserId cannot be blank");
        }
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private record InitialIngestCheck(LegalWorkspace workspace, WorkspaceDocument cachedOrExistingDoc) {}

    private WorkspaceDocument cloneFromCachedDocument(
            LegalWorkspace workspace,
            UUID targetWorkspaceId,
            String clerkUserId,
            String fileName,
            DocumentType effectiveType,
            String sha256Hash,
            WorkspaceDocument cachedDoc
    ) {
        log.info("SHA-256 cache hit (targetWorkspace={}, hash={}); cloning document at zero AI cost",
                targetWorkspaceId, sha256Hash);

        WorkspaceDocument clonedDoc = new WorkspaceDocument();
        clonedDoc.setWorkspaceId(targetWorkspaceId);
        clonedDoc.setClerkUserId(clerkUserId);
        clonedDoc.setFileName(fileName);
        clonedDoc.setDocumentType(effectiveType);
        clonedDoc.setTotalPages(cachedDoc.getTotalPages());
        clonedDoc.setProcessedPages(cachedDoc.getTotalPages());
        clonedDoc.setSha256Hash(sha256Hash);
        clonedDoc.setStorageObjectKey(cachedDoc.getStorageObjectKey());
        IngestionStatus clonedStatus = (cachedDoc.getIngestionStatus() != null && cachedDoc.getIngestionStatus().isUsable())
                ? cachedDoc.getIngestionStatus()
                : IngestionStatus.READY;
        clonedDoc.setIngestionStatus(clonedStatus);
        clonedDoc.setFailureReason(clonedStatus == IngestionStatus.READY_WITH_WARNINGS ? cachedDoc.getFailureReason() : null);
        clonedDoc.setIncludedInCaseContext(true);
        clonedDoc.setOkfManifest(cachedDoc.getOkfManifest() != null ? cachedDoc.getOkfManifest() : DocumentOkfManifest.empty());
        clonedDoc.setStructuredSummary(cachedDoc.getStructuredSummary());
        clonedDoc.setExtractedFactsSnapshot(cachedDoc.getExtractedFactsSnapshot());
        clonedDoc.setIngestionTelemetry(cachedDoc.getIngestionTelemetry());
        clonedDoc.setCreatedAt(Instant.now());

        WorkspaceDocument savedDoc = documentRepository.save(clonedDoc);

        if (pageRepository != null) {
            List<WorkspaceDocumentPage> cachedPages = pageRepository.findByDocumentIdOrderByPageNumberAsc(cachedDoc.getDocumentId());
            if (cachedPages != null && !cachedPages.isEmpty()) {
                List<WorkspaceDocumentPage> clonedPages = new ArrayList<>(cachedPages.size());
                for (WorkspaceDocumentPage cachedPage : cachedPages) {
                    clonedPages.add(buildPageEntity(
                            savedDoc.getDocumentId(),
                            targetWorkspaceId,
                            cachedPage.getPageNumber(),
                            cachedPage.getPageMarkdown(),
                            cachedPage.getExtractionSource(),
                            cachedPage.isIllegible()
                    ));
                }
                pageRepository.saveAll(clonedPages);
            }
        }

        // Safe Fact Reconciliation on cache hit (strictly blocked for JUDGMENT_PRECEDENT)
        if (effectiveType != DocumentType.JUDGMENT_PRECEDENT) {
            reconcileFromCachedMetadata(workspace, savedDoc, cachedDoc);
        }

        return savedDoc;
    }

    private void reconcileFactLedgerForDocument(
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
        CaseFactLedger reconciledLedger = factReconcilerService.reconcile(
                workspace.getFactLedger(),
                extractedFacts,
                ruleFacts
        );
        workspace.setFactLedger(reconciledLedger);
        workspace.setUpdatedAt(Instant.now());
        workspaceRepository.save(workspace);
    }

    private void reconcileFromCachedMetadata(LegalWorkspace workspace, WorkspaceDocument savedDoc, WorkspaceDocument cachedDoc) {
        com.app.refirm.workspace.domain.DocumentExtractedSnapshot snapshot = cachedDoc.getExtractedFactsSnapshot();
        if (snapshot != null && (snapshot.extractedFacts() != null || snapshot.ruleEvaluationFacts() != null)) {
            reconcileFactLedgerForDocument(
                    workspace,
                    savedDoc.getDocumentId(),
                    savedDoc.getFileName(),
                    snapshot.extractedFacts(),
                    snapshot.ruleEvaluationFacts(),
                    snapshot.fieldSourcePages(),
                    snapshot.fieldExcerpts()
            );
            return;
        }

        // Fallback for pre-V3 cached documents: extract chronology safely from structuredSummary ONLY,
        // NEVER converting okfManifest.keyEntities() into EntityRole.OPPOSITE_PARTY.
        StructuredDocumentSummary summary = cachedDoc.getStructuredSummary();
        if (summary == null || summary.chronologyOfEvents() == null || summary.chronologyOfEvents().isEmpty()) {
            return;
        }
        List<ChronologyEvent> chronology = summary.chronologyOfEvents().stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(s -> !s.isBlank())
                .map(s -> new ChronologyEvent(null, s, savedDoc.getDocumentId(), savedDoc.getFileName(), null))
                .toList();
        if (chronology.isEmpty()) {
            return;
        }
        ExtractedFacts legacyFallbackFacts = new ExtractedFacts(
                workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain() : LegalDomain.UNKNOWN,
                null,
                null,
                List.of(),
                List.of(),
                0.0,
                chronology,
                List.of(),
                null,
                null,
                null,
                null
        );
        reconcileFactLedgerForDocument(
                workspace,
                savedDoc.getDocumentId(),
                savedDoc.getFileName(),
                legacyFallbackFacts,
                null,
                Map.of(),
                Map.of()
        );
    }

    private String computeSha256Hex(byte[] fileBytes) {
        if (fileBytes == null) {
            return null;
        }
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(fileBytes);
            return HexFormat.of().formatHex(hashBytes);
        } catch (NoSuchAlgorithmException e) {
            log.warn("SHA-256 algorithm unavailable; skipping deduplication hash: {}", e.getMessage());
            return null;
        }
    }

    private ExtractedFactsDTO synthesizeRuleFacts(ExtractedFacts facts, String location) {
        if (facts == null) {
            return new ExtractedFactsDTO(null, null, location, null, null);
        }

        com.app.refirm.rules.model.LegalDomain ruleDomain = facts.domain() != null
                ? com.app.refirm.rules.model.LegalDomain.fromStringSafe(facts.domain().name())
                : null;

        Long amount = facts.estimatedFinancialLoss() != null && facts.estimatedFinancialLoss() > 0.0
                ? Math.round(facts.estimatedFinancialLoss())
                : null;

        String counterparty = facts.oppositeParties() != null && !facts.oppositeParties().isEmpty()
                ? facts.oppositeParties().get(0).name()
                : null;

        return new ExtractedFactsDTO(ruleDomain, amount, location, counterparty, null);
    }
}
