package com.app.refirm.workspace.controller;

import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.dashboard.dto.MatterDashboardDTOs;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.workspace.controller.dto.*;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.domain.WorkspaceChatResponse;
import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.ingestion.OcrProviderUnavailableException;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.CaseReadinessService;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceAssistantService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import com.app.refirm.workspace.service.WorkspaceContextNoteService;
import com.app.refirm.workspace.service.WorkspaceFactProposalService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspacePromptRouterService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * REST controller managing Refirm LegalWorkspaces, mode promotion, and workspace-scoped triage.
 * Accessible under {@code /api/v1.0/workspaces}.
 */
@RestController
@RequestMapping({"/workspaces", "/api/v1.0/workspaces"})
public class WorkspaceController {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceController.class);

    private final WorkspaceOrchestratorService orchestratorService;
    private final WorkspaceAssistantService assistantService;
    private final WorkspacePromptRouterService promptRouterService;
    private final MatterDashboardService dashboardService;
    private final WorkspaceAsyncIngestionService asyncIngestionService;
    private final WorkspaceFactProposalService factProposalService;
    private final WorkspaceContextNoteService contextNoteService;
    private final CaseReadinessService readinessService;

    @Autowired
    public WorkspaceController(
            WorkspaceOrchestratorService orchestratorService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            FactReconcilerService factReconcilerService,
            @Autowired(required = false) WorkspaceAssistantService assistantService,
            @Autowired(required = false) WorkspacePromptRouterService promptRouterService,
            @Autowired(required = false) MatterDashboardService dashboardService,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) WorkspaceAsyncIngestionService asyncIngestionService,
            @Autowired(required = false) WorkspaceFactProposalService factProposalService,
            @Autowired(required = false) WorkspaceContextNoteService contextNoteService,
            @Autowired(required = false) CaseReadinessService readinessService
    ) {
        this.orchestratorService = orchestratorService;
        this.assistantService = assistantService;
        this.promptRouterService = promptRouterService;
        this.dashboardService = dashboardService;
        this.asyncIngestionService = asyncIngestionService;
        this.factProposalService = factProposalService;
        this.contextNoteService = contextNoteService;
        this.readinessService = readinessService;
    }

    public WorkspaceController(
            WorkspaceOrchestratorService orchestratorService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            FactReconcilerService factReconcilerService,
            WorkspaceAssistantService assistantService,
            WorkspacePromptRouterService promptRouterService,
            MatterDashboardService dashboardService,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            WorkspaceAsyncIngestionService asyncIngestionService
    ) {
        this(orchestratorService, workspaceRepository, documentRepository, factReconcilerService,
                assistantService, promptRouterService, dashboardService, argumentSheetRepository,
                asyncIngestionService, null, null, null);
    }

    public WorkspaceController(
            WorkspaceOrchestratorService orchestratorService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            FactReconcilerService factReconcilerService
    ) {
        this(orchestratorService, workspaceRepository, documentRepository, factReconcilerService,
                null, null, null, null, null, null, null, null);
    }

    /**
     * POST /api/v1.0/workspaces/quick-consult
     * Creates a fast Quick Consult workspace ("Normal Usage").
     */
    @PostMapping("/quick-consult")
    public ResponseEntity<LegalWorkspace> createQuickConsult(
            @RequestBody(required = false) CreateQuickConsultRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        PartyPerspective perspective = request != null && request.perspective() != null
                ? request.perspective()
                : PartyPerspective.CLAIMANT_PETITIONER;

        LegalWorkspace workspace = orchestratorService.createQuickConsult(clerkUserId, perspective);
        return ResponseEntity.status(HttpStatus.CREATED).body(workspace);
    }

    /**
     * POST /api/v1.0/workspaces/case-projects
     * Directly creates a formal Case Project workspace ("Case Related").
     */
    @PostMapping("/case-projects")
    public ResponseEntity<LegalWorkspace> createCaseProject(
            @RequestBody(required = false) CreateCaseProjectRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        LegalWorkspace workspace = orchestratorService.createCaseProject(clerkUserId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(workspace);
    }

    /**
     * PATCH /api/v1.0/workspaces/{workspaceId}/metadata
     * Updates advocate-entered court/CNR/case metadata and sets metadataSource = MANUAL.
     */
    @PatchMapping("/{workspaceId}/metadata")
    public ResponseEntity<LegalWorkspace> updateMetadata(
            @PathVariable UUID workspaceId,
            @RequestBody UpdateWorkspaceMetadataRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(orchestratorService.updateWorkspaceMetadata(workspaceId, clerkUserId, request));
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}/readiness
     * Computes 0-token case readiness and [FILL] missing particulars across 0-doc and populated matters.
     */
    @GetMapping("/{workspaceId}/readiness")
    public ResponseEntity<CaseReadinessResponse> getCaseReadiness(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) String templateId
    ) {
        if (readinessService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Case readiness service not configured");
        }
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(readinessService.evaluateReadiness(workspaceId, clerkUserId, templateId));
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}/fact-proposals?status=PENDING
     * Lists Diff Inbox proposals for advocate review.
     */
    @GetMapping("/{workspaceId}/fact-proposals")
    public ResponseEntity<List<FactProposalDTO>> listFactProposals(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) ProposalStatus status
    ) {
        if (factProposalService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Fact proposal service not configured");
        }
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(factProposalService.listProposals(workspaceId, clerkUserId, status));
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/fact-proposals/{proposalId}/resolve
     * Accepts, merges, or ignores a Diff Inbox proposal atomically under FOR UPDATE workspace locking.
     */
    @PostMapping("/{workspaceId}/fact-proposals/{proposalId}/resolve")
    public ResponseEntity<FactProposalResolutionResponse> resolveFactProposal(
            @PathVariable UUID workspaceId,
            @PathVariable UUID proposalId,
            @RequestBody ResolveFactProposalRequest request
    ) {
        if (factProposalService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Fact proposal service not configured");
        }
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(factProposalService.resolveProposal(workspaceId, proposalId, clerkUserId, request));
    }

    @GetMapping("/{workspaceId}/context-notes")
    public ResponseEntity<List<ContextNoteDTO>> listContextNotes(@PathVariable UUID workspaceId) {
        if (contextNoteService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Context note service not configured");
        }
        return ResponseEntity.ok(contextNoteService.listNotes(workspaceId, getAuthenticatedUserId()));
    }

    @PostMapping("/{workspaceId}/context-notes")
    public ResponseEntity<ContextNoteDTO> createContextNote(
            @PathVariable UUID workspaceId,
            @RequestBody CreateContextNoteRequest request
    ) {
        if (contextNoteService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Context note service not configured");
        }
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(contextNoteService.createNote(workspaceId, getAuthenticatedUserId(), request));
    }

    @PatchMapping("/{workspaceId}/context-notes/{noteId}")
    public ResponseEntity<ContextNoteDTO> updateContextNote(
            @PathVariable UUID workspaceId,
            @PathVariable UUID noteId,
            @RequestBody UpdateContextNoteRequest request
    ) {
        if (contextNoteService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Context note service not configured");
        }
        return ResponseEntity.ok(contextNoteService.updateNote(workspaceId, noteId, getAuthenticatedUserId(), request));
    }

    @DeleteMapping("/{workspaceId}/context-notes/{noteId}")
    public ResponseEntity<Void> deleteContextNote(
            @PathVariable UUID workspaceId,
            @PathVariable UUID noteId
    ) {
        if (contextNoteService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Context note service not configured");
        }
        contextNoteService.deleteNote(workspaceId, noteId, getAuthenticatedUserId());
        return ResponseEntity.noContent().build();
    }

    /**
     * GET /api/v1.0/workspaces?mode=QUICK_CONSULT | CASE_PROJECT
     * Lists workspaces for the advocate's sidebar ("Chat list" vs "Case list").
     */
    @GetMapping
    public ResponseEntity<List<WorkspaceSummaryItemDTO>> listWorkspaces(
            @RequestParam(required = false) WorkspaceMode mode
    ) {
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(orchestratorService.listWorkspaces(clerkUserId, mode));
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}
     * Returns workspace details, factLedger, latestBriefMarkdown, and lightweight document catalog.
     */
    @GetMapping("/{workspaceId}")
    public ResponseEntity<WorkspaceDetailResponse> getWorkspace(
            @PathVariable UUID workspaceId
    ) {
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(orchestratorService.getWorkspaceDetail(workspaceId, clerkUserId));
    }

    /**
     * DELETE /api/v1.0/workspaces/{workspaceId}
     * Permanently deletes a workspace and all cascading child records from the database.
     */
    @DeleteMapping("/{workspaceId}")
    public ResponseEntity<Void> deleteWorkspace(
            @PathVariable UUID workspaceId
    ) {
        String clerkUserId = getAuthenticatedUserId();
        orchestratorService.deleteWorkspace(workspaceId, clerkUserId);
        return ResponseEntity.noContent().build();
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/promote
     * Promotes a QUICK_CONSULT workspace to a CASE_PROJECT.
     */
    @PostMapping("/{workspaceId}/promote")
    public ResponseEntity<?> promoteWorkspace(
            @PathVariable UUID workspaceId,
            @RequestBody PromoteWorkspaceRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Promote request payload is required");
        }

        try {
            if (dashboardService != null) {
                MatterDashboardDTOs.PromoteToMatterRequest dtoReq =
                        new MatterDashboardDTOs.PromoteToMatterRequest(
                                request.caseTitle(),
                                request.clientName(),
                                request.perspective(),
                                request.excludedDocumentIds()
                        );
                return ResponseEntity.ok(dashboardService.promoteToMatter(workspaceId, clerkUserId, dtoReq));
            }

            orchestratorService.promoteToCaseProject(
                    workspaceId,
                    clerkUserId,
                    request.caseTitle(),
                    request.clientName(),
                    request.perspective(),
                    request.excludedDocumentIds()
            );
            return ResponseEntity.ok(null);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    /**
     * POST /api/v1.0/workspaces/{targetMatterWorkspaceId}/attach-chat/{sourceQuickConsultWorkspaceId}
     * Merges chat history, reconciles facts, moves documents and drafts into the target matter.
     */
    @PostMapping("/{targetMatterWorkspaceId}/attach-chat/{sourceQuickConsultWorkspaceId}")
    public ResponseEntity<MatterDashboardDTOs.MatterDashboardResponse> attachChatToMatter(
            @PathVariable UUID targetMatterWorkspaceId,
            @PathVariable UUID sourceQuickConsultWorkspaceId
    ) {
        String clerkUserId = getAuthenticatedUserId();
        if (dashboardService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dashboard service not available");
        }
        try {
            return ResponseEntity.ok(dashboardService.attachChatToMatter(targetMatterWorkspaceId, sourceQuickConsultWorkspaceId, clerkUserId));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}/dashboard
     * Returns full Matter Dashboard War-Room payload (Wireframe 3).
     */
    @GetMapping("/{workspaceId}/dashboard")
    public ResponseEntity<MatterDashboardDTOs.MatterDashboardResponse> getMatterDashboard(
            @PathVariable UUID workspaceId
    ) {
        String clerkUserId = getAuthenticatedUserId();
        if (dashboardService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Dashboard service not available");
        }
        try {
            return ResponseEntity.ok(dashboardService.getDashboard(workspaceId, clerkUserId));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/triage
     * Executes the strategic two-pass pipeline inside a workspace and updates the fact ledger.
     */
    @PostMapping("/{workspaceId}/triage")
    public ResponseEntity<LegalWorkspace> runTriage(
            @PathVariable UUID workspaceId,
            @RequestBody TriageWorkspaceRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        if (request == null || request.userNarrative() == null || request.userNarrative().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Dispute narrative cannot be blank");
        }

        try {
            LegalWorkspace updated = orchestratorService.runStrategicTriageInWorkspace(
                    workspaceId,
                    clerkUserId,
                    request.userNarrative().trim(),
                    request.userLocation() != null ? request.userLocation().trim() : ""
            );
            return ResponseEntity.ok(updated);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/prompt
     * Submits a user prompt from Home Screen or Active Chat with safe execution routing (View 1B).
     */
    @PostMapping({"/{workspaceIdStr}/prompt", "/prompt"})
    public ResponseEntity<WorkspacePromptResponse> submitPrompt(
            @PathVariable(value = "workspaceIdStr", required = false) String workspaceIdStr,
            @RequestBody WorkspacePromptRequest request,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = resolveUserWithTestFallback(headerUserId);

        UUID workspaceId = null;
        if (workspaceIdStr != null && !workspaceIdStr.isBlank() && !"new".equalsIgnoreCase(workspaceIdStr)) {
            try {
                workspaceId = UUID.fromString(workspaceIdStr);
            } catch (OcrProviderUnavailableException e) {
            throw e;
        } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workspaceId: " + workspaceIdStr);
            }
        }

        if (promptRouterService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Prompt router service not initialized");
        }

        WorkspacePromptResponse response = promptRouterService.handlePrompt(workspaceId, clerkUserId, request);
        return ResponseEntity.ok(response);
    }

    /**
     * PATCH /api/v1.0/workspaces/{workspaceId}/facts
     * Allows advocate to manually edit and lock specific fields in CaseFactLedger.
     */
    @PatchMapping("/{workspaceId}/facts")
    public ResponseEntity<CaseFactLedger> updateFactLedger(
            @PathVariable UUID workspaceId,
            @RequestBody UpdateWorkspaceFactsRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId();
        return ResponseEntity.ok(orchestratorService.updateFactLedger(workspaceId, clerkUserId, request));
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/documents
     * Ingests a case document (PDF, TXT, MD) into the workspace vault.
     */
    @PostMapping(value = "/{workspaceId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<WorkspaceDocumentDTO> uploadDocument(
            @PathVariable UUID workspaceId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "documentType", defaultValue = "EVIDENCE_OTHER") DocumentType documentType,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = resolveUserWithTestFallback(headerUserId);

        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "File must not be empty");
        }

        try {
            byte[] bytes = file.getBytes();
            String fileName = file.getOriginalFilename() != null ? file.getOriginalFilename() : "document";
            WorkspaceDocument doc = orchestratorService.ingestDocument(
                    workspaceId,
                    clerkUserId,
                    fileName,
                    documentType,
                    bytes
            );
            int ledgerVersion = orchestratorService.getFactLedgerVersion(workspaceId, clerkUserId);
            return ResponseEntity.status(HttpStatus.CREATED).body(WorkspaceDocumentDTO.from(doc, ledgerVersion));
        } catch (OcrProviderUnavailableException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (Exception e) {
            log.error("Failed to ingest document for workspace {}: {}", workspaceId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to ingest document: " + e.getMessage());
        }
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}/documents
     * Lightweight polling endpoint returning document ingestion statuses, OCR page counts, and error reasons.
     */
    @GetMapping("/{workspaceId}/documents")
    public ResponseEntity<List<WorkspaceDocumentDTO>> listDocuments(
            @PathVariable UUID workspaceId,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = resolveUserWithTestFallback(headerUserId);
        try {
            return ResponseEntity.ok(orchestratorService.listWorkspaceDocuments(workspaceId, clerkUserId));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/documents/upload-url
     * Issues a constrained presigned PUT URL targeting staging S3 via {@code UniversalUploadService}.
     */
    @PostMapping("/{workspaceId}/documents/upload-url")
    public ResponseEntity<PresignedUploadUrlResponse> createUploadUrl(
            @PathVariable UUID workspaceId,
            @RequestBody CreateUploadUrlRequest request
    ) {
        if (asyncIngestionService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Async ingestion service not configured");
        }
        String clerkUserId = requireAuthenticatedUserId();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(asyncIngestionService.createPresignedUpload(workspaceId, clerkUserId, request));
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/documents/{documentId}/confirm-upload
     * Confirms staged upload via {@code UniversalUploadService}, promotes to permanent key,
     * transitions UPLOADING -> PENDING, and queues async OCR.
     */
    @PostMapping("/{workspaceId}/documents/{documentId}/confirm-upload")
    public ResponseEntity<WorkspaceDocumentDTO> confirmUpload(
            @PathVariable UUID workspaceId,
            @PathVariable UUID documentId
    ) {
        if (asyncIngestionService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Async ingestion service not configured");
        }
        String clerkUserId = requireAuthenticatedUserId();
        return ResponseEntity.accepted()
                .body(asyncIngestionService.confirmUploadAndQueue(workspaceId, documentId, clerkUserId));
    }

    /**
     * GET /api/v1.0/workspaces/{workspaceId}/documents/{documentId}/summary
     * Returns the StructuredDocumentSummary and DocumentOkfManifest for a specific document.
     */
    @GetMapping("/{workspaceId}/documents/{documentId}/summary")
    public ResponseEntity<DocumentDetailSummaryResponse> getDocumentSummary(
            @PathVariable UUID workspaceId,
            @PathVariable UUID documentId,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = resolveUserWithTestFallback(headerUserId);

        return ResponseEntity.ok(orchestratorService.getDocumentSummary(workspaceId, documentId, clerkUserId));
    }

    /**
     * POST /api/v1.0/workspaces/{workspaceId}/chat
     * Queries the workspace legal assistant grounded in CaseFactLedger and Page-OKF pinned pages.
     */
    @PostMapping("/{workspaceId}/chat")
    public ResponseEntity<WorkspaceChatResponse> askAssistant(
            @PathVariable UUID workspaceId,
            @RequestBody WorkspaceChatRequest request,
            @RequestHeader(value = "X-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = resolveUserWithTestFallback(headerUserId);

        if (assistantService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Workspace assistant service not initialized");
        }

        if (request == null || request.question() == null || request.question().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Question cannot be blank");
        }

        try {
            WorkspaceChatResponse response = assistantService.askWorkspaceAssistant(
                    workspaceId,
                    clerkUserId,
                    request.question().trim()
            );
            return ResponseEntity.ok(response);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (Exception e) {
            log.error("Error asking workspace assistant for workspace {}: {}", workspaceId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Assistant error: " + e.getMessage());
        }
    }

    private String resolveUserWithTestFallback(String headerUserId) {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null
                && authentication.isAuthenticated()
                && authentication.getName() != null
                && !authentication.getName().isBlank()
                && !"anonymousUser".equalsIgnoreCase(authentication.getName().trim())) {
            return authentication.getName().trim();
        }
        if (headerUserId != null && !headerUserId.isBlank()) {
            return headerUserId.trim();
        }
        return "test_user_dev";
    }

    private String requireAuthenticatedUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equalsIgnoreCase(authentication.getName().trim())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        return authentication.getName().trim();
    }

    private String getAuthenticatedUserId() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getName() == null || "anonymousUser".equalsIgnoreCase(authentication.getName())) {
            return "test_user_dev";
        }
        return authentication.getName();
    }
}
