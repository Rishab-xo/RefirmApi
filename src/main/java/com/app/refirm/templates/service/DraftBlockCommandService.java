package com.app.refirm.templates.service;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer.FirewallAuditResult;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.dto.JudgmentLibraryDTOs.JudgmentSearchResponse;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.JudgmentLibraryService;
import com.app.refirm.templates.controller.dto.BlockCommandRequest;
import com.app.refirm.templates.controller.dto.BlockCommandResponse;
import com.app.refirm.templates.controller.dto.BlockCommandResponse.InsertedCitationDTO;
import com.app.refirm.templates.controller.dto.WorkspaceDraftDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockProvenanceRef;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DraftBlockCommandType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.app.refirm.workspace.service.WorkspacePageSearchService.WorkspacePageHit;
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

import java.time.Instant;
import java.util.*;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Surgical per-block AI command engine supporting preview-by-default diffs
 * and strict 2-step zero-hallucination precedent insertion ({@code ADD_PRECEDENT}).
 * LLM calls are always executed strictly outside database transactions.
 */
@Service
public class DraftBlockCommandService {

    private static final Logger log = LoggerFactory.getLogger(DraftBlockCommandService.class);
    private static final int MAX_FOCUSED_QUERY_TEXT_CHARS = 240;

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceContextNoteRepository contextNoteRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final JudgmentLibraryService judgmentLibraryService;
    private final WorkspacePageSearchService pageSearchService;
    private final LegalRetrievalService legalRetrievalService;
    private final DomainStatuteFilter domainStatuteFilter;
    private final AuthorityFirewallSanitizer firewallSanitizer;
    private final TemplateRegistryService registryService;
    private final DocumentBlockRenderer blockRenderer;
    private final ChatClient chatClient;
    private final ChatClient reasoningChatClient;
    private final boolean useReasoningModel;
    private final TransactionOperations transactionOperations;

    @Autowired
    public DraftBlockCommandService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            @Qualifier("conversationChatClient") ChatClient chatClient,
            @Autowired(required = false) @Qualifier("reasoningChatClient") ChatClient reasoningChatClient,
            @Value("${app.drafting.use-reasoning-model:false}") boolean useReasoningModel,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Autowired(required = false) WorkspaceContextNoteRepository contextNoteRepository,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) JudgmentLibraryService judgmentLibraryService,
            @Autowired(required = false) WorkspacePageSearchService pageSearchService,
            @Autowired(required = false) LegalRetrievalService legalRetrievalService,
            @Autowired(required = false) DomainStatuteFilter domainStatuteFilter,
            @Autowired(required = false) AuthorityFirewallSanitizer firewallSanitizer,
            @Autowired(required = false) TemplateRegistryService registryService,
            @Autowired(required = false) DocumentBlockRenderer blockRenderer
    ) {
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.documentRepository = documentRepository;
        this.chatClient = chatClient;
        this.reasoningChatClient = reasoningChatClient;
        this.useReasoningModel = useReasoningModel;
        this.transactionOperations = transactionOperations;
        this.contextNoteRepository = contextNoteRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.precedentIndexRepository = precedentIndexRepository;
        this.judgmentLibraryService = judgmentLibraryService;
        this.pageSearchService = pageSearchService;
        this.legalRetrievalService = legalRetrievalService;
        this.domainStatuteFilter = domainStatuteFilter != null ? domainStatuteFilter : new DomainStatuteFilter();
        this.firewallSanitizer = firewallSanitizer != null ? firewallSanitizer : new AuthorityFirewallSanitizer();
        this.registryService = registryService;
        this.blockRenderer = blockRenderer != null ? blockRenderer : new DocumentBlockRenderer();
    }

    public BlockCommandResponse executeCommand(
            UUID workspaceId,
            UUID draftId,
            String blockId,
            String clerkUserId,
            BlockCommandRequest request
    ) {
        if (request == null || request.command() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "command is required");
        }
        DraftBlockCommandType command = request.command();
        String instruction = request.instruction() != null ? request.instruction().trim() : "";
        String selectedText = request.selectedText() != null ? request.selectedText().trim() : "";
        boolean applyImmediately = request.shouldApplyImmediately();

        // Step 1: Read-only validation snapshot inside short transaction
        CommandSnapshot snapshot = executeInTransaction(() -> loadValidatedSnapshot(
                workspaceId, draftId, blockId, clerkUserId, command, instruction, selectedText, applyImmediately
        ));

        String originalContent = snapshot.targetBlock().rawContent() != null ? snapshot.targetBlock().rawContent() : "";
        String focusedQuery = buildFocusedQuery(instruction, snapshot.targetBlock().title(),
                !selectedText.isBlank() ? selectedText : originalContent);

        // Step 2: Assemble grounded context strictly outside DB transaction
        List<WorkspacePageHit> pageHits = List.of();
        List<BlockProvenanceRef> provenanceRefs = new ArrayList<>();
        List<StatutePin> allowedStatutes = collectBaselineStatutes(snapshot.workspace(), focusedQuery);

        if (command == DraftBlockCommandType.ADD_DETAIL || command == DraftBlockCommandType.DRAFT_SECTION) {
            pageHits = searchRelevantPages(workspaceId, focusedQuery);
            for (WorkspacePageHit hit : pageHits) {
                if (hit.documentId() != null) {
                    provenanceRefs.add(new BlockProvenanceRef(
                            hit.documentId(),
                            hit.fileName(),
                            hit.pageNumber() >= 1 ? hit.pageNumber() : null
                    ));
                }
            }
            if (legalRetrievalService != null && !focusedQuery.isBlank()) {
                allowedStatutes = enrichWithLegalRetrieval(snapshot.workspace(), focusedQuery, allowedStatutes);
            }
        }

        List<VerifiedPrecedentCandidate> verifiedCandidates = List.of();
        if (command == DraftBlockCommandType.ADD_PRECEDENT) {
            verifiedCandidates = retrieveVerifiedPrecedentsForBlock(snapshot.workspace(), focusedQuery);
            if (verifiedCandidates.isEmpty()) {
                // 0-Hits Guard: NEVER invoke LLM to guess or hallucinate citations
                return new BlockCommandResponse(
                        snapshot.targetBlock().blockId(),
                        command,
                        originalContent,
                        originalContent,
                        null,
                        false,
                        true,
                        "No verified Supreme Court precedent matched this proposition in the corpus. Refine your instruction or pin an authority from Judgments Search.",
                        List.of(),
                        List.of(),
                        null,
                        null
                );
            }
        }

        ChatClient activeClient = resolveActiveChatClient();
        if (activeClient == null) {
            throw new IllegalStateException("ChatClient is not configured for block commands");
        }

        // Step 3: Execute LLM transformation outside @Transactional
        String systemPrompt = buildCommandSystemPrompt(command, snapshot.workspace());
        String userPrompt = buildCommandUserPrompt(
                snapshot, command, instruction, selectedText, originalContent,
                pageHits, allowedStatutes, verifiedCandidates
        );

        String rawModelOutput;
        try {
            rawModelOutput = activeClient.prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (Exception e) {
            log.error("Block command {} failed for draft {} block {}: {}", command, draftId, snapshot.targetBlock().blockId(), e.getMessage(), e);
            throw new IllegalStateException("Block command " + command + " failed: " + e.getMessage(), e);
        }

        String cleanedModelText = JsonFenceSanitizer.sanitizeMarkdown(rawModelOutput);
        cleanedModelText = cleanedModelText != null ? cleanedModelText.trim() : "";

        // Step 4: Firewall verification
        List<VerifiedPrecedentAuthority> firewallPrecedents = toFirewallAuthorities(verifiedCandidates);
        FirewallAuditResult firewallAudit = firewallSanitizer.auditAndSanitizeMarkdown(
                cleanedModelText,
                allowedStatutes,
                firewallPrecedents,
                snapshot.evidenceDocs()
        );
        String safeOutput = firewallAudit.cleanedText() != null ? firewallAudit.cleanedText().trim() : "";

        String proposedSelection = !selectedText.isBlank() ? safeOutput : null;
        String proposedContent = !selectedText.isBlank()
                ? spliceSelection(originalContent, selectedText, safeOutput)
                : safeOutput;

        List<InsertedCitationDTO> insertedCitations = collectReferencedCitations(proposedContent, verifiedCandidates);
        List<BlockProvenanceRef> distinctProvRefs = provenanceRefs.stream().distinct().toList();

        if (!applyImmediately) {
            return new BlockCommandResponse(
                    snapshot.targetBlock().blockId(),
                    command,
                    originalContent,
                    proposedContent,
                    proposedSelection,
                    false,
                    false,
                    null,
                    insertedCitations,
                    distinctProvRefs,
                    firewallAudit,
                    null
            );
        }

        // Step 5: Optional atomic FOR UPDATE persistence when applyImmediately == true
        WorkspaceDraft savedDraft = executeInTransaction(() -> commitBlockCommand(
                workspaceId, draftId, clerkUserId, snapshot.targetBlock().blockId(),
                proposedContent, insertedCitations, distinctProvRefs, firewallAudit
        ));

        WorkspaceDraftDTO dto = WorkspaceDraftDTO.from(
                savedDraft,
                "v" + savedDraft.getVersion() + " · Applied " + command + " to block '" + snapshot.targetBlock().blockId() + "'",
                List.of(snapshot.targetBlock().blockId())
        );

        return new BlockCommandResponse(
                snapshot.targetBlock().blockId(),
                command,
                originalContent,
                proposedContent,
                proposedSelection,
                true,
                false,
                null,
                insertedCitations,
                distinctProvRefs,
                firewallAudit,
                dto
        );
    }

    private CommandSnapshot loadValidatedSnapshot(
            UUID workspaceId,
            UUID draftId,
            String blockId,
            String clerkUserId,
            DraftBlockCommandType command,
            String instruction,
            String selectedText,
            boolean applyImmediately
    ) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));

        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft is currently populating AI sections.");
        }

        DocumentBlock targetBlock = findTargetBlock(draft.getDocumentBlocks(), blockId);
        if (targetBlock == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Block not found in draft: " + blockId);
        }
        if (applyImmediately && targetBlock.locked()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Block '" + targetBlock.blockId() + "' is locked; unlock before applying.");
        }

        String raw = targetBlock.rawContent() != null ? targetBlock.rawContent().trim() : "";
        String title = targetBlock.title() != null ? targetBlock.title().trim() : "";
        if (command == DraftBlockCommandType.DRAFT_SECTION) {
            if (instruction.isBlank() && title.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide an instruction or section title to draft this section.");
            }
        } else if (raw.isBlank() && selectedText.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Block is empty; add text or use DRAFT_SECTION");
        }

        List<WorkspaceDocument> evidenceDocs = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId);
        List<WorkspaceContextNote> pinnedNotes = contextNoteRepository != null
                ? contextNoteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)
                        .stream()
                        .filter(WorkspaceContextNote::isPinnedToDrafting)
                        .toList()
                : List.of();

        return new CommandSnapshot(
                workspace,
                draft,
                targetBlock,
                evidenceDocs != null ? evidenceDocs : List.of(),
                pinnedNotes
        );
    }

    private WorkspaceDraft commitBlockCommand(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String canonicalBlockId,
            String nextRawContent,
            List<InsertedCitationDTO> insertedCitations,
            List<BlockProvenanceRef> newProvRefs,
            FirewallAuditResult firewallAudit
    ) {
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId)
                .or(() -> draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));

        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Draft is currently populating AI sections.");
        }

        List<DocumentBlock> blocks = new ArrayList<>(draft.getDocumentBlocks() != null ? draft.getDocumentBlocks() : List.of());
        int idx = findTargetBlockIndex(blocks, canonicalBlockId);
        if (idx < 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Block not found in draft: " + canonicalBlockId);
        }

        DocumentBlock existing = blocks.get(idx);
        if (existing.locked()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Block '" + canonicalBlockId + "' is locked; unlock before applying.");
        }

        Set<String> mergedCitations = new LinkedHashSet<>(existing.citationsUsed());
        for (InsertedCitationDTO cit : insertedCitations) {
            String formatted = cit.caseTitle() + (cit.primaryCitation() != null && !cit.primaryCitation().isBlank() ? " (" + cit.primaryCitation() + ")" : "");
            mergedCitations.add(formatted);
        }

        Set<BlockProvenanceRef> mergedProv = new LinkedHashSet<>(existing.provenanceRefs());
        mergedProv.addAll(newProvRefs);

        DocumentBlock updatedBlock = existing.withAiUpdate(
                nextRawContent,
                BlockStatus.READY,
                false,
                List.copyOf(mergedCitations),
                List.copyOf(mergedProv)
        );
        blocks.set(idx, updatedBlock);
        draft.setDocumentBlocks(blocks);

        if (existing.aiBlockKey() != null && !existing.aiBlockKey().isBlank()) {
            draft.getGeneratedAiBlocks().put(existing.aiBlockKey(), nextRawContent);
        }

        TemplateManifest manifest = (registryService != null && draft.getTemplateId() != null)
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;
        DocumentBlockRenderer.RenderedBlocksResult rendered = blockRenderer.resolveAndRenderMarkdown(
                blocks, draft.getFilledParticulars(), manifest
        );
        draft.setDocumentBlocks(new ArrayList<>(rendered.resolvedBlocks()));
        draft.setMissingParticularKeys(rendered.missingParticularKeys());
        draft.setRenderedMarkdown(rendered.renderedMarkdown());

        if (firewallAudit != null) {
            DraftVerificationReport prev = draft.getVerificationReport();
            Set<String> prevAuthIds = prev != null ? new LinkedHashSet<>(prev.citedAuthorityIds()) : new LinkedHashSet<>();
            for (InsertedCitationDTO cit : insertedCitations) {
                if (cit.authorityId() != null && !cit.authorityId().isBlank()) {
                    prevAuthIds.add(cit.authorityId());
                }
            }
            List<String> allStripped = new ArrayList<>(prev != null ? prev.strippedCitations() : List.of());
            allStripped.addAll(firewallAudit.strippedCitations());
            List<String> allFlagged = new ArrayList<>(prev != null ? prev.flaggedDocuments() : List.of());
            allFlagged.addAll(firewallAudit.flaggedDocuments());
            Set<String> allUnverifiedAuthorities = new LinkedHashSet<>(
                    prev != null && prev.unverifiedAuthoritiesFlagged() != null ? prev.unverifiedAuthoritiesFlagged() : List.of()
            );
            allUnverifiedAuthorities.addAll(firewallAudit.unverifiedAuthoritiesFlagged());

            draft.setVerificationReport(new DraftVerificationReport(
                    allStripped.size(),
                    allStripped,
                    allFlagged.size(),
                    allFlagged,
                    List.copyOf(prevAuthIds),
                    prev != null ? prev.negativeTreatmentAlerts() : List.of(),
                    Instant.now(),
                    carryOverIncompleteSections(prev, existing.aiBlockKey()),
                    List.copyOf(allUnverifiedAuthorities),
                    prev != null ? prev.strategyPlan() : null,
                    prev != null ? prev.readyToWeaveAuthorityIds() : List.of()
            ));
        }

        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());
        return draftRepository.save(draft);
    }

    private List<VerifiedPrecedentCandidate> retrieveVerifiedPrecedentsForBlock(LegalWorkspace workspace, String focusedQuery) {
        Map<String, VerifiedPrecedentCandidate> candidatesById = new LinkedHashMap<>();

        // Priority 0: Saved matter authorities
        if (savedAuthorityRepository != null && workspace.getWorkspaceId() != null && workspace.getClerkUserId() != null) {
            List<WorkspaceSavedAuthority> saved = savedAuthorityRepository
                    .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspace.getWorkspaceId(), workspace.getClerkUserId());
            if (saved != null && !saved.isEmpty()) {
                List<String> ids = saved.stream()
                        .map(WorkspaceSavedAuthority::getAuthorityId)
                        .filter(Objects::nonNull)
                        .distinct()
                        .toList();
                Map<String, PrecedentIndexRecord> recById = new HashMap<>();
                if (precedentIndexRepository != null && !ids.isEmpty()) {
                    for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(ids)) {
                        recById.put(rec.authorityId(), rec);
                    }
                }
                for (WorkspaceSavedAuthority sa : saved) {
                    PrecedentIndexRecord rec = recById.get(sa.getAuthorityId());
                    if (rec != null) {
                        String status = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
                        if ("OVERRULED".equalsIgnoreCase(status) || "POTENTIALLY_OVERRULED".equalsIgnoreCase(status)) {
                            continue;
                        }
                        candidatesById.putIfAbsent(sa.getAuthorityId(), new VerifiedPrecedentCandidate(
                                sa.getAuthorityId(),
                                nonBlankOrFallback(rec.caseTitle(), sa.getCaseTitle()),
                                nonBlankOrFallback(rec.primaryCitation(), sa.getPrimaryCitation()),
                                rec.decisionYear() > 0 ? rec.decisionYear() : null,
                                status,
                                rec.twoLineRatio(),
                                rec.legalPropositions()
                        ));
                    } else if (sa.getCaseTitle() != null && !sa.getCaseTitle().isBlank()) {
                        candidatesById.putIfAbsent(sa.getAuthorityId(), new VerifiedPrecedentCandidate(
                                sa.getAuthorityId(),
                                sa.getCaseTitle(),
                                sa.getPrimaryCitation(),
                                null,
                                "GOOD_LAW",
                                "Pinned matter authority",
                                List.of()
                        ));
                    }
                }
            }
        }

        // Priority 1: Live Milestone 2B Hybrid SC Precedent Search
        if (judgmentLibraryService != null && !focusedQuery.isBlank()) {
            String domainArg = (workspace.getPrimaryDomain() != null
                    && workspace.getPrimaryDomain() != com.app.refirm.triage.domain.LegalDomain.UNKNOWN)
                    ? workspace.getPrimaryDomain().name()
                    : null;
            JudgmentSearchResponse searchResp = safeSearchJudgments(focusedQuery, domainArg);
            if ((searchResp == null || searchResp.results().isEmpty()) && domainArg != null) {
                searchResp = safeSearchJudgments(focusedQuery, null);
            }
            if (searchResp != null && searchResp.results() != null) {
                for (JudgmentAuthorityCard card : searchResp.results()) {
                    String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(card.goodLawStatus());
                    if ("OVERRULED".equalsIgnoreCase(safeStatus) || "POTENTIALLY_OVERRULED".equalsIgnoreCase(safeStatus)) {
                        continue;
                    }
                    candidatesById.putIfAbsent(card.authorityId(), new VerifiedPrecedentCandidate(
                            card.authorityId(),
                            card.caseTitle(),
                            card.primaryCitation(),
                            card.decisionYear(),
                            safeStatus,
                            card.summary(),
                            card.keyPropositions() != null ? card.keyPropositions() : List.of()
                    ));
                }
            }
        }

        return List.copyOf(candidatesById.values());
    }

    private JudgmentSearchResponse safeSearchJudgments(String q, String domain) {
        try {
            return judgmentLibraryService.searchJudgments(q, domain, null, null, null, 6, false);
        } catch (Exception e) {
            log.warn("JudgmentLibraryService search failed for domain={}: {}", domain, e.getMessage());
            return null;
        }
    }

    private List<WorkspacePageHit> searchRelevantPages(UUID workspaceId, String focusedQuery) {
        if (pageSearchService == null || workspaceId == null || focusedQuery == null || focusedQuery.isBlank()) {
            return List.of();
        }
        try {
            List<WorkspacePageHit> hits = pageSearchService.searchWorkspacePages(workspaceId, focusedQuery, 5);
            return hits != null ? hits : List.of();
        } catch (Exception e) {
            log.warn("WorkspacePageSearchService failed for workspace {}: {}", workspaceId, e.getMessage());
            return List.of();
        }
    }

    private List<StatutePin> collectBaselineStatutes(LegalWorkspace workspace, String focusedQuery) {
        List<StatutePin> pins = new ArrayList<>();
        if (workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().statutePack() != null) {
            pins.addAll(workspace.getLatestDraftingContext().statutePack());
        }
        return domainStatuteFilter.filterByDomain(pins, workspace.getPrimaryDomain(), focusedQuery);
    }

    private List<StatutePin> enrichWithLegalRetrieval(
            LegalWorkspace workspace,
            String focusedQuery,
            List<StatutePin> existing
    ) {
        List<StatutePin> merged = new ArrayList<>(existing);
        try {
            String ledgerText = (workspace.getFactLedger() != null && workspace.getFactLedger().extractedFacts() != null)
                    ? workspace.getFactLedger().extractedFacts().toString()
                    : "";
            LegalRetrievalService.RetrievalResult result = legalRetrievalService.retrieveUniversal3BucketStatutes(
                    focusedQuery, workspace.getPrimaryDomain(), ledgerText, 8
            );
            if (result != null && result.toStatutePins() != null) {
                merged.addAll(result.toStatutePins());
            }
        } catch (Exception e) {
            log.debug("LegalRetrievalService enrichment skipped in block command: {}", e.getMessage());
        }
        return domainStatuteFilter.filterByDomain(merged, workspace.getPrimaryDomain(), focusedQuery);
    }

    private String buildCommandSystemPrompt(DraftBlockCommandType command, LegalWorkspace workspace) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are an Indian Senior Legal Drafting Assistant executing a surgical block-level edit command: ")
                .append(command.name()).append(".\n");
        sb.append("Client Party Perspective: ")
                .append(workspace.getPartyPerspective() != null ? workspace.getPartyPerspective().name() : "CLAIMANT_PETITIONER")
                .append(".\n");
        sb.append("Rules:\n");
        sb.append("1. Output ONLY the clean revised Markdown text (or revised selection text if selectedText is provided). No prose explanations or code fences.\n");
        sb.append("2. Preserve existing {{FACT:...}} placeholders unless instructed otherwise; NEVER invent facts, dates, FIR numbers, or document filenames.\n");
        if (command == DraftBlockCommandType.ADD_PRECEDENT) {
            sb.append("3. STRICT ZERO-HALLUCINATION RULE: Cite ONLY the verified judgments provided in VERIFIED PRECEDENT CANDIDATES below. Never invent any external case name or citation.\n");
        } else {
            sb.append("3. Preserve existing valid statutory/case citations and keep formal Indian pleading tone unless MAKE_PLAIN is requested.\n");
        }
        return sb.toString();
    }

    private String buildCommandUserPrompt(
            CommandSnapshot snapshot,
            DraftBlockCommandType command,
            String instruction,
            String selectedText,
            String originalContent,
            List<WorkspacePageHit> pageHits,
            List<StatutePin> allowedStatutes,
            List<VerifiedPrecedentCandidate> verifiedCandidates
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("### COMMAND: ").append(command.name()).append("\n");
        if (snapshot.targetBlock().title() != null && !snapshot.targetBlock().title().isBlank()) {
            sb.append("Section Title: ").append(snapshot.targetBlock().title()).append("\n");
        }
        if (!instruction.isBlank()) {
            sb.append("Counsel Instruction: ").append(instruction).append("\n");
        }
        sb.append("\n");

        if (snapshot.workspace().getFactLedger() != null && snapshot.workspace().getFactLedger().extractedFacts() != null) {
            ExtractedFacts ef = snapshot.workspace().getFactLedger().extractedFacts();
            sb.append("### VERIFIED MATTER FACTS\n");
            if (ef.courtForum() != null) sb.append("- Forum: ").append(ef.courtForum()).append("\n");
            if (ef.firOrCaseNumbers() != null && !ef.firOrCaseNumbers().isEmpty()) {
                sb.append("- FIR/Case Numbers: ").append(String.join(", ", ef.firOrCaseNumbers())).append("\n");
            }
            if (ef.chronology() != null && !ef.chronology().isEmpty()) {
                sb.append("- Chronology:\n");
                for (ChronologyEvent ev : ef.chronology().stream().limit(8).toList()) {
                    sb.append("  * ").append(ev.date() != null ? ev.date() : "Date").append(": ").append(ev.event()).append("\n");
                }
            }
            sb.append("\n");
        }

        if (!snapshot.pinnedNotes().isEmpty()) {
            sb.append("### PINNED COUNSEL NOTES\n");
            for (WorkspaceContextNote note : snapshot.pinnedNotes()) {
                sb.append("- ").append(note.getContent().trim()).append("\n");
            }
            sb.append("\n");
        }

        if (!allowedStatutes.isEmpty()) {
            sb.append("### ALLOWED STATUTES\n");
            for (StatutePin pin : allowedStatutes) {
                sb.append("- ").append(pin.actName()).append(" Section ").append(pin.sectionNumber()).append("\n");
            }
            sb.append("\n");
        }

        if (!pageHits.isEmpty()) {
            sb.append("### RELEVANT UPLOADED DOCUMENT PAGES\n");
            for (WorkspacePageHit hit : pageHits) {
                String snippet = (hit.snippet() != null && !hit.snippet().isBlank()) ? hit.snippet() : hit.pageMarkdown();
                if (snippet != null && snippet.length() > 450) {
                    snippet = snippet.substring(0, 450) + "...";
                }
                sb.append("- [").append(hit.fileName()).append(" | Page ").append(hit.pageNumber()).append("] ")
                        .append(snippet != null ? snippet.replace("\r", " ").replace("\n", " ").trim() : "").append("\n");
            }
            sb.append("\n");
        }

        if (!verifiedCandidates.isEmpty()) {
            sb.append("### VERIFIED PRECEDENT CANDIDATES (Cite ONLY from this list)\n");
            for (VerifiedPrecedentCandidate c : verifiedCandidates) {
                sb.append("- ").append(c.caseTitle());
                if (c.primaryCitation() != null && !c.primaryCitation().isBlank()) {
                    sb.append(" (").append(c.primaryCitation()).append(")");
                }
                if (c.decisionYear() != null) {
                    sb.append(" [").append(c.decisionYear()).append("]");
                }
                sb.append(" [").append(c.goodLawStatus()).append("]");
                if (c.summary() != null && !c.summary().isBlank()) {
                    sb.append(" — ").append(c.summary());
                }
                if (c.keyPropositions() != null && !c.keyPropositions().isEmpty()) {
                    sb.append(" | Propositions: ").append(String.join("; ", c.keyPropositions().stream().limit(3).toList()));
                }
                sb.append("\n");
            }
            sb.append("\n");
        }

        if (!originalContent.isBlank()) {
            sb.append("### FULL TARGET BLOCK CONTENT\n").append(originalContent).append("\n\n");
        }
        if (!selectedText.isBlank()) {
            sb.append("### SELECTED TEXT TO REWRITE (Return ONLY replacement text for this selection)\n")
                    .append(selectedText).append("\n\n");
        }

        return sb.toString();
    }

    private List<VerifiedPrecedentAuthority> toFirewallAuthorities(List<VerifiedPrecedentCandidate> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        List<VerifiedPrecedentAuthority> out = new ArrayList<>(candidates.size());
        for (VerifiedPrecedentCandidate c : candidates) {
            String titleAndCit = c.caseTitle()
                    + (c.primaryCitation() != null && !c.primaryCitation().isBlank() ? " (" + c.primaryCitation() + ")" : "");
            out.add(new VerifiedPrecedentAuthority(
                    c.authorityId(),
                    titleAndCit,
                    c.keyPropositions(),
                    c.summary(),
                    "VERIFIED_CORPUS"
            ));
        }
        return out;
    }

    private List<InsertedCitationDTO> collectReferencedCitations(
            String outputText,
            List<VerifiedPrecedentCandidate> candidates
    ) {
        if (outputText == null || outputText.isBlank() || candidates == null || candidates.isEmpty()) {
            return List.of();
        }
        String lower = outputText.toLowerCase(Locale.ROOT);
        List<InsertedCitationDTO> cited = new ArrayList<>();
        for (VerifiedPrecedentCandidate c : candidates) {
            String cleanTitle = c.caseTitle() != null ? c.caseTitle().toLowerCase(Locale.ROOT).trim() : "";
            String shortTitle = cleanTitle.contains(" v.") ? cleanTitle.substring(0, cleanTitle.indexOf(" v.")).trim() : cleanTitle;
            String cleanCit = c.primaryCitation() != null ? c.primaryCitation().toLowerCase(Locale.ROOT).trim() : "";

            boolean matched = (!cleanTitle.isBlank() && lower.contains(cleanTitle))
                    || (shortTitle.length() >= 5 && lower.contains(shortTitle))
                    || (cleanCit.length() >= 5 && lower.contains(cleanCit));
            if (matched) {
                cited.add(new InsertedCitationDTO(
                        c.authorityId(),
                        c.caseTitle(),
                        c.primaryCitation(),
                        c.decisionYear(),
                        c.goodLawStatus()
                ));
            }
        }
        return cited;
    }

    private String spliceSelection(String originalContent, String selectedText, String replacement) {
        int idx = originalContent.indexOf(selectedText);
        if (idx >= 0) {
            return originalContent.substring(0, idx)
                    + replacement
                    + originalContent.substring(idx + selectedText.length());
        }
        return Pattern.compile(Pattern.quote(selectedText), Pattern.LITERAL)
                .matcher(originalContent)
                .replaceFirst(java.util.regex.Matcher.quoteReplacement(replacement));
    }

    private String buildFocusedQuery(String instruction, String blockTitle, String contentText) {
        StringBuilder q = new StringBuilder();
        if (instruction != null && !instruction.isBlank()) {
            q.append(instruction.trim()).append(' ');
        }
        if (blockTitle != null && !blockTitle.isBlank()) {
            q.append(blockTitle.trim()).append(' ');
        }
        if (contentText != null && !contentText.isBlank()) {
            String compact = contentText.replaceAll("\\s+", " ").trim();
            if (compact.length() > MAX_FOCUSED_QUERY_TEXT_CHARS) {
                compact = compact.substring(0, MAX_FOCUSED_QUERY_TEXT_CHARS);
            }
            q.append(compact);
        }
        return q.toString().trim();
    }

    private DocumentBlock findTargetBlock(List<DocumentBlock> blocks, String blockIdOrKey) {
        int idx = findTargetBlockIndex(blocks, blockIdOrKey);
        return idx >= 0 ? blocks.get(idx) : null;
    }

    private int findTargetBlockIndex(List<DocumentBlock> blocks, String blockIdOrKey) {
        if (blocks == null || blockIdOrKey == null) {
            return -1;
        }
        for (int i = 0; i < blocks.size(); i++) {
            DocumentBlock b = blocks.get(i);
            if (blockIdOrKey.equals(b.blockId()) || blockIdOrKey.equals(b.aiBlockKey())) {
                return i;
            }
        }
        return -1;
    }

    private String nonBlankOrFallback(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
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

    private record CommandSnapshot(
            LegalWorkspace workspace,
            WorkspaceDraft draft,
            DocumentBlock targetBlock,
            List<WorkspaceDocument> evidenceDocs,
            List<WorkspaceContextNote> pinnedNotes
    ) {}

    private record VerifiedPrecedentCandidate(
            String authorityId,
            String caseTitle,
            String primaryCitation,
            Integer decisionYear,
            String goodLawStatus,
            String summary,
            List<String> keyPropositions
    ) {}

    /** Keeps the population run's incomplete-section notes, minus the section the advocate has just worked on. */
    private static List<String> carryOverIncompleteSections(DraftVerificationReport prev, String editedAiBlockKey) {
        if (prev == null || prev.incompleteSections() == null || prev.incompleteSections().isEmpty()) {
            return List.of();
        }
        if (editedAiBlockKey == null || editedAiBlockKey.isBlank()) {
            return prev.incompleteSections();
        }
        String marker = "[" + editedAiBlockKey + "]";
        return prev.incompleteSections().stream().filter(s -> !s.contains(marker)).toList();
    }
}
