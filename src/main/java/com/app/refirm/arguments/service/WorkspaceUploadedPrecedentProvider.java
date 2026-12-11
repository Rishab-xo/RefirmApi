package com.app.refirm.arguments.service;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.CorpusPrecedentEntry;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.domain.PrecedentSearchCriteria;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.inspector.service.PrecedentAsyncEnrichmentService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.domain.StructuredDocumentSummary;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Concrete precedent provider that resolves verified precedent authorities from:
 * 1. Active case documents uploaded into the workspace vault where documentType == JUDGMENT_PRECEDENT, AND
 * 2. Tier 1 PostgreSQL additive scoring index (Table 1: legal_precedent_index) powered by Ring 1 Pari Materia crosswalk,
 *    with automatic fallback to CorpusPrecedentRegistryService in isolated/offline test environments.
 */
@Component
public class WorkspaceUploadedPrecedentProvider implements PrecedentAuthorityProvider {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceUploadedPrecedentProvider.class);

    private static final Pattern INLINE_SEC_PATTERN = Pattern.compile(
            "(?i)(?:Section|Sec\\.?|S\\.?|Article|Art\\.?)\\s*([0-9]+[A-Za-z]?(?:\\([0-9A-Za-z]+\\))*)");

    private final WorkspaceDocumentRepository documentRepository;
    private final CorpusPrecedentRegistryService corpusRegistry;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final PariMateriaCrosswalkService crosswalkService;
    private final PrecedentAsyncEnrichmentService asyncEnrichmentService;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;

    @Autowired
    public WorkspaceUploadedPrecedentProvider(
            WorkspaceDocumentRepository documentRepository,
            @Autowired(required = false) CorpusPrecedentRegistryService corpusRegistry,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) PariMateriaCrosswalkService crosswalkService,
            @Autowired(required = false) PrecedentAsyncEnrichmentService asyncEnrichmentService,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository
    ) {
        this.documentRepository = documentRepository;
        this.corpusRegistry = corpusRegistry;
        this.precedentIndexRepository = precedentIndexRepository;
        this.crosswalkService = crosswalkService;
        this.asyncEnrichmentService = asyncEnrichmentService;
        this.savedAuthorityRepository = savedAuthorityRepository;
    }

    public WorkspaceUploadedPrecedentProvider(
            WorkspaceDocumentRepository documentRepository,
            CorpusPrecedentRegistryService corpusRegistry,
            PrecedentIndexRepository precedentIndexRepository,
            PariMateriaCrosswalkService crosswalkService,
            PrecedentAsyncEnrichmentService asyncEnrichmentService
    ) {
        this(documentRepository, corpusRegistry, precedentIndexRepository, crosswalkService, asyncEnrichmentService, null);
    }

    public WorkspaceUploadedPrecedentProvider(
            WorkspaceDocumentRepository documentRepository,
            CorpusPrecedentRegistryService corpusRegistry,
            PrecedentIndexRepository precedentIndexRepository,
            PariMateriaCrosswalkService crosswalkService
    ) {
        this(documentRepository, corpusRegistry, precedentIndexRepository, crosswalkService, null);
    }

    public WorkspaceUploadedPrecedentProvider(
            WorkspaceDocumentRepository documentRepository,
            CorpusPrecedentRegistryService corpusRegistry
    ) {
        this(documentRepository, corpusRegistry, null, null, null);
    }

    public WorkspaceUploadedPrecedentProvider(WorkspaceDocumentRepository documentRepository) {
        this(documentRepository, null, null, null, null);
    }

    @Override
    public List<VerifiedPrecedentAuthority> resolveVerifiedPrecedents(LegalWorkspace workspace) {
        return resolveVerifiedPrecedents(workspace, "", List.of(), false);
    }

    @Override
    public List<VerifiedPrecedentAuthority> resolveVerifiedPrecedents(
            LegalWorkspace workspace,
            String activeQueryText,
            Collection<String> resolvedActSectionTuples,
            boolean isStandaloneQuery
    ) {
        List<VerifiedPrecedentAuthority> verifiedList = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        // -----------------------------------------------------------------------------------------
        // PRIORITY 0: Saved / Pinned Authorities for this specific workspace (excluding OVERRULED)
        // -----------------------------------------------------------------------------------------
        if (!isStandaloneQuery && workspace != null && workspace.getWorkspaceId() != null
                && workspace.getClerkUserId() != null && savedAuthorityRepository != null) {
            resolveSavedAuthoritiesPriority0(workspace, verifiedList, seenIds);
        }

        // -----------------------------------------------------------------------------------------
        // PRIORITY 1: Active uploaded JUDGMENT_PRECEDENT vault documents for this specific workspace
        // (Contamination guard: only when attached to a real workspace and not standalone browsing)
        // -----------------------------------------------------------------------------------------
        if (!isStandaloneQuery && workspace != null) {
            resolveUploadedJudgmentsPriority1(workspace, verifiedList, seenIds);
        }

        // -----------------------------------------------------------------------------------------
        // PRIORITY 2: Tier 1 PostgreSQL Additive Search (Table 1: legal_precedent_index) via Ring 1 + 2
        // -----------------------------------------------------------------------------------------
        Set<String> collectedTuples = new LinkedHashSet<>();
        if (resolvedActSectionTuples != null) {
            for (String t : resolvedActSectionTuples) {
                if (t != null && !t.isBlank()) {
                    collectedTuples.add(t.trim());
                }
            }
        }

        // Extract additional statutory tuples from active query text if available
        if (activeQueryText != null && !activeQueryText.isBlank() && crosswalkService != null) {
            extractTuplesFromText(activeQueryText, collectedTuples);
        }

        // Extract tuples from workspace statutePack if !isStandaloneQuery
        if (!isStandaloneQuery && workspace != null && workspace.getLatestDraftingContext() != null
                && workspace.getLatestDraftingContext().statutePack() != null) {
            for (var pin : workspace.getLatestDraftingContext().statutePack()) {
                if (pin.actName() != null && pin.sectionNumber() != null && crosswalkService != null) {
                    String t = crosswalkService.toCanonicalTuple(pin.actName(), pin.sectionNumber());
                    if (!t.isEmpty()) {
                        collectedTuples.add(t);
                    }
                }
            }
        }

        PariMateriaCrosswalkService.ExpandedTupleQuery expandedQuery = crosswalkService != null
                ? crosswalkService.expandQueryTuples(collectedTuples)
                : null;

        String preferredDomain = null;
        if (!isStandaloneQuery && workspace != null) {
            if (workspace.getPrimaryDomain() != null && workspace.getPrimaryDomain() != LegalDomain.UNKNOWN) {
                preferredDomain = workspace.getPrimaryDomain().name();
            }
        }

        boolean dbSearched = resolveIndexMatchesPriority2(
                workspace, activeQueryText, preferredDomain, collectedTuples, expandedQuery, false, verifiedList, seenIds
        );

        // -----------------------------------------------------------------------------------------
        // PRIORITY 3: In-Memory CorpusPrecedentRegistryService Fallback (Offline / Unit Tests)
        // -----------------------------------------------------------------------------------------
        if (!dbSearched && corpusRegistry != null) {
            List<CorpusPrecedentEntry> corpusEntries = (workspace != null)
                    ? corpusRegistry.findRelevantForWorkspace(workspace)
                    : corpusRegistry.getAllPrecedents();

            if (corpusEntries != null) {
                for (CorpusPrecedentEntry entry : corpusEntries) {
                    if (seenIds.add(entry.authorityId())) {
                        String citationText = entry.caseTitle();
                        if (entry.primaryCitation() != null && !entry.primaryCitation().isBlank()) {
                            citationText += " (" + entry.primaryCitation() + ")";
                        }

                        // Determine posture and crosswalk badge if available
                        Optional<String> badge = Optional.empty();
                        if (crosswalkService != null && expandedQuery != null) {
                            badge = crosswalkService.resolveCrosswalkBadge(expandedQuery, extractEntryTuples(entry));
                        }

                        String formattedRatio = "[Supports: BOTH_SIDES] "
                                + (badge.map(b -> b + " ").orElse(""))
                                + entry.summary();

                        verifiedList.add(new VerifiedPrecedentAuthority(
                                entry.authorityId(),
                                citationText,
                                entry.keyPropositions(),
                                formattedRatio,
                                "VERIFIED_CORPUS",
                                null,
                                3
                        ));
                    }
                }
            }
        }

        return List.copyOf(verifiedList);
    }

    @Override
    public List<VerifiedPrecedentAuthority> resolveVerifiedPrecedentsForDrafting(
            LegalWorkspace workspace,
            LegalDomain effectiveDomain,
            List<String> postFilterStatutes,
            String queryText,
            DraftingFilingPosture filingPosture
    ) {
        return resolveDraftingPrecedents(workspace, effectiveDomain, postFilterStatutes, queryText, filingPosture).authorities();
    }

    /**
     * Drafting resolution. {@code filingPosture} is accepted for interface compatibility but is NOT used to drop
     * Priority 2 matches: live {@code supporting_posture} tags are relative to each judgment's nominal appellant
     * (e.g. State appeals tagged CLAIMANT_PETITIONER), so hard-dropping on them would discard binding authority
     * or keep adverse ones. Priority 2 is instead labelled optional in the drafting prompt.
     */
    @Override
    public DraftingPrecedentResolution resolveDraftingPrecedents(
            LegalWorkspace workspace,
            LegalDomain effectiveDomain,
            List<String> postFilterStatutes,
            String queryText,
            DraftingFilingPosture filingPosture
    ) {
        List<VerifiedPrecedentAuthority> verifiedList = new ArrayList<>();
        List<String> exclusionAlerts = new ArrayList<>();
        Set<String> seenIds = new HashSet<>();

        // PRIORITY 0: Saved / Pinned Authorities (never dropped by posture filter)
        if (workspace != null && workspace.getWorkspaceId() != null
                && workspace.getClerkUserId() != null && savedAuthorityRepository != null) {
            resolveSavedAuthoritiesPriority0(workspace, verifiedList, seenIds, exclusionAlerts);
        }

        // PRIORITY 1: Uploaded JUDGMENT_PRECEDENT docs (never dropped by posture filter)
        if (workspace != null) {
            resolveUploadedJudgmentsPriority1(workspace, verifiedList, seenIds);
        }

        // PRIORITY 2: DB Search driven strictly by postFilterStatutes (NEVER raw statutePack)
        Set<String> collectedTuples = new LinkedHashSet<>();
        if (postFilterStatutes != null) {
            for (String s : postFilterStatutes) {
                if (s == null || s.isBlank()) continue;
                String trimmed = s.trim();
                if (trimmed.contains(":")) {
                    collectedTuples.add(trimmed);
                }
                if (crosswalkService != null) {
                    Matcher secMatcher = INLINE_SEC_PATTERN.matcher(trimmed);
                    if (secMatcher.find()) {
                        String beforeSec = trimmed.substring(0, secMatcher.start()).trim();
                        String secNum = secMatcher.group(1);
                        if (!beforeSec.isEmpty() && secNum != null && !secNum.isBlank()) {
                            String tuple = crosswalkService.toCanonicalTuple(beforeSec, secNum);
                            if (!tuple.isEmpty()) {
                                collectedTuples.add(tuple);
                            }
                        }
                    }
                    extractTuplesFromText(trimmed, collectedTuples);
                }
            }
        }
        if (queryText != null && !queryText.isBlank() && crosswalkService != null) {
            extractTuplesFromText(queryText, collectedTuples);
        }

        PariMateriaCrosswalkService.ExpandedTupleQuery expandedQuery = crosswalkService != null
                ? crosswalkService.expandQueryTuples(collectedTuples)
                : null;

        String preferredDomain = (effectiveDomain != null && effectiveDomain != LegalDomain.UNKNOWN)
                ? effectiveDomain.name()
                : null;

        resolveIndexMatchesPriority2(
                workspace, queryText, preferredDomain, collectedTuples, expandedQuery, true, verifiedList, seenIds
        );

        // Priority 3 (CorpusPrecedentRegistryService fallback) is intentionally skipped in drafting.
        return new DraftingPrecedentResolution(verifiedList, exclusionAlerts);
    }

    private void resolveUploadedJudgmentsPriority1(
            LegalWorkspace workspace,
            List<VerifiedPrecedentAuthority> verifiedList,
            Set<String> seenIds
    ) {
        if (workspace.getWorkspaceId() == null || documentRepository == null) {
            return;
        }
        List<WorkspaceDocument> documents = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(
                        workspace.getWorkspaceId(),
                        workspace.getClerkUserId()
                );

        if (documents == null || documents.isEmpty()) {
            return;
        }
        for (WorkspaceDocument doc : documents) {
            if (doc.isActive()
                    && doc.getDocumentType() == DocumentType.JUDGMENT_PRECEDENT
                    && doc.getIngestionStatus() != null && doc.getIngestionStatus().isUsable()) {

                String authId = doc.getDocumentId().toString();
                if (seenIds.add(authId)) {
                    StructuredDocumentSummary summary = doc.getStructuredSummary();
                    if (summary != null) {
                        String title = (summary.title() != null && !summary.title().isBlank())
                                ? summary.title()
                                : doc.getFileName();

                        IracBrief irac = summary.iracBrief();
                        List<String> propositions = (irac != null && !irac.issuesFramed().isEmpty())
                                ? irac.issuesFramed()
                                : summary.keyPartiesAndRoles();

                        String ratio = (irac != null && !irac.ratioDecidendi().isBlank())
                                ? irac.ratioDecidendi()
                                : summary.executiveGist();

                        verifiedList.add(new VerifiedPrecedentAuthority(
                                authId,
                                title,
                                propositions,
                                ratio,
                                "WORKSPACE_UPLOADED_JUDGMENT",
                                null,
                                1
                        ));
                    } else {
                        verifiedList.add(new VerifiedPrecedentAuthority(
                                authId,
                                doc.getFileName(),
                                List.of(),
                                "",
                                "WORKSPACE_UPLOADED_JUDGMENT",
                                null,
                                1
                        ));
                    }
                }
            }
        }
    }

    private boolean resolveIndexMatchesPriority2(
            LegalWorkspace workspace,
            String activeQueryText,
            String preferredDomain,
            Set<String> collectedTuples,
            PariMateriaCrosswalkService.ExpandedTupleQuery expandedQuery,
            boolean draftingMode,
            List<VerifiedPrecedentAuthority> verifiedList,
            Set<String> seenIds
    ) {
        if (precedentIndexRepository == null) {
            return false;
        }
        try {
            List<String> queryTuples = (expandedQuery != null && expandedQuery.allExpandedTuples() != null)
                    ? expandedQuery.allExpandedTuples()
                    : new ArrayList<>(collectedTuples);

            String propositionText = (activeQueryText != null && !activeQueryText.isBlank())
                    ? activeQueryText.trim()
                    : (workspace != null && workspace.getTitle() != null ? workspace.getTitle() : null);

            PrecedentSearchCriteria criteria = new PrecedentSearchCriteria(
                    queryTuples,
                    propositionText,
                    preferredDomain,
                    null,
                    null,
                    null,
                    8
            );

            List<PrecedentIndexRecord> dbMatches = precedentIndexRepository.searchPrecedents(criteria);
            if (dbMatches == null || dbMatches.isEmpty()) {
                return false;
            }
            for (PrecedentIndexRecord rec : dbMatches) {
                if (rec == null || rec.authorityId() == null) continue;
                String rawStatus = rec.goodLawStatus() != null ? rec.goodLawStatus().trim().toUpperCase(Locale.ROOT) : "";
                if ("OVERRULED".equals(rawStatus) || "PER_INCURIAM".equals(rawStatus)) {
                    continue;
                }
                if (seenIds.add(rec.authorityId())) {
                    if ("CATALOG_STUB".equalsIgnoreCase(rec.enrichmentStatus()) && asyncEnrichmentService != null) {
                        asyncEnrichmentService.triggerAsyncEnrichment(rec, null);
                    }
                    Optional<String> badge = (crosswalkService != null && expandedQuery != null)
                            ? crosswalkService.resolveCrosswalkBadge(expandedQuery, rec.actSectionTuples())
                            : Optional.empty();

                    String supportingPosture = (rec.supportingPosture() != null && !rec.supportingPosture().isBlank())
                            ? rec.supportingPosture()
                            : "BOTH_SIDES";

                    // Drafting omits the [Supports: ...] tag: it reflects the judgment's nominal appellant, not this
                    // filing's side, and would mislead the drafting model. The arguments engine keeps it unchanged.
                    String formattedRatio = (draftingMode ? "" : "[Supports: " + supportingPosture + "] ")
                            + (badge.map(b -> b + " ").orElse(""))
                            + rec.twoLineRatio();

                    String citationText = rec.caseTitle();
                    if (rec.primaryCitation() != null && !rec.primaryCitation().isBlank()) {
                        citationText += " (" + rec.primaryCitation() + ")";
                    }

                    String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
                    verifiedList.add(new VerifiedPrecedentAuthority(
                            rec.authorityId(),
                            citationText,
                            rec.legalPropositions(),
                            formattedRatio,
                            "VERIFIED_CORPUS",
                            safeStatus,
                            2
                    ));
                }
            }
            return true;
        } catch (Exception e) {
            log.warn("Notice querying precedent index in WorkspaceUploadedPrecedentProvider: {}. Falling back to in-memory catalog.",
                    e.getMessage());
            return false;
        }
    }

    private void resolveSavedAuthoritiesPriority0(
            LegalWorkspace workspace,
            List<VerifiedPrecedentAuthority> verifiedList,
            Set<String> seenIds
    ) {
        resolveSavedAuthoritiesPriority0(workspace, verifiedList, seenIds, null);
    }

    /**
     * @param exclusionAlerts non-null only on the drafting path: receives an advocate-facing alert for every pinned
     *                        authority withheld as OVERRULED / PER_INCURIAM, and switches off the GOOD_LAW prompt tag.
     *                        The arguments path passes null and keeps its existing behaviour.
     */
    private void resolveSavedAuthoritiesPriority0(
            LegalWorkspace workspace,
            List<VerifiedPrecedentAuthority> verifiedList,
            Set<String> seenIds,
            List<String> exclusionAlerts
    ) {
        List<WorkspaceSavedAuthority> saved = savedAuthorityRepository
                .findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspace.getWorkspaceId(), workspace.getClerkUserId());
        if (saved == null || saved.isEmpty()) {
            return;
        }

        List<String> authorityIds = saved.stream()
                .map(WorkspaceSavedAuthority::getAuthorityId)
                .filter(id -> id != null && !id.isBlank())
                .distinct()
                .toList();
        Map<String, PrecedentIndexRecord> indexById = new HashMap<>();
        if (precedentIndexRepository != null && !authorityIds.isEmpty()) {
            try {
                List<PrecedentIndexRecord> records = precedentIndexRepository.findByAuthorityIds(authorityIds);
                if (records != null) {
                    for (PrecedentIndexRecord rec : records) {
                        if (rec != null && rec.authorityId() != null) {
                            indexById.put(rec.authorityId(), rec);
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("Failed batch hydrating saved authorities for workspace {}: {}", workspace.getWorkspaceId(), e.getMessage());
            }
        }

        for (WorkspaceSavedAuthority sa : saved) {
            String authId = sa.getAuthorityId();
            if (authId == null || authId.isBlank() || seenIds.contains(authId)) {
                continue;
            }
            PrecedentIndexRecord rec = indexById.get(authId);
            if (rec != null) {
                String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
                if ("OVERRULED".equalsIgnoreCase(safeStatus) || "PER_INCURIAM".equalsIgnoreCase(safeStatus)) {
                    if (exclusionAlerts != null) {
                        String title = (rec.caseTitle() != null && !rec.caseTitle().isBlank())
                                ? rec.caseTitle()
                                : (sa.getCaseTitle() != null ? sa.getCaseTitle() : authId);
                        exclusionAlerts.add("Excluded " + safeStatus + " pinned authority: " + title);
                    }
                    continue;
                }
                seenIds.add(authId);
                String citationText = (rec.caseTitle() != null && !rec.caseTitle().isBlank())
                        ? rec.caseTitle()
                        : (sa.getCaseTitle() != null ? sa.getCaseTitle() : authId);
                String primaryCit = (rec.primaryCitation() != null && !rec.primaryCitation().isBlank())
                        ? rec.primaryCitation()
                        : sa.getPrimaryCitation();
                if (primaryCit != null && !primaryCit.isBlank()) {
                    citationText += " (" + primaryCit + ")";
                }
                // Drafting never prints GOOD_LAW: a null / unknown stored status is also sanitized to GOOD_LAW, so the
                // tag cannot distinguish verified good law from "not yet checked". The arguments path is unchanged.
                boolean draftingMode = exclusionAlerts != null;
                String treatmentTag = (draftingMode && "GOOD_LAW".equalsIgnoreCase(safeStatus)) ? "" : "[" + safeStatus + "] ";
                String ratio = "[Saved Authority] " + treatmentTag + (rec.twoLineRatio() != null ? rec.twoLineRatio() : "");
                verifiedList.add(new VerifiedPrecedentAuthority(
                        authId,
                        citationText,
                        rec.legalPropositions(),
                        ratio.trim(),
                        "SAVED_AUTHORITY",
                        safeStatus,
                        0
                ));
                continue;
            }

            if (corpusRegistry != null) {
                Optional<CorpusPrecedentEntry> entryOpt = corpusRegistry.findById(authId);
                if (entryOpt.isPresent()) {
                    CorpusPrecedentEntry entry = entryOpt.get();
                    seenIds.add(authId);
                    String citationText = entry.caseTitle()
                            + (entry.primaryCitation() != null && !entry.primaryCitation().isBlank()
                            ? " (" + entry.primaryCitation() + ")" : "");
                    verifiedList.add(new VerifiedPrecedentAuthority(
                            authId,
                            citationText,
                            entry.keyPropositions(),
                            "[Saved Authority] " + entry.summary(),
                            "SAVED_AUTHORITY",
                            null,
                            0
                    ));
                    continue;
                }
            }

            seenIds.add(authId);
            boolean isCounselSupplied = authId.startsWith("counsel:");
            String title = sa.getCaseTitle() != null && !sa.getCaseTitle().isBlank() ? sa.getCaseTitle() : authId;
            String citationText = sa.getPrimaryCitation() != null && !sa.getPrimaryCitation().isBlank()
                    ? title + " (" + sa.getPrimaryCitation() + ")"
                    : title;
            String customRatio = (isCounselSupplied
                    && workspace.getLatestDraftingContext() != null
                    && workspace.getLatestDraftingContext().counselAuthorityRatios() != null)
                    ? workspace.getLatestDraftingContext().counselAuthorityRatios().getOrDefault(authId, "Counsel-supplied authority")
                    : (isCounselSupplied ? "Counsel-supplied authority" : "[Saved Authority]");
            verifiedList.add(new VerifiedPrecedentAuthority(
                    authId,
                    citationText,
                    List.of(),
                    customRatio,
                    isCounselSupplied ? "COUNSEL_SUPPLIED" : "SAVED_AUTHORITY",
                    null,
                    0
            ));
        }
    }

    private void extractTuplesFromText(String text, Set<String> target) {
        if (text == null || text.isBlank() || crosswalkService == null) {
            return;
        }

        Matcher m = INLINE_SEC_PATTERN.matcher(text);
        while (m.find()) {
            String sec = m.group(1);
            int start = Math.max(0, m.start() - 80);
            int end = Math.min(text.length(), m.end() + 80);
            String snippet = text.substring(start, end);

            // Attempt to resolve Act code around the match
            String actCode = crosswalkService.normalizeActCode(snippet);
            if (!actCode.isEmpty()) {
                String tuple = crosswalkService.toCanonicalTuple(actCode, sec);
                if (!tuple.isEmpty()) {
                    target.add(tuple);
                }
            }
        }
    }

    private List<String> extractEntryTuples(CorpusPrecedentEntry entry) {
        if (crosswalkService == null) return List.of();
        Set<String> tuples = new HashSet<>();
        if (entry.iracBrief() != null && entry.iracBrief().provisionsCited() != null) {
            for (String p : entry.iracBrief().provisionsCited()) {
                extractTuplesFromText(p, tuples);
            }
        }
        if (entry.triggerKeywords() != null) {
            for (String kw : entry.triggerKeywords()) {
                extractTuplesFromText(kw, tuples);
            }
        }
        return new ArrayList<>(tuples);
    }
}
