package com.app.refirm.templates.service;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer.FirewallAuditResult;
import com.app.refirm.inspector.domain.CorpusPrecedentEntry;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.CounselCitationInput;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.RecommendedPrecedentDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeaveMode;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsApplyResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WeavePrecedentsPreviewResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.WovenAuthorityDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.util.JsonFenceSanitizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Surgical block-level precedent weaving engine (Preview -> Diff -> Explicit Apply).
 * Strictly executes LLM calls outside DB transactions, never persists during preview,
 * preserves {@code strategyPlan} and non-target blocks, and guards against concurrent edits via SHA-256 hash checks.
 */
@Service
public class SurgicalPrecedentWeaveService {

    private static final Logger log = LoggerFactory.getLogger(SurgicalPrecedentWeaveService.class);
    private static final int MAX_SELECTED_WEAVE = 3;
    private static final int MAX_AI_PICK_SHORTLIST = 5;
    private static final int MAX_OKF_EXCERPT_CHARS = 900;
    private static final Pattern NUMBERED_PARA_LINE = Pattern.compile("(?m)^\\s*(?:\\*{0,2}\\d+(?:\\.\\d+)?\\.|\\(\\d+\\))\\s+\\S");
    private static final Pattern PRAYER_PARA_XREF = Pattern.compile("(?i)\\b(?:paragraphs?|paras?)\\s+(?:\\d+|[ivxlcdm]+)\\b");

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final CorpusPrecedentRegistryService corpusRegistry;
    private final PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService;
    private final TemplateRegistryService registryService;
    private final DocumentBlockRenderer blockRenderer;
    private final AuthorityFirewallSanitizer firewallSanitizer;
    private final DraftHealthService draftHealthService;
    private final ChatClient chatClient;
    private final ChatClient reasoningChatClient;
    private final boolean useReasoningModel;
    private final TransactionOperations transactionOperations;

    @Autowired
    public SurgicalPrecedentWeaveService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) CorpusPrecedentRegistryService corpusRegistry,
            PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService,
            @Autowired(required = false) TemplateRegistryService registryService,
            @Autowired(required = false) DocumentBlockRenderer blockRenderer,
            @Autowired(required = false) AuthorityFirewallSanitizer firewallSanitizer,
            @Autowired(required = false) DraftHealthService draftHealthService,
            @Qualifier("conversationChatClient") ChatClient chatClient,
            @Autowired(required = false) @Qualifier("reasoningChatClient") ChatClient reasoningChatClient,
            @Value("${app.drafting.use-reasoning-model:false}") boolean useReasoningModel,
            @Autowired(required = false) TransactionOperations transactionOperations
    ) {
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.documentRepository = documentRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.precedentIndexRepository = precedentIndexRepository;
        this.corpusRegistry = corpusRegistry;
        this.searchAndRecommendService = searchAndRecommendService;
        this.registryService = registryService;
        this.blockRenderer = blockRenderer != null ? blockRenderer : new DocumentBlockRenderer();
        this.firewallSanitizer = firewallSanitizer != null ? firewallSanitizer : new AuthorityFirewallSanitizer();
        this.draftHealthService = draftHealthService;
        this.chatClient = chatClient;
        this.reasoningChatClient = reasoningChatClient;
        this.useReasoningModel = useReasoningModel;
        this.transactionOperations = transactionOperations;
    }

    /**
     * Generates a strictly non-persistent preview diff weaving selected or AI-picked precedents into the target block.
     */
    public WeavePrecedentsPreviewResponse previewWeave(
            UUID draftId,
            String clerkUserId,
            UUID expectedWorkspaceId,
            WeavePrecedentsPreviewRequest request
    ) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Weave preview request body is required.");
        }
        WeaveMode mode = request.mode() != null ? request.mode() : WeaveMode.SELECTED;

        // 1. Short read-only DB snapshot (never mutates anything)
        PreviewSnapshot snapshot = executeInTransaction(() -> loadPreviewSnapshot(
                draftId, clerkUserId, expectedWorkspaceId, request.targetBlockKey()));

        String originalContent = snapshot.targetBlock().rawContent() != null ? snapshot.targetBlock().rawContent() : "";
        String baseBlockHash = sha256Hex(originalContent);
        String targetKey = resolveCanonicalBlockKey(snapshot.targetBlock());

        // 2. Resolve authority candidates (SELECTED <= 3, or AI_PICK shortlist <= 5)
        List<WeaveCandidate> candidates = resolveCandidatesForPreview(snapshot, mode, request);
        if (candidates.isEmpty()) {
            return new WeavePrecedentsPreviewResponse(
                    targetKey,
                    baseBlockHash,
                    originalContent,
                    originalContent,
                    List.of(),
                    null,
                    List.of()
            );
        }

        // 3. Hydrate OKF excerpts outside transactions before invoking LLM
        List<WeaveCandidate> enrichedCandidates = hydrateOkfExcerpts(candidates);

        // 4. Invoke active LLM outside any DB transaction
        String rawLlmOutput = resolveActiveChatClient()
                .prompt()
                .system(buildWeaveSystemPrompt(mode))
                .user(buildWeaveUserPrompt(snapshot, targetKey, originalContent, enrichedCandidates,
                        mode, request.instruction()))
                .call()
                .content();

        String cleaned = cleanGeneratedBlockText(rawLlmOutput);
        if (cleaned.isBlank()) {
            cleaned = originalContent;
        }

        // 5. Run AuthorityFirewallSanitizer allowing pre-existing block authorities + candidate authorities
        List<VerifiedPrecedentAuthority> allowedAuthorities = buildFirewallAllowedAuthorities(
                snapshot, enrichedCandidates);
        List<StatutePin> statutePack = snapshot.workspace().getLatestDraftingContext() != null
                ? snapshot.workspace().getLatestDraftingContext().statutePack()
                : List.of();
        FirewallAuditResult auditResult = firewallSanitizer.auditAndSanitizeMarkdown(
                cleaned, statutePack, allowedAuthorities, snapshot.evidenceDocs());
        String sanitized = auditResult.cleanedText();

        List<WovenAuthorityDTO> wovenAuthorities = detectActuallyWovenAuthorities(sanitized, enrichedCandidates);
        String crossRefWarning = detectCrossReferenceWarning(
                targetKey, originalContent, sanitized, snapshot.prayerBlockContent());
        List<String> firewallWarnings = collectFirewallWarnings(auditResult);

        return new WeavePrecedentsPreviewResponse(
                targetKey,
                baseBlockHash,
                originalContent,
                sanitized,
                wovenAuthorities,
                crossRefWarning,
                firewallWarnings
        );
    }

    /**
     * Atomically applies an approved precedent weave diff to the target block after checking optimistic SHA-256 hash.
     */
    public WeavePrecedentsApplyResponse applyWeave(
            UUID draftId,
            String clerkUserId,
            UUID expectedWorkspaceId,
            WeavePrecedentsApplyRequest request
    ) {
        if (request == null || request.targetBlockKey() == null || request.targetBlockKey().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targetBlockKey is required.");
        }
        if (request.expectedBaseBlockHash() == null || request.expectedBaseBlockHash().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedBaseBlockHash is required.");
        }
        if (request.approvedContent() == null || request.approvedContent().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "approvedContent must not be blank.");
        }

        ApplyResult applyResult = executeInTransaction(() -> applyInTransaction(
                draftId, clerkUserId, expectedWorkspaceId, request));

        DraftHealthReportDTO healthReport = draftHealthService != null
                ? draftHealthService.evaluateDraftHealth(applyResult.workspaceId(), draftId, clerkUserId)
                : null;

        return new WeavePrecedentsApplyResponse(
                applyResult.updatedBlock(),
                applyResult.verificationReport(),
                healthReport,
                applyResult.version(),
                applyResult.renderedMarkdown()
        );
    }

    private PreviewSnapshot loadPreviewSnapshot(
            UUID draftId,
            String clerkUserId,
            UUID expectedWorkspaceId,
            String requestedTargetBlockKey
    ) {
        WorkspaceDraft draft = draftRepository.findByDraftIdAndClerkUserId(draftId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
        if (expectedWorkspaceId != null && !expectedWorkspaceId.equals(draft.getWorkspaceId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found in workspace: " + draftId);
        }
        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft AI population is currently running.");
        }

        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(draft.getWorkspaceId(), clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                        "Workspace not found: " + draft.getWorkspaceId()));

        List<DocumentBlock> blocks = draft.getDocumentBlocks() != null ? draft.getDocumentBlocks() : List.of();
        DocumentBlock targetBlock = selectTargetBlock(blocks, requestedTargetBlockKey);
        if (targetBlock == null) {
            String msg = (requestedTargetBlockKey != null && !requestedTargetBlockKey.isBlank())
                    ? "Target block not found: " + requestedTargetBlockKey
                    : "No suitable GROUNDS / SUBMISSIONS block found in draft.";
            HttpStatus status = (requestedTargetBlockKey != null && !requestedTargetBlockKey.isBlank())
                    ? HttpStatus.NOT_FOUND
                    : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, msg);
        }
        requireWeavableBlockType(targetBlock);
        if (isBlockLocked(draft, targetBlock)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Target block is locked; unlock it before weaving precedents.");
        }

        List<WorkspaceDocument> rawEvidenceDocs = documentRepository != null
                ? documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                        workspace.getWorkspaceId(), clerkUserId)
                : List.of();
        List<WorkspaceDocument> evidenceDocs = rawEvidenceDocs != null
                ? rawEvidenceDocs.stream().filter(WorkspaceDocument::isActive).toList()
                : List.of();
        List<WorkspaceSavedAuthority> savedAuthorities = savedAuthorityRepository != null
                ? savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(
                        workspace.getWorkspaceId(), clerkUserId)
                : List.of();
        TemplateManifest manifest = (registryService != null && draft.getTemplateId() != null)
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;

        String factsContent = extractSectionContent(blocks, "FACTS", "CHRONOLOGY", "STATEMENT_OF_FACTS", "BRIEF_FACTS");
        String prayerContent = extractSectionContent(blocks, "PRAYER", "RELIEF");

        return new PreviewSnapshot(
                workspace,
                draft,
                targetBlock,
                evidenceDocs != null ? evidenceDocs : List.of(),
                savedAuthorities != null ? savedAuthorities : List.of(),
                manifest,
                factsContent,
                prayerContent
        );
    }

    private ApplyResult applyInTransaction(
            UUID draftId,
            String clerkUserId,
            UUID expectedWorkspaceId,
            WeavePrecedentsApplyRequest request
    ) {
        // Lock order shared with pin/unpin: LegalWorkspace (only when its JSONB may change) -> WorkspaceDraft.
        LegalWorkspace lockedWorkspace = null;
        if (hasUsableCounselCitations(request.counselSuppliedCitations())) {
            UUID lockWorkspaceId = expectedWorkspaceId != null
                    ? expectedWorkspaceId
                    : draftRepository.findWorkspaceIdByDraftIdAndClerkUserId(draftId, clerkUserId)
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
            lockedWorkspace = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(lockWorkspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
        }

        WorkspaceDraft draft = draftRepository.findByDraftIdAndClerkUserIdForUpdate(draftId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
        if (expectedWorkspaceId != null && !expectedWorkspaceId.equals(draft.getWorkspaceId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found in workspace: " + draftId);
        }
        if (lockedWorkspace != null && !lockedWorkspace.getWorkspaceId().equals(draft.getWorkspaceId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found in workspace: " + draftId);
        }
        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft AI population is currently running.");
        }

        List<DocumentBlock> blocks = draft.getDocumentBlocks() != null
                ? new ArrayList<>(draft.getDocumentBlocks())
                : List.of();
        int targetIdx = findBlockIndex(blocks, request.targetBlockKey());
        if (targetIdx < 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                    "Target block not found: " + request.targetBlockKey());
        }

        DocumentBlock targetBlock = blocks.get(targetIdx);
        requireWeavableBlockType(targetBlock);
        if (isBlockLocked(draft, targetBlock)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Target block is locked; unlock it before applying precedent weave.");
        }

        String currentRaw = targetBlock.rawContent() != null ? targetBlock.rawContent() : "";
        String currentHash = sha256Hex(currentRaw);
        if (!currentHash.equalsIgnoreCase(request.expectedBaseBlockHash().trim())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Target block was modified since preview generation (hash mismatch). Refresh preview.");
        }

        LegalWorkspace workspace = lockedWorkspace != null
                ? lockedWorkspace
                : workspaceRepository.findByWorkspaceIdAndClerkUserId(draft.getWorkspaceId(), clerkUserId)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Workspace not found: " + draft.getWorkspaceId()));

        // Ensure counsel-supplied custom citations are persisted cleanly in WorkspaceSavedAuthority + JSONB ratio map
        List<WeaveCandidate> extraAllowed = persistCounselCitationsIdempotently(
                workspace, clerkUserId, request.counselSuppliedCitations());

        List<WorkspaceDocument> rawEvidenceDocs = documentRepository != null
                ? documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                        workspace.getWorkspaceId(), clerkUserId)
                : List.of();
        List<WorkspaceDocument> evidenceDocs = rawEvidenceDocs != null
                ? rawEvidenceDocs.stream().filter(WorkspaceDocument::isActive).toList()
                : List.of();
        List<WorkspaceSavedAuthority> savedAuthorities = savedAuthorityRepository != null
                ? savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(
                        workspace.getWorkspaceId(), clerkUserId)
                : List.of();

        // Collect all explicitly referenced or pinned authorities so counsel-approved weave passes firewall cleanly
        Set<String> allAuthIds = new LinkedHashSet<>();
        if (draft.getVerificationReport() != null && draft.getVerificationReport().citedAuthorityIds() != null) {
            allAuthIds.addAll(draft.getVerificationReport().citedAuthorityIds());
        }
        if (request.wovenAuthorityIds() != null) {
            request.wovenAuthorityIds().stream().filter(Objects::nonNull).map(String::trim)
                    .filter(s -> !s.isBlank()).forEach(allAuthIds::add);
        }
        List<WeaveCandidate> referencedCandidates = new ArrayList<>(extraAllowed);
        List<String> dbIds = allAuthIds.stream().filter(id -> !id.startsWith("counsel:")).toList();
        Set<String> resolvedDbIds = new HashSet<>();
        if (!dbIds.isEmpty() && precedentIndexRepository != null) {
            for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(dbIds)) {
                resolvedDbIds.add(rec.authorityId());
                referencedCandidates.add(new WeaveCandidate(
                        rec.authorityId(), rec.caseTitle(), rec.primaryCitation(), "SC_VERIFIED", ""));
            }
        }
        if (corpusRegistry != null) {
            for (String dbId : dbIds) {
                if (!resolvedDbIds.contains(dbId)) {
                    corpusRegistry.findById(dbId).ifPresent(entry -> {
                        resolvedDbIds.add(entry.authorityId());
                        referencedCandidates.add(new WeaveCandidate(
                                entry.authorityId(), entry.caseTitle(), entry.primaryCitation(), "SC_VERIFIED", ""));
                    });
                }
            }
        }

        List<VerifiedPrecedentAuthority> allowedAuthorities = buildFirewallAllowedAuthorities(
                workspace, draft, evidenceDocs, savedAuthorities, referencedCandidates);
        List<StatutePin> statutePack = workspace.getLatestDraftingContext() != null
                ? workspace.getLatestDraftingContext().statutePack()
                : List.of();

        String cleanedApproved = cleanGeneratedBlockText(request.approvedContent());
        FirewallAuditResult auditResult = firewallSanitizer.auditAndSanitizeMarkdown(
                cleanedApproved, statutePack, allowedAuthorities, evidenceDocs);
        String finalBlockText = auditResult.cleanedText();

        // Only ids verified against the index/corpus, workspace saved authorities, or this request's
        // newly persisted counsel citations may be recorded as cited; spoofed ids are dropped silently.
        Set<String> verifiedWovenIds = new HashSet<>(resolvedDbIds);
        savedAuthorities.stream().map(WorkspaceSavedAuthority::getAuthorityId)
                .filter(Objects::nonNull).forEach(verifiedWovenIds::add);
        extraAllowed.forEach(c -> verifiedWovenIds.add(c.id()));

        Set<String> mergedBlockCitations = new LinkedHashSet<>(targetBlock.citationsUsed());
        Set<String> newlyAppliedIds = new LinkedHashSet<>();
        if (request.wovenAuthorityIds() != null) {
            for (String id : request.wovenAuthorityIds()) {
                String trimmedId = id != null ? id.trim() : "";
                if (!trimmedId.isEmpty() && verifiedWovenIds.contains(trimmedId)) {
                    mergedBlockCitations.add(trimmedId);
                    newlyAppliedIds.add(trimmedId);
                }
            }
        }
        for (WeaveCandidate extra : extraAllowed) {
            mergedBlockCitations.add(extra.id());
            newlyAppliedIds.add(extra.id());
        }

        BlockStatus nextStatus = targetBlock.type() == BlockType.AI_SECTION
                ? BlockStatus.READY
                : targetBlock.status();
        DocumentBlock editedBlock = targetBlock.withAiUpdate(
                finalBlockText,
                nextStatus,
                targetBlock.locked(),
                List.copyOf(mergedBlockCitations),
                targetBlock.provenanceRefs()
        );
        blocks.set(targetIdx, editedBlock);

        Map<String, String> updatedAiBlocks = new LinkedHashMap<>(
                draft.getGeneratedAiBlocks() != null ? draft.getGeneratedAiBlocks() : Map.of());
        if (targetBlock.aiBlockKey() != null && !targetBlock.aiBlockKey().isBlank()) {
            updatedAiBlocks.put(targetBlock.aiBlockKey(), finalBlockText);
        }

        TemplateManifest manifest = (registryService != null && draft.getTemplateId() != null)
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;
        DocumentBlockRenderer.RenderedBlocksResult rendered = blockRenderer.resolveAndRenderMarkdown(
                blocks,
                draft.getFilledParticulars() != null ? draft.getFilledParticulars() : Map.of(),
                manifest
        );

        draft.setDocumentBlocks(rendered.resolvedBlocks());
        draft.setGeneratedAiBlocks(updatedAiBlocks);
        draft.setMissingParticularKeys(rendered.missingParticularKeys());
        draft.setRenderedMarkdown(rendered.renderedMarkdown());
        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());

        DraftVerificationReport prevReport = draft.getVerificationReport() != null
                ? draft.getVerificationReport()
                : DraftVerificationReport.empty();
        Set<String> mergedDraftCitedIds = new LinkedHashSet<>(prevReport.citedAuthorityIds());
        mergedDraftCitedIds.addAll(newlyAppliedIds);
        List<String> remainingReadyToWeave = prevReport.readyToWeaveAuthorityIds().stream()
                .filter(id -> !newlyAppliedIds.contains(id))
                .toList();

        DraftVerificationReport nextReport = new DraftVerificationReport(
                auditResult.unverifiedCitationsStripped(),
                auditResult.strippedCitations(),
                auditResult.unverifiedDocumentsFlagged(),
                auditResult.flaggedDocuments(),
                List.copyOf(mergedDraftCitedIds),
                prevReport.negativeTreatmentAlerts(),
                Instant.now(),
                prevReport.incompleteSections(),
                auditResult.unverifiedAuthoritiesFlagged(),
                prevReport.strategyPlan(),
                remainingReadyToWeave
        );
        draft.setVerificationReport(nextReport);
        WorkspaceDraft saved = draftRepository.save(draft);

        DocumentBlock persistedTarget = saved.getDocumentBlocks() != null && targetIdx < saved.getDocumentBlocks().size()
                ? saved.getDocumentBlocks().get(targetIdx)
                : editedBlock;

        return new ApplyResult(
                workspace.getWorkspaceId(),
                persistedTarget,
                nextReport,
                saved.getVersion(),
                saved.getRenderedMarkdown()
        );
    }

    private List<WeaveCandidate> resolveCandidatesForPreview(
            PreviewSnapshot snapshot,
            WeaveMode mode,
            WeavePrecedentsPreviewRequest request
    ) {
        if (mode == WeaveMode.SELECTED) {
            List<String> rawIds = request.precedentIds() != null
                    ? request.precedentIds().stream().filter(Objects::nonNull).map(String::trim)
                            .filter(s -> !s.isBlank()).distinct().toList()
                    : List.of();
            List<CounselCitationInput> customInputs = request.customCitations() != null
                    ? request.customCitations().stream()
                            .filter(c -> c != null && c.caseTitle() != null && !c.caseTitle().isBlank()
                                    && c.citation() != null && !c.citation().isBlank())
                            .toList()
                    : List.of();
            int total = rawIds.size() + customInputs.size();
            if (total == 0) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "SELECTED weave mode requires at least 1 precedentId or customCitation.");
            }
            if (total > MAX_SELECTED_WEAVE) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Select at most " + MAX_SELECTED_WEAVE + " precedents per weave operation.");
            }

            List<WeaveCandidate> out = new ArrayList<>(total);
            Map<String, WorkspaceSavedAuthority> savedById = new LinkedHashMap<>();
            for (WorkspaceSavedAuthority sa : snapshot.savedAuthorities()) {
                savedById.put(sa.getAuthorityId(), sa);
            }
            Map<String, String> counselRatios = snapshot.workspace().getLatestDraftingContext() != null
                    ? snapshot.workspace().getLatestDraftingContext().counselAuthorityRatios()
                    : Map.of();

            List<String> dbIds = rawIds.stream().filter(id -> !id.startsWith("counsel:")).toList();
            Map<String, PrecedentIndexRecord> dbRecords = new LinkedHashMap<>();
            if (!dbIds.isEmpty() && precedentIndexRepository != null) {
                for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(dbIds)) {
                    dbRecords.put(rec.authorityId(), rec);
                }
            }

            for (String id : rawIds) {
                if (id.startsWith("counsel:")) {
                    PrecedentWorkspaceSearchAndRecommendService.requireValidCounselIdIfCounsel(id);
                    WorkspaceSavedAuthority sa = savedById.get(id);
                    if (sa == null) {
                        throw new ResponseStatusException(HttpStatus.NOT_FOUND,
                                "Counsel-supplied authority not pinned in workspace: " + id);
                    }
                    String ratio = counselRatios.getOrDefault(id, "");
                    out.add(new WeaveCandidate(id, sa.getCaseTitle(), sa.getPrimaryCitation(), "COUNSEL_SUPPLIED", ratio));
                } else if (dbRecords.containsKey(id)) {
                    PrecedentIndexRecord rec = dbRecords.get(id);
                    out.add(new WeaveCandidate(rec.authorityId(), rec.caseTitle(), rec.primaryCitation(),
                            "SC_VERIFIED", extractRecordRatio(rec)));
                } else if (corpusRegistry != null && corpusRegistry.findById(id).isPresent()) {
                    CorpusPrecedentEntry entry = corpusRegistry.findById(id).get();
                    out.add(new WeaveCandidate(entry.authorityId(), entry.caseTitle(), entry.primaryCitation(),
                            "SC_VERIFIED", entry.summary() != null ? entry.summary() : ""));
                } else if (savedById.containsKey(id)) {
                    WorkspaceSavedAuthority sa = savedById.get(id);
                    out.add(new WeaveCandidate(id, sa.getCaseTitle(), sa.getPrimaryCitation(), "SC_VERIFIED", ""));
                } else {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Precedent not found: " + id);
                }
            }

            for (CounselCitationInput custom : customInputs) {
                String cid = PrecedentWorkspaceSearchAndRecommendService.buildCounselAuthorityId(
                        custom.caseTitle(), custom.citation());
                String ratio = custom.twoLineRatio() != null ? custom.twoLineRatio().trim() : "";
                out.add(new WeaveCandidate(cid, custom.caseTitle().trim(), custom.citation().trim(),
                        "COUNSEL_SUPPLIED", ratio));
            }
            return out;
        }

        // AI_PICK mode: obtain shortlist from zero-LLM recommender (uncited items preferred, up to 5)
        List<RecommendedPrecedentDTO> recs = searchAndRecommendService != null
                ? searchAndRecommendService.recommendForWorkspace(
                        snapshot.workspace().getWorkspaceId(), snapshot.draft().getDraftId(),
                        snapshot.draft().getClerkUserId(), 10)
                : List.of();
        List<WeaveCandidate> candidates = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();

        for (RecommendedPrecedentDTO rec : recs) {
            if (rec.alreadyCitedInDraft() || !seenIds.add(rec.id())) {
                continue;
            }
            if (!"SUPPORTS_CLIENT".equalsIgnoreCase(rec.postureTag()) && candidates.size() >= 2) {
                continue;
            }
            String citation = (rec.neutralCitation() != null && !rec.neutralCitation().isBlank())
                    ? rec.neutralCitation()
                    : (rec.reportedCitation() != null ? rec.reportedCitation() : "");
            candidates.add(new WeaveCandidate(
                    rec.id(), rec.caseTitle(), citation,
                    rec.sourceType() != null ? rec.sourceType() : "SC_VERIFIED",
                    rec.oneLineRatio() != null ? rec.oneLineRatio() : ""));
            if (candidates.size() >= MAX_AI_PICK_SHORTLIST) {
                break;
            }
        }

        // Fallback to uncited pinned workspace authorities if recommender returned none
        if (candidates.isEmpty() && !snapshot.savedAuthorities().isEmpty()) {
            String orig = snapshot.targetBlock().rawContent() != null ? snapshot.targetBlock().rawContent() : "";
            Map<String, String> counselRatios = snapshot.workspace().getLatestDraftingContext() != null
                    ? snapshot.workspace().getLatestDraftingContext().counselAuthorityRatios()
                    : Map.of();
            for (WorkspaceSavedAuthority sa : snapshot.savedAuthorities()) {
                if (!seenIds.add(sa.getAuthorityId())) continue;
                String titleCit = sa.getCaseTitle() + (sa.getPrimaryCitation() != null ? " (" + sa.getPrimaryCitation() + ")" : "");
                if (!orig.isBlank() && AuthorityFirewallSanitizer.matchesAllowedAuthority(orig, titleCit)) {
                    continue;
                }
                boolean isCounsel = sa.getAuthorityId().startsWith("counsel:");
                candidates.add(new WeaveCandidate(
                        sa.getAuthorityId(),
                        sa.getCaseTitle(),
                        sa.getPrimaryCitation() != null ? sa.getPrimaryCitation() : "",
                        isCounsel ? "COUNSEL_SUPPLIED" : "SC_VERIFIED",
                        isCounsel ? counselRatios.getOrDefault(sa.getAuthorityId(), "") : ""));
                if (candidates.size() >= MAX_AI_PICK_SHORTLIST) {
                    break;
                }
            }
        }
        return candidates;
    }

    private List<WeaveCandidate> hydrateOkfExcerpts(List<WeaveCandidate> candidates) {
        List<String> scIds = candidates.stream()
                .filter(c -> "SC_VERIFIED".equals(c.sourceType()))
                .map(WeaveCandidate::id)
                .toList();
        Map<String, String> okfExcerpts = (precedentIndexRepository != null && !scIds.isEmpty())
                ? precedentIndexRepository.findOkfExcerptsByAuthorityIds(scIds)
                : Map.of();

        List<WeaveCandidate> out = new ArrayList<>(candidates.size());
        for (WeaveCandidate c : candidates) {
            String rawOkf = okfExcerpts.get(c.id());
            String bestExcerpt = trimExcerpt(rawOkf);
            if (bestExcerpt.isBlank()) {
                bestExcerpt = c.excerpt();
            }
            out.add(new WeaveCandidate(c.id(), c.title(), c.citation(), c.sourceType(), bestExcerpt));
        }
        return out;
    }

    private String buildWeaveSystemPrompt(WeaveMode mode) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a Senior Indian Litigation Advocate editing ONE specific section of an existing court draft.\n")
                .append("TASK: Surgically weave ONLY the verified judgment(s) supplied below into the existing section prose to connect Law and Facts persuasively.\n")
                .append("STRICT RULES:\n")
                .append("1. PRESERVE ADVOCATE PROSE & FACTS: Retain existing factual assertions, party stances, Annexure references (P-1/R-1), and all {{FACT:...}} placeholders verbatim.\n")
                .append("2. MINIMAL NUMBERING DISRUPTION: Prefer weaving citations and ratio reasoning into existing numbered grounds/submissions rather than renumbering paragraphs unless a genuinely distinct ground must be added.\n")
                .append("3. ZERO HALLUCINATION: Cite ONLY pre-existing judgments already in the section or judgments listed in AUTHORITIES TO WEAVE. Use the exact case title and citation provided.\n");
        if (mode == WeaveMode.AI_PICK) {
            sb.append("4. AI PICK DISCIPLINE: Select and weave ONLY the 1 to 3 strongest, highest-relevance authorities from the shortlist; omit weak/tangential ones.\n");
        } else {
            sb.append("4. SELECTED AUTHORITIES: Weave all provided counsel-selected authorities naturally and rigorously against the record facts.\n");
        }
        sb.append("5. OUTPUT FORMAT: Return ONLY the updated markdown content for the target block. ")
                .append("NO markdown code fences (```), NO <<<BLOCK:...>>> wrappers, NO LaTeX ($...$ or \\(...\\)), ")
                .append("NO spelled-out calendar dates (use DD.MM.YYYY), NO florid adjectives.\n");
        return sb.toString();
    }

    private String buildWeaveUserPrompt(
            PreviewSnapshot snapshot,
            String targetKey,
            String originalContent,
            List<WeaveCandidate> candidates,
            WeaveMode mode,
            String instruction
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("### SECTION TO EDIT: ").append(targetKey);
        if (snapshot.targetBlock().title() != null && !snapshot.targetBlock().title().isBlank()) {
            sb.append(" (").append(snapshot.targetBlock().title()).append(")");
        }
        sb.append("\n");
        if (instruction != null && !instruction.isBlank()) {
            sb.append("Counsel Instruction: ").append(instruction.trim()).append("\n");
        }
        if (snapshot.workspace().getPartyPerspective() != null) {
            sb.append("Client Party Perspective: ")
                    .append(snapshot.workspace().getPartyPerspective().name()).append("\n");
        }
        sb.append("Weave Mode: ").append(mode.name()).append("\n\n");

        CaseFactLedger ledger = snapshot.workspace().getFactLedger();
        if (ledger != null && ledger.extractedFacts() != null) {
            ExtractedFacts ef = ledger.extractedFacts();
            sb.append("### CASE FACT LEDGER SUMMARY\n");
            if (ef.courtForum() != null && !ef.courtForum().isBlank()) {
                sb.append("- Forum: ").append(ef.courtForum()).append("\n");
            }
            if (ef.claimant() != null && ef.claimant().name() != null && !ef.claimant().name().isBlank()) {
                sb.append("- Claimant/Petitioner: ").append(ef.claimant().name()).append("\n");
            }
            if (ef.oppositeParties() != null && !ef.oppositeParties().isEmpty()) {
                String oppNames = ef.oppositeParties().stream()
                        .map(PartyEntity::name)
                        .filter(n -> n != null && !n.isBlank())
                        .collect(java.util.stream.Collectors.joining(", "));
                if (!oppNames.isBlank()) {
                    sb.append("- Opposite Party/Respondent: ").append(oppNames).append("\n");
                }
            }
            if (ef.firOrCaseNumbers() != null && !ef.firOrCaseNumbers().isEmpty()) {
                sb.append("- FIR/Case Nos.: ").append(String.join(", ", ef.firOrCaseNumbers())).append("\n");
            }
            if (ef.chronology() != null && !ef.chronology().isEmpty()) {
                sb.append("- Key Chronology:\n");
                for (ChronologyEvent ev : ef.chronology().stream().limit(6).toList()) {
                    sb.append("  * ").append(ev.date() != null ? ev.date() : "Date").append(": ").append(ev.event()).append("\n");
                }
            }
            sb.append("\n");
        }

        if (!snapshot.evidenceDocs().isEmpty()) {
            String prefix = (snapshot.manifest() != null && snapshot.manifest().annexurePrefix() != null
                    && !snapshot.manifest().annexurePrefix().isBlank())
                    ? snapshot.manifest().annexurePrefix()
                    : "P-";
            sb.append("### RECORD ANNEXURES\n");
            for (int i = 0; i < snapshot.evidenceDocs().size(); i++) {
                WorkspaceDocument doc = snapshot.evidenceDocs().get(i);
                sb.append("- Annexure ").append(prefix).append(i + 1).append(": ")
                        .append(HybridTemplateDraftService.formatAnnexureParticulars(doc, i + 1)).append("\n");
            }
            sb.append("\n");
        }

        if (!snapshot.factsBlockContent().isBlank()) {
            sb.append("### READ-ONLY FACTS BLOCK (Do NOT rewrite; use for factual grounding)\n")
                    .append(trimExcerpt(snapshot.factsBlockContent(), 1600)).append("\n\n");
        }
        if (!snapshot.prayerBlockContent().isBlank()) {
            sb.append("### READ-ONLY PRAYER BLOCK (Check paragraph cross-references)\n")
                    .append(trimExcerpt(snapshot.prayerBlockContent(), 900)).append("\n\n");
        }

        sb.append("### AUTHORITIES TO WEAVE\n");
        for (int i = 0; i < candidates.size(); i++) {
            WeaveCandidate c = candidates.get(i);
            sb.append(i + 1).append(". [").append(c.sourceType()).append("] ").append(c.title());
            if (!c.citation().isBlank()) {
                sb.append(" (").append(c.citation()).append(")");
            }
            sb.append("\n");
            if (!c.excerpt().isBlank()) {
                sb.append("   Ratio / Excerpt: ").append(c.excerpt()).append("\n");
            }
        }
        sb.append("\n");

        sb.append("### CURRENT TARGET BLOCK CONTENT\n").append(originalContent).append("\n");
        return sb.toString();
    }

    private List<VerifiedPrecedentAuthority> buildFirewallAllowedAuthorities(
            PreviewSnapshot snapshot,
            List<WeaveCandidate> candidates
    ) {
        return buildFirewallAllowedAuthorities(
                snapshot.workspace(), snapshot.draft(), snapshot.evidenceDocs(),
                snapshot.savedAuthorities(), candidates);
    }

    private List<VerifiedPrecedentAuthority> buildFirewallAllowedAuthorities(
            LegalWorkspace workspace,
            WorkspaceDraft draft,
            List<WorkspaceDocument> evidenceDocs,
            List<WorkspaceSavedAuthority> savedAuthorities,
            List<WeaveCandidate> candidates
    ) {
        Map<String, VerifiedPrecedentAuthority> byId = new LinkedHashMap<>();

        if (draft.getVerificationReport() != null
                && draft.getVerificationReport().citedAuthorityIds() != null
                && !draft.getVerificationReport().citedAuthorityIds().isEmpty()
                && precedentIndexRepository != null) {
            List<String> dbCited = draft.getVerificationReport().citedAuthorityIds().stream()
                    .filter(id -> id != null && !id.startsWith("counsel:"))
                    .toList();
            if (!dbCited.isEmpty()) {
                for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(dbCited)) {
                    String tc = rec.caseTitle() + (rec.primaryCitation() != null && !rec.primaryCitation().isBlank()
                            ? " (" + rec.primaryCitation() + ")" : "");
                    byId.put(rec.authorityId(), new VerifiedPrecedentAuthority(
                            rec.authorityId(), tc, rec.legalPropositions(), rec.twoLineRatio(), "VERIFIED_CORPUS"));
                }
            }
        }

        if (savedAuthorities != null) {
            for (WorkspaceSavedAuthority sa : savedAuthorities) {
                if (sa.getAuthorityId() == null) continue;
                boolean isCounsel = sa.getAuthorityId().startsWith("counsel:");
                String tc = sa.getCaseTitle() + (sa.getPrimaryCitation() != null && !sa.getPrimaryCitation().isBlank()
                        ? " (" + sa.getPrimaryCitation() + ")" : "");
                byId.putIfAbsent(sa.getAuthorityId(), new VerifiedPrecedentAuthority(
                        sa.getAuthorityId(), tc, List.of(), "",
                        isCounsel ? "COUNSEL_SUPPLIED" : "VERIFIED_CORPUS"));
            }
        }

        if (candidates != null) {
            for (WeaveCandidate c : candidates) {
                String tc = c.titleAndCitation();
                String authType = "COUNSEL_SUPPLIED".equals(c.sourceType()) ? "COUNSEL_SUPPLIED" : "VERIFIED_CORPUS";
                byId.put(c.id(), new VerifiedPrecedentAuthority(
                        c.id(), tc, List.of(), c.excerpt(), authType));
            }
        }
        return List.copyOf(byId.values());
    }

    private List<WeaveCandidate> persistCounselCitationsIdempotently(
            LegalWorkspace workspace,
            String clerkUserId,
            List<CounselCitationInput> customCitations
    ) {
        if (customCitations == null || customCitations.isEmpty()) {
            return List.of();
        }
        List<WeaveCandidate> savedList = new ArrayList<>();
        DraftingContext ctx = workspace.getLatestDraftingContext();
        Map<String, String> nextRatios = new LinkedHashMap<>(
                ctx != null ? ctx.counselAuthorityRatios() : Map.of());
        boolean ctxDirty = false;

        for (CounselCitationInput input : customCitations) {
            if (input == null || input.caseTitle() == null || input.caseTitle().isBlank()
                    || input.citation() == null || input.citation().isBlank()) {
                continue;
            }
            String title = input.caseTitle().trim();
            String cit = input.citation().trim();
            String cid = PrecedentWorkspaceSearchAndRecommendService.buildCounselAuthorityId(title, cit);
            String ratio = input.twoLineRatio() != null ? input.twoLineRatio().trim() : "";

            if (savedAuthorityRepository != null) {
                savedAuthorityRepository.insertIfAbsent(
                        UUID.randomUUID(), workspace.getWorkspaceId(), clerkUserId, cid, title, cit, Instant.now());
            }
            if (!ratio.isBlank() && !ratio.equals(nextRatios.get(cid))) {
                nextRatios.put(cid, ratio);
                ctxDirty = true;
            }
            savedList.add(new WeaveCandidate(cid, title, cit, "COUNSEL_SUPPLIED", ratio));
        }

        if (ctxDirty) {
            DraftingContext base = ctx != null
                    ? ctx
                    : new DraftingContext(workspace.getTitle(), null, List.of(), null);
            workspace.setLatestDraftingContext(base.withCounselAuthorityRatios(nextRatios));
            workspaceRepository.save(workspace);
        }
        return savedList;
    }

    private static List<WovenAuthorityDTO> detectActuallyWovenAuthorities(
            String sanitizedContent,
            List<WeaveCandidate> candidates
    ) {
        if (sanitizedContent == null || sanitizedContent.isBlank() || candidates.isEmpty()) {
            return List.of();
        }
        List<WovenAuthorityDTO> woven = new ArrayList<>();
        for (WeaveCandidate c : candidates) {
            boolean matched = AuthorityFirewallSanitizer.matchesAllowedAuthority(sanitizedContent, c.titleAndCitation())
                    || (!c.citation().isBlank() && sanitizedContent.toLowerCase(Locale.ROOT)
                            .contains(c.citation().toLowerCase(Locale.ROOT)));
            if (matched) {
                woven.add(new WovenAuthorityDTO(c.id(), c.title(), c.citation(), c.sourceType(), c.excerpt()));
            }
        }
        return List.copyOf(woven);
    }

    static String detectCrossReferenceWarning(
            String targetKey,
            String originalContent,
            String proposedContent,
            String prayerContent
    ) {
        if (prayerContent == null || prayerContent.isBlank()
                || !PRAYER_PARA_XREF.matcher(prayerContent).find()) {
            return null;
        }
        int origCount = countNumberedParagraphs(originalContent);
        int nextCount = countNumberedParagraphs(proposedContent);
        if (origCount > 0 && nextCount != origCount) {
            return "Paragraph count in '" + targetKey + "' changed from " + origCount + " to " + nextCount
                    + ", and the PRAYER section references specific paragraph numbers. Review cross-references before export.";
        }
        return null;
    }

    private static int countNumberedParagraphs(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        int count = 0;
        Matcher m = NUMBERED_PARA_LINE.matcher(text);
        while (m.find()) {
            count++;
        }
        return count;
    }

    private static List<String> collectFirewallWarnings(FirewallAuditResult auditResult) {
        if (auditResult == null) {
            return List.of();
        }
        List<String> warnings = new ArrayList<>();
        if (auditResult.strippedCitations() != null) {
            for (String s : auditResult.strippedCitations()) {
                warnings.add("Withheld unverified citation: " + s);
            }
        }
        if (auditResult.unverifiedAuthoritiesFlagged() != null) {
            for (String s : auditResult.unverifiedAuthoritiesFlagged()) {
                warnings.add("Verify against reported judgment: " + s);
            }
        }
        if (auditResult.flaggedDocuments() != null) {
            for (String d : auditResult.flaggedDocuments()) {
                warnings.add("Unverified document reference: " + d);
            }
        }
        return List.copyOf(warnings);
    }

    private static String cleanGeneratedBlockText(String rawOutput) {
        if (rawOutput == null) {
            return "";
        }
        String s = JsonFenceSanitizer.sanitizeMarkdown(rawOutput);
        s = HybridTemplateDraftService.stripDraftPlanBlock(s);
        s = HybridTemplateDraftService.stripStrayProtocolMarkers(s);
        s = HybridTemplateDraftService.stripInlineLatexMath(s);
        return s.trim();
    }

    private DocumentBlock selectTargetBlock(List<DocumentBlock> blocks, String requestedKey) {
        if (blocks == null || blocks.isEmpty()) {
            return null;
        }
        if (requestedKey != null && !requestedKey.isBlank()) {
            int idx = findBlockIndex(blocks, requestedKey);
            return idx >= 0 ? blocks.get(idx) : null;
        }
        DocumentBlock fallbackAi = null;
        DocumentBlock fallbackSub = null;
        for (DocumentBlock b : blocks) {
            String hay = ((b.aiBlockKey() != null ? b.aiBlockKey() : "") + " "
                    + (b.title() != null ? b.title() : "")).toUpperCase(Locale.ROOT);
            if (b.type() == BlockType.AI_SECTION) {
                if (hay.contains("GROUND")) {
                    return b;
                }
                if (fallbackSub == null && (hay.contains("SUBMISSION") || hay.contains("OBJECTION") || hay.contains("LEGAL"))) {
                    fallbackSub = b;
                }
                if (fallbackAi == null) {
                    fallbackAi = b;
                }
            }
        }
        if (fallbackSub != null) return fallbackSub;
        if (fallbackAi != null) return fallbackAi;
        return blocks.stream()
                .filter(b -> b.type() == BlockType.PARAGRAPH && b.rawContent() != null && !b.rawContent().isBlank())
                .findFirst()
                .orElse(null);
    }

    private int findBlockIndex(List<DocumentBlock> blocks, String keyOrId) {
        if (blocks == null || keyOrId == null || keyOrId.isBlank()) {
            return -1;
        }
        String trimmed = keyOrId.trim();
        for (int i = 0; i < blocks.size(); i++) {
            DocumentBlock b = blocks.get(i);
            if (trimmed.equals(b.blockId()) || trimmed.equals(b.aiBlockKey())) {
                return i;
            }
        }
        return -1;
    }

    /** Precedents may only be woven into narrative blocks; formal blocks (cause title, affidavit, ...) are off-limits. */
    private static void requireWeavableBlockType(DocumentBlock block) {
        if (block.type() != BlockType.AI_SECTION && block.type() != BlockType.PARAGRAPH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Precedents can only be woven into AI_SECTION or PARAGRAPH blocks (target is " + block.type() + ").");
        }
    }

    private static boolean hasUsableCounselCitations(List<CounselCitationInput> customCitations) {
        return customCitations != null && customCitations.stream().anyMatch(input -> input != null
                && input.caseTitle() != null && !input.caseTitle().isBlank()
                && input.citation() != null && !input.citation().isBlank());
    }

    private static boolean isBlockLocked(WorkspaceDraft draft, DocumentBlock block) {
        return block.locked() || (block.aiBlockKey() != null && draft.isAiBlockLocked(block.aiBlockKey()));
    }

    private static String resolveCanonicalBlockKey(DocumentBlock block) {
        return (block.aiBlockKey() != null && !block.aiBlockKey().isBlank())
                ? block.aiBlockKey()
                : block.blockId();
    }

    private static String extractSectionContent(List<DocumentBlock> blocks, String... tokens) {
        if (blocks == null || blocks.isEmpty()) {
            return "";
        }
        for (DocumentBlock b : blocks) {
            String hay = ((b.aiBlockKey() != null ? b.aiBlockKey() : "") + " "
                    + (b.title() != null ? b.title() : "")).toUpperCase(Locale.ROOT);
            for (String token : tokens) {
                if (hay.contains(token) && b.rawContent() != null && !b.rawContent().isBlank()) {
                    return b.rawContent();
                }
            }
        }
        return "";
    }

    private static String extractRecordRatio(PrecedentIndexRecord rec) {
        if (rec.twoLineRatio() != null && !rec.twoLineRatio().isBlank()) {
            return rec.twoLineRatio();
        }
        if (rec.iracBrief() != null && rec.iracBrief().ratioDecidendi() != null
                && !rec.iracBrief().ratioDecidendi().isBlank()) {
            return rec.iracBrief().ratioDecidendi();
        }
        if (rec.legalPropositions() != null && !rec.legalPropositions().isEmpty()) {
            return String.join(" ", rec.legalPropositions().stream().limit(2).toList());
        }
        return "";
    }

    private static String trimExcerpt(String raw) {
        return trimExcerpt(raw, MAX_OKF_EXCERPT_CHARS);
    }

    private static String trimExcerpt(String raw, int maxChars) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= maxChars) {
            return cleaned;
        }
        return cleaned.substring(0, maxChars - 3).trim() + "...";
    }

    static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest((input != null ? input : "").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(Objects.hashCode(input));
        }
    }

    private ChatClient resolveActiveChatClient() {
        return (useReasoningModel && reasoningChatClient != null) ? reasoningChatClient : chatClient;
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private record WeaveCandidate(
            String id,
            String title,
            String citation,
            String sourceType,
            String excerpt
    ) {
        String titleAndCitation() {
            return title + (citation != null && !citation.isBlank() ? " (" + citation + ")" : "");
        }
    }

    private record PreviewSnapshot(
            LegalWorkspace workspace,
            WorkspaceDraft draft,
            DocumentBlock targetBlock,
            List<WorkspaceDocument> evidenceDocs,
            List<WorkspaceSavedAuthority> savedAuthorities,
            TemplateManifest manifest,
            String factsBlockContent,
            String prayerBlockContent
    ) {}

    private record ApplyResult(
            UUID workspaceId,
            DocumentBlock updatedBlock,
            DraftVerificationReport verificationReport,
            int version,
            String renderedMarkdown
    ) {}
}
