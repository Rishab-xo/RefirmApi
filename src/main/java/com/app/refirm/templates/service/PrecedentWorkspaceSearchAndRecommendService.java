package com.app.refirm.templates.service;

import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.CorpusPrecedentEntry;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.domain.PrecedentSearchCriteria;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentRequest;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinPrecedentResponse;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PinnedPrecedentDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.PrecedentSearchHitDTO;
import com.app.refirm.templates.controller.dto.PrecedentWeaveDTOs.RecommendedPrecedentDTO;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Zero-LLM service powering:
 * 1. Fast case-name &amp; citation autocomplete search ({@code GET /api/precedents/search}),
 * 2. Matter-ranked precedent recommendations ({@code GET /api/workspaces/{workspaceId}/precedents/recommended}), and
 * 3. Instant Matter/Draft pinning including {@code COUNSEL_SUPPLIED} custom citations.
 */
@Service
public class PrecedentWorkspaceSearchAndRecommendService {

    private static final Logger log = LoggerFactory.getLogger(PrecedentWorkspaceSearchAndRecommendService.class);
    private static final Pattern NEUTRAL_INSC_PATTERN = Pattern.compile("\\b\\d{4}\\s+INSC\\s+\\d+\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern INLINE_SEC_PATTERN = Pattern.compile(
            "(?i)(?:Section|Sec\\.?|S\\.?|Article|Art\\.?)\\s*([0-9]+[A-Za-z]?(?:\\([0-9A-Za-z]+\\))*)");

    private final PrecedentIndexRepository precedentIndexRepository;
    private final CorpusPrecedentRegistryService corpusRegistry;
    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final LegalRetrievalService legalRetrievalService;
    private final PariMateriaCrosswalkService crosswalkService;
    private final DomainStatuteFilter domainStatuteFilter;

    @Autowired
    public PrecedentWorkspaceSearchAndRecommendService(
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) CorpusPrecedentRegistryService corpusRegistry,
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) LegalRetrievalService legalRetrievalService,
            @Autowired(required = false) PariMateriaCrosswalkService crosswalkService,
            @Autowired(required = false) DomainStatuteFilter domainStatuteFilter
    ) {
        this.precedentIndexRepository = precedentIndexRepository;
        this.corpusRegistry = corpusRegistry;
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.legalRetrievalService = legalRetrievalService;
        this.crosswalkService = crosswalkService;
        this.domainStatuteFilter = domainStatuteFilter != null ? domainStatuteFilter : new DomainStatuteFilter();
    }

    @Transactional(readOnly = true)
    public List<PrecedentSearchHitDTO> searchPrecedents(String q, int limit) {
        if (q == null || q.trim().length() < 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Search query 'q' must be at least 2 characters.");
        }
        String trimmed = q.trim();
        int cappedLimit = Math.min(Math.max(limit, 1), 15);

        List<PrecedentSearchHitDTO> hits = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();

        if (precedentIndexRepository != null) {
            List<PrecedentIndexRecord> rows = precedentIndexRepository.searchByCaseTitleOrCitationFast(trimmed, cappedLimit);
            if (rows != null) {
                for (PrecedentIndexRecord rec : rows) {
                    if (rec == null || rec.authorityId() == null || !seenIds.add(rec.authorityId())) {
                        continue;
                    }
                    hits.add(toSearchHit(rec));
                    if (hits.size() >= cappedLimit) {
                        return List.copyOf(hits);
                    }
                }
            }
        }

        if (hits.isEmpty() && corpusRegistry != null) {
            String low = trimmed.toLowerCase(Locale.ROOT);
            for (CorpusPrecedentEntry entry : corpusRegistry.getAllPrecedents()) {
                String haystack = ((entry.caseTitle() != null ? entry.caseTitle() : "") + " "
                        + (entry.primaryCitation() != null ? entry.primaryCitation() : "") + " "
                        + String.join(" ", entry.equivalentCitations() != null ? entry.equivalentCitations() : List.of()))
                        .toLowerCase(Locale.ROOT);
                if (haystack.contains(low) && seenIds.add(entry.authorityId())) {
                    hits.add(toSearchHit(entry));
                    if (hits.size() >= cappedLimit) {
                        break;
                    }
                }
            }
        }

        return List.copyOf(hits);
    }

    /**
     * Pure SQL / 3-gate ranking recommendation for Tab 2 (Ranked for This Matter) with ZERO LLM calls.
     */
    @Transactional(readOnly = true)
    public List<RecommendedPrecedentDTO> recommendForWorkspace(
            UUID workspaceId,
            UUID draftId,
            String clerkUserId,
            int limit
    ) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        WorkspaceDraft draft = null;
        if (draftId != null) {
            draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
        }

        int cappedLimit = Math.min(Math.max(limit > 0 ? limit : 7, 1), 8);

        List<WorkspaceSavedAuthority> savedList = savedAuthorityRepository != null
                ? savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)
                : List.of();
        Set<String> pinnedIds = new LinkedHashSet<>();
        for (WorkspaceSavedAuthority sa : savedList) {
            if (sa.getAuthorityId() != null) {
                pinnedIds.add(sa.getAuthorityId());
            }
        }

        Set<String> citedIdsInDraft = new LinkedHashSet<>();
        Set<String> readyToWeaveIds = new LinkedHashSet<>();
        String draftMarkdown = "";
        if (draft != null) {
            if (draft.getVerificationReport() != null) {
                if (draft.getVerificationReport().citedAuthorityIds() != null) {
                    citedIdsInDraft.addAll(draft.getVerificationReport().citedAuthorityIds());
                }
                if (draft.getVerificationReport().readyToWeaveAuthorityIds() != null) {
                    readyToWeaveIds.addAll(draft.getVerificationReport().readyToWeaveAuthorityIds());
                }
            }
            draftMarkdown = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        }

        // Derive domain-safe statutory tuples & query text strictly with 0 LLM calls
        LegalDomain domain = workspace.getPrimaryDomain() != null
                ? workspace.getPrimaryDomain()
                : LegalDomain.UNKNOWN;
        String queryText = buildWorkspaceRankingQuery(workspace, draft);
        Set<String> collectedTuples = collectStatuteTuples(workspace, domain, queryText);
        List<String> expandedTuples = (crosswalkService != null && !collectedTuples.isEmpty())
                ? crosswalkService.expandQueryTuples(collectedTuples).allExpandedTuples()
                : new ArrayList<>(collectedTuples);

        String preferredDomain = domain != LegalDomain.UNKNOWN ? domain.name() : null;
        PartyPerspective perspective = workspace.getPartyPerspective();

        List<RecommendedPrecedentDTO> recommendations = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();

        if (precedentIndexRepository != null) {
            PrecedentSearchCriteria criteria = new PrecedentSearchCriteria(
                    expandedTuples,
                    queryText,
                    preferredDomain,
                    null,
                    null,
                    null,
                    cappedLimit
            );
            List<PrecedentIndexRecord> rows = precedentIndexRepository.searchPrecedents(criteria);
            if (rows != null) {
                for (PrecedentIndexRecord rec : rows) {
                    if (rec == null || rec.authorityId() == null || !seenIds.add(rec.authorityId())) {
                        continue;
                    }
                    String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
                    if ("OVERRULED".equalsIgnoreCase(safeStatus) || "PER_INCURIAM".equalsIgnoreCase(safeStatus)) {
                        continue;
                    }
                    recommendations.add(toRecommendedDto(rec, perspective, pinnedIds, citedIdsInDraft, readyToWeaveIds, draftMarkdown));
                    if (recommendations.size() >= cappedLimit) {
                        break;
                    }
                }
            }
        }

        if (recommendations.isEmpty() && corpusRegistry != null) {
            List<CorpusPrecedentEntry> entries = corpusRegistry.findRelevantForWorkspace(workspace);
            for (CorpusPrecedentEntry entry : entries) {
                if (entry == null || !seenIds.add(entry.authorityId())) continue;
                boolean alreadyPinned = pinnedIds.contains(entry.authorityId());
                String titleAndCit = entry.caseTitle() + (entry.primaryCitation() != null ? " (" + entry.primaryCitation() + ")" : "");
                boolean alreadyCited = citedIdsInDraft.contains(entry.authorityId())
                        || (!draftMarkdown.isBlank() && AuthorityFirewallSanitizer.matchesAllowedAuthority(draftMarkdown, titleAndCit));
                recommendations.add(new RecommendedPrecedentDTO(
                        entry.authorityId(),
                        entry.caseTitle(),
                        extractNeutralCitation(entry.primaryCitation(), entry.equivalentCitations()),
                        resolveReportedCitation(entry.primaryCitation(), entry.equivalentCitations()),
                        trimRatio(entry.summary()),
                        "SUPPORTS_CLIENT",
                        alreadyPinned,
                        alreadyCited,
                        "SC_VERIFIED",
                        readyToWeaveIds.contains(entry.authorityId())
                ));
                if (recommendations.size() >= cappedLimit) break;
            }
        }

        return List.copyOf(recommendations);
    }

    /**
     * Lists every authority pinned to the matter (newest first), read-only and with zero LLM calls.
     * Verified ids are hydrated from the precedent index (then the corpus); {@code counsel:} ids from the
     * saved row plus the counsel ratio map. With {@code draftId} (which must belong to the workspace) each
     * row also carries the draft's cited / ready-to-weave flags.
     */
    @Transactional(readOnly = true)
    public List<PinnedPrecedentDTO> listPinned(UUID workspaceId, UUID draftId, String clerkUserId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        Set<String> citedIds = new HashSet<>();
        Set<String> readyIds = new HashSet<>();
        String draftMarkdown = "";
        if (draftId != null) {
            WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));
            DraftVerificationReport report = draft.getVerificationReport();
            if (report != null) {
                citedIds.addAll(report.citedAuthorityIds());
                readyIds.addAll(report.readyToWeaveAuthorityIds());
            }
            draftMarkdown = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        }

        List<WorkspaceSavedAuthority> saved = savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(
                workspaceId, clerkUserId);
        if (saved == null || saved.isEmpty()) {
            return List.of();
        }

        List<String> verifiedIds = saved.stream()
                .map(WorkspaceSavedAuthority::getAuthorityId)
                .filter(id -> id != null && !id.startsWith("counsel:"))
                .distinct()
                .toList();
        Map<String, PrecedentIndexRecord> indexById = new HashMap<>();
        if (!verifiedIds.isEmpty() && precedentIndexRepository != null) {
            for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(verifiedIds)) {
                if (rec != null && rec.authorityId() != null) {
                    indexById.put(rec.authorityId(), rec);
                }
            }
        }
        Map<String, String> counselRatios = workspace.getLatestDraftingContext() != null
                ? workspace.getLatestDraftingContext().counselAuthorityRatios()
                : Map.of();

        List<PinnedPrecedentDTO> out = new ArrayList<>(saved.size());
        Set<String> seen = new HashSet<>();
        for (WorkspaceSavedAuthority sa : saved) {
            String id = sa.getAuthorityId();
            if (id == null || id.isBlank() || !seen.add(id)) {
                continue;
            }
            String caseTitle = sa.getCaseTitle() != null ? sa.getCaseTitle() : "";
            String primary = sa.getPrimaryCitation();
            List<String> equivs = List.of();
            String ratio = "";
            String sourceType;
            if (id.startsWith("counsel:")) {
                sourceType = "COUNSEL_SUPPLIED";
                ratio = trimRatio(counselRatios.getOrDefault(id, ""));
            } else if (indexById.containsKey(id)) {
                PrecedentIndexRecord rec = indexById.get(id);
                sourceType = "SC_VERIFIED";
                caseTitle = rec.caseTitle();
                primary = rec.primaryCitation();
                equivs = rec.equivalentCitations();
                ratio = extractBestRatio(rec);
            } else {
                Optional<CorpusPrecedentEntry> entry = corpusRegistry != null ? corpusRegistry.findById(id) : Optional.empty();
                if (entry.isPresent()) {
                    sourceType = "SC_VERIFIED";
                    caseTitle = entry.get().caseTitle();
                    primary = entry.get().primaryCitation();
                    equivs = entry.get().equivalentCitations();
                    ratio = trimRatio(entry.get().summary());
                } else {
                    // Never label an id that no longer resolves as verified.
                    sourceType = "SAVED_UNRESOLVED";
                }
            }

            String titleAndCit = caseTitle + (primary != null && !primary.isBlank() ? " (" + primary + ")" : "");
            boolean cited = citedIds.contains(id)
                    || (!draftMarkdown.isBlank() && !caseTitle.isBlank()
                    && AuthorityFirewallSanitizer.matchesAllowedAuthority(draftMarkdown, titleAndCit));
            boolean counsel = "COUNSEL_SUPPLIED".equals(sourceType);
            out.add(new PinnedPrecedentDTO(
                    id,
                    caseTitle,
                    counsel ? null : extractNeutralCitation(primary, equivs),
                    counsel ? (primary != null ? primary.trim() : "") : resolveReportedCitation(primary, equivs),
                    ratio,
                    sourceType,
                    sa.getCreatedAt(),
                    cited,
                    readyIds.contains(id)
            ));
        }
        return List.copyOf(out);
    }

    /**
     * Pins an SC_VERIFIED or COUNSEL_SUPPLIED authority onto the workspace Matter, and optionally
     * queues it onto a specific draft as READY_TO_WEAVE (zero background LLM rewrite).
     */
    @Transactional
    public PinPrecedentResponse pinPrecedent(UUID workspaceId, String clerkUserId, PinPrecedentRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Request body is required.");
        }
        // Lock order (shared with SurgicalPrecedentWeaveService.apply): LegalWorkspace -> WorkspaceDraft.
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        String authorityId;
        String sourceType;
        String caseTitle;
        String citation;
        String twoLineRatio = request.twoLineRatio() != null ? trimRatio(request.twoLineRatio()) : "";

        boolean hasAuthorityId = request.authorityId() != null && !request.authorityId().isBlank();
        if (hasAuthorityId && !request.authorityId().trim().startsWith("counsel:")) {
            authorityId = request.authorityId().trim();
            sourceType = "SC_VERIFIED";
            Optional<PrecedentIndexRecord> recOpt = precedentIndexRepository != null
                    ? precedentIndexRepository.findByAuthorityId(authorityId)
                    : Optional.empty();
            if (recOpt.isPresent()) {
                PrecedentIndexRecord rec = recOpt.get();
                caseTitle = rec.caseTitle();
                citation = rec.primaryCitation();
                if (twoLineRatio.isBlank()) {
                    twoLineRatio = extractBestRatio(rec);
                }
            } else if (corpusRegistry != null && corpusRegistry.findById(authorityId).isPresent()) {
                CorpusPrecedentEntry entry = corpusRegistry.findById(authorityId).get();
                caseTitle = entry.caseTitle();
                citation = entry.primaryCitation();
                if (twoLineRatio.isBlank()) {
                    twoLineRatio = trimRatio(entry.summary());
                }
            } else {
                // Never persist an unresolved non-counsel id: it would be treated as verified downstream.
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Precedent not found: " + authorityId);
            }
        } else {
            caseTitle = request.caseTitle() != null ? request.caseTitle().trim() : "";
            citation = request.citation() != null ? request.citation().trim() : "";
            if (caseTitle.isBlank() || citation.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                        "Provide either an existing authorityId OR both caseTitle and citation for a counsel-supplied authority.");
            }
            // Counsel ids are always derived server-side; a client-supplied "counsel:..." string is never trusted.
            authorityId = buildCounselAuthorityId(caseTitle, citation);
            sourceType = "COUNSEL_SUPPLIED";
        }

        savedAuthorityRepository.insertIfAbsent(
                UUID.randomUUID(), workspaceId, clerkUserId, authorityId, caseTitle, citation, Instant.now());

        if ("COUNSEL_SUPPLIED".equals(sourceType) && !twoLineRatio.isBlank()) {
            DraftingContext currentCtx = workspace.getLatestDraftingContext();
            if (currentCtx == null) {
                currentCtx = new DraftingContext(workspace.getTitle(), null, List.of(), null);
            }
            Map<String, String> nextRatios = new LinkedHashMap<>(currentCtx.counselAuthorityRatios());
            nextRatios.put(authorityId, twoLineRatio);
            workspace.setLatestDraftingContext(currentCtx.withCounselAuthorityRatios(nextRatios));
            workspaceRepository.save(workspace);
        }

        List<String> readyIds = List.of();
        if (request.draftId() != null) {
            WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(
                            request.draftId(), workspaceId, clerkUserId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + request.draftId()));
            DraftVerificationReport prev = draft.getVerificationReport() != null
                    ? draft.getVerificationReport()
                    : DraftVerificationReport.empty();
            Set<String> nextReady = new LinkedHashSet<>(prev.readyToWeaveAuthorityIds());
            nextReady.add(authorityId);
            draft.setVerificationReport(new DraftVerificationReport(
                    prev.unverifiedCitationsStripped(),
                    prev.strippedCitations(),
                    prev.unverifiedDocumentsFlagged(),
                    prev.flaggedDocuments(),
                    prev.citedAuthorityIds(),
                    prev.negativeTreatmentAlerts(),
                    prev.verifiedAt(),
                    prev.incompleteSections(),
                    prev.unverifiedAuthoritiesFlagged(),
                    prev.strategyPlan(),
                    List.copyOf(nextReady)
            ));
            draftRepository.save(draft);
            readyIds = List.copyOf(nextReady);
        }

        return new PinPrecedentResponse(true, authorityId, sourceType, caseTitle, citation, twoLineRatio, request.draftId(), readyIds);
    }

    @Transactional
    public Map<String, Object> unpinPrecedent(UUID workspaceId, String clerkUserId, String authorityId, UUID draftId) {
        if (authorityId == null || authorityId.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "authorityId is required.");
        }
        requireValidCounselIdIfCounsel(authorityId);
        // Lock order (shared with pin / apply): LegalWorkspace -> WorkspaceDraft.
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));

        savedAuthorityRepository.findByWorkspaceIdAndAuthorityIdAndClerkUserId(workspaceId, authorityId, clerkUserId)
                .ifPresent(savedAuthorityRepository::delete);

        if (authorityId != null && authorityId.startsWith("counsel:")
                && workspace.getLatestDraftingContext() != null
                && workspace.getLatestDraftingContext().counselAuthorityRatios().containsKey(authorityId)) {
            Map<String, String> nextRatios = new LinkedHashMap<>(workspace.getLatestDraftingContext().counselAuthorityRatios());
            nextRatios.remove(authorityId);
            workspace.setLatestDraftingContext(workspace.getLatestDraftingContext().withCounselAuthorityRatios(nextRatios));
            workspaceRepository.save(workspace);
        }

        if (draftId != null) {
            draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserIdForUpdate(draftId, workspaceId, clerkUserId)
                    .ifPresent(draft -> {
                        DraftVerificationReport prev = draft.getVerificationReport();
                        if (prev != null && prev.readyToWeaveAuthorityIds().contains(authorityId)) {
                            List<String> remaining = prev.readyToWeaveAuthorityIds().stream()
                                    .filter(id -> !id.equals(authorityId))
                                    .toList();
                            draft.setVerificationReport(new DraftVerificationReport(
                                    prev.unverifiedCitationsStripped(),
                                    prev.strippedCitations(),
                                    prev.unverifiedDocumentsFlagged(),
                                    prev.flaggedDocuments(),
                                    prev.citedAuthorityIds(),
                                    prev.negativeTreatmentAlerts(),
                                    prev.verifiedAt(),
                                    prev.incompleteSections(),
                                    prev.unverifiedAuthoritiesFlagged(),
                                    prev.strategyPlan(),
                                    remaining
                            ));
                            draftRepository.save(draft);
                        }
                    });
        }

        return Map.of("unpinned", true, "authorityId", authorityId);
    }

    public static String buildCounselAuthorityId(String caseTitle, String citation) {
        String norm = ((caseTitle != null ? caseTitle.trim().toLowerCase(Locale.ROOT) : "") + "|"
                + (citation != null ? citation.trim().toLowerCase(Locale.ROOT) : ""));
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(norm.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("counsel:");
            for (int i = 0; i < 8 && i < hash.length; i++) {
                hex.append(String.format("%02x", hash[i]));
            }
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            // SHA-256 is mandatory on every Java platform; never fall back to a non-conforming id.
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    private static final Pattern COUNSEL_ID_PATTERN = Pattern.compile("^counsel:[0-9a-f]{16}$");

    /** True when {@code id} is a well-formed server-derived counsel authority id. */
    public static boolean isValidCounselAuthorityId(String id) {
        return id != null && COUNSEL_ID_PATTERN.matcher(id).matches();
    }

    /** Rejects (400) any id that claims the {@code counsel:} namespace without matching the server-derived format. */
    public static void requireValidCounselIdIfCounsel(String id) {
        if (id != null && id.startsWith("counsel:") && !isValidCounselAuthorityId(id)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Malformed counsel authority id.");
        }
    }

    private String buildWorkspaceRankingQuery(LegalWorkspace workspace, WorkspaceDraft draft) {
        StringBuilder q = new StringBuilder();
        if (workspace.getTitle() != null) q.append(workspace.getTitle()).append(' ');
        if (workspace.getLitigationStage() != null) q.append(workspace.getLitigationStage()).append(' ');
        if (workspace.getLatestDraftingContext() != null && workspace.getLatestDraftingContext().userNarrative() != null) {
            q.append(workspace.getLatestDraftingContext().userNarrative()).append(' ');
        }
        if (draft != null && draft.getTemplateId() != null) {
            q.append(draft.getTemplateId().replace('_', ' ')).append(' ');
        }
        String raw = q.toString().trim();
        return raw.length() > 300 ? raw.substring(0, 300) : raw;
    }

    private Set<String> collectStatuteTuples(LegalWorkspace workspace, LegalDomain domain, String queryText) {
        Set<String> tuples = new LinkedHashSet<>();
        List<StatutePin> existing = (workspace.getLatestDraftingContext() != null
                && workspace.getLatestDraftingContext().statutePack() != null)
                ? workspace.getLatestDraftingContext().statutePack()
                : List.of();
        List<StatutePin> filtered = domainStatuteFilter.filterByDomain(existing, domain, queryText);

        if (filtered.isEmpty() && legalRetrievalService != null && !queryText.isBlank()) {
            try {
                String ledgerText = (workspace.getFactLedger() != null && workspace.getFactLedger().extractedFacts() != null)
                        ? workspace.getFactLedger().extractedFacts().toString()
                        : "";
                var res = legalRetrievalService.retrieveUniversal3BucketStatutes(queryText, domain, ledgerText, 8);
                if (res != null && res.toStatutePins() != null) {
                    filtered = domainStatuteFilter.filterByDomain(res.toStatutePins(), domain, queryText);
                }
            } catch (Exception e) {
                log.debug("3-bucket statute lookup skipped during recommendForWorkspace: {}", e.getMessage());
            }
        }

        if (crosswalkService != null) {
            for (StatutePin pin : filtered) {
                if (pin.actName() != null && pin.sectionNumber() != null) {
                    String t = crosswalkService.toCanonicalTuple(pin.actName(), pin.sectionNumber());
                    if (!t.isEmpty()) tuples.add(t);
                }
            }
            extractTuples(queryText, tuples);
            if (workspace.getFactLedger() != null && workspace.getFactLedger().extractedFacts() != null) {
                ExtractedFacts ef = workspace.getFactLedger().extractedFacts();
                if (ef.chronology() != null) {
                    ef.chronology().stream().limit(5).forEach(ev -> extractTuples(ev.event(), tuples));
                }
            }
        }
        return tuples;
    }

    private void extractTuples(String text, Set<String> target) {
        if (text == null || text.isBlank() || crosswalkService == null) return;
        Matcher m = INLINE_SEC_PATTERN.matcher(text);
        while (m.find()) {
            String sec = m.group(1);
            int start = Math.max(0, m.start() - 60);
            int end = Math.min(text.length(), m.end() + 60);
            String actCode = crosswalkService.normalizeActCode(text.substring(start, end));
            if (!actCode.isEmpty()) {
                String t = crosswalkService.toCanonicalTuple(actCode, sec);
                if (!t.isEmpty()) target.add(t);
            }
        }
    }

    private PrecedentSearchHitDTO toSearchHit(PrecedentIndexRecord rec) {
        String neutral = extractNeutralCitation(rec.primaryCitation(), rec.equivalentCitations());
        String reported = resolveReportedCitation(rec.primaryCitation(), rec.equivalentCitations());
        String date = (rec.judgmentDate() != null && !rec.judgmentDate().isBlank())
                ? rec.judgmentDate()
                : (rec.decisionYear() > 0 ? String.valueOf(rec.decisionYear()) : "");
        return new PrecedentSearchHitDTO(
                rec.authorityId(),
                rec.caseTitle(),
                neutral,
                reported,
                date,
                extractBestRatio(rec),
                "SC_VERIFIED"
        );
    }

    private PrecedentSearchHitDTO toSearchHit(CorpusPrecedentEntry entry) {
        String neutral = extractNeutralCitation(entry.primaryCitation(), entry.equivalentCitations());
        String reported = resolveReportedCitation(entry.primaryCitation(), entry.equivalentCitations());
        return new PrecedentSearchHitDTO(
                entry.authorityId(),
                entry.caseTitle(),
                neutral,
                reported,
                entry.judgmentDate() != null ? entry.judgmentDate() : "",
                trimRatio(entry.summary()),
                "SC_VERIFIED"
        );
    }

    private RecommendedPrecedentDTO toRecommendedDto(
            PrecedentIndexRecord rec,
            PartyPerspective perspective,
            Set<String> pinnedIds,
            Set<String> citedIdsInDraft,
            Set<String> readyToWeaveIds,
            String draftMarkdown
    ) {
        String titleAndCit = rec.caseTitle() + (rec.primaryCitation() != null && !rec.primaryCitation().isBlank()
                ? " (" + rec.primaryCitation() + ")" : "");
        boolean alreadyCited = citedIdsInDraft.contains(rec.authorityId())
                || (!draftMarkdown.isBlank() && AuthorityFirewallSanitizer.matchesAllowedAuthority(draftMarkdown, titleAndCit));
        return new RecommendedPrecedentDTO(
                rec.authorityId(),
                rec.caseTitle(),
                extractNeutralCitation(rec.primaryCitation(), rec.equivalentCitations()),
                resolveReportedCitation(rec.primaryCitation(), rec.equivalentCitations()),
                extractBestRatio(rec),
                resolvePostureTag(perspective, rec.supportingPosture()),
                pinnedIds.contains(rec.authorityId()),
                alreadyCited,
                "SC_VERIFIED",
                readyToWeaveIds.contains(rec.authorityId())
        );
    }

    static String resolvePostureTag(PartyPerspective perspective, String supportingPosture) {
        if (perspective == null || supportingPosture == null || supportingPosture.isBlank()
                || "BOTH_SIDES".equalsIgnoreCase(supportingPosture)) {
            return "SUPPORTS_CLIENT";
        }
        boolean isDefenseClient = perspective == PartyPerspective.OPPOSITE_PARTY_RESPONDENT;
        boolean supportsDefense = "OPPOSITE_PARTY_RESPONDENT".equalsIgnoreCase(supportingPosture)
                || "DEFENDANT".equalsIgnoreCase(supportingPosture)
                || "RESPONDENT".equalsIgnoreCase(supportingPosture);
        boolean supportsClaimant = "CLAIMANT_PETITIONER".equalsIgnoreCase(supportingPosture)
                || "PETITIONER".equalsIgnoreCase(supportingPosture)
                || "PLAINTIFF".equalsIgnoreCase(supportingPosture);
        if ((isDefenseClient && supportsClaimant) || (!isDefenseClient && supportsDefense)) {
            return "DISTINGUISH";
        }
        return "SUPPORTS_CLIENT";
    }

    static String extractNeutralCitation(String primary, List<String> equivs) {
        if (primary != null && NEUTRAL_INSC_PATTERN.matcher(primary).find()) {
            return primary.trim();
        }
        if (equivs != null) {
            for (String eq : equivs) {
                if (eq != null && NEUTRAL_INSC_PATTERN.matcher(eq).find()) {
                    return eq.trim();
                }
            }
        }
        return null;
    }

    static String resolveReportedCitation(String primary, List<String> equivs) {
        if (primary != null && !primary.isBlank() && !NEUTRAL_INSC_PATTERN.matcher(primary).matches()) {
            return primary.trim();
        }
        if (equivs != null) {
            for (String eq : equivs) {
                if (eq != null && !eq.isBlank() && !NEUTRAL_INSC_PATTERN.matcher(eq).matches()) {
                    return eq.trim();
                }
            }
        }
        return primary != null ? primary.trim() : "";
    }

    private String extractBestRatio(PrecedentIndexRecord rec) {
        if (rec.twoLineRatio() != null && !rec.twoLineRatio().isBlank()) {
            return trimRatio(rec.twoLineRatio());
        }
        if (rec.iracBrief() != null && rec.iracBrief().ratioDecidendi() != null && !rec.iracBrief().ratioDecidendi().isBlank()) {
            return trimRatio(rec.iracBrief().ratioDecidendi());
        }
        if (rec.legalPropositions() != null && !rec.legalPropositions().isEmpty()) {
            return trimRatio(rec.legalPropositions().get(0));
        }
        return "";
    }

    static String trimRatio(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String cleaned = raw.replaceAll("\\s+", " ").trim();
        if (cleaned.length() <= 220) return cleaned;
        int cut = cleaned.lastIndexOf(' ', 217);
        return cleaned.substring(0, cut > 80 ? cut : 217).trim() + "...";
    }
}
