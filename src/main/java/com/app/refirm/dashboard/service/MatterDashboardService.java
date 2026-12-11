package com.app.refirm.dashboard.service;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.dashboard.dto.MatterDashboardDTOs.*;
import com.app.refirm.inspector.domain.CorpusPrecedentEntry;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.AuthorityDrawerService;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.ProposalStatus;
import com.app.refirm.workspace.domain.WorkspaceMode;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceContextNoteRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceFactProposalRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.WorkspaceFactProposalService;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.*;

/**
 * Service for View 3: Matter Dashboard War-Room (Wireframe 3),
 * 1-Click Chat-to-Matter Promotion, and Orphan Chat Attachment.
 */
@Service
public class MatterDashboardService {

    private static final Logger log = LoggerFactory.getLogger(MatterDashboardService.class);

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDocumentRepository documentRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final WorkspaceOrchestratorService orchestratorService;
    private final FactReconcilerService factReconcilerService;
    private final AuthorityDrawerService drawerService;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final CorpusPrecedentRegistryService corpusRegistry;
    private final WorkspaceFactProposalService factProposalService;
    private final WorkspaceFactProposalRepository factProposalRepository;
    private final WorkspaceContextNoteRepository contextNoteRepository;

    @Autowired
    public MatterDashboardService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceOrchestratorService orchestratorService,
            FactReconcilerService factReconcilerService,
            AuthorityDrawerService drawerService,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) CorpusPrecedentRegistryService corpusRegistry,
            @Autowired(required = false) WorkspaceFactProposalService factProposalService,
            @Autowired(required = false) WorkspaceFactProposalRepository factProposalRepository,
            @Autowired(required = false) WorkspaceContextNoteRepository contextNoteRepository
    ) {
        this.workspaceRepository = workspaceRepository;
        this.documentRepository = documentRepository;
        this.draftRepository = draftRepository;
        this.argumentSheetRepository = argumentSheetRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.orchestratorService = orchestratorService;
        this.factReconcilerService = factReconcilerService;
        this.drawerService = drawerService;
        this.precedentIndexRepository = precedentIndexRepository;
        this.corpusRegistry = corpusRegistry;
        this.factProposalService = factProposalService;
        this.factProposalRepository = factProposalRepository;
        this.contextNoteRepository = contextNoteRepository;
    }

    public MatterDashboardService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDocumentRepository documentRepository,
            WorkspaceDraftRepository draftRepository,
            WorkspaceArgumentSheetRepository argumentSheetRepository,
            WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            WorkspaceOrchestratorService orchestratorService,
            FactReconcilerService factReconcilerService,
            AuthorityDrawerService drawerService
    ) {
        this(workspaceRepository, documentRepository, draftRepository, argumentSheetRepository,
                savedAuthorityRepository, orchestratorService, factReconcilerService, drawerService,
                null, null, null, null, null);
    }

    @Transactional(readOnly = true)
    public MatterDashboardResponse getDashboard(UUID workspaceId, String clerkUserId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Workspace not found: " + workspaceId));

        int ledgerVersion = workspace.getFactLedger() != null ? workspace.getFactLedger().version() : 1;

        // 1. Files (active only)
        List<WorkspaceDocument> docs = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(workspaceId, clerkUserId)
                .stream()
                .filter(WorkspaceDocument::isActive)
                .toList();
        List<WorkspaceDocumentDTO> fileDTOs = docs.stream()
                .map(d -> WorkspaceDocumentDTO.from(d, ledgerVersion))
                .toList();

        // 2. Drafts
        List<WorkspaceDraft> drafts = draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        List<MatterDraftSummaryDTO> draftDTOs = drafts.stream()
                .map(d -> new MatterDraftSummaryDTO(d.getDraftId(), d.getTitle(), d.getVersion(), d.getUpdatedAt()))
                .toList();

        // 3. Argument Sheets
        List<WorkspaceArgumentSheet> argSheets = argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId);
        List<MatterArgumentSheetSummaryDTO> argDTOs = argSheets.stream()
                .map(s -> new MatterArgumentSheetSummaryDTO(s.getSheetId(), s.getTitle(), s.getVersion(), s.isStaleComparedTo(workspace), s.getUpdatedAt()))
                .toList();

        // 4. Authorities (Saved batch-hydrated from legal_precedent_index + Domain Relevant)
        List<JudgmentAuthorityCard> authorities = new ArrayList<>();
        List<WorkspaceSavedAuthority> savedAuths = savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId);
        Map<String, PrecedentIndexRecord> hydratedRecords = batchFetchSavedAuthorityRecords(savedAuths);
        for (WorkspaceSavedAuthority sa : savedAuths) {
            authorities.add(buildHydratedAuthorityCard(sa, hydratedRecords.get(sa.getAuthorityId())));
        }

        // Add domain relevant authorities if saved is low
        String domainStr = workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain().name() : "CONSUMER";
        List<JudgmentAuthorityCard> relevant = drawerService.getRelevantAuthoritiesForDomain(domainStr, workspaceId, clerkUserId);
        for (JudgmentAuthorityCard rel : relevant) {
            if (authorities.stream().noneMatch(a -> a.authorityId().equalsIgnoreCase(rel.authorityId()))) {
                authorities.add(sanitizeAuthorityCardTreatment(rel));
            }
        }

        // 5. Tracked Court Cases (strictly from real LegalWorkspace metadata; empty list if unpopulated)
        List<CourtCaseTrackedDTO> courtCases = buildTrackedCourtCases(workspace);

        // 6. Chats
        List<String> subtitleBadges = new ArrayList<>();
        if (!draftDTOs.isEmpty()) subtitleBadges.add("Draft v" + draftDTOs.get(0).version());
        if (!argDTOs.isEmpty()) subtitleBadges.add("Arg Sheet v" + argDTOs.get(0).version());
        if (subtitleBadges.isEmpty()) subtitleBadges.add("Active Triage");

        List<MatterChatThreadDTO> chats = List.of(
                new MatterChatThreadDTO(
                        workspace.getWorkspaceId(),
                        workspace.getTitle() != null ? workspace.getTitle() : "Primary Matter Thread",
                        subtitleBadges,
                        workspace.getUpdatedAt()
                )
        );

        MatterStatsSubtitle statsSubtitle = new MatterStatsSubtitle(
                chats.size(),
                fileDTOs.size(),
                draftDTOs.size(),
                authorities.size()
        );

        LegalDomain domain = workspace.getPrimaryDomain() != null ? workspace.getPrimaryDomain() : LegalDomain.CONSUMER;
        CaseFactLedger ledger = workspace.getFactLedger() != null ? workspace.getFactLedger() : CaseFactLedger.empty();
        long pendingProposalsCount = factProposalRepository != null
                ? factProposalRepository.countByWorkspaceIdAndClerkUserIdAndStatus(workspaceId, clerkUserId, ProposalStatus.PENDING)
                : 0L;
        long contextNotesCount = contextNoteRepository != null
                ? contextNoteRepository.countByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                : 0L;

        return new MatterDashboardResponse(
                workspace.getWorkspaceId(),
                workspace.getTitle(),
                workspace.getClientName(),
                domain,
                workspace.getPartyPerspective(),
                statsSubtitle,
                ledger,
                courtCases,
                chats,
                fileDTOs,
                draftDTOs,
                argDTOs,
                authorities,
                pendingProposalsCount,
                contextNotesCount,
                workspace.getEntryPath(),
                workspace.getOutputGoal()
        );
    }

    @Transactional
    public MatterDashboardResponse promoteToMatter(
            UUID workspaceId,
            String clerkUserId,
            PromoteToMatterRequest request
    ) {
        log.info("Promoting workspace {} to Case Project with title '{}'", workspaceId, request.caseTitle());
        orchestratorService.promoteToCaseProject(
                workspaceId,
                clerkUserId,
                request.caseTitle(),
                request.clientName(),
                request.partyPerspective(),
                request.excludedDocumentIds()
        );

        return getDashboard(workspaceId, clerkUserId);
    }

    @Transactional
    public MatterDashboardResponse attachChatToMatter(
            UUID targetMatterWorkspaceId,
            UUID sourceQuickConsultWorkspaceId,
            String clerkUserId
    ) {
        log.info("Attaching orphan Quick Consult {} into Matter {}", sourceQuickConsultWorkspaceId, targetMatterWorkspaceId);

        Optional<LegalWorkspace> lockedTarget = workspaceRepository.findByWorkspaceIdAndClerkUserIdForUpdate(targetMatterWorkspaceId, clerkUserId);
        LegalWorkspace targetMatter = (lockedTarget != null && lockedTarget.isPresent())
                ? lockedTarget.get()
                : workspaceRepository.findByWorkspaceIdAndClerkUserId(targetMatterWorkspaceId, clerkUserId)
                        .orElseThrow(() -> new IllegalArgumentException("Target matter not found: " + targetMatterWorkspaceId));

        LegalWorkspace sourceConsult = workspaceRepository.findByWorkspaceIdAndClerkUserId(sourceQuickConsultWorkspaceId, clerkUserId)
                .orElseThrow(() -> new IllegalArgumentException("Source quick consult not found: " + sourceQuickConsultWorkspaceId));

        // 1. Reconcile facts from source into target matter safely
        if (sourceConsult.getFactLedger() != null) {
            if (factProposalService != null) {
                factProposalService.reconcileAndPersist(
                        targetMatter,
                        sourceConsult.getFactLedger().extractedFacts(),
                        sourceConsult.getFactLedger().ruleEvaluationFacts(),
                        new FactReconcilerService.FactSourceContext(
                                null,
                                "Attached Quick Consult: " + (sourceConsult.getTitle() != null ? sourceConsult.getTitle() : "Consult Thread"),
                                Map.of(),
                                Map.of()
                        )
                );
            } else {
                CaseFactLedger mergedLedger = factReconcilerService.reconcile(
                        targetMatter.getFactLedger(),
                        sourceConsult.getFactLedger().extractedFacts(),
                        sourceConsult.getFactLedger().ruleEvaluationFacts()
                );
                targetMatter.setFactLedger(mergedLedger);
            }
        }

        // 2. Merge chat history
        if (sourceConsult.getChatHistory() != null && !sourceConsult.getChatHistory().isEmpty()) {
            if (targetMatter.getChatHistory() == null) {
                targetMatter.setChatHistory(new ArrayList<>());
            }
            targetMatter.getChatHistory().addAll(sourceConsult.getChatHistory());
        }

        targetMatter.setTemporary(false);
        targetMatter.setUpdatedAt(Instant.now());
        workspaceRepository.save(targetMatter);

        // 3. Move active documents from source into target matter
        List<WorkspaceDocument> sourceDocs = documentRepository
                .findByWorkspaceIdAndClerkUserIdAndDeletedAtIsNullOrderByCreatedAtAsc(sourceQuickConsultWorkspaceId, clerkUserId)
                .stream()
                .filter(WorkspaceDocument::isActive)
                .toList();
        for (WorkspaceDocument doc : sourceDocs) {
            doc.setWorkspaceId(targetMatterWorkspaceId);
            documentRepository.save(doc);
        }

        // 4. Move drafts from source into target matter
        List<WorkspaceDraft> sourceDrafts = draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(sourceQuickConsultWorkspaceId, clerkUserId);
        for (WorkspaceDraft draft : sourceDrafts) {
            draft.setWorkspaceId(targetMatterWorkspaceId);
            draftRepository.save(draft);
        }

        // 5. Move argument sheets from source into target matter
        List<WorkspaceArgumentSheet> sourceSheets = argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(sourceQuickConsultWorkspaceId, clerkUserId);
        for (WorkspaceArgumentSheet sheet : sourceSheets) {
            sheet.setWorkspaceId(targetMatterWorkspaceId);
            argumentSheetRepository.save(sheet);
        }

        // 6. Move saved authorities
        List<WorkspaceSavedAuthority> sourceAuths = savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(sourceQuickConsultWorkspaceId, clerkUserId);
        for (WorkspaceSavedAuthority sa : sourceAuths) {
            sa.setWorkspaceId(targetMatterWorkspaceId);
            savedAuthorityRepository.save(sa);
        }

        // Mark source as archived or promoted
        sourceConsult.setMode(WorkspaceMode.CASE_PROJECT);
        sourceConsult.setTemporary(false);
        sourceConsult.setTitle(sourceConsult.getTitle() + " [Attached to " + targetMatter.getTitle() + "]");
        workspaceRepository.save(sourceConsult);

        return getDashboard(targetMatterWorkspaceId, clerkUserId);
    }

    private List<CourtCaseTrackedDTO> buildTrackedCourtCases(LegalWorkspace workspace) {
        boolean hasCaseMeta = (workspace.getCnrNumber() != null && !workspace.getCnrNumber().isBlank())
                || (workspace.getCourtName() != null && !workspace.getCourtName().isBlank())
                || (workspace.getCaseNumber() != null && !workspace.getCaseNumber().isBlank())
                || workspace.getNextHearingDate() != null
                || (workspace.getLitigationStage() != null && !workspace.getLitigationStage().isBlank());
        if (!hasCaseMeta) {
            return List.of();
        }
        String statusText = (workspace.getLitigationStage() != null && !workspace.getLitigationStage().isBlank())
                ? workspace.getLitigationStage().trim()
                : "Active Matter";
        return List.of(new CourtCaseTrackedDTO(
                workspace.getCnrNumber(),
                workspace.getCourtName(),
                workspace.getNextHearingDate() != null ? workspace.getNextHearingDate().toString() : null,
                statusText,
                workspace.getCaseNumber(),
                workspace.getMetadataSource()
        ));
    }

    private Map<String, PrecedentIndexRecord> batchFetchSavedAuthorityRecords(List<WorkspaceSavedAuthority> savedAuths) {
        if (precedentIndexRepository == null || savedAuths == null || savedAuths.isEmpty()) {
            return Map.of();
        }
        List<String> ids = savedAuths.stream()
                .map(WorkspaceSavedAuthority::getAuthorityId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        Map<String, PrecedentIndexRecord> map = new LinkedHashMap<>();
        for (PrecedentIndexRecord rec : precedentIndexRepository.findByAuthorityIds(ids)) {
            if (rec != null && rec.authorityId() != null) {
                map.put(rec.authorityId(), rec);
            }
        }
        return map;
    }

    private JudgmentAuthorityCard buildHydratedAuthorityCard(WorkspaceSavedAuthority sa, PrecedentIndexRecord rec) {
        if (rec != null) {
            String snippet = firstNonBlank(
                    rec.twoLineRatio(),
                    rec.iracBrief() != null ? rec.iracBrief().ratioDecidendi() : null,
                    "Saved authority pinned to this matter."
            );
            List<String> props = (rec.legalPropositions() != null && !rec.legalPropositions().isEmpty())
                    ? rec.legalPropositions()
                    : List.of();
            String citation = firstNonBlank(rec.primaryCitation(), sa.getPrimaryCitation(), "Cited in Matter");
            List<String> eq = (rec.equivalentCitations() != null && !rec.equivalentCitations().isEmpty())
                    ? rec.equivalentCitations()
                    : List.of(citation);
            return new JudgmentAuthorityCard(
                    sa.getAuthorityId(),
                    firstNonBlank(rec.caseTitle(), sa.getCaseTitle(), sa.getAuthorityId()),
                    rec.courtName(),
                    rec.judgmentDate(),
                    citation,
                    eq,
                    "VERIFIED_CORPUS",
                    null,
                    "Saved to active case project",
                    null,
                    snippet,
                    props,
                    true,
                    rec.citedByCount(),
                    rec.actSectionTuples(),
                    rec.decisionYear(),
                    sanitizeTreatmentStatusForUi(rec.goodLawStatus()),
                    rec.overruledByAuthorityId(),
                    null
            );
        }

        if (corpusRegistry != null) {
            Optional<CorpusPrecedentEntry> entryOpt = corpusRegistry.findById(sa.getAuthorityId());
            if (entryOpt.isPresent()) {
                CorpusPrecedentEntry entry = entryOpt.get();
                return new JudgmentAuthorityCard(
                        sa.getAuthorityId(),
                        firstNonBlank(entry.caseTitle(), sa.getCaseTitle(), sa.getAuthorityId()),
                        entry.courtName(),
                        entry.judgmentDate(),
                        firstNonBlank(entry.primaryCitation(), sa.getPrimaryCitation(), "Cited in Matter"),
                        entry.equivalentCitations(),
                        "VERIFIED_CORPUS",
                        null,
                        "Saved to active case project",
                        null,
                        firstNonBlank(entry.summary(), "Saved authority pinned to this matter."),
                        entry.keyPropositions(),
                        true,
                        0,
                        Collections.emptyList(),
                        extractYearFromDate(entry.judgmentDate()),
                        "GOOD_LAW",
                        null,
                        null
                );
            }
        }

        String fallbackCitation = firstNonBlank(sa.getPrimaryCitation(), "Cited in Matter");
        return new JudgmentAuthorityCard(
                sa.getAuthorityId(),
                firstNonBlank(sa.getCaseTitle(), sa.getAuthorityId()),
                null,
                null,
                fallbackCitation,
                List.of(fallbackCitation),
                "VERIFIED_CORPUS",
                null,
                "Saved to active case project",
                null,
                "Saved authority pinned to this matter.",
                List.of(),
                true,
                0,
                Collections.emptyList(),
                0,
                "GOOD_LAW",
                null,
                null
        );
    }

    private JudgmentAuthorityCard sanitizeAuthorityCardTreatment(JudgmentAuthorityCard card) {
        if (card == null) return null;
        String safeStatus = sanitizeTreatmentStatusForUi(card.goodLawStatus());
        if (safeStatus.equals(card.goodLawStatus())) {
            return card;
        }
        return new JudgmentAuthorityCard(
                card.authorityId(),
                card.caseTitle(),
                card.courtName(),
                card.judgmentDate(),
                card.primaryCitation(),
                card.equivalentCitations(),
                card.sourceType(),
                card.sourceDocumentId(),
                card.snippetInDraft(),
                card.paragraphNumberInDraft(),
                card.summary(),
                card.keyPropositions(),
                card.savedToMatter(),
                card.citedByCount(),
                card.actSectionTuples(),
                card.decisionYear(),
                safeStatus,
                card.overruledByAuthorityId(),
                card.scoreBreakdown()
        );
    }

    public static String sanitizeTreatmentStatusForUi(String rawStatus) {
        if (rawStatus == null || rawStatus.isBlank()) {
            return "GOOD_LAW";
        }
        String norm = rawStatus.trim().toUpperCase(Locale.ROOT);
        if ("ABSTAINED".equals(norm) || "FOLLOWED".equals(norm)) {
            return "GOOD_LAW";
        }
        return norm;
    }

    private static String firstNonBlank(String... values) {
        if (values == null) return null;
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }

    private static int extractYearFromDate(String date) {
        if (date == null || date.length() < 4) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("((?:19|20)\\d{2})").matcher(date);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }
}
