package com.app.refirm.templates.service;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.dashboard.service.MatterDashboardService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO.DraftHealthIssue;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic 0-token audit service evaluating draft completeness, staleness,
 * Good-Law status of citations, firewall alerts, and Section 531 BNSS transitional statute guidance.
 */
@Service
public class DraftHealthService {

    private static final Pattern FILL_MARKER_PATTERN = Pattern.compile("\\[FILL:\\s*([^\\]]+)\\]");
    private static final Pattern LEGACY_STATUTE_REF_PATTERN = Pattern.compile(
            "(?i)\\b(?:Section|Sec\\.?|S\\.?)\\s*([0-9]+[A-Za-z]?)\\s+(?:of\\s+(?:the\\s+)?)?(IPC|Indian Penal Code|Cr\\.?P\\.?C\\.?|Code of Criminal Procedure|Indian Evidence Act|Evidence Act)\\b"
    );

    private final LegalWorkspaceRepository workspaceRepository;
    private final WorkspaceDraftRepository draftRepository;
    private final WorkspaceArgumentSheetRepository argumentSheetRepository;
    private final WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final TemplateRegistryService registryService;
    private final PariMateriaCrosswalkService crosswalkService;

    @Autowired
    public DraftHealthService(
            LegalWorkspaceRepository workspaceRepository,
            WorkspaceDraftRepository draftRepository,
            @Autowired(required = false) WorkspaceArgumentSheetRepository argumentSheetRepository,
            @Autowired(required = false) WorkspaceSavedAuthorityRepository savedAuthorityRepository,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) TemplateRegistryService registryService,
            @Autowired(required = false) PariMateriaCrosswalkService crosswalkService
    ) {
        this.workspaceRepository = workspaceRepository;
        this.draftRepository = draftRepository;
        this.argumentSheetRepository = argumentSheetRepository;
        this.savedAuthorityRepository = savedAuthorityRepository;
        this.precedentIndexRepository = precedentIndexRepository;
        this.registryService = registryService;
        this.crosswalkService = crosswalkService;
    }

    @Transactional(readOnly = true)
    public DraftHealthReportDTO evaluateDraftHealth(UUID workspaceId, UUID draftId, String clerkUserId) {
        LegalWorkspace workspace = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workspace not found: " + workspaceId));
        WorkspaceDraft draft = draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Draft not found: " + draftId));

        List<DraftHealthIssue> checks = new ArrayList<>();

        // 1. Missing particulars / unresolved [FILL: ...] blanks
        checkMissingParticulars(draft, checks);

        // 2. Empty AI sections
        checkEmptyAiBlocks(draft, checks);

        // 2b. Sections the last AI population did not update (omitted by the model, or locked/edited mid-flight)
        checkIncompleteAiSections(draft, checks);

        // 3. Stale source data vs FactLedger / ArgumentSheet
        checkStaleSourceData(workspace, draft, checks);

        // 4. Citation Good-Law check (batch 1 SQL query, never exposing ABSTAINED/FOLLOWED)
        checkCitationsGoodLaw(workspaceId, clerkUserId, draft, checks);

        // 5. Authority Firewall findings
        checkFirewallReport(draft, checks);

        // 6. Transitional pre-July-2024 IPC/CrPC/IEA guidance (INFO/WARNING only — never blocks)
        checkTransitionalStatuteGuidance(draft.getRenderedMarkdown(), checks);

        boolean hasHigh = checks.stream().anyMatch(c -> "HIGH".equals(c.severity()));
        boolean hasMediumOrWarn = checks.stream().anyMatch(c -> "MEDIUM".equals(c.severity()) || "WARNING".equals(c.severity()));
        String overallStatus = hasHigh ? "BLOCKED" : (hasMediumOrWarn ? "NEEDS_ATTENTION" : "READY");

        int score = 100;
        for (DraftHealthIssue issue : checks) {
            score -= switch (issue.severity()) {
                case "HIGH" -> 30;
                case "MEDIUM" -> 15;
                case "WARNING" -> 5;
                default -> 0;
            };
        }
        score = Math.max(0, score);

        return new DraftHealthReportDTO(draftId, workspaceId, overallStatus, score, checks);
    }

    private void checkMissingParticulars(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        Set<String> missing = new LinkedHashSet<>();
        if (draft.getMissingParticularKeys() != null) {
            missing.addAll(draft.getMissingParticularKeys());
        }
        String markdown = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        Matcher m = FILL_MARKER_PATTERN.matcher(markdown);
        while (m.find()) {
            missing.add(m.group(1).trim());
        }
        if (!missing.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "MISSING_PARTICULARS",
                    "HIGH",
                    missing.size() + " required/declared particular(s) or inline [FILL: ...] placeholder(s) remain unfilled.",
                    "Fill missing template particulars via PATCH /particulars and resolve any inline [FILL: ...] placeholders inside AI blocks before court export.",
                    List.copyOf(missing)
            ));
        }
    }

    private void checkIncompleteAiSections(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        DraftVerificationReport report = draft.getVerificationReport();
        if (report == null || report.incompleteSections() == null || report.incompleteSections().isEmpty()) {
            return;
        }
        checks.add(new DraftHealthIssue(
                "INCOMPLETE_AI_SECTIONS",
                "MEDIUM",
                report.incompleteSections().size() + " AI section(s) were not updated by the last Auto-Draft run.",
                "Review each listed section: re-run Auto-Draft for it, refine it, or confirm the existing text before court export.",
                List.copyOf(report.incompleteSections())
        ));
    }

    private void checkEmptyAiBlocks(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        List<String> emptyBlocks = new ArrayList<>();
        if (draft.getDocumentBlocks() != null && !draft.getDocumentBlocks().isEmpty()) {
            for (DocumentBlock b : draft.getDocumentBlocks()) {
                if (b.type() == BlockType.AI_SECTION && (b.rawContent() == null || b.rawContent().isBlank())) {
                    emptyBlocks.add(b.aiBlockKey() != null ? b.aiBlockKey() : b.blockId());
                }
            }
        } else if (registryService != null && draft.getTemplateId() != null) {
            TemplateManifest manifest = registryService.findTemplate(draft.getTemplateId()).orElse(null);
            if (manifest != null && manifest.aiBlocks() != null) {
                Map<String, String> generated = draft.getGeneratedAiBlocks() != null ? draft.getGeneratedAiBlocks() : Map.of();
                manifest.aiBlocks().forEach(spec -> {
                    String txt = generated.get(spec.blockKey());
                    if (txt == null || txt.isBlank()) {
                        emptyBlocks.add(spec.blockKey());
                    }
                });
            }
        }
        if (!emptyBlocks.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "EMPTY_AI_BLOCKS",
                    "MEDIUM",
                    emptyBlocks.size() + " AI narrative section(s) have not been populated yet.",
                    "Run Auto-Draft (ai-populate or ai-populate-async) or edit those blocks manually.",
                    emptyBlocks
            ));
        }
    }

    private void checkStaleSourceData(LegalWorkspace workspace, WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        WorkspaceArgumentSheet latestSheet = null;
        if (argumentSheetRepository != null) {
            List<WorkspaceArgumentSheet> sheets = argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(
                    workspace.getWorkspaceId(), workspace.getClerkUserId());
            if (sheets != null && !sheets.isEmpty()) {
                latestSheet = sheets.get(0);
            }
        }
        List<String> staleReasons = new ArrayList<>();
        if (workspace.getFactLedger() != null && draft.getSourceFactLedgerVersion() != null
                && workspace.getFactLedger().version() > draft.getSourceFactLedgerVersion()) {
            staleReasons.add("CaseFactLedger updated (v" + draft.getSourceFactLedgerVersion() + " -> v" + workspace.getFactLedger().version() + ")");
        }
        if (latestSheet != null && draft.getSourceArgumentSheetVersion() != null
                && latestSheet.getVersion() > draft.getSourceArgumentSheetVersion()) {
            staleReasons.add("ArgumentSheet updated (v" + draft.getSourceArgumentSheetVersion() + " -> v" + latestSheet.getVersion() + ")");
        }
        if (!staleReasons.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "STALE_SOURCE_DATA",
                    "MEDIUM",
                    "Draft was generated from older case facts or argument sheet versions.",
                    "Re-run unlocked AI sections or review updated particulars to incorporate latest facts.",
                    staleReasons
            ));
        }
    }

    private void checkCitationsGoodLaw(UUID workspaceId, String clerkUserId, WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        Set<String> authIds = new LinkedHashSet<>();
        if (draft.getVerificationReport() != null && draft.getVerificationReport().citedAuthorityIds() != null) {
            authIds.addAll(draft.getVerificationReport().citedAuthorityIds());
        }
        if (savedAuthorityRepository != null) {
            List<WorkspaceSavedAuthority> saved = savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId);
            if (saved != null) {
                for (WorkspaceSavedAuthority sa : saved) {
                    if (sa.getAuthorityId() != null) authIds.add(sa.getAuthorityId());
                }
            }
        }
        if (authIds.isEmpty() || precedentIndexRepository == null) {
            return;
        }

        List<PrecedentIndexRecord> records = precedentIndexRepository.findByAuthorityIds(authIds);
        List<String> highAlerts = new ArrayList<>();
        List<String> mediumAlerts = new ArrayList<>();
        for (PrecedentIndexRecord rec : records) {
            String safeStatus = MatterDashboardService.sanitizeTreatmentStatusForUi(rec.goodLawStatus());
            String label = rec.caseTitle() + " [" + safeStatus + "]";
            if ("OVERRULED".equals(safeStatus) || "POTENTIALLY_OVERRULED".equals(safeStatus)) {
                highAlerts.add(label);
            } else if ("DISTINGUISHED".equals(safeStatus) || "PER_INCURIAM".equals(safeStatus)) {
                mediumAlerts.add(label);
            }
        }
        if (!highAlerts.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "CITATION_GOOD_LAW",
                    "HIGH",
                    "Draft or pinned authorities include overruled / potentially overruled precedent(s).",
                    "Replace overruled citations immediately via Inspector citation replacement before filing.",
                    highAlerts
            ));
        }
        if (!mediumAlerts.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "CITATION_GOOD_LAW",
                    "MEDIUM",
                    "Cited or pinned authorities carry adverse distinguishing / per-incuriam treatment.",
                    "Address distinguishing ratio carefully in oral or written submissions.",
                    mediumAlerts
            ));
        }
    }

    private void checkFirewallReport(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        DraftVerificationReport report = draft.getVerificationReport();
        if (report == null) {
            return;
        }
        if (report.unverifiedCitationsStripped() > 0 || report.unverifiedDocumentsFlagged() > 0) {
            List<String> items = new ArrayList<>();
            if (report.strippedCitations() != null) items.addAll(report.strippedCitations());
            if (report.flaggedDocuments() != null) items.addAll(report.flaggedDocuments());
            checks.add(new DraftHealthIssue(
                    "FIREWALL_ISSUES",
                    "HIGH",
                    "Authority Firewall flagged or stripped unverified citations/document references during synthesis.",
                    "Verify flagged authority/document references against uploaded vault files before filing.",
                    items
            ));
        }
    }

    private void checkTransitionalStatuteGuidance(String renderedMarkdown, List<DraftHealthIssue> checks) {
        if (renderedMarkdown == null || renderedMarkdown.isBlank()) {
            return;
        }
        Matcher m = LEGACY_STATUTE_REF_PATTERN.matcher(renderedMarkdown);
        Set<String> legacyFound = new LinkedHashSet<>();
        while (m.find()) {
            String sec = m.group(1);
            String act = m.group(2);
            String guidance = act + " Section " + sec;
            if (crosswalkService != null) {
                String canonical = crosswalkService.toCanonicalTuple(act, sec);
                if (!canonical.isEmpty()) {
                    PariMateriaCrosswalkService.ExpandedTupleQuery eq = crosswalkService.expandQueryTuples(List.of(canonical));
                    for (PariMateriaCrosswalkService.CrosswalkEdge edge : eq.counterpartEdgesByTargetTuple().values()) {
                        guidance += " -> counterpart: " + crosswalkService.displayLabelForAct(edge.targetAct()) + " Section " + edge.targetSection();
                        break;
                    }
                }
            }
            legacyFound.add(guidance);
        }
        if (!legacyFound.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "TRANSITIONAL_STATUTE_GUIDANCE",
                    "WARNING",
                    "Draft cites legacy IPC/CrPC/Evidence Act provisions. IPC is correct only for offences committed before 1 July 2024 (BNS s.358); CrPC / Evidence Act only for proceedings already pending on that date (BNSS s.531(2)(a), BSA s.170(2)).",
                    "Confirm the offence date and the filing date. Applications filed on or after 1 July 2024 are made under the BNSS / BSA even where the offence or FIR predates it.",
                    List.copyOf(legacyFound)
            ));
        }
    }
}
