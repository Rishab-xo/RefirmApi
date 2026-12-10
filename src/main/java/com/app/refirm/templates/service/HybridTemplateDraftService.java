package com.app.refirm.templates.service;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.arguments.service.PrecedentAuthorityProvider;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockAlign;
import com.app.refirm.templates.domain.DocumentBlock.BlockProvenanceRef;
import com.app.refirm.templates.domain.DocumentBlock.BlockRole;
import com.app.refirm.templates.domain.DocumentBlock.BlockStatus;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.domain.TemplateAiBlockSpec;
import com.app.refirm.templates.domain.TemplateCategory;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateStage;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceContextNote;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.app.refirm.workspace.service.WorkspacePageSearchService.WorkspacePageHit;
import com.app.refirm.workspace.util.JsonFenceSanitizer;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Core hybrid drafting service managing 0-token DocumentBlock initialization,
 * particular updates preserving manual edits, grounded AI block synthesis (sync & async),
 * authority firewall auditing, and stale-job recovery.
 */
@Service
public class HybridTemplateDraftService {

    private static final Logger log = LoggerFactory.getLogger(HybridTemplateDraftService.class);

    private static final int MAX_FACT_LEDGER_CHARS = 4000;
    private static final int MAX_ARGUMENT_SHEET_CHARS = 6000;
    private static final int MAX_PAGE_EVIDENCE_PER_BLOCK_CHARS = 1500;
    private static final int MAX_PAGE_EVIDENCE_TOTAL_CHARS = 6000;
    /**
     * A block body ends at its own END_BLOCK marker, at the next BLOCK marker (END_BLOCK omitted),
     * or at end of text (final END_BLOCK omitted). The lookahead never consumes the next block's marker.
     */
    private static final Pattern BLOCK_DELIMITER_PATTERN = Pattern.compile(
            "<<<BLOCK:([A-Za-z0-9_\\-]+)>>>(.*?)(?=<<<END_BLOCK>>>|<<<BLOCK:|\\z)",
            Pattern.DOTALL
    );
    /** Any leftover protocol marker (stray END_BLOCK, echoed LOCKED / END_LOCKED tags) must never reach a filing. */
    private static final Pattern STRAY_PROTOCOL_MARKER_PATTERN = Pattern.compile(
            "<<<\\s*(?:BLOCK|END_BLOCK|LOCKED|END_LOCKED)\\b[^>\\n]{0,80}>>>"
    );
    private static final String RETRY_DELIMITER_REMINDER =
            "\nSTRICT FORMAT REMINDER: the previous answer could not be parsed. Wrap EVERY requested section in its own "
                    + "<<<BLOCK:block_key>>> ... <<<END_BLOCK>>> pair, with no text outside the markers.\n";

    public static final String STATIC_DRAFTING_SYSTEM_PROMPT = """
            You are a Senior Advocate in India drafting substantive court pleadings, petitions, replies, notices, or legal instruments.

            1. PLEADING DISCIPLINE & COHESION:
               - Draft all unlocked narrative sections as one continuous, cohesive legal arc with zero repetition across sections, in formal Indian court style without verbose padding or academic lecturing.
               - Plead material facts concisely and chronologically; keep evidence and legal argument out of the fact paragraphs. For plaints, written statements and other CPC pleadings, follow Order VI Rule 2 CPC: one allegation per paragraph, paragraphs numbered consecutively, and dates, sums and numbers in figures and in words. Do not cite Order VI CPC in criminal, writ, consumer, arbitration or other non-CPC filings; apply the same discipline without naming it.
               - Number paragraphs consecutively across every section you draft, continuing after the last number in any locked section, unless the shell uses its own scheme (for example grounds lettered A, B, C).
               - State each submission once, cross-referencing earlier paragraphs instead of repeating them, and tailor every ground and relief strictly to the verified record and template posture.
               - For agreements, deeds and other transactional instruments, draft numbered clauses only: no averments, grounds or prayers.

            2. CRIMINAL LAW TRANSITION (1 July 2024):
               - Offence: an offence alleged to have been committed before 1 July 2024 is pleaded under the IPC; one committed on or after that date, under the BNS (BNS s.358, read with s.6 General Clauses Act). Take the offence date from Block 1. If it is absent, write [FILL: date of alleged offence] and do not choose a code.
               - Procedure: an application, petition or proceeding instituted on or after 1 July 2024 is made under the BNSS, even if the FIR or offence predates it. Cite the CrPC only for an appeal, application, trial, inquiry or investigation that was already pending on 1 July 2024 (BNSS s.531(2)(a)).
               - Evidence: the BSA governs proceedings instituted on or after 1 July 2024; the Indian Evidence Act, 1872 governs proceedings pending on that date (BSA s.170(2)).
               - Corresponding provisions: give the equivalent section of the other code only if it appears in the Statute Pack in Block 1. Never supply one from memory. Where it is needed and absent, write [FILL: corresponding IPC/BNS section].

            3. STATUTE & AUTHORITY CITATION DISCIPLINE:
               - Always state the governing Act name alongside section numbers whenever multiple statutes apply.
               - Authorities listed under COUNSEL-SELECTED in Block 1 were pinned or uploaded by counsel: prefer them. Authorities listed under OPTIONAL AUTO-RETRIEVED were found by search: cite one only if its ratio is directly on point for this filing, otherwise leave it out.
               - NEVER fabricate citations, case names, reporter volumes, dates, or uploaded document filenames. Observe any [Caution: POTENTIALLY_OVERRULED] flags without overclaiming weakened dicta.

            4. STRICT FACT & DOCUMENT GROUNDING:
               - Use ONLY facts, dates, amounts, parties, and verified document filenames / Annexure numbers provided in Block 1 and Block 2.
               - When a required scalar detail, date, or exhibit reference is genuinely absent from the record, emit [FILL: clear description of missing fact] instead of guessing.

            5. SHELL BOUNDARIES & COURT-SAFE PROSE:
               - Never generate document captions, court titles, cause titles, verification clauses, affidavits, or advocate signatures — the deterministic outer shell handles them.
               - NEVER include internal counsel notes, bench-grill questions, clarifying questions for counsel, proof-gap checklists, or admissions of weakness inside court filings.

            6. EXACT DELIMITER OUTPUT CONTRACT:
               - Output ONLY the requested unlocked section blocks wrapped verbatim in exact markers:
                 <<<BLOCK:block_key>>>
                 ...markdown prose for that section...
                 <<<END_BLOCK>>>
               - Emit zero commentary before, between, or after delimited blocks, and do not wrap markers in code fences.
            """;

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final TemplateRegistryService registryService;
    private final TemplateFactResolver factResolver;
    private final TemplateRenderer renderer;
    private final ChatClient chatClient;
    private final DocumentIntegrityPromptFormatter integrityFormatter;
    private final ChatClient reasoningChatClient;
    private final boolean useReasoningModel;
    private final TransactionOperations transactionOperations;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final WorkspaceContextNoteRepository contextNoteRepository;
    private final WorkspacePageSearchService pageSearchService;
    private final LegalRetrievalService legalRetrievalService;
    private final AuthorityFirewallSanitizer firewallSanitizer;
    private final DomainStatuteFilter domainStatuteFilter;
    private final ArgumentSheetPublicSanitizer argumentSheetPublicSanitizer;
    private final TemplateToBlockParser blockParser;
    private final DocumentBlockRenderer blockRenderer;
    private final ExecutorService draftingExecutor;
    private final boolean ownsExecutor;
    private final PrecedentAuthorityProvider precedentAuthorityProvider;
    /** draftId -> token of the population run that currently owns the draft in this JVM. */
    private final Map<UUID, UUID> activeRunTokens = new ConcurrentHashMap<>();
    /**
     * Stale POPULATING watchdog window. Must exceed the worst-case run (single pass + retry + targeted recoveries,
     * each bounded by the reasoning client's read timeout).
     */
    private long stalePopulatingMinutes = 20;

    @Value("${refirm.drafting.stale-populating-minutes:20}")
    void setStalePopulatingMinutes(long minutes) {
        this.stalePopulatingMinutes = minutes > 0 ? minutes : 20;
    }

    @Autowired
    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer,
            @Qualifier("conversationChatClient") ChatClient chatClient,
            @Autowired(required = false) DocumentIntegrityPromptFormatter integrityFormatter,
            @Autowired(required = false) @Qualifier("reasoningChatClient") ChatClient reasoningChatClient,
            @Value("${app.drafting.use-reasoning-model:false}") boolean useReasoningModel,
            @Autowired(required = false) TransactionOperations transactionOperations,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) WorkspaceContextNoteRepository contextNoteRepository,
            @Autowired(required = false) WorkspacePageSearchService pageSearchService,
            @Autowired(required = false) LegalRetrievalService legalRetrievalService,
            @Autowired(required = false) AuthorityFirewallSanitizer firewallSanitizer,
            @Autowired(required = false) DomainStatuteFilter domainStatuteFilter,
            @Autowired(required = false) ArgumentSheetPublicSanitizer argumentSheetPublicSanitizer,
            @Autowired(required = false) TemplateToBlockParser blockParser,
            @Autowired(required = false) DocumentBlockRenderer blockRenderer,
            @Autowired(required = false) PrecedentAuthorityProvider precedentAuthorityProvider
    ) {
        this(
                workspaceRepository, draftRepository, documentRepository, registryService,
                factResolver, renderer, chatClient, integrityFormatter, reasoningChatClient,
                useReasoningModel, transactionOperations, precedentIndexRepository, savedAuthorityRepository,
                argumentSheetRepository, contextNoteRepository, pageSearchService, legalRetrievalService,
                firewallSanitizer, domainStatuteFilter, argumentSheetPublicSanitizer, blockParser, blockRenderer,
                Executors.newFixedThreadPool(4, r -> {
                    Thread t = new Thread(r, "drafting-async-worker");
                    t.setDaemon(true);
                    return t;
                }),
                true,
                precedentAuthorityProvider
        );
    }

    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer,
            ChatClient chatClient,
            DocumentIntegrityPromptFormatter integrityFormatter,
            ChatClient reasoningChatClient,
            boolean useReasoningModel,
            TransactionOperations transactionOperations,
            PrecedentIndexRepository precedentIndexRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            WorkspaceContextNoteRepository contextNoteRepository,
            WorkspacePageSearchService pageSearchService,
            LegalRetrievalService legalRetrievalService,
            AuthorityFirewallSanitizer firewallSanitizer,
            DomainStatuteFilter domainStatuteFilter,
            ArgumentSheetPublicSanitizer argumentSheetPublicSanitizer,
            TemplateToBlockParser blockParser,
            DocumentBlockRenderer blockRenderer,
            ExecutorService draftingExecutor,
            boolean ownsExecutor
    ) {
        this(
                workspaceRepository, draftRepository, documentRepository, registryService,
                factResolver, renderer, chatClient, integrityFormatter, reasoningChatClient,
                useReasoningModel, transactionOperations, precedentIndexRepository, savedAuthorityRepository,
                argumentSheetRepository, contextNoteRepository, pageSearchService, legalRetrievalService,
                firewallSanitizer, domainStatuteFilter, argumentSheetPublicSanitizer, blockParser, blockRenderer,
                draftingExecutor, ownsExecutor, null
        );
    }

    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer,
            ChatClient chatClient,
            DocumentIntegrityPromptFormatter integrityFormatter,
            ChatClient reasoningChatClient,
            boolean useReasoningModel,
            TransactionOperations transactionOperations,
            PrecedentIndexRepository precedentIndexRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            WorkspaceContextNoteRepository contextNoteRepository,
            WorkspacePageSearchService pageSearchService,
            LegalRetrievalService legalRetrievalService,
            AuthorityFirewallSanitizer firewallSanitizer,
            DomainStatuteFilter domainStatuteFilter,
            ArgumentSheetPublicSanitizer argumentSheetPublicSanitizer,
            TemplateToBlockParser blockParser,
            DocumentBlockRenderer blockRenderer,
            ExecutorService draftingExecutor,
            boolean ownsExecutor,
            PrecedentAuthorityProvider precedentAuthorityProvider
    ) {
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.documentRepository = documentRepository;
        this.registryService = registryService;
        this.factResolver = factResolver;
        this.renderer = renderer;
        this.chatClient = chatClient;
        this.integrityFormatter = integrityFormatter != null ? integrityFormatter : new DocumentIntegrityPromptFormatter();
        this.reasoningChatClient = reasoningChatClient;
        this.useReasoningModel = useReasoningModel;
        this.transactionOperations = transactionOperations;
        this.precedentIndexRepository = precedentIndexRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.argumentSheetRepository = argumentSheetRepository;
        this.contextNoteRepository = contextNoteRepository;
        this.pageSearchService = pageSearchService;
        this.legalRetrievalService = legalRetrievalService;
        this.firewallSanitizer = firewallSanitizer;
        this.domainStatuteFilter = domainStatuteFilter != null ? domainStatuteFilter : new DomainStatuteFilter();
        this.argumentSheetPublicSanitizer = argumentSheetPublicSanitizer != null ? argumentSheetPublicSanitizer : new ArgumentSheetPublicSanitizer();
        this.blockParser = blockParser != null ? blockParser : new TemplateToBlockParser();
        this.blockRenderer = blockRenderer != null ? blockRenderer : new DocumentBlockRenderer();
        this.draftingExecutor = draftingExecutor;
        this.ownsExecutor = ownsExecutor;
        this.precedentAuthorityProvider = precedentAuthorityProvider;
    }

    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer,
            ChatClient chatClient,
            DocumentIntegrityPromptFormatter integrityFormatter
    ) {
        this(workspaceRepository, draftRepository, documentRepository, registryService,
                factResolver, renderer, chatClient, integrityFormatter, null, false,
                null, null, null, null, null, null, null, null, null, null, null, null, null, false);
    }

    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer,
            ChatClient chatClient
    ) {
        this(workspaceRepository, draftRepository, documentRepository, registryService,
                factResolver, renderer, chatClient, null);
    }

    public HybridTemplateDraftService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceDocumentRepository documentRepository,
            TemplateRegistryService registryService,
            TemplateFactResolver factResolver,
            TemplateRenderer renderer
    ) {
        this(workspaceRepository, draftRepository, documentRepository, registryService,
                factResolver, renderer, null, null);
    }

    @PreDestroy
    public void shutdownExecutor() {
        if (ownsExecutor && draftingExecutor != null) {
            draftingExecutor.shutdownNow();
        }
    }

    /**
     * Method 1: 0-Token Initialization parsing skeleton into canonical {@link DocumentBlock} elements.
     */
    @Transactional
    public WorkspaceDraft initializeDraft(
            UUID workspaceId,
            String clerkUserId,
            String templateId,
            Map<String, String> userProvidedOverrides
    ) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));

        TemplateManifest manifest = registryService.getTemplateOrThrow(templateId);

        Map<String, String> resolvedParticulars = new LinkedHashMap<>(
                factResolver.resolveParticularsFromWorkspace(manifest, workspace)
        );

        if (userProvidedOverrides != null && !userProvidedOverrides.isEmpty()) {
            resolvedParticulars.putAll(userProvidedOverrides);
        }
        TemplateFactResolver.normalizePoliceStationParticular(resolvedParticulars);

        List<DocumentBlock> parsedBlocks = blockParser.parseSkeleton(manifest);
        DocumentBlockRenderer.RenderedBlocksResult blockRender = blockRenderer.resolveAndRenderMarkdown(
                parsedBlocks, resolvedParticulars, manifest
        );

        Integer latestLedgerVer = workspace.getFactLedger() != null ? workspace.getFactLedger().version() : null;
        Integer latestSheetVer = findLatestArgumentSheet(workspaceId, clerkUserId)
                .map(WorkspaceArgumentSheet::getVersion)
                .orElse(null);

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTemplateId(templateId);
        draft.setTitle(manifest.title());
        draft.setVersion(1);
        draft.setSourceType(DraftSourceType.TEMPLATE);
        draft.setCourtFormatProfile(blockParser.inferDefaultFormatProfile(manifest));
        draft.setPopulationStatus(DraftPopulationStatus.IDLE);
        draft.setSourceFactLedgerVersion(latestLedgerVer);
        draft.setSourceArgumentSheetVersion(latestSheetVer);
        draft.setFilledParticulars(resolvedParticulars);
        draft.setGeneratedAiBlocks(new LinkedHashMap<>());
        draft.setDocumentBlocks(new ArrayList<>(blockRender.resolvedBlocks()));
        draft.setMissingParticularKeys(blockRender.missingParticularKeys());
        draft.setRenderedMarkdown(blockRender.renderedMarkdown());
        draft.setCreatedAt(Instant.now());
        draft.setUpdatedAt(Instant.now());

        log.info("Initialized draft v1 for workspace '{}' with template '{}' ({} blocks)",
                workspaceId, templateId, blockRender.resolvedBlocks().size());
        return draftRepository.save(draft);
    }

    /**
     * Method 1B: 0-Token Blank Draft Initialization ({@code templateId == null}, {@code sourceType == BLANK}).
     */
    @Transactional
    public WorkspaceDraft initializeBlankDraft(
            UUID workspaceId,
            String clerkUserId,
            String title,
            CourtFormatProfile courtFormatProfile,
            Map<String, String> initialParticulars
    ) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));

        String effectiveTitle = (title != null && !title.isBlank()) ? title.trim() : "Untitled Legal Draft";
        CourtFormatProfile effectiveProfile = courtFormatProfile != null ? courtFormatProfile : CourtFormatProfile.DISTRICT_STANDARD;
        Map<String, String> particulars = initialParticulars != null
                ? new LinkedHashMap<>(initialParticulars)
                : new LinkedHashMap<>();
        TemplateFactResolver.normalizePoliceStationParticular(particulars);

        List<DocumentBlock> initialBlocks = List.of(
                new DocumentBlock(
                        "blk_00",
                        BlockType.PARAGRAPH,
                        BlockRole.BOILERPLATE,
                        null,
                        null,
                        BlockAlign.JUSTIFY,
                        false,
                        BlockStatus.STATIC,
                        "",
                        "",
                        List.of(),
                        List.of(),
                        Map.of()
                )
        );
        DocumentBlockRenderer.RenderedBlocksResult blockRender = blockRenderer.resolveAndRenderMarkdown(
                initialBlocks, particulars, null
        );

        Integer latestLedgerVer = workspace.getFactLedger() != null ? workspace.getFactLedger().version() : null;
        Integer latestSheetVer = findLatestArgumentSheet(workspaceId, clerkUserId)
                .map(WorkspaceArgumentSheet::getVersion)
                .orElse(null);

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTemplateId(null);
        draft.setTitle(effectiveTitle);
        draft.setVersion(1);
        draft.setSourceType(DraftSourceType.BLANK);
        draft.setCourtFormatProfile(effectiveProfile);
        draft.setPopulationStatus(DraftPopulationStatus.IDLE);
        draft.setSourceFactLedgerVersion(latestLedgerVer);
        draft.setSourceArgumentSheetVersion(latestSheetVer);
        draft.setFilledParticulars(particulars);
        draft.setGeneratedAiBlocks(new LinkedHashMap<>());
        draft.setDocumentBlocks(new ArrayList<>(blockRender.resolvedBlocks()));
        draft.setMissingParticularKeys(blockRender.missingParticularKeys());
        draft.setRenderedMarkdown(blockRender.renderedMarkdown());
        draft.setCreatedAt(Instant.now());
        draft.setUpdatedAt(Instant.now());

        log.info("Initialized BLANK draft v1 for workspace '{}' (profile={})", workspaceId, effectiveProfile);
        return draftRepository.save(draft);
    }

    /**
     * Method 2B: Full-Document Block Array Replacement (PUT .../blocks from TipTap editor).
     */
    @Transactional
    public WorkspaceDraft replaceDocumentBlocks(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            List<DocumentBlock> incomingBlocks,
            String optionalTitle,
            CourtFormatProfile optionalProfile
    ) {
        if (incomingBlocks == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "blocks array is required");
        }
        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot replace blocks while AI population is in progress.");
        }

        TemplateManifest manifest = draft.getTemplateId() != null
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;

        Map<String, DocumentBlock> existingById = new LinkedHashMap<>();
        if (draft.getDocumentBlocks() != null) {
            for (DocumentBlock existing : draft.getDocumentBlocks()) {
                if (existing != null && existing.blockId() != null) {
                    existingById.put(existing.blockId(), existing);
                }
            }
        }

        List<DocumentBlock> normalized = new ArrayList<>(incomingBlocks.size());
        Set<String> seenIds = new HashSet<>();
        Map<String, String> nextGeneratedAi = new LinkedHashMap<>();
        Set<String> nextLockedAi = new LinkedHashSet<>();

        for (int i = 0; i < incomingBlocks.size(); i++) {
            DocumentBlock rawBlock = incomingBlocks.get(i);
            if (rawBlock == null) {
                continue;
            }
            String assignedId = (rawBlock.blockId() != null && !rawBlock.blockId().isBlank())
                    ? rawBlock.blockId().trim()
                    : ("blk_" + UUID.randomUUID().toString().substring(0, 8));
            if (!seenIds.add(assignedId)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duplicate blockId in payload: " + assignedId);
            }
            DocumentBlock prev = existingById.get(assignedId);
            String effectiveAiBlockKey = (rawBlock.aiBlockKey() != null && !rawBlock.aiBlockKey().isBlank())
                    ? rawBlock.aiBlockKey()
                    : (prev != null ? prev.aiBlockKey() : null);
            String effectiveTitle = (rawBlock.title() != null && !rawBlock.title().isBlank())
                    ? rawBlock.title()
                    : (prev != null ? prev.title() : null);
            BlockStatus effectiveStatus = rawBlock.status();
            if (prev != null && rawBlock.type() == BlockType.AI_SECTION && rawBlock.status() == BlockStatus.STATIC) {
                effectiveStatus = (rawBlock.rawContent() != null && !rawBlock.rawContent().isBlank())
                        ? BlockStatus.READY
                        : (prev.status() != null ? prev.status() : BlockStatus.PENDING_AI);
            }
            List<String> effectiveCitations = (rawBlock.citationsUsed() != null && !rawBlock.citationsUsed().isEmpty())
                    ? rawBlock.citationsUsed()
                    : (prev != null ? prev.citationsUsed() : List.of());
            List<BlockProvenanceRef> effectiveProvenance = (rawBlock.provenanceRefs() != null && !rawBlock.provenanceRefs().isEmpty())
                    ? rawBlock.provenanceRefs()
                    : (prev != null ? prev.provenanceRefs() : List.of());
            Map<String, Object> effectiveMeta = (rawBlock.meta() != null && !rawBlock.meta().isEmpty())
                    ? rawBlock.meta()
                    : (prev != null ? prev.meta() : Map.of());

            DocumentBlock normalizedBlock = new DocumentBlock(
                    assignedId,
                    rawBlock.type(),
                    rawBlock.role(),
                    effectiveAiBlockKey,
                    effectiveTitle,
                    rawBlock.align(),
                    rawBlock.locked(),
                    effectiveStatus,
                    rawBlock.rawContent(),
                    rawBlock.resolvedContent(),
                    effectiveCitations,
                    effectiveProvenance,
                    effectiveMeta
            );
            normalized.add(normalizedBlock);

            if (normalizedBlock.aiBlockKey() != null && !normalizedBlock.aiBlockKey().isBlank()) {
                nextGeneratedAi.put(normalizedBlock.aiBlockKey(), normalizedBlock.rawContent());
                if (normalizedBlock.locked()) {
                    nextLockedAi.add(normalizedBlock.aiBlockKey());
                }
            }
        }

        DocumentBlockRenderer.RenderedBlocksResult blockRender = blockRenderer.resolveAndRenderMarkdown(
                normalized, draft.getFilledParticulars(), manifest
        );
        draft.setDocumentBlocks(new ArrayList<>(blockRender.resolvedBlocks()));
        draft.setGeneratedAiBlocks(nextGeneratedAi);
        draft.setLockedAiBlockKeys(nextLockedAi);
        draft.setMissingParticularKeys(blockRender.missingParticularKeys());
        draft.setRenderedMarkdown(blockRender.renderedMarkdown());

        if (optionalTitle != null && !optionalTitle.isBlank()) {
            draft.setTitle(optionalTitle.trim());
        }
        if (optionalProfile != null) {
            draft.setCourtFormatProfile(optionalProfile);
        }

        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());
        log.info("Replaced document blocks ({} blocks) for draft '{}' to v{}", normalized.size(), draftId, draft.getVersion());
        return draftRepository.save(draft);
    }

    /**
     * Method 2: 0-Token Particular Update (Re-renders from {@code documentBlocks} so manual edits are never wiped).
     */
    @Transactional
    public WorkspaceDraft updateParticulars(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            Map<String, String> updatedParticulars
    ) {
        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        TemplateManifest manifest = draft.getTemplateId() != null
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;

        if (updatedParticulars != null && !updatedParticulars.isEmpty()) {
            draft.getFilledParticulars().putAll(updatedParticulars);
            TemplateFactResolver.normalizePoliceStationParticular(draft.getFilledParticulars());
        }

        if (draft.getDocumentBlocks() != null && !draft.getDocumentBlocks().isEmpty()) {
            DocumentBlockRenderer.RenderedBlocksResult blockRender = blockRenderer.resolveAndRenderMarkdown(
                    draft.getDocumentBlocks(), draft.getFilledParticulars(), manifest
            );
            draft.setDocumentBlocks(new ArrayList<>(blockRender.resolvedBlocks()));
            draft.setMissingParticularKeys(blockRender.missingParticularKeys());
            draft.setRenderedMarkdown(blockRender.renderedMarkdown());
        } else if (manifest != null) {
            TemplateRenderer.RenderResult renderResult = renderer.render(
                    manifest,
                    draft.getFilledParticulars(),
                    draft.getGeneratedAiBlocks()
            );
            draft.setMissingParticularKeys(renderResult.missingParticularKeys());
            draft.setRenderedMarkdown(renderResult.renderedMarkdown());
        }

        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());

        log.info("Updated particulars for draft '{}' to v{}", draftId, draft.getVersion());
        return draftRepository.save(draft);
    }

    /**
     * Method 3 (Synchronous): Runs outside {@code @Transactional} over LLM calls while preserving
     * synchronous HTTP 200 contract and locking {@link WorkspaceDraft} only for short commit transactions.
     */
    public WorkspaceDraft populateAiNarrativeBlocks(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String customLawyerInstruction
    ) {
        ChatClient activeClient = resolveActiveChatClient();
        if (activeClient == null) {
            throw new IllegalStateException("ChatClient is not configured for AI block synthesis");
        }

        PopulationRunSnapshot snapshot = startPopulationRun(workspaceId, draftId, clerkUserId);
        return executePopulationLoop(snapshot, customLawyerInstruction, activeClient);
    }

    /**
     * Method 3B (Asynchronous): Validates & marks {@code POPULATING}, queues background worker,
     * and returns immediately for {@code 202 Accepted} polling via {@code GET .../drafts/{draftId}}.
     */
    public WorkspaceDraft populateAiNarrativeBlocksAsync(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String customLawyerInstruction
    ) {
        ChatClient activeClient = resolveActiveChatClient();
        if (activeClient == null) {
            throw new IllegalStateException("ChatClient is not configured for AI block synthesis");
        }
        if (draftingExecutor == null) {
            throw new IllegalStateException("Async drafting executor is not configured");
        }

        PopulationRunSnapshot snapshot = startPopulationRun(workspaceId, draftId, clerkUserId);
        try {
            draftingExecutor.submit(() -> {
                try {
                    executePopulationLoop(snapshot, customLawyerInstruction, activeClient);
                } catch (Exception ex) {
                    log.error("Async population failed for draft {}: {}", draftId, ex.getMessage(), ex);
                }
            });
        } catch (RejectedExecutionException rejected) {
            // Tx1 already committed POPULATING: release it immediately instead of waiting for the stale watchdog.
            log.warn("Drafting executor rejected population for draft {}: {}", draftId, rejected.getMessage());
            markRunFailed(snapshot, "Drafting queue is busy; retryable.");
            activeRunTokens.remove(snapshot.draftId(), snapshot.runToken());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Drafting queue is busy; please retry shortly.");
        }

        return snapshot.initialDraft();
    }

    /**
     * Tx1 + run registration. The run token lets Tx2 (and the failure path) prove that this run is still the
     * draft's current population, so a run superseded by the stale watchdog or a newer run never commits.
     */
    private PopulationRunSnapshot startPopulationRun(UUID workspaceId, UUID draftId, String clerkUserId) {
        PopulationRunSnapshot snapshot = executeInTransaction(() -> preparePopulationStart(workspaceId, draftId, clerkUserId));
        activeRunTokens.put(snapshot.draftId(), snapshot.runToken());
        return snapshot;
    }

    /**
     * Method 4: Single-Block Chat Refinement (grounding and LLM call strictly outside {@code @Transactional}).
     */
    public WorkspaceDraft refineSingleAiBlock(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String blockKey,
            String lawyerInstruction,
            boolean lockAfterRefine
    ) {
        ChatClient activeClient = resolveActiveChatClient();
        if (activeClient == null) {
            throw new IllegalStateException("ChatClient is not configured for AI block refinement");
        }

        // Tx1: Validate & snapshot unlocked state without external I/O or LLM calls inside FOR UPDATE
        SingleBlockSnapshot ctx = executeInTransaction(() -> {
            LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                    .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));
            WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
            if (draft.getTemplateId() == null || draft.getTemplateId().isBlank()) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Use block /commands on blank or imported drafts"
                );
            }
            if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "AI narrative population is in progress for this draft; refine this section after it completes.");
            }
            TemplateManifest manifest = registryService.getTemplateOrThrow(draft.getTemplateId());
            TemplateAiBlockSpec targetSpec = manifest.aiBlocks().stream()
                    .filter(s -> s.blockKey().equals(blockKey))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Block key '" + blockKey + "' not found in template manifest: " + manifest.templateId()));

            ensureBlocksInitialized(draft, manifest);
            Map<String, String> filledParticulars = draft.getFilledParticulars() != null
                    ? new LinkedHashMap<>(draft.getFilledParticulars()) : new LinkedHashMap<>();
            Map<String, String> generatedBlocks = draft.getGeneratedAiBlocks() != null
                    ? new LinkedHashMap<>(draft.getGeneratedAiBlocks()) : new LinkedHashMap<>();
            List<DocumentBlock> docBlocks = draft.getDocumentBlocks() != null
                    ? List.copyOf(draft.getDocumentBlocks()) : List.of();
            String currentText = generatedBlocks.get(blockKey);
            return new SingleBlockSnapshot(
                    workspace, manifest, targetSpec, filledParticulars, generatedBlocks, docBlocks, currentText,
                    currentAiSectionRawContent(draft, blockKey), isBlockLockedMidFlight(draft, blockKey)
            );
        });

        // Outside Tx: Grounding + single-block LLM refinement using shared static system prompt & cache prefix
        GroundingBundle grounding = buildGroundingBundle(ctx.workspace(), ctx.manifest(), ctx.filledParticulars());
        List<WorkspacePageHit> pageHits = searchPageEvidence(ctx.workspace(), ctx.targetSpec(), ctx.filledParticulars());
        String block1Prefix = buildBlock1SemiStaticPrefix(ctx.workspace(), ctx.filledParticulars(), grounding);
        String block2Suffix = buildBlock2RefinementSuffix(
                ctx.manifest(),
                ctx.workspace(),
                ctx.targetSpec(),
                ctx.documentBlocks(),
                ctx.generatedBlocks(),
                grounding,
                pageHits,
                ctx.currentBlockText(),
                lawyerInstruction
        );

        String rawOutput;
        try {
            rawOutput = activeClient.prompt()
                    .system(STATIC_DRAFTING_SYSTEM_PROMPT)
                    .user(block1Prefix + block2Suffix)
                    .call()
                    .content();
        } catch (Exception e) {
            log.error("AI refinement failed for block '{}' in workspace '{}': {}",
                    blockKey, ctx.workspace().getWorkspaceId(), e.getMessage(), e);
            throw new IllegalStateException("AI refinement failed for block: " + ctx.targetSpec().title(), e);
        }

        Map<String, String> delimited = parseDelimitedBlocks(rawOutput, List.of(blockKey));
        String resolvedRaw = delimited.containsKey(blockKey)
                ? delimited.get(blockKey)
                : stripStrayProtocolMarkers(rawOutput);

        BlockGenerationOutcome outcome = postProcessSingleBlock(resolvedRaw, grounding, pageHits);

        // Tx2: Short pessimistic lock commit
        return executeInTransaction(() -> {
            WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
            ensureBlocksInitialized(draft, ctx.manifest());
            // Mid-flight guard: never overwrite a lock or a manual edit the advocate made while the LLM was running.
            boolean lockedNow = isBlockLockedMidFlight(draft, blockKey);
            String rawNow = currentAiSectionRawContent(draft, blockKey);
            if ((lockedNow && !ctx.lockedAtStart()) || !Objects.equals(ctx.rawContentAtStart(), rawNow)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT,
                        "Section '" + ctx.targetSpec().title() + "' was locked or edited while it was being refined; "
                                + "your version was kept. Refine again if you still want AI changes.");
            }
            applyGeneratedBlockToDraft(draft, ctx.manifest(), ctx.targetSpec().blockKey(), outcome, lockAfterRefine);
            reRenderFromBlocksOrLegacy(draft, ctx.manifest());
            draft.setSourceFactLedgerVersion(grounding.factLedgerVersion());
            draft.setSourceArgumentSheetVersion(grounding.argumentSheetVersion());
            draft.setVersion(draft.getVersion() + 1);
            draft.setUpdatedAt(Instant.now());
            log.info("Refined single AI block '{}' for draft '{}' to v{} (locked={})",
                    blockKey, draftId, draft.getVersion(), lockAfterRefine);
            return draftRepository.save(draft);
        });
    }

    /**
     * Method 5: Manual AI Block Update by {@code aiBlockKey}.
     */
    @Transactional
    public WorkspaceDraft updateAiBlockManually(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String blockKey,
            String manualMarkdownContent,
            boolean lockBlock
    ) {
        workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));

        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        if (draft.getTemplateId() == null || draft.getTemplateId().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Use block /commands on blank or imported drafts"
            );
        }
        TemplateManifest manifest = registryService.getTemplateOrThrow(draft.getTemplateId());

        boolean blockExists = manifest.aiBlocks().stream().anyMatch(b -> b.blockKey().equals(blockKey));
        if (!blockExists) {
            throw new IllegalArgumentException("Block key '" + blockKey + "' not found in template manifest: " + manifest.templateId());
        }

        ensureBlocksInitialized(draft, manifest);
        String content = manualMarkdownContent != null ? manualMarkdownContent.trim() : "";
        draft.getGeneratedAiBlocks().put(blockKey, content);
        if (lockBlock) {
            draft.getLockedAiBlockKeys().add(blockKey);
        }

        updateBlockContentInList(draft, null, blockKey, content, lockBlock);
        reRenderFromBlocksOrLegacy(draft, manifest);
        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());

        log.info("Manually updated AI block '{}' for draft '{}' to v{} (locked={})",
                blockKey, draftId, draft.getVersion(), lockBlock);
        return draftRepository.save(draft);
    }

    /**
     * Method 6: Direct {@link DocumentBlock} edit by canonical {@code blockId} or {@code aiBlockKey}.
     */
    @Transactional
    public WorkspaceDraft updateDocumentBlock(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            String blockIdOrKey,
            String rawContent,
            Boolean lockBlock
    ) {
        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        TemplateManifest manifest = draft.getTemplateId() != null
                ? registryService.findTemplate(draft.getTemplateId()).orElse(null)
                : null;
        ensureBlocksInitialized(draft, manifest);

        List<DocumentBlock> blocks = new ArrayList<>(draft.getDocumentBlocks() != null ? draft.getDocumentBlocks() : List.of());
        int targetIdx = -1;
        for (int i = 0; i < blocks.size(); i++) {
            DocumentBlock b = blocks.get(i);
            if (blockIdOrKey.equals(b.blockId()) || blockIdOrKey.equals(b.aiBlockKey())) {
                targetIdx = i;
                break;
            }
        }
        if (targetIdx < 0) {
            throw new IllegalArgumentException("Block not found in draft: " + blockIdOrKey);
        }

        DocumentBlock existing = blocks.get(targetIdx);
        String nextRaw = rawContent != null ? rawContent : existing.rawContent();
        boolean nextLocked = lockBlock != null ? lockBlock : existing.locked();
        blocks.set(targetIdx, existing.withManualEdit(nextRaw, nextRaw, nextLocked));
        draft.setDocumentBlocks(blocks);

        if (existing.aiBlockKey() != null) {
            draft.getGeneratedAiBlocks().put(existing.aiBlockKey(), nextRaw);
            if (nextLocked) {
                draft.getLockedAiBlockKeys().add(existing.aiBlockKey());
            } else if (Boolean.FALSE.equals(lockBlock)) {
                draft.getLockedAiBlockKeys().remove(existing.aiBlockKey());
            }
        }

        reRenderFromBlocksOrLegacy(draft, manifest);
        draft.setVersion(draft.getVersion() + 1);
        draft.setUpdatedAt(Instant.now());
        return draftRepository.save(draft);
    }

    @Transactional
    public WorkspaceDraft updateCourtFormatProfile(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            CourtFormatProfile profile
    ) {
        if (profile == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "courtFormatProfile is required");
        }
        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        draft.setCourtFormatProfile(profile);
        draft.setUpdatedAt(Instant.now());
        return draftRepository.save(draft);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Scheduled(fixedDelayString = "${refirm.drafting.stale-watchdog-ms:600000}")
    public void recoverStalePopulatingDrafts() {
        try {
            Instant cutoff = Instant.now().minus(stalePopulatingMinutes, ChronoUnit.MINUTES);
            List<WorkspaceDraft> stale = draftRepository.findStalePopulatingDraftsBefore(cutoff);
            if (stale != null && !stale.isEmpty()) {
                for (WorkspaceDraft draft : stale) {
                    draft.setPopulationStatus(DraftPopulationStatus.FAILED);
                    draft.setPopulationError("Draft population timed out (>" + stalePopulatingMinutes + " minutes); retryable.");
                    draft.setUpdatedAt(Instant.now());
                }
                draftRepository.saveAll(stale);
                log.warn("Recovered {} stale POPULATING draft(s) as FAILED.", stale.size());
            }
        } catch (Exception e) {
            log.debug("Skipped stale draft watchdog sweep: {}", e.getMessage());
        }
    }

    private PopulationRunSnapshot preparePopulationStart(UUID workspaceId, UUID draftId, String clerkUserId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));

        WorkspaceDraft draft = lockDraftForUpdate(draftId, workspaceId, clerkUserId);
        if (draft.getPopulationStatus() == DraftPopulationStatus.POPULATING) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "AI narrative population is already in progress for this draft.");
        }

        if (draft.getTemplateId() == null || draft.getTemplateId().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Use block /commands on blank or imported drafts"
            );
        }
        TemplateManifest manifest = registryService.getTemplateOrThrow(draft.getTemplateId());
        ensureBlocksInitialized(draft, manifest);

        draft.setPopulationStatus(DraftPopulationStatus.POPULATING);
        draft.setPopulationError(null);
        draft.setUpdatedAt(Instant.now());
        WorkspaceDraft saved = draftRepository.save(draft);

        Set<String> lockedKeys = new LinkedHashSet<>(saved.getLockedAiBlockKeys());
        Map<String, String> unlockedRawContent = new LinkedHashMap<>();
        if (saved.getDocumentBlocks() != null) {
            for (DocumentBlock b : saved.getDocumentBlocks()) {
                if (b.type() == BlockType.AI_SECTION && b.aiBlockKey() != null) {
                    if (b.locked()) {
                        lockedKeys.add(b.aiBlockKey());
                    } else if (!lockedKeys.contains(b.aiBlockKey())) {
                        unlockedRawContent.put(b.aiBlockKey(), b.rawContent() != null ? b.rawContent() : "");
                    }
                }
            }
        }

        return new PopulationRunSnapshot(
                workspaceId,
                draftId,
                clerkUserId,
                workspace,
                saved,
                manifest,
                new LinkedHashMap<>(saved.getFilledParticulars()),
                new LinkedHashMap<>(saved.getGeneratedAiBlocks()),
                saved.getDocumentBlocks() != null ? List.copyOf(saved.getDocumentBlocks()) : List.of(),
                lockedKeys,
                unlockedRawContent,
                UUID.randomUUID()
        );
    }

    private WorkspaceDraft executePopulationLoop(
            PopulationRunSnapshot snapshot,
            String customLawyerInstruction,
            ChatClient activeClient
    ) {
        long startNanos = System.nanoTime();
        DraftingFilingPosture filingPosture = resolveFilingPosture(snapshot.manifest(), snapshot.workspace());

        try {
            // Outside Tx: Build complete grounding bundle (statutes, Priority 0-2 precedents, arg sheet, notes)
            GroundingBundle grounding = buildGroundingBundle(
                    snapshot.workspace(), snapshot.manifest(), snapshot.filledParticulars(), filingPosture
            );

            List<TemplateAiBlockSpec> targetSpecs = snapshot.manifest().aiBlocks().stream()
                    .filter(s -> !snapshot.initialLockedKeys().contains(s.blockKey()))
                    .toList();

            if (targetSpecs.isEmpty()) {
                log.info("All AI blocks already locked for draft '{}'; skipping LLM synthesis.", snapshot.draftId());
                return commitPopulatedDraft(
                        snapshot, grounding, Map.of(), List.of(), List.of(), List.of(), Set.of(), List.of(), 0, 0, startNanos, 0, 0
                );
            }

            Map<String, List<WorkspacePageHit>> pageHitsByBlock = new LinkedHashMap<>();
            for (TemplateAiBlockSpec spec : targetSpecs) {
                pageHitsByBlock.put(spec.blockKey(), searchPageEvidence(snapshot.workspace(), spec, snapshot.filledParticulars()));
            }

            String block1Prefix = buildBlock1SemiStaticPrefix(
                    snapshot.workspace(), snapshot.filledParticulars(), grounding
            );
            // Shared Block 2 body (posture, skeleton, locked blocks, counsel notes, page evidence, section list,
            // advocate instruction). Reused verbatim by targeted recovery so both prompts share the cached prefix.
            String block2SharedBody = buildBlock2SharedBody(
                    snapshot.manifest(),
                    snapshot.workspace(),
                    snapshot.initialDocumentBlocks(),
                    snapshot.initialGeneratedBlocks(),
                    snapshot.initialLockedKeys(),
                    targetSpecs,
                    grounding,
                    pageHitsByBlock,
                    customLawyerInstruction
            );
            String fullPrompt = block1Prefix + block2SharedBody + buildBlock2SinglePassClosing(targetSpecs);

            List<String> targetKeys = targetSpecs.stream().map(TemplateAiBlockSpec::blockKey).toList();
            int singlePassCalls = 1;
            int fallbackCalls = 0;

            String rawOutput = activeClient.prompt()
                    .system(STATIC_DRAFTING_SYSTEM_PROMPT)
                    .user(fullPrompt)
                    .call()
                    .content();

            Map<String, String> parsedRaw = new LinkedHashMap<>(parseDelimitedBlocks(rawOutput, targetKeys));
            List<TemplateAiBlockSpec> missingSpecs = findMissingBlockSpecs(targetSpecs, parsedRaw);

            // Case A: Total failure or more than half missing -> retry ONCE on same activeClient with a format reminder
            if (parsedRaw.isEmpty() || missingSpecs.size() * 2 > targetKeys.size()) {
                log.warn("Single-pass drafting returned {}/{} blocks for draft '{}'; retrying once on active client.",
                        targetKeys.size() - missingSpecs.size(), targetKeys.size(), snapshot.draftId());
                singlePassCalls++;
                String retryOutput = activeClient.prompt()
                        .system(STATIC_DRAFTING_SYSTEM_PROMPT)
                        .user(fullPrompt + RETRY_DELIMITER_REMINDER)
                        .call()
                        .content();
                parsedRaw = new LinkedHashMap<>(parseDelimitedBlocks(retryOutput, targetKeys));
                missingSpecs = findMissingBlockSpecs(targetSpecs, parsedRaw);

                if (parsedRaw.isEmpty() || missingSpecs.size() * 2 > targetKeys.size()) {
                    throw new IllegalStateException("Model did not return delimited sections; retryable");
                }
            }

            // Case B: At least half succeeded -> targeted recovery per missing key, reusing the SAME Block 1 + Block 2
            // body and showing only sections drafted in THIS run (never stale unlocked text from a prior run).
            for (TemplateAiBlockSpec missingSpec : missingSpecs) {
                fallbackCalls++;
                String recoveryTail = buildBlock2RecoveryTail(missingSpec, targetSpecs, parsedRaw);
                String recoveryRaw = activeClient.prompt()
                        .system(STATIC_DRAFTING_SYSTEM_PROMPT)
                        .user(block1Prefix + block2SharedBody + recoveryTail)
                        .call()
                        .content();
                // Only delimited output is accepted: undelimited text may carry model commentary into a filing.
                String recoveredText = parseDelimitedBlocks(recoveryRaw, List.of(missingSpec.blockKey()))
                        .get(missingSpec.blockKey());
                if (recoveredText != null && !recoveredText.isBlank()) {
                    parsedRaw.put(missingSpec.blockKey(), recoveredText);
                } else {
                    log.warn("Targeted recovery for block '{}' in draft '{}' returned no delimited section.",
                            missingSpec.blockKey(), snapshot.draftId());
                }
            }

            Map<String, BlockGenerationOutcome> outcomeByBlock = new LinkedHashMap<>();
            List<String> strippedCitations = new ArrayList<>();
            List<String> flaggedDocuments = new ArrayList<>();
            Set<String> unverifiedAuthoritiesFlagged = new LinkedHashSet<>();
            Set<String> citedAuthorityIds = new LinkedHashSet<>();
            List<String> incompleteSections = new ArrayList<>();

            for (TemplateAiBlockSpec spec : targetSpecs) {
                String rawBlock = parsedRaw.get(spec.blockKey());
                if (rawBlock == null || rawBlock.isBlank()) {
                    incompleteSections.add(describeIncompleteSection(spec, "the model did not return this section; previous text kept"));
                    continue;
                }
                BlockGenerationOutcome outcome = postProcessSingleBlock(
                        rawBlock, grounding, pageHitsByBlock.getOrDefault(spec.blockKey(), List.of())
                );
                if (outcome.cleanedMarkdown() == null || outcome.cleanedMarkdown().isBlank()) {
                    incompleteSections.add(describeIncompleteSection(spec, "section was empty after verification; previous text kept"));
                    continue;
                }
                outcomeByBlock.put(spec.blockKey(), outcome);
                strippedCitations.addAll(outcome.strippedCitations());
                flaggedDocuments.addAll(outcome.flaggedDocuments());
                unverifiedAuthoritiesFlagged.addAll(outcome.unverifiedAuthoritiesFlagged());
                citedAuthorityIds.addAll(outcome.citedAuthorityIds());
            }

            return commitPopulatedDraft(
                    snapshot,
                    grounding,
                    outcomeByBlock,
                    strippedCitations,
                    flaggedDocuments,
                    List.copyOf(unverifiedAuthoritiesFlagged),
                    citedAuthorityIds,
                    incompleteSections,
                    singlePassCalls,
                    fallbackCalls,
                    startNanos,
                    fullPrompt.length(),
                    block1Prefix.length()
            );
        } catch (PopulationRunSupersededException superseded) {
            log.warn("Population run for draft '{}' was superseded; discarding its output.", snapshot.draftId());
            throw superseded;
        } catch (RuntimeException e) {
            markRunFailed(snapshot, toRetryablePopulationError(e));
            throw e;
        } finally {
            activeRunTokens.remove(snapshot.draftId(), snapshot.runToken());
        }
    }

    /**
     * Marks the draft FAILED only while this run still owns it (status POPULATING and matching run token),
     * so a late failure never clobbers the watchdog's verdict or a newer run.
     */
    private void markRunFailed(PopulationRunSnapshot snapshot, String error) {
        executeInTransaction(() -> {
            draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(snapshot.draftId(), snapshot.workspaceId(), snapshot.clerkUserId())
                    .or(() -> draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(snapshot.draftId(), snapshot.workspaceId(), snapshot.clerkUserId()))
                    .ifPresent(d -> {
                        if (!isCurrentPopulationRun(d, snapshot)) {
                            log.warn("Not marking draft '{}' FAILED: run no longer owns it (status={}).",
                                    snapshot.draftId(), d.getPopulationStatus());
                            return;
                        }
                        d.setPopulationStatus(DraftPopulationStatus.FAILED);
                        d.setPopulationError(error);
                        d.setUpdatedAt(Instant.now());
                        draftRepository.save(d);
                    });
            return null;
        });
    }

    private boolean isCurrentPopulationRun(WorkspaceDraft draft, PopulationRunSnapshot snapshot) {
        return draft.getPopulationStatus() == DraftPopulationStatus.POPULATING
                && snapshot.runToken().equals(activeRunTokens.get(snapshot.draftId()));
    }

    private String toRetryablePopulationError(RuntimeException e) {
        String msg = e.getMessage();
        if (e instanceof IllegalStateException && msg != null && msg.endsWith("retryable")) {
            return msg;
        }
        // Never persist raw provider / JDBC error text where the advocate can see it; the full error is logged.
        return "AI drafting failed (" + e.getClass().getSimpleName() + "); retryable.";
    }

    private String describeIncompleteSection(TemplateAiBlockSpec spec, String reason) {
        String title = spec.title() != null && !spec.title().isBlank() ? spec.title() : spec.blockKey();
        return title + " [" + spec.blockKey() + "]: " + reason;
    }

    private WorkspaceDraft commitPopulatedDraft(
            PopulationRunSnapshot snapshot,
            GroundingBundle grounding,
            Map<String, BlockGenerationOutcome> outcomeByBlock,
            List<String> strippedCitations,
            List<String> flaggedDocuments,
            List<String> unverifiedAuthoritiesFlagged,
            Set<String> citedAuthorityIds,
            List<String> incompleteSectionsBeforeCommit,
            int singlePassCalls,
            int fallbackCalls,
            long startNanos,
            int totalPromptChars,
            int cachePrefixChars
    ) {
        long latencyMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
        DraftingFilingPosture posture = resolveFilingPosture(snapshot.manifest(), snapshot.workspace());
        List<String> incompleteSections = new ArrayList<>(incompleteSectionsBeforeCommit);

        WorkspaceDraft committed = executeInTransaction(() -> {
            WorkspaceDraft finalDraft = lockDraftForUpdate(snapshot.draftId(), snapshot.workspaceId(), snapshot.clerkUserId());
            if (!isCurrentPopulationRun(finalDraft, snapshot)) {
                throw new PopulationRunSupersededException(snapshot.draftId(), finalDraft.getPopulationStatus());
            }
            ensureBlocksInitialized(finalDraft, snapshot.manifest());

            for (TemplateAiBlockSpec spec : snapshot.manifest().aiBlocks()) {
                BlockGenerationOutcome outcome = outcomeByBlock.get(spec.blockKey());
                if (outcome == null) continue;
                if (isBlockLockedMidFlight(finalDraft, spec.blockKey())) {
                    log.info("Skipping commit for block '{}' — advocate locked it mid-flight.", spec.blockKey());
                    incompleteSections.add(describeIncompleteSection(spec, "locked during generation; your locked text kept"));
                    continue;
                }
                if (isBlockManuallyEditedMidFlight(finalDraft, spec.blockKey(), snapshot.initialUnlockedRawContent().get(spec.blockKey()))) {
                    log.info("Skipping commit for block '{}' — advocate manually edited it mid-flight.", spec.blockKey());
                    incompleteSections.add(describeIncompleteSection(spec, "edited during generation; your edit kept, AI text discarded"));
                    continue;
                }
                applyGeneratedBlockToDraft(finalDraft, snapshot.manifest(), spec.blockKey(), outcome, false, false);
            }

            reRenderFromBlocksOrLegacy(finalDraft, snapshot.manifest());
            finalDraft.setPopulationStatus(DraftPopulationStatus.COMPLETED);
            finalDraft.setPopulationError(null);
            finalDraft.setSourceFactLedgerVersion(grounding.factLedgerVersion());
            finalDraft.setSourceArgumentSheetVersion(grounding.argumentSheetVersion());
            finalDraft.setVerificationReport(new DraftVerificationReport(
                    strippedCitations.size(),
                    List.copyOf(strippedCitations),
                    flaggedDocuments.size(),
                    List.copyOf(flaggedDocuments),
                    List.copyOf(citedAuthorityIds),
                    List.copyOf(grounding.negativeTreatmentAlerts()),
                    Instant.now(),
                    List.copyOf(incompleteSections),
                    List.copyOf(unverifiedAuthoritiesFlagged)
            ));
            finalDraft.setVersion(finalDraft.getVersion() + 1);
            finalDraft.setUpdatedAt(Instant.now());
            return draftRepository.save(finalDraft);
        });

        log.info(
                "Single-pass Terra drafting telemetry [draft={}, template={}, version={}, posture={}, reasoningModel={}, unlockedBlocks={}, statutes={}, precedents={}, totalChars={}, cachePrefixChars={}, singlePassCalls={}, fallbackCalls={}, citedAuthorities={}, unverifiedAuthorities={}, incompleteSections={}, latencyMs={}]",
                snapshot.draftId(),
                snapshot.manifest().templateId(),
                committed.getVersion(),
                posture,
                (useReasoningModel && reasoningChatClient != null),
                outcomeByBlock.size(),
                grounding.filteredStatutes().size(),
                grounding.pinnedAuthorities().size(),
                totalPromptChars,
                cachePrefixChars,
                singlePassCalls,
                fallbackCalls,
                citedAuthorityIds.size(),
                unverifiedAuthoritiesFlagged.size(),
                incompleteSections.size(),
                latencyMs
        );
        return committed;
    }

    /** Thrown when Tx2 finds that this run no longer owns the draft (watchdog FAILED it, or a newer run started). */
    static final class PopulationRunSupersededException extends ResponseStatusException {
        PopulationRunSupersededException(UUID draftId, DraftPopulationStatus currentStatus) {
            super(HttpStatus.CONFLICT, "This AI population run for draft " + draftId
                    + " was superseded (current status: " + currentStatus + "); its output was discarded.");
        }
    }

    private GroundingBundle buildGroundingBundle(
            LegalWorkspace workspace,
            TemplateManifest manifest,
            Map<String, String> filledParticulars
    ) {
        return buildGroundingBundle(workspace, manifest, filledParticulars, resolveFilingPosture(manifest, workspace));
    }

    private GroundingBundle buildGroundingBundle(
            LegalWorkspace workspace,
            TemplateManifest manifest,
            Map<String, String> filledParticulars,
            DraftingFilingPosture filingPosture
    ) {
        UUID wsId = workspace.getWorkspaceId();
        String userId = workspace.getClerkUserId();

        List<WorkspaceDocument> rawDocuments = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(wsId, userId);
        List<WorkspaceDocument> documents = rawDocuments == null
                ? List.of()
                : rawDocuments.stream().filter(WorkspaceDocument::isActive).toList();
        String annexuresList = buildAnnexureSummary(documents);
        String integrityHeader = integrityFormatter != null ? integrityFormatter.formatIntegrityHeader(documents) : "";

        LegalDomain effectiveDomain = workspace.getPrimaryDomain() != null
                ? workspace.getPrimaryDomain()
                : (manifest.primaryDomain() != null ? manifest.primaryDomain() : LegalDomain.UNKNOWN);

        List<StatutePin> rawStatutes = new ArrayList<>();
        if (workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().statutePack() != null) {
            rawStatutes.addAll(workspace.getLatestDraftingContext().statutePack());
        }
        String ledgerText = (workspace.getFactLedger() != null && workspace.getFactLedger().extractedFacts() != null)
                ? workspace.getFactLedger().extractedFacts().toString()
                : "";
        String explicitText = ((workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().userNarrative() != null)
                ? workspace.getLatestDraftingContext().userNarrative() + " " : "")
                + ledgerText + " "
                + (manifest.legalBasis() != null ? manifest.legalBasis() : "");

        // Domain-filter first; only invoke universal statute retrieval if post-filter list is empty!
        List<StatutePin> filteredStatutes = domainStatuteFilter.filterByDomain(rawStatutes, effectiveDomain, explicitText);
        String retrievalQuery = (manifest.title() != null ? manifest.title() + " " : "")
                + (manifest.legalBasis() != null ? manifest.legalBasis() + " " : "")
                + (filledParticulars != null ? filledParticulars.values() : "");

        if (filteredStatutes.isEmpty() && legalRetrievalService != null) {
            LegalRetrievalService.RetrievalResult retrieved = legalRetrievalService.retrieveUniversal3BucketStatutes(
                    retrievalQuery, effectiveDomain, ledgerText, 8
            );
            if (retrieved != null && retrieved.toStatutePins() != null) {
                filteredStatutes = domainStatuteFilter.filterByDomain(retrieved.toStatutePins(), effectiveDomain, explicitText);
            }
        }

        List<String> postFilterStatuteLabels = filteredStatutes.stream()
                .map(this::formatStatuteForPrecedentLookup)
                .filter(s -> !s.isBlank())
                .toList();

        List<VerifiedPrecedentAuthority> pinnedAuthorities = new ArrayList<>();
        List<String> negativeAlerts = new ArrayList<>();

        if (precedentAuthorityProvider != null) {
            DraftingPrecedentResolution resolution = precedentAuthorityProvider.resolveDraftingPrecedents(
                    workspace, effectiveDomain, postFilterStatuteLabels, retrievalQuery, filingPosture
            );
            if (resolution != null) {
                negativeAlerts.addAll(resolution.exclusionAlerts());
                for (VerifiedPrecedentAuthority auth : resolution.authorities()) {
                    pinnedAuthorities.add(auth);
                    if ("POTENTIALLY_OVERRULED".equalsIgnoreCase(auth.goodLawStatus())) {
                        negativeAlerts.add("Caution (POTENTIALLY_OVERRULED): " + auth.caseTitleAndCitation());
                    }
                }
            }
        } else if (savedAuthorityRepository != null) {
            // Backward-compatible hydration when legacy constructor is used without PrecedentAuthorityProvider
            List<WorkspaceSavedAuthority> saved = savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId);
            if (saved != null && !saved.isEmpty()) {
                Map<String, PrecedentIndexRecord> byId = new LinkedHashMap<>();
                if (precedentIndexRepository != null) {
                    List<String> ids = saved.stream().map(WorkspaceSavedAuthority::getAuthorityId).filter(Objects::nonNull).toList();
                    for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(ids)) {
                        byId.put(rec.authorityId(), rec);
                    }
                }
                for (WorkspaceSavedAuthority sa : saved) {
                    PrecedentIndexRecord rec = byId.get(sa.getAuthorityId());
                    if (rec != null) {
                        String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
                        if ("OVERRULED".equals(safeStatus) || "PER_INCURIAM".equals(safeStatus)) {
                            negativeAlerts.add("Excluded " + safeStatus + " pinned authority: " + rec.caseTitle());
                            continue;
                        }
                        if ("POTENTIALLY_OVERRULED".equals(safeStatus)) {
                            negativeAlerts.add("Caution (POTENTIALLY_OVERRULED): " + rec.caseTitle());
                        }
                        String citationTitle = rec.caseTitle() + (rec.primaryCitation() != null && !rec.primaryCitation().isBlank()
                                ? " (" + rec.primaryCitation() + ")" : "");
                        String ratio = (rec.twoLineRatio() != null && !rec.twoLineRatio().isBlank())
                                ? rec.twoLineRatio()
                                : (rec.iracBrief() != null ? rec.iracBrief().ratioDecidendi() : "");
                        pinnedAuthorities.add(new VerifiedPrecedentAuthority(
                                rec.authorityId(),
                                citationTitle,
                                rec.legalPropositions(),
                                promptTreatmentTag(safeStatus) + ratio,
                                "PINNED_SAVED_AUTHORITY",
                                safeStatus,
                                0
                        ));
                    } else {
                        String title = sa.getCaseTitle() != null ? sa.getCaseTitle() : sa.getAuthorityId();
                        String cit = sa.getPrimaryCitation() != null ? " (" + sa.getPrimaryCitation() + ")" : "";
                        pinnedAuthorities.add(new VerifiedPrecedentAuthority(
                                sa.getAuthorityId(), title + cit, List.of(), "Pinned matter authority", "PINNED_SAVED_AUTHORITY", null, 0
                        ));
                    }
                }
            }
        }

        Optional<WorkspaceArgumentSheet> latestSheetOpt = findLatestArgumentSheet(wsId, userId);
        Integer sheetVersion = latestSheetOpt.map(WorkspaceArgumentSheet::getVersion).orElse(null);
        String sanitizedArgText = latestSheetOpt
                .map(argumentSheetPublicSanitizer::extractCourtSafeSubmissions)
                .map(s -> capText(s, MAX_ARGUMENT_SHEET_CHARS))
                .orElse("");

        List<WorkspaceContextNote> pinnedNotes = contextNoteRepository != null
                ? contextNoteRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(wsId, userId)
                        .stream()
                        .filter(WorkspaceContextNote::isPinnedToDrafting)
                        .toList()
                : List.of();

        Integer ledgerVer = workspace.getFactLedger() != null ? workspace.getFactLedger().version() : null;

        return new GroundingBundle(
                documents,
                annexuresList,
                integrityHeader,
                filteredStatutes,
                pinnedAuthorities,
                negativeAlerts,
                sanitizedArgText,
                pinnedNotes,
                ledgerVer,
                sheetVersion
        );
    }

    private BlockGenerationOutcome postProcessSingleBlock(
            String rawBlockOutput,
            GroundingBundle grounding,
            List<WorkspacePageHit> fallbackPageHits
    ) {
        String cleaned = cleanMarkdownBlock(rawBlockOutput);
        List<String> strippedCitations = List.of();
        List<String> flaggedDocuments = List.of();
        List<String> unverifiedAuthoritiesFlagged = List.of();

        if (firewallSanitizer != null && cleaned != null && !cleaned.isBlank()) {
            AuthorityFirewallSanitizer.FirewallAuditResult audit = firewallSanitizer.auditAndSanitizeMarkdown(
                    cleaned,
                    grounding.filteredStatutes(),
                    grounding.pinnedAuthorities(),
                    grounding.evidenceDocs()
            );
            cleaned = audit.cleanedText();
            strippedCitations = audit.strippedCitations();
            flaggedDocuments = audit.flaggedDocuments();
            unverifiedAuthoritiesFlagged = audit.unverifiedAuthoritiesFlagged();
        }

        String finalText = cleaned != null ? cleaned.trim() : "";
        List<String> usedCitations = new ArrayList<>();
        Set<String> usedAuthorityIds = new LinkedHashSet<>();
        collectUsedCitationsAndIds(finalText, grounding.pinnedAuthorities(), usedCitations, usedAuthorityIds);
        List<BlockProvenanceRef> provenanceRefs = resolveBlockProvenanceRefs(finalText, grounding.evidenceDocs(), fallbackPageHits);

        return new BlockGenerationOutcome(
                finalText,
                List.copyOf(usedCitations),
                List.copyOf(usedAuthorityIds),
                provenanceRefs,
                strippedCitations,
                flaggedDocuments,
                unverifiedAuthoritiesFlagged
        );
    }

    private String formatStatuteForPrecedentLookup(StatutePin pin) {
        if (pin == null) return "";
        String act = pin.actName() != null ? pin.actName().trim() : "";
        String sec = pin.sectionNumber() != null ? pin.sectionNumber().trim() : "";
        if (act.isEmpty() && sec.isEmpty()) return "";
        if (sec.isEmpty()) return act;
        String lowerSec = sec.toLowerCase(Locale.ROOT);
        if (lowerSec.startsWith("section") || lowerSec.startsWith("sec")
                || lowerSec.startsWith("article") || lowerSec.startsWith("art")
                || lowerSec.startsWith("rule") || lowerSec.startsWith("order")) {
            return act + " " + sec;
        }
        return act + " Section " + sec;
    }

    private List<WorkspacePageHit> searchPageEvidence(
            LegalWorkspace workspace,
            TemplateAiBlockSpec blockSpec,
            Map<String, String> filledParticulars
    ) {
        if (pageSearchService == null || workspace.getWorkspaceId() == null) {
            return List.of();
        }
        StringBuilder q = new StringBuilder();
        q.append(blockSpec.title() != null ? blockSpec.title() : "").append(" ");
        if (blockSpec.draftingInstruction() != null) {
            q.append(blockSpec.draftingInstruction()).append(" ");
        }
        if (filledParticulars != null) {
            filledParticulars.values().stream()
                    .filter(v -> v != null && !v.isBlank() && v.length() <= 60)
                    .limit(4)
                    .forEach(v -> q.append(v).append(" "));
        }
        try {
            return pageSearchService.searchWorkspacePages(workspace.getWorkspaceId(), q.toString().trim(), 6);
        } catch (Exception e) {
            log.debug("Page evidence search skipped: {}", e.getMessage());
            return List.of();
        }
    }

    /**
     * Block 1 (Semi-Static Cache Prefix), most-stable first: domain-verified statutes, counsel-selected vs optional
     * authorities, document annexures, bounded fact ledger &amp; chronology, then case particulars.
     * Kept identical across single-pass drafting, targeted missing-key fallback, and single-block refinement.
     */
    private String buildBlock1SemiStaticPrefix(
            LegalWorkspace workspace,
            Map<String, String> filledParticulars,
            GroundingBundle grounding
    ) {
        // Ordered most-stable -> least-stable so edits to particulars do not invalidate the cached prefix
        // built from statutes, authorities, annexures and the fact ledger.
        StringBuilder prefix = new StringBuilder();
        prefix.append("=== BLOCK 1: VERIFIED CASE TRUTH & LEGAL GROUNDING ===\n");

        if (!grounding.filteredStatutes().isEmpty()) {
            prefix.append("\n### GOVERNING STATUTE PACK (DOMAIN-VERIFIED):\n");
            grounding.filteredStatutes().forEach(statute ->
                    prefix.append("- ").append(statute.actName()).append(" ")
                            .append(statute.sectionNumber()).append(": ")
                            .append(statute.operativeText()).append("\n"));
        }

        appendAuthorityGroups(prefix, grounding.pinnedAuthorities());

        prefix.append("\n### VERIFIED DOCUMENT ANNEXURES:\n").append(grounding.annexuresList()).append("\n");
        if (grounding.integrityHeader() != null && !grounding.integrityHeader().isBlank()) {
            prefix.append("\n").append(grounding.integrityHeader()).append("\n");
        }

        if (workspace.getFactLedger() != null) {
            if (workspace.getFactLedger().extractedFacts() != null) {
                ExtractedFacts ef = workspace.getFactLedger().extractedFacts();
                prefix.append("\n### EXTRACTED FACT GRAPH:\n")
                        .append(capText(ef.toString(), MAX_FACT_LEDGER_CHARS)).append("\n");
                if (ef.chronology() != null && !ef.chronology().isEmpty()) {
                    prefix.append("\n### VERIFIED CHRONOLOGY & PAGE PROVENANCE:\n");
                    for (ChronologyEvent ev : ef.chronology()) {
                        prefix.append("- ");
                        if (ev.date() != null) prefix.append("[").append(ev.date()).append("] ");
                        prefix.append(ev.event());
                        if (ev.sourceFileName() != null) {
                            prefix.append(" (Source: ").append(ev.sourceFileName());
                            if (ev.sourcePage() != null) prefix.append(", Page ").append(ev.sourcePage());
                            prefix.append(")");
                        }
                        prefix.append("\n");
                    }
                }
            }
            if (workspace.getFactLedger().ruleEvaluationFacts() != null) {
                prefix.append("\n### RULE EVALUATION FACTS:\n")
                        .append(workspace.getFactLedger().ruleEvaluationFacts()).append("\n");
            }
        }

        prefix.append("\n### RESOLVED CASE PARTICULARS:\n");
        if (filledParticulars != null && !filledParticulars.isEmpty()) {
            filledParticulars.forEach((k, v) -> prefix.append("- ").append(k).append(": ").append(v).append("\n"));
        } else {
            prefix.append("No particulars supplied.\n");
        }
        prefix.append("\n");
        return prefix.toString();
    }

    /**
     * Splits authorities into counsel-selected (pinned / uploaded, Priority 0-1) and optional auto-retrieved
     * (search hits). The static system prompt tells the model how to treat each group.
     */
    private void appendAuthorityGroups(StringBuilder prefix, List<VerifiedPrecedentAuthority> authorities) {
        if (authorities == null || authorities.isEmpty()) return;
        List<VerifiedPrecedentAuthority> counsel = new ArrayList<>();
        List<VerifiedPrecedentAuthority> optional = new ArrayList<>();
        for (VerifiedPrecedentAuthority auth : authorities) {
            (isCounselSelected(auth) ? counsel : optional).add(auth);
        }
        if (!counsel.isEmpty()) {
            prefix.append("\n### COUNSEL-SELECTED AUTHORITIES (PINNED OR UPLOADED BY COUNSEL — PREFER THESE):\n");
            counsel.forEach(auth -> appendAuthorityLine(prefix, auth));
        }
        if (!optional.isEmpty()) {
            prefix.append("\n### OPTIONAL AUTO-RETRIEVED AUTHORITIES (CITE ONLY IF DIRECTLY ON POINT):\n");
            optional.forEach(auth -> appendAuthorityLine(prefix, auth));
        }
    }

    static boolean isCounselSelected(VerifiedPrecedentAuthority auth) {
        if (auth.priorityTier() != null) {
            return auth.priorityTier() <= 1;
        }
        String src = auth.sourceType() != null ? auth.sourceType() : "";
        return "PINNED_SAVED_AUTHORITY".equals(src)
                || "SAVED_AUTHORITY".equals(src)
                || "WORKSPACE_UPLOADED_JUDGMENT".equals(src);
    }

    private void appendAuthorityLine(StringBuilder prefix, VerifiedPrecedentAuthority auth) {
        prefix.append("- ");
        if ("POTENTIALLY_OVERRULED".equalsIgnoreCase(auth.goodLawStatus())) {
            prefix.append("[Caution: POTENTIALLY_OVERRULED] ");
        }
        prefix.append(auth.caseTitleAndCitation())
                .append(" — ").append(auth.ratioSummary()).append("\n");
    }

    /**
     * Treatment tag for LLM prompts. {@code GOOD_LAW} is never printed: a null / unknown stored status is also
     * sanitized to GOOD_LAW upstream, so the tag cannot tell verified good law from "not yet checked".
     */
    static String promptTreatmentTag(String sanitizedStatus) {
        if (sanitizedStatus == null || sanitizedStatus.isBlank() || "GOOD_LAW".equalsIgnoreCase(sanitizedStatus)) {
            return "";
        }
        return "[" + sanitizedStatus.toUpperCase(Locale.ROOT) + "] ";
    }

    /**
     * Block 2 shared body for unified single-pass synthesis AND targeted recovery: posture, full skeleton,
     * locked blocks only (never stale unlocked text), counsel notes, bounded page evidence, the full list of
     * unlocked sections in this run, and the advocate instruction. Output instructions are appended separately.
     */
    private String buildBlock2SharedBody(
            TemplateManifest manifest,
            LegalWorkspace workspace,
            List<DocumentBlock> documentBlocks,
            Map<String, String> existingGeneratedBlocks,
            Set<String> lockedKeys,
            List<TemplateAiBlockSpec> targetSpecs,
            GroundingBundle grounding,
            Map<String, List<WorkspacePageHit>> pageHitsByBlock,
            String customLawyerInstruction
    ) {
        StringBuilder suffix = new StringBuilder();
        suffix.append("=== BLOCK 2: DYNAMIC INSTRUMENT SHELL, POSTURE & UNLOCKED SECTIONS ===\n");
        appendTemplateMetadataAndPosture(suffix, manifest, workspace);

        if (manifest.skeletonMarkdown() != null && !manifest.skeletonMarkdown().isBlank()) {
            suffix.append("\n### COMPLETE INSTRUMENT SHELL (PRESERVED OUTER STRUCTURE & {{AI_BLOCK:...}} SLOTS):\n")
                    .append(manifest.skeletonMarkdown()).append("\n");
        }

        appendLockedBlocksPreserved(suffix, manifest, documentBlocks, existingGeneratedBlocks, lockedKeys);
        appendDynamicCounselAndSubmissions(suffix, workspace, grounding);
        appendBoundedPageHitsMultiBlock(suffix, targetSpecs, pageHitsByBlock);

        suffix.append("\n### UNLOCKED AI SECTIONS TO DRAFT IN ONE COHESIVE PASS:\n");
        for (TemplateAiBlockSpec spec : targetSpecs) {
            suffix.append("- Block Key: `").append(spec.blockKey()).append("` | Title: ")
                    .append(spec.title()).append("\n  Directive: ").append(spec.draftingInstruction()).append("\n");
        }

        if (customLawyerInstruction != null && !customLawyerInstruction.isBlank()) {
            suffix.append("\n### ADVOCATE SPECIFIC INSTRUCTION:\n").append(customLawyerInstruction.trim()).append("\n");
        }
        return suffix.toString();
    }

    private String buildBlock2SinglePassClosing(List<TemplateAiBlockSpec> targetSpecs) {
        return "\nOutput EVERY requested unlocked section below using exact `<<<BLOCK:block_key>>>` ... `<<<END_BLOCK>>>` delimiters in order for: "
                + targetSpecs.stream().map(TemplateAiBlockSpec::blockKey).toList() + "\n";
    }

    /**
     * Recovery tail appended after the SAME Block 1 + shared Block 2 body: shows the sections already drafted
     * in this run in full (so numbering continues and nothing repeats) and asks for exactly one missing section.
     */
    private String buildBlock2RecoveryTail(
            TemplateAiBlockSpec missingSpec,
            List<TemplateAiBlockSpec> targetSpecs,
            Map<String, String> draftedThisRun
    ) {
        StringBuilder tail = new StringBuilder();
        tail.append("\n=== TARGETED MISSING-SECTION RECOVERY ===\n");
        boolean anyDrafted = false;
        for (TemplateAiBlockSpec spec : targetSpecs) {
            String text = draftedThisRun.get(spec.blockKey());
            if (spec.blockKey().equals(missingSpec.blockKey()) || text == null || text.isBlank()) continue;
            if (!anyDrafted) {
                tail.append("### SECTIONS ALREADY DRAFTED IN THIS RUN (CONTINUE NUMBERING; DO NOT REPEAT OR RE-EMIT THEM):\n");
                anyDrafted = true;
            }
            tail.append("[Section `").append(spec.blockKey()).append("`]\n").append(text).append("\n\n");
        }
        tail.append("### TARGET MISSING SECTION TO OUTPUT NOW:\n")
                .append("- Block Key: `").append(missingSpec.blockKey()).append("`\n")
                .append("- Title: ").append(missingSpec.title()).append("\n")
                .append("- Directive: ").append(missingSpec.draftingInstruction()).append("\n")
                .append("\nOutput ONLY `<<<BLOCK:").append(missingSpec.blockKey())
                .append(">>>` ... `<<<END_BLOCK>>>` for this one section now, with no text outside the markers.\n");
        return tail.toString();
    }

    /**
     * Block 2 (Dynamic Suffix for Method 4 Single-Block Chat Refinement).
     */
    private String buildBlock2RefinementSuffix(
            TemplateManifest manifest,
            LegalWorkspace workspace,
            TemplateAiBlockSpec targetSpec,
            List<DocumentBlock> documentBlocks,
            Map<String, String> generatedBlocks,
            GroundingBundle grounding,
            List<WorkspacePageHit> pageHits,
            String currentBlockText,
            String lawyerInstruction
    ) {
        StringBuilder suffix = new StringBuilder();
        suffix.append("=== BLOCK 2: SINGLE-SECTION REFINEMENT ===\n");
        appendTemplateMetadataAndPosture(suffix, manifest, workspace);

        if (manifest.skeletonMarkdown() != null && !manifest.skeletonMarkdown().isBlank()) {
            suffix.append("\n### COMPLETE INSTRUMENT SHELL:\n").append(manifest.skeletonMarkdown()).append("\n");
        }

        suffix.append("\n### CURRENT DRAFT TEXT FOR SECTION `").append(targetSpec.blockKey()).append("`:\n")
                .append(currentBlockText != null && !currentBlockText.isBlank() ? currentBlockText : "None yet generated.")
                .append("\n");

        if (generatedBlocks != null && !generatedBlocks.isEmpty()) {
            StringBuilder siblings = new StringBuilder();
            generatedBlocks.forEach((k, v) -> {
                if (!k.equals(targetSpec.blockKey()) && v != null && !v.isBlank()) {
                    siblings.append("- ").append(k).append(": ").append(capText(v.replace('\n', ' '), 240)).append("\n");
                }
            });
            if (!siblings.isEmpty()) {
                suffix.append("\n### SIBLING SECTIONS (DO NOT DUPLICATE):\n").append(siblings);
            }
        }

        appendDynamicCounselAndSubmissions(suffix, workspace, grounding);
        appendBoundedSingleBlockPageHits(suffix, targetSpec.blockKey(), pageHits);

        if (lawyerInstruction != null && !lawyerInstruction.isBlank()) {
            suffix.append("\n### ADVOCATE SPECIFIC REFINEMENT INSTRUCTION:\n")
                    .append(lawyerInstruction.trim()).append("\n");
        }

        suffix.append("\nRefine section `").append(targetSpec.blockKey()).append("` (").append(targetSpec.title())
                .append(" — ").append(targetSpec.draftingInstruction())
                .append(") and wrap in `<<<BLOCK:").append(targetSpec.blockKey()).append(">>>` ... `<<<END_BLOCK>>>`.\n");
        return suffix.toString();
    }

    private void appendTemplateMetadataAndPosture(StringBuilder sb, TemplateManifest manifest, LegalWorkspace workspace) {
        String postureMandate = resolveDraftingPostureMandate(manifest, workspace);
        DraftingFilingPosture typedPosture = resolveFilingPosture(manifest, workspace);
        sb.append("Instrument Title: ").append(manifest.title()).append("\n");
        sb.append("Governing Domain: ").append(manifest.primaryDomain()).append("\n");
        sb.append("Template Stage: ").append(manifest.stage() != null ? manifest.stage() : manifest.category()).append("\n");
        sb.append("Workspace Party Perspective: ").append(workspace.getPartyPerspective()).append("\n");
        sb.append("Filing Posture Type: ").append(typedPosture).append("\n");
        sb.append("Applicable Statutory Basis: ").append(manifest.legalBasis()).append("\n");
        sb.append("DRAFTING POSTURE MANDATE: ").append(postureMandate).append("\n");

        String skeleton = manifest.skeletonMarkdown() != null ? manifest.skeletonMarkdown() : "";
        if (skeleton.contains("**PRAYER:**") || skeleton.contains("**RELIEFS SOUGHT:**")) {
            sb.append("Static Footer Rule: A deterministic **PRAYER:** clause already exists in the template shell below — do NOT duplicate static Prayer headers or closing verification.\n");
        }
        if (manifest.mandatoryStatutoryIngredients() != null && !manifest.mandatoryStatutoryIngredients().isEmpty()) {
            sb.append("\n### MANDATORY STATUTORY INGREDIENTS TO PLEAD/COVER:\n");
            manifest.mandatoryStatutoryIngredients().forEach(ing -> sb.append("- ").append(ing).append("\n"));
        }
    }

    private void appendLockedBlocksPreserved(
            StringBuilder sb,
            TemplateManifest manifest,
            List<DocumentBlock> documentBlocks,
            Map<String, String> existingGeneratedBlocks,
            Set<String> lockedKeys
    ) {
        if (lockedKeys == null || lockedKeys.isEmpty()) return;
        Map<String, String> lockedTexts = new LinkedHashMap<>();
        if (documentBlocks != null) {
            for (DocumentBlock b : documentBlocks) {
                if (b.type() == BlockType.AI_SECTION && b.aiBlockKey() != null && lockedKeys.contains(b.aiBlockKey())) {
                    String txt = b.rawContent() != null && !b.rawContent().isBlank()
                            ? b.rawContent()
                            : existingGeneratedBlocks.get(b.aiBlockKey());
                    if (txt != null && !txt.isBlank()) {
                        lockedTexts.put(b.aiBlockKey(), txt);
                    }
                }
            }
        }
        for (String key : lockedKeys) {
            if (!lockedTexts.containsKey(key) && existingGeneratedBlocks != null && existingGeneratedBlocks.get(key) != null) {
                lockedTexts.put(key, existingGeneratedBlocks.get(key));
            }
        }
        if (!lockedTexts.isEmpty()) {
            sb.append("\n### ALREADY LOCKED AI SECTIONS (PRESERVED VERBATIM — FLOW AROUND THEM WITHOUT REPEATING OR REGENERATING):\n");
            lockedTexts.forEach((key, val) ->
                    sb.append("<<<LOCKED:").append(key).append(">>>\n").append(val).append("\n<<<END_LOCKED>>>\n"));
        }
    }

    private void appendDynamicCounselAndSubmissions(StringBuilder sb, LegalWorkspace workspace, GroundingBundle grounding) {
        if (!grounding.pinnedNotes().isEmpty()) {
            sb.append("\n### ADVOCATE CONTEXT NOTES (AUTHORITATIVE COUNSEL INSTRUCTIONS):\n");
            for (WorkspaceContextNote note : grounding.pinnedNotes()) {
                sb.append("- [").append(note.getCategory()).append("] ").append(note.getContent()).append("\n");
            }
        }
        if (workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().userNarrative() != null) {
            sb.append("\n### DISPUTE NARRATIVE:\n")
                    .append(workspace.getLatestDraftingContext().userNarrative()).append("\n");
        }
        if (!grounding.sanitizedArgumentSubmissions().isBlank()) {
            sb.append("\n### COURT-SAFE SUBMISSIONS FROM ARGUMENT SHEET:\n")
                    .append(grounding.sanitizedArgumentSubmissions()).append("\n");
        }
    }

    private void appendBoundedPageHitsMultiBlock(
            StringBuilder sb,
            List<TemplateAiBlockSpec> targetSpecs,
            Map<String, List<WorkspacePageHit>> pageHitsByBlock
    ) {
        if (pageHitsByBlock == null || pageHitsByBlock.isEmpty()) return;
        StringBuilder allHits = new StringBuilder();
        for (TemplateAiBlockSpec spec : targetSpecs) {
            List<WorkspacePageHit> hits = pageHitsByBlock.get(spec.blockKey());
            if (hits == null || hits.isEmpty()) continue;
            StringBuilder blockHits = new StringBuilder();
            for (WorkspacePageHit hit : hits) {
                String line = String.format("- [%s, Page %d]: %s\n", hit.fileName(), hit.pageNumber(), hit.snippet());
                if (blockHits.length() + line.length() > MAX_PAGE_EVIDENCE_PER_BLOCK_CHARS) {
                    break;
                }
                blockHits.append(line);
            }
            if (!blockHits.isEmpty()) {
                String sectionEntry = "Section `" + spec.blockKey() + "`:\n" + blockHits;
                if (allHits.length() + sectionEntry.length() > MAX_PAGE_EVIDENCE_TOTAL_CHARS) {
                    int remaining = MAX_PAGE_EVIDENCE_TOTAL_CHARS - allHits.length();
                    if (remaining > 60) {
                        allHits.append(capText(sectionEntry, remaining)).append("\n");
                    }
                    break;
                }
                allHits.append(sectionEntry);
            }
        }
        if (!allHits.isEmpty()) {
            sb.append("\n### PAGE-LEVEL DOCUMENT EVIDENCE SNIPPETS:\n").append(allHits);
        }
    }

    private void appendBoundedSingleBlockPageHits(StringBuilder sb, String blockKey, List<WorkspacePageHit> hits) {
        if (hits == null || hits.isEmpty()) return;
        StringBuilder blockHits = new StringBuilder();
        for (WorkspacePageHit hit : hits) {
            String line = String.format("- [%s, Page %d]: %s\n", hit.fileName(), hit.pageNumber(), hit.snippet());
            if (blockHits.length() + line.length() > MAX_PAGE_EVIDENCE_PER_BLOCK_CHARS) {
                break;
            }
            blockHits.append(line);
        }
        if (!blockHits.isEmpty()) {
            sb.append("\n### PAGE-LEVEL DOCUMENT EVIDENCE SNIPPETS (").append(blockKey).append("):\n")
                    .append(blockHits);
        }
    }

    private DraftingFilingPosture resolveFilingPosture(TemplateManifest manifest, LegalWorkspace workspace) {
        if (manifest.category() == TemplateCategory.AGREEMENTS_DEEDS
                || manifest.stage() == TemplateStage.TRANSACTIONAL_AGREEMENT) {
            return DraftingFilingPosture.TRANSACTIONAL;
        }
        if (manifest.stage() == TemplateStage.DEFENSE_REPLY
                || manifest.category() == TemplateCategory.REPLIES_DEFENSE) {
            return DraftingFilingPosture.DEFENSE;
        }
        if (workspace.getPartyPerspective() == PartyPerspective.NEUTRAL_EVALUATOR
                && manifest.targetPerspective() == PartyPerspective.NEUTRAL_EVALUATOR) {
            return DraftingFilingPosture.NEUTRAL;
        }
        return DraftingFilingPosture.MOVING;
    }

    private String resolveDraftingPostureMandate(TemplateManifest manifest, LegalWorkspace workspace) {
        if (manifest.category() == TemplateCategory.AGREEMENTS_DEEDS
                || manifest.stage() == TemplateStage.TRANSACTIONAL_AGREEMENT) {
            return "CONTRACTUAL / TRANSACTIONAL POSTURE: Draft balanced, binding contractual terms reflecting mutual obligations under Indian law.";
        }
        if (manifest.templateId() != null && manifest.templateId().contains("mutual_consent")) {
            return "JOINT PETITIONER POSTURE: Draft respectfully and jointly on behalf of Petitioner No. 1 and Petitioner No. 2 seeking mutual statutory relief.";
        }
        if (manifest.stage() == TemplateStage.DEFENSE_REPLY
                || manifest.category() == TemplateCategory.REPLIES_DEFENSE) {
            return "DEFENSE / RESPONDENT POSTURE: Draft a rigorous legal defense STRICTLY ON BEHALF OF the answering Respondent / Opposite Party / Noticee, with preliminary objections on maintainability and specific para-wise denials or rebuttals. Never argue in favor of the opposing claimant/complainant.";
        }
        if (workspace.getPartyPerspective() == PartyPerspective.NEUTRAL_EVALUATOR
                && manifest.targetPerspective() == PartyPerspective.NEUTRAL_EVALUATOR) {
            return "NEUTRAL POSTURE: Balanced, objective legal terms.";
        }
        return "MOVING APPLICANT / PETITIONER / COMPLAINANT POSTURE: Draft assertively STRICTLY ON BEHALF OF the Applicant / Petitioner / Complainant seeking the relief in this instrument (even where the client stands accused/respondent in underlying criminal/civil proceedings). Argue exclusively for granting this petition or notice; never adopt prosecution, State, or opposite-party defense denials against the Applicant.";
    }

    Map<String, String> parseDelimitedBlocks(String rawOutput, List<String> expectedKeys) {
        if (rawOutput == null || rawOutput.isBlank() || expectedKeys == null || expectedKeys.isEmpty()) {
            return Map.of();
        }
        Set<String> expectedSet = new LinkedHashSet<>(expectedKeys);
        Map<String, String> parsed = new LinkedHashMap<>();
        Matcher matcher = BLOCK_DELIMITER_PATTERN.matcher(rawOutput);
        while (matcher.find()) {
            String key = matcher.group(1) != null ? matcher.group(1).trim() : "";
            String body = stripStrayProtocolMarkers(matcher.group(2));
            // Unknown / locked keys are ignored; for duplicates the FIRST non-blank occurrence wins.
            if (expectedSet.contains(key) && !body.isBlank() && !parsed.containsKey(key)) {
                parsed.put(key, body);
            }
        }
        return parsed;
    }

    static String stripStrayProtocolMarkers(String body) {
        if (body == null) return "";
        return STRAY_PROTOCOL_MARKER_PATTERN.matcher(body).replaceAll("").trim();
    }

    private List<TemplateAiBlockSpec> findMissingBlockSpecs(
            List<TemplateAiBlockSpec> targetSpecs,
            Map<String, String> parsedRaw
    ) {
        List<TemplateAiBlockSpec> missing = new ArrayList<>();
        for (TemplateAiBlockSpec spec : targetSpecs) {
            String val = parsedRaw.get(spec.blockKey());
            if (val == null || val.isBlank()) {
                missing.add(spec);
            }
        }
        return missing;
    }

    private String capText(String text, int maxChars) {
        if (text == null) return "";
        if (text.length() <= maxChars) return text;
        return text.substring(0, Math.max(0, maxChars - 3)) + "...";
    }

    private String buildAnnexureSummary(List<WorkspaceDocument> documents) {
        if (documents == null || documents.isEmpty()) {
            return "No case documents currently uploaded in workspace vault.";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < documents.size(); i++) {
            WorkspaceDocument doc = documents.get(i);
            String gist = doc.getStructuredSummary() != null && doc.getStructuredSummary().executiveGist() != null
                    ? doc.getStructuredSummary().executiveGist()
                    : doc.getFileName();
            sb.append(String.format("Annexure A-%d: %s (%s)\n", i + 1, doc.getFileName(), gist));
        }
        return sb.toString();
    }

    private void ensureBlocksInitialized(WorkspaceDraft draft, TemplateManifest manifest) {
        if ((draft.getDocumentBlocks() == null || draft.getDocumentBlocks().isEmpty()) && manifest != null) {
            List<DocumentBlock> parsed = new ArrayList<>(blockParser.parseSkeleton(manifest));
            Map<String, String> existingAi = draft.getGeneratedAiBlocks() != null ? draft.getGeneratedAiBlocks() : Map.of();
            for (int i = 0; i < parsed.size(); i++) {
                DocumentBlock b = parsed.get(i);
                if (b.type() == BlockType.AI_SECTION && b.aiBlockKey() != null && existingAi.containsKey(b.aiBlockKey())) {
                    String txt = existingAi.get(b.aiBlockKey());
                    parsed.set(i, b.withAiUpdate(txt, BlockStatus.READY, draft.isAiBlockLocked(b.aiBlockKey()), List.of(), List.of()));
                }
            }
            draft.setDocumentBlocks(parsed);
        }
    }

    private boolean isBlockLockedMidFlight(WorkspaceDraft draft, String blockKey) {
        if (draft.isAiBlockLocked(blockKey)) {
            return true;
        }
        if (draft.getDocumentBlocks() != null) {
            for (DocumentBlock b : draft.getDocumentBlocks()) {
                if (blockKey.equals(b.aiBlockKey()) && b.locked()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Raw content of the AI_SECTION block for {@code blockKey}, or the legacy generated text when no block exists. */
    private String currentAiSectionRawContent(WorkspaceDraft draft, String blockKey) {
        if (draft.getDocumentBlocks() != null) {
            for (DocumentBlock b : draft.getDocumentBlocks()) {
                if (b.type() == BlockType.AI_SECTION && blockKey.equals(b.aiBlockKey())) {
                    return b.rawContent() != null ? b.rawContent() : "";
                }
            }
        }
        String legacy = draft.getGeneratedAiBlocks() != null ? draft.getGeneratedAiBlocks().get(blockKey) : null;
        return legacy != null ? legacy : "";
    }

    private boolean isBlockManuallyEditedMidFlight(
            WorkspaceDraft draft,
            String blockKey,
            String initialRawContent
    ) {
        if (initialRawContent == null || draft.getDocumentBlocks() == null) {
            return false;
        }
        for (DocumentBlock b : draft.getDocumentBlocks()) {
            if (b.type() == BlockType.AI_SECTION && blockKey.equals(b.aiBlockKey())) {
                String currentRaw = b.rawContent() != null ? b.rawContent() : "";
                return !Objects.equals(initialRawContent, currentRaw);
            }
        }
        return false;
    }

    private void applyGeneratedBlockToDraft(
            WorkspaceDraft draft,
            TemplateManifest manifest,
            String blockKey,
            BlockGenerationOutcome outcome,
            boolean lockAfter
    ) {
        applyGeneratedBlockToDraft(draft, manifest, blockKey, outcome, lockAfter, true);
    }

    private void applyGeneratedBlockToDraft(
            WorkspaceDraft draft,
            TemplateManifest manifest,
            String blockKey,
            BlockGenerationOutcome outcome,
            boolean lockAfter,
            boolean reRenderNow
    ) {
        if (outcome.cleanedMarkdown() != null && !outcome.cleanedMarkdown().isBlank()) {
            draft.getGeneratedAiBlocks().put(blockKey, outcome.cleanedMarkdown());
        }
        if (lockAfter) {
            draft.getLockedAiBlockKeys().add(blockKey);
        }

        List<DocumentBlock> blocks = draft.getDocumentBlocks() != null
                ? new ArrayList<>(draft.getDocumentBlocks())
                : new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) {
            DocumentBlock b = blocks.get(i);
            if (b.type() == BlockType.AI_SECTION && blockKey.equals(b.aiBlockKey())) {
                boolean locked = lockAfter || b.locked();
                blocks.set(i, b.withAiUpdate(
                        outcome.cleanedMarkdown(),
                        BlockStatus.READY,
                        locked,
                        outcome.citationsUsed(),
                        outcome.provenanceRefs()
                ));
            }
        }
        draft.setDocumentBlocks(blocks);
        if (reRenderNow) {
            reRenderFromBlocksOrLegacy(draft, manifest);
        }
    }

    private void updateBlockContentInList(
            WorkspaceDraft draft,
            String blockId,
            String aiBlockKey,
            String rawContent,
            boolean lockBlock
    ) {
        if (draft.getDocumentBlocks() == null) return;
        List<DocumentBlock> blocks = new ArrayList<>(draft.getDocumentBlocks());
        for (int i = 0; i < blocks.size(); i++) {
            DocumentBlock b = blocks.get(i);
            boolean match = (blockId != null && blockId.equals(b.blockId()))
                    || (aiBlockKey != null && aiBlockKey.equals(b.aiBlockKey()));
            if (match) {
                blocks.set(i, b.withManualEdit(rawContent, rawContent, lockBlock || b.locked()));
            }
        }
        draft.setDocumentBlocks(blocks);
    }

    private void reRenderFromBlocksOrLegacy(WorkspaceDraft draft, TemplateManifest manifest) {
        if (draft.getDocumentBlocks() != null && !draft.getDocumentBlocks().isEmpty()) {
            DocumentBlockRenderer.RenderedBlocksResult res = blockRenderer.resolveAndRenderMarkdown(
                    draft.getDocumentBlocks(), draft.getFilledParticulars(), manifest
            );
            draft.setDocumentBlocks(new ArrayList<>(res.resolvedBlocks()));
            draft.setMissingParticularKeys(res.missingParticularKeys());
            draft.setRenderedMarkdown(res.renderedMarkdown());
        } else if (manifest != null) {
            TemplateRenderer.RenderResult renderResult = renderer.render(
                    manifest, draft.getFilledParticulars(), draft.getGeneratedAiBlocks()
            );
            draft.setMissingParticularKeys(renderResult.missingParticularKeys());
            draft.setRenderedMarkdown(renderResult.renderedMarkdown());
        }
    }

    private Optional<WorkspaceArgumentSheet> findLatestArgumentSheet(UUID workspaceId, String clerkUserId) {
        if (argumentSheetRepository == null) return Optional.empty();
        List<WorkspaceArgumentSheet> sheets = argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        return (sheets != null && !sheets.isEmpty()) ? Optional.of(sheets.get(0)) : Optional.empty();
    }

    private void collectUsedCitationsAndIds(
            String blockText,
            List<VerifiedPrecedentAuthority> pinnedAuthorities,
            List<String> usedCitationsOut,
            Set<String> usedIdsOut
    ) {
        if (blockText == null || blockText.isBlank() || pinnedAuthorities == null || pinnedAuthorities.isEmpty()) {
            return;
        }
        String lower = blockText.toLowerCase(Locale.ROOT);
        for (VerifiedPrecedentAuthority auth : pinnedAuthorities) {
            if (auth.caseTitleAndCitation() == null) continue;
            String full = auth.caseTitleAndCitation().trim();
            String titleOnly = full.replaceAll("\\s*\\([^)]*\\)\\s*$", "").trim();
            boolean matched = (!full.isEmpty() && lower.contains(full.toLowerCase(Locale.ROOT)))
                    || (titleOnly.length() >= 6 && lower.contains(titleOnly.toLowerCase(Locale.ROOT)))
                    || (auth.authorityId() != null && !auth.authorityId().isBlank()
                            && lower.contains(auth.authorityId().toLowerCase(Locale.ROOT)));
            if (matched) {
                usedCitationsOut.add(auth.caseTitleAndCitation());
                if (auth.authorityId() != null && !auth.authorityId().isBlank()) {
                    usedIdsOut.add(auth.authorityId());
                }
            }
        }
    }

    private List<BlockProvenanceRef> resolveBlockProvenanceRefs(
            String blockText,
            List<WorkspaceDocument> evidenceDocs,
            List<WorkspacePageHit> fallbackPageHits
    ) {
        List<BlockProvenanceRef> matched = new ArrayList<>();
        if (blockText != null && !blockText.isBlank() && evidenceDocs != null && !evidenceDocs.isEmpty()) {
            String lower = blockText.toLowerCase(Locale.ROOT);
            for (int i = 0; i < evidenceDocs.size(); i++) {
                WorkspaceDocument doc = evidenceDocs.get(i);
                boolean nameMatch = doc.getFileName() != null && !doc.getFileName().isBlank()
                        && lower.contains(doc.getFileName().toLowerCase(Locale.ROOT));
                String annexureTag = "annexure a-" + (i + 1);
                boolean annexureMatch = Pattern.compile("\\b" + Pattern.quote(annexureTag) + "\\b")
                        .matcher(lower).find();
                if (nameMatch || annexureMatch) {
                    Integer pageNum = null;
                    if (fallbackPageHits != null) {
                        for (WorkspacePageHit hit : fallbackPageHits) {
                            if (doc.getDocumentId().equals(hit.documentId()) && hit.pageNumber() >= 1) {
                                pageNum = hit.pageNumber();
                                break;
                            }
                        }
                    }
                    matched.add(new BlockProvenanceRef(doc.getDocumentId(), doc.getFileName(), pageNum));
                }
            }
        }
        if (!matched.isEmpty()) {
            return matched.stream().distinct().toList();
        }
        if (fallbackPageHits != null && !fallbackPageHits.isEmpty()) {
            return fallbackPageHits.stream()
                    .map(h -> new BlockProvenanceRef(h.documentId(), h.fileName(), h.pageNumber() >= 1 ? h.pageNumber() : null))
                    .distinct()
                    .toList();
        }
        return List.of();
    }

    private WorkspaceDraft lockDraftForUpdate(UUID draftId, UUID workspaceId, String clerkUserId) {
        Optional<WorkspaceDraft> locked = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        return draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Draft not found: " + draftId));
    }

    private <T> T executeInTransaction(Supplier<T> action) {
        if (transactionOperations != null) {
            return transactionOperations.execute(status -> action.get());
        }
        return action.get();
    }

    private ChatClient resolveActiveChatClient() {
        return (useReasoningModel && reasoningChatClient != null) ? reasoningChatClient : chatClient;
    }

    private String cleanMarkdownBlock(String text) {
        return JsonFenceSanitizer.sanitizeMarkdown(text);
    }

    private record GroundingBundle(
            List<WorkspaceDocument> evidenceDocs,
            String annexuresList,
            String integrityHeader,
            List<StatutePin> filteredStatutes,
            List<VerifiedPrecedentAuthority> pinnedAuthorities,
            List<String> negativeTreatmentAlerts,
            String sanitizedArgumentSubmissions,
            List<WorkspaceContextNote> pinnedNotes,
            Integer factLedgerVersion,
            Integer argumentSheetVersion
    ) {}

    private record PopulationRunSnapshot(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            LegalWorkspace workspace,
            WorkspaceDraft initialDraft,
            TemplateManifest manifest,
            Map<String, String> filledParticulars,
            Map<String, String> initialGeneratedBlocks,
            List<DocumentBlock> initialDocumentBlocks,
            Set<String> initialLockedKeys,
            Map<String, String> initialUnlockedRawContent,
            UUID runToken
    ) {}

    private record SingleBlockSnapshot(
            LegalWorkspace workspace,
            TemplateManifest manifest,
            TemplateAiBlockSpec targetSpec,
            Map<String, String> filledParticulars,
            Map<String, String> generatedBlocks,
            List<DocumentBlock> documentBlocks,
            String currentBlockText,
            String rawContentAtStart,
            boolean lockedAtStart
    ) {}

    private record BlockGenerationOutcome(
            String cleanedMarkdown,
            List<String> citationsUsed,
            List<String> citedAuthorityIds,
            List<BlockProvenanceRef> provenanceRefs,
            List<String> strippedCitations,
            List<String> flaggedDocuments,
            List<String> unverifiedAuthoritiesFlagged
    ) {}
}
