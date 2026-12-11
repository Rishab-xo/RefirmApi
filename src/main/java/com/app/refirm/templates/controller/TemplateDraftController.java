package com.app.refirm.templates.controller;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.templates.controller.dto.AiPopulateRequest;
import com.app.refirm.templates.controller.dto.BlockCommandRequest;
import com.app.refirm.templates.controller.dto.BlockCommandResponse;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.InitializeDraftRequest;
import com.app.refirm.templates.controller.dto.RefineBlockRequest;
import com.app.refirm.templates.controller.dto.ReplaceDocumentBlocksRequest;
import com.app.refirm.templates.controller.dto.UpdateBlockRequest;
import com.app.refirm.templates.controller.dto.UpdateFormatProfileRequest;
import com.app.refirm.templates.controller.dto.WorkspaceDraftDTO;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.domain.TemplateCategory;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateRecommendation;
import com.app.refirm.templates.domain.TemplateStage;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.CourtDraftExportService;
import com.app.refirm.templates.service.CourtDraftExportService.ExportedDocument;
import com.app.refirm.templates.service.DocxDraftImportService;
import com.app.refirm.templates.service.DraftBlockCommandService;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * REST controller for OKF Template Discovery, Procedural Recommendations,
 * 0-Token Draft Initialization, Bounded AI Block Population, and Single-Block Refinement.
 */
@RestController
public class TemplateDraftController {

    private static final Logger log = LoggerFactory.getLogger(TemplateDraftController.class);

    private final TemplateRegistryService registryService;
    private final TemplateRecommendationService recommendationService;
    private final HybridTemplateDraftService draftService;
    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final DraftHealthService draftHealthService;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final DraftBlockCommandService blockCommandService;
    private final DocxDraftImportService docxDraftImportService;
    private final CourtDraftExportService courtDraftExportService;

    public TemplateDraftController(
            TemplateRegistryService registryService,
            TemplateRecommendationService recommendationService,
            HybridTemplateDraftService draftService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository
    ) {
        this(registryService, recommendationService, draftService, workspaceRepository, draftRepository,
                null, null, null, null, null);
    }

    public TemplateDraftController(
            TemplateRegistryService registryService,
            TemplateRecommendationService recommendationService,
            HybridTemplateDraftService draftService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            DraftHealthService draftHealthService,
            WorkspaceArgumentSheetRepository argumentSheetRepository
    ) {
        this(registryService, recommendationService, draftService, workspaceRepository, draftRepository,
                draftHealthService, argumentSheetRepository, null, null, null);
    }

    @Autowired
    public TemplateDraftController(
            TemplateRegistryService registryService,
            TemplateRecommendationService recommendationService,
            HybridTemplateDraftService draftService,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            @Autowired(required = false) DraftHealthService draftHealthService,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) DraftBlockCommandService blockCommandService,
            @Autowired(required = false) DocxDraftImportService docxDraftImportService,
            @Autowired(required = false) CourtDraftExportService courtDraftExportService
    ) {
        this.registryService = registryService;
        this.recommendationService = recommendationService;
        this.draftService = draftService;
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.draftHealthService = draftHealthService;
        this.argumentSheetRepository = argumentSheetRepository;
        this.blockCommandService = blockCommandService;
        this.docxDraftImportService = docxDraftImportService;
        this.courtDraftExportService = courtDraftExportService;
    }

    // ─── 1. TEMPLATE REGISTRY DISCOVERY ───

    @GetMapping({"/templates", "/api/v1.0/templates"})
    public ResponseEntity<List<TemplateManifest>> listTemplates(
            @RequestParam(required = false) TemplateCategory category,
            @RequestParam(required = false) LegalDomain domain,
            @RequestParam(required = false) TemplateStage stage
    ) {
        if (domain != null && stage != null) {
            return ResponseEntity.ok(registryService.getByDomainAndStage(domain, stage));
        }
        if (category != null) {
            return ResponseEntity.ok(registryService.getByCategory(category));
        }
        if (domain != null) {
            return ResponseEntity.ok(registryService.getByDomain(domain));
        }
        return ResponseEntity.ok(registryService.getAllTemplates());
    }

    @GetMapping({"/templates/{templateId}", "/api/v1.0/templates/{templateId}"})
    public ResponseEntity<TemplateManifest> getTemplate(@PathVariable String templateId) {
        try {
            return ResponseEntity.ok(registryService.getTemplateOrThrow(templateId));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    // ─── 2. SMART PROCEDURAL RECOMMENDATIONS ───

    @GetMapping({"/workspaces/{workspaceId}/templates/recommendations", "/api/v1.0/workspaces/{workspaceId}/templates/recommendations"})
    public ResponseEntity<List<TemplateRecommendation>> getRecommendations(
            @PathVariable UUID workspaceId,
            @RequestParam(required = false) TemplateStage stage,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        return ResponseEntity.ok(recommendationService.recommendForWorkspace(workspace, stage));
    }

    // ─── 3. VERSIONED WORKSPACE DRAFTS ───

    @PostMapping({"/workspaces/{workspaceId}/drafts", "/api/v1.0/workspaces/{workspaceId}/drafts"})
    public ResponseEntity<WorkspaceDraftDTO> initializeDraft(
            @PathVariable UUID workspaceId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody(required = false) InitializeDraftRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        if (request != null && request.sourceType() == DraftSourceType.BLANK) {
            try {
                WorkspaceDraft draft = draftService.initializeBlankDraft(
                        workspaceId,
                        clerkUserId,
                        request.title(),
                        request.courtFormatProfile(),
                        request.userProvidedOverrides()
                );
                return ResponseEntity.status(HttpStatus.CREATED)
                        .body(WorkspaceDraftDTO.from(draft, "v1 · Blank draft initialized at 0 tokens", Collections.emptyList()));
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
            }
        }

        if (request == null || request.templateId() == null || request.templateId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "templateId is required unless sourceType is BLANK");
        }

        try {
            WorkspaceDraft draft = draftService.initializeDraft(
                    workspaceId,
                    clerkUserId,
                    request.templateId(),
                    request.userProvidedOverrides()
            );
            return ResponseEntity.status(HttpStatus.CREATED).body(WorkspaceDraftDTO.from(draft, "v1 · Initialized at 0 tokens", Collections.emptyList()));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping(
            value = {"/workspaces/{workspaceId}/drafts/import-docx", "/api/v1.0/workspaces/{workspaceId}/drafts/import-docx"},
            consumes = MediaType.MULTIPART_FORM_DATA_VALUE
    )
    public ResponseEntity<WorkspaceDraftDTO> importDocxDraft(
            @PathVariable UUID workspaceId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String courtFormatProfile
    ) {
        if (docxDraftImportService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DocxDraftImportService is not configured");
        }
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        CourtFormatProfile parsedProfile = null;
        if (courtFormatProfile != null && !courtFormatProfile.isBlank()) {
            try {
                parsedProfile = CourtFormatProfile.fromStringSafe(courtFormatProfile);
            } catch (IllegalArgumentException e) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
            }
        }
        WorkspaceDraft draft = docxDraftImportService.importDocxAsDraft(
                workspaceId, clerkUserId, file, title, parsedProfile
        );
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(WorkspaceDraftDTO.from(draft, "v1 · Imported .docx (" + draft.getDocumentBlocks().size() + " blocks)", Collections.emptyList()));
    }

    @GetMapping({"/workspaces/{workspaceId}/drafts", "/api/v1.0/workspaces/{workspaceId}/drafts"})
    public ResponseEntity<List<WorkspaceDraftDTO>> listDrafts(
            @PathVariable UUID workspaceId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        List<WorkspaceDraft> drafts = draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId).orElse(null);
        WorkspaceArgumentSheet latestSheet = resolveLatestArgumentSheet(workspaceId, clerkUserId);
        List<WorkspaceDraftDTO> dtos = drafts.stream()
                .map(d -> WorkspaceDraftDTO.from(
                        d,
                        "v" + d.getVersion() + " draft",
                        Collections.emptyList(),
                        d.isStaleComparedTo(workspace, latestSheet)
                ))
                .toList();
        return ResponseEntity.ok(dtos);
    }

    @GetMapping({"/workspaces/{workspaceId}/drafts/{draftId}", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}"})
    public ResponseEntity<WorkspaceDraftDTO> getDraft(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId).orElse(null);
        WorkspaceArgumentSheet latestSheet = resolveLatestArgumentSheet(workspaceId, clerkUserId);
        boolean stale = draft.isStaleComparedTo(workspace, latestSheet);
        return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " draft", Collections.emptyList(), stale));
    }

    @PatchMapping({"/workspaces/{workspaceId}/drafts/{draftId}/particulars", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/particulars"})
    public ResponseEntity<WorkspaceDraftDTO> updateParticulars(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody Map<String, String> updatedParticulars
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        try {
            WorkspaceDraft draft = draftService.updateParticulars(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    updatedParticulars
            );
            List<String> modified = updatedParticulars != null ? new ArrayList<>(updatedParticulars.keySet()) : Collections.emptyList();
            return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · Updated particulars; locked blocks intact", modified));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping({"/workspaces/{workspaceId}/drafts/{draftId}/ai-populate", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/ai-populate"})
    public ResponseEntity<WorkspaceDraftDTO> populateAiNarrativeBlocks(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody(required = false) AiPopulateRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        String customInstruction = request != null ? request.customLawyerInstruction() : null;

        try {
            WorkspaceDraft draft = draftService.populateAiNarrativeBlocks(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    customInstruction
            );
            List<String> modified = draft.getGeneratedAiBlocks() != null ? new ArrayList<>(draft.getGeneratedAiBlocks().keySet()) : Collections.emptyList();
            return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · Synthesized AI narrative blocks", modified));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            log.error("AI narrative synthesis failed for draft {}: {}", draftId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
        }
    }

    @PostMapping({"/workspaces/{workspaceId}/drafts/{draftId}/ai-populate-async", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/ai-populate-async"})
    public ResponseEntity<WorkspaceDraftDTO> populateAiNarrativeBlocksAsync(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody(required = false) AiPopulateRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        String customInstruction = request != null ? request.customLawyerInstruction() : null;

        try {
            WorkspaceDraft draft = draftService.populateAiNarrativeBlocksAsync(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    customInstruction
            );
            return ResponseEntity.status(HttpStatus.ACCEPTED)
                    .body(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · AI block synthesis queued", Collections.emptyList()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            log.error("Async AI narrative synthesis failed to queue for draft {}: {}", draftId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
        }
    }

    @GetMapping({"/workspaces/{workspaceId}/drafts/{draftId}/health", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/health"})
    public ResponseEntity<DraftHealthReportDTO> getDraftHealth(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId
    ) {
        if (draftHealthService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DraftHealthService is not configured");
        }
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(draftHealthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId));
    }

    @PatchMapping({"/workspaces/{workspaceId}/drafts/{draftId}/format-profile", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/format-profile"})
    public ResponseEntity<WorkspaceDraftDTO> updateCourtFormatProfile(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody UpdateFormatProfileRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        try {
            WorkspaceDraft draft = draftService.updateCourtFormatProfile(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    request != null ? request.courtFormatProfile() : null
            );
            return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · Updated court format profile", Collections.emptyList()));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping({"/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockKey}/refine", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockKey}/refine"})
    public ResponseEntity<WorkspaceDraftDTO> refineSingleAiBlock(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @PathVariable String blockKey,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody(required = false) RefineBlockRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        String instruction = request != null ? request.lawyerInstruction() : "";
        boolean lock = request != null && request.lockAfterRefine() != null ? request.lockAfterRefine() : true;

        try {
            WorkspaceDraft draft = draftService.refineSingleAiBlock(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    blockKey,
                    instruction,
                    lock
            );
            return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · Refined block '" + blockKey + "'", List.of(blockKey)));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        } catch (IllegalStateException e) {
            log.error("AI refinement failed for block {} in draft {}: {}", blockKey, draftId, e.getMessage(), e);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, e.getMessage());
        }
    }

    @PutMapping({"/workspaces/{workspaceId}/drafts/{draftId}/blocks", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/blocks"})
    public ResponseEntity<WorkspaceDraftDTO> replaceDocumentBlocks(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody ReplaceDocumentBlocksRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        try {
            WorkspaceDraft draft = draftService.replaceDocumentBlocks(
                    workspaceId,
                    draftId,
                    clerkUserId,
                    request != null ? request.blocks() : null,
                    request != null ? request.title() : null,
                    request != null ? request.courtFormatProfile() : null
            );
            return ResponseEntity.ok(WorkspaceDraftDTO.from(
                    draft,
                    "v" + draft.getVersion() + " · Saved full document blocks",
                    Collections.emptyList()
            ));
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    @PostMapping({"/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockId}/command", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockId}/command"})
    public ResponseEntity<BlockCommandResponse> executeBlockCommand(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @PathVariable String blockId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody BlockCommandRequest request
    ) {
        if (blockCommandService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "DraftBlockCommandService is not configured");
        }
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        return ResponseEntity.ok(blockCommandService.executeCommand(workspaceId, draftId, blockId, clerkUserId, request));
    }

    @GetMapping({"/workspaces/{workspaceId}/drafts/{draftId}/export/docx", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/export/docx"})
    public ResponseEntity<byte[]> exportDraftDocx(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestParam(required = false) String profile
    ) {
        if (courtDraftExportService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CourtDraftExportService is not configured");
        }
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        CourtFormatProfile overrideProfile = parseOptionalProfile(profile);
        ExportedDocument exported = courtDraftExportService.exportToDocx(workspaceId, draftId, clerkUserId, overrideProfile);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exported.safeFilename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION)
                .body(exported.bytes());
    }

    @GetMapping({"/workspaces/{workspaceId}/drafts/{draftId}/export/pdf", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/export/pdf"})
    public ResponseEntity<byte[]> exportDraftPdf(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestParam(required = false) String profile
    ) {
        if (courtDraftExportService == null) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CourtDraftExportService is not configured");
        }
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        CourtFormatProfile overrideProfile = parseOptionalProfile(profile);
        ExportedDocument exported = courtDraftExportService.exportToPdf(workspaceId, draftId, clerkUserId, overrideProfile);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + exported.safeFilename() + "\"")
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-store, must-revalidate")
                .header(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, HttpHeaders.CONTENT_DISPOSITION)
                .body(exported.bytes());
    }

    @PatchMapping({"/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockKey}", "/api/v1.0/workspaces/{workspaceId}/drafts/{draftId}/blocks/{blockKey}"})
    public ResponseEntity<WorkspaceDraftDTO> updateAiBlockManually(
            @PathVariable UUID workspaceId,
            @PathVariable UUID draftId,
            @PathVariable String blockKey,
            @RequestHeader(value = "X-Clerk-User-Id", required = false) String headerUserId,
            @RequestBody UpdateBlockRequest request
    ) {
        String clerkUserId = getAuthenticatedUserId(headerUserId);
        try {
            WorkspaceDraft draft;
            if ((request != null && request.rawContent() != null) || blockKey.startsWith("blk_") || blockKey.matches("B\\d{2,}")) {
                String raw = request != null && request.rawContent() != null
                        ? request.rawContent()
                        : (request != null && request.manualMarkdownContent() != null ? request.manualMarkdownContent() : "");
                draft = draftService.updateDocumentBlock(
                        workspaceId,
                        draftId,
                        clerkUserId,
                        blockKey,
                        raw,
                        request != null ? request.lockBlock() : null
                );
            } else {
                String manualContent = request != null && request.manualMarkdownContent() != null ? request.manualMarkdownContent() : "";
                boolean lock = request != null && request.lockBlock() != null ? request.lockBlock() : false;
                draft = draftService.updateAiBlockManually(
                        workspaceId,
                        draftId,
                        clerkUserId,
                        blockKey,
                        manualContent,
                        lock
                );
            }
            return ResponseEntity.ok(WorkspaceDraftDTO.from(draft, "v" + draft.getVersion() + " · Manually updated '" + blockKey + "'", List.of(blockKey)));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage());
        }
    }

    private CourtFormatProfile parseOptionalProfile(String profile) {
        if (profile == null || profile.isBlank()) {
            return null;
        }
        try {
            return CourtFormatProfile.fromStringSafe(profile);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private WorkspaceArgumentSheet resolveLatestArgumentSheet(UUID workspaceId, String clerkUserId) {
        if (argumentSheetRepository == null) {
            return null;
        }
        List<WorkspaceArgumentSheet> sheets = argumentSheetRepository
                .findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        return sheets != null && !sheets.isEmpty() ? sheets.get(0) : null;
    }

    private String getAuthenticatedUserId(String headerUserId) {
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
}
