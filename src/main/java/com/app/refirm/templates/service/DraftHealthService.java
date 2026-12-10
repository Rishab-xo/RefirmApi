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
import com.app.refirm.templates.domain.IndianHighCourtCatalog;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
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
            "(?i)\\b(?:Sections?|Secs?\\.?|S\\.?|u/s)\\s*"
                    + "([0-9]+(?:-[A-Za-z]+|[A-Za-z]?)?(?:\\([0-9A-Za-z]+\\))?(?:\\s*(?:,|\\band\\b|&|/)\\s*[0-9]+(?:-[A-Za-z]+|[A-Za-z]?)?(?:\\([0-9A-Za-z]+\\))?)*)"
                    + "\\s+(?:of\\s+(?:the\\s+)?)?"
                    + "(IPC|Indian Penal Code|Cr\\.?\\s*P\\.?\\s*C\\.?|Code of Criminal Procedure|Indian Evidence Act|Evidence Act)"
                    + "(?=\\s|$|[.,;:()\\[\\]])"
    );
    private static final Pattern SECTION_SPLIT_PATTERN = Pattern.compile("\\s*(?:,|\\band\\b|&|/)\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLANK_LINE_PARAGRAPH_SPLIT = Pattern.compile("\\R\\s*\\R");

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
        // 7. High Court original civil pecuniary floor mismatch check
        checkForumPecuniaryFloor(workspace, draft, checks);
        // 8. GST Section 107 outer statutory limitation window check
        checkGstLimitationExpiry(draft, checks);
        // 9. Weak/hedged advocacy words in Grounds/Submissions/Prayer (INFO only — 0 penalty)
        checkWeakAdvocacyHedges(draft, checks);
        // 10. Commercial Court Statement of Truth under Order VI Rule 15A CPC (non-blocking WARNING)
        checkCommercialStatementOfTruth(workspace, draft, checks);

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

    private static final Set<String> CORE_CAUSE_TITLE_KEYS = Set.of(
            "court_name",
            "high_court_name",
            "family_court_name",
            "tribunal_bench_name",
            "accused_name",
            "respondent_spouse_name",
            "respondent_employer_name",
            "appellate_authority_name",
            "state_commission_name",
            "district_commission_name",
            "applicant_name",
            "applicant_accused_name",
            "plaintiff_name",
            "petitioner_name",
            "petitioner_one_name",
            "petitioner_two_name",
            "appellant_name",
            "complainant_name",
            "claimant_name",
            "defendant_name",
            "respondent_state",
            "state_respondent",
            "authority_respondent",
            "respondent_name",
            "opposite_party_name",
            "landlord_name",
            "tenant_name",
            "client_name",
            "court / forum name",
            "claimant full name",
            "applicant name",
            "plaintiff name",
            "petitioner name",
            "appellant name",
            "complainant name",
            "defendant name",
            "respondent name",
            "opposite party name",
            "customparty"
    );
    private static final Pattern WEAK_ADVOCACY_HEDGE_PATTERN = Pattern.compile(
            "(?i)\\b(maybe|perhaps|possibly|seemingly|might\\s+be|kind\\s+of)\\b"
    );
    private static final Pattern DMY_DATE_PATTERN = Pattern.compile("\\b(\\d{2}[./-]\\d{2}[./-]\\d{4})\\b");
    private static final List<DateTimeFormatter> DMY_DATE_FORMATTERS = List.of(
            DateTimeFormatter.ofPattern("dd.MM.yyyy"),
            DateTimeFormatter.ofPattern("dd/MM/yyyy"),
            DateTimeFormatter.ofPattern("dd-MM-yyyy")
    );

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
            boolean hasCoreBlocker = missing.stream()
                    .map(k -> k.toLowerCase(Locale.ROOT).trim())
                    .anyMatch(CORE_CAUSE_TITLE_KEYS::contains);
            checks.add(new DraftHealthIssue(
                    "MISSING_PARTICULARS",
                    hasCoreBlocker ? "HIGH" : "WARNING",
                    missing.size() + (hasCoreBlocker
                            ? " core cause-title/party particular(s) or inline placeholder(s) remain unfilled."
                            : " routine particular(s) or inline [FILL: ...] placeholder(s) remain unfilled."),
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
        Set<String> unpairedFound = new LinkedHashSet<>();
        Set<String> pairedFound = new LinkedHashSet<>();

        for (String block : BLANK_LINE_PARAGRAPH_SPLIT.split(renderedMarkdown)) {
            if (block.isBlank()) {
                continue;
            }
            Matcher m = LEGACY_STATUTE_REF_PATTERN.matcher(block);
            while (m.find()) {
                String sectionListRaw = m.group(1);
                String act = m.group(2).trim();
                for (String secToken : SECTION_SPLIT_PATTERN.split(sectionListRaw.trim())) {
                    String sec = secToken.trim();
                    if (sec.isEmpty()) {
                        continue;
                    }
                    String guidance = act + " Section " + sec;
                    boolean alreadyPaired = false;
                    if (crosswalkService != null) {
                        String canonical = crosswalkService.toCanonicalTuple(act, sec);
                        if (!canonical.isEmpty()) {
                            PariMateriaCrosswalkService.ExpandedTupleQuery eq = crosswalkService.expandQueryTuples(List.of(canonical));
                            for (PariMateriaCrosswalkService.CrosswalkEdge edge : eq.counterpartEdgesByTargetTuple().values()) {
                                if (isCounterpartMentionedInBlock(block, edge)) {
                                    alreadyPaired = true;
                                    guidance += " (paired with " + crosswalkService.displayLabelForAct(edge.targetAct())
                                            + " Section " + edge.targetSection() + ")";
                                    break;
                                }
                            }
                            if (!alreadyPaired && !eq.counterpartEdgesByTargetTuple().isEmpty()) {
                                Map<String, Set<String>> sectionsByAct = new LinkedHashMap<>();
                                for (PariMateriaCrosswalkService.CrosswalkEdge edge : eq.counterpartEdgesByTargetTuple().values()) {
                                    if (edge.targetAct() == null || edge.targetSection() == null || edge.targetSection().isBlank()) {
                                        continue;
                                    }
                                    sectionsByAct.computeIfAbsent(
                                            crosswalkService.displayLabelForAct(edge.targetAct()),
                                            k -> new LinkedHashSet<>()
                                    ).add(edge.targetSection());
                                }
                                if (!sectionsByAct.isEmpty()) {
                                    List<String> formattedParts = new ArrayList<>();
                                    sectionsByAct.forEach((actLabel, secs) ->
                                            formattedParts.add(actLabel + " Section " + String.join(" / ", secs)));
                                    guidance += " -> counterpart: " + String.join("; ", formattedParts);
                                }
                            }
                        }
                    }
                    if (alreadyPaired) {
                        pairedFound.add(guidance);
                    } else {
                        unpairedFound.add(guidance);
                    }
                }
            }
        }

        if (!unpairedFound.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "TRANSITIONAL_STATUTE_GUIDANCE",
                    "WARNING",
                    "Draft cites legacy IPC/CrPC/Evidence Act provisions. IPC is correct only for offences committed before 1 July 2024 (BNS s.358); CrPC / Evidence Act only for proceedings already pending on that date (BNSS s.531(2)(a), BSA s.170(2)).",
                    "Confirm the offence date and the filing date. Applications filed on or after 1 July 2024 are made under the BNSS / BSA even where the offence or FIR predates it.",
                    List.copyOf(unpairedFound)
            ));
        } else if (!pairedFound.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "TRANSITIONAL_STATUTE_GUIDANCE",
                    "INFO",
                    "Legacy IPC/CrPC/Evidence Act citations are properly paired with their corresponding BNS/BNSS/BSA provisions.",
                    "No action required; dual transitional citation format verified.",
                    List.copyOf(pairedFound)
            ));
        }
    }

    private boolean isCounterpartMentionedInBlock(String block, PariMateriaCrosswalkService.CrosswalkEdge edge) {
        if (block == null || edge == null || edge.targetAct() == null || edge.targetSection() == null) {
            return false;
        }
        String actRegex = switch (edge.targetAct()) {
            case "BNS" -> "(?i)\\b(?:BNS|Bharatiya\\s+Nyaya\\s+Sanhita)\\b";
            case "BNSS" -> "(?i)\\b(?:BNSS|Bharatiya\\s+Nagarik\\s+Suraksha\\s+Sanhita)\\b";
            case "BSA" -> "(?i)\\b(?:BSA|Bharatiya\\s+Sakshya\\s+Adhiniyam)\\b";
            case "CPA_2019" -> "(?i)\\b(?:CPA\\s*2019|Consumer\\s+Protection\\s+Act(?:,?\\s*2019)?)\\b";
            default -> "(?i)\\b" + Pattern.quote(edge.targetAct()) + "\\b";
        };
        if (!Pattern.compile(actRegex).matcher(block).find()) {
            return false;
        }
        String baseSec = edge.targetSection().replaceAll("\\(.*$", "").trim();
        if (baseSec.isEmpty()) {
            return false;
        }
        return Pattern.compile("(?i)(?<![0-9A-Za-z])" + Pattern.quote(baseSec) + "(?:\\([0-9A-Za-z]+\\))?(?![0-9])")
                .matcher(block)
                .find();
    }

    private void checkForumPecuniaryFloor(LegalWorkspace workspace, WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        String templateId = draft.getTemplateId();
        if (templateId == null || !isOriginalCivilSuitTemplate(templateId)) {
            return;
        }
        String courtName = workspace.getCourtName();
        if ((courtName == null || courtName.isBlank()) && draft.getFilledParticulars() != null) {
            courtName = draft.getFilledParticulars().get("court_name");
        }
        Optional<IndianHighCourtCatalog.HighCourtInfo> hcOpt = IndianHighCourtCatalog.matchHighCourtByName(courtName);
        if (hcOpt.isEmpty() || hcOpt.get().originalCivilFloorRupees() == null) {
            return;
        }
        Long claimAmount = resolveClaimAmountInr(workspace, draft);
        if (claimAmount == null || claimAmount <= 0) {
            return;
        }
        IndianHighCourtCatalog.HighCourtInfo hc = hcOpt.get();
        if (templateId.toLowerCase(Locale.ROOT).contains("ip_infringement")
                && CHARTERED_HC_IP_ORIGINAL_SIDE.contains(hc.id())) {
            // Chartered High Courts hear IP suits on the Original Side regardless of valuation.
            return;
        }
        if (claimAmount < hc.originalCivilFloorRupees()) {
            checks.add(new DraftHealthIssue(
                    "FORUM_PECUNIARY_MISMATCH",
                    "HIGH",
                    "Claim value Rs. " + claimAmount + " is below the ordinary original civil pecuniary floor of Rs. "
                            + hc.originalCivilFloorRupees() + " for the " + hc.officialName() + ".",
                    "Institute this civil/commercial suit before the competent District Judge / Commercial Court instead of the High Court original side.",
                    List.of(hc.officialName() + " original civil floor: Rs. " + hc.originalCivilFloorRupees() + " (pleaded: Rs. " + claimAmount + ")")
            ));
        }
    }

    private boolean isOriginalCivilSuitTemplate(String templateId) {
        String lower = templateId.toLowerCase(Locale.ROOT);
        if (lower.contains("written_statement") || lower.contains("counter_affidavit")) {
            return false;
        }
        return lower.contains("plaint")
                || lower.contains("suit")
                || lower.contains("order39");
    }

    private Long resolveClaimAmountInr(LegalWorkspace workspace, WorkspaceDraft draft) {
        if (draft.getFilledParticulars() != null) {
            for (String key : List.of("valuation_amount", "principal_sum_claimed", "arrears_amount", "dispute_amount", "claim_amount")) {
                Long parsed = parseRupeeAmount(draft.getFilledParticulars().get(key));
                if (parsed != null && parsed > 0) {
                    return parsed;
                }
            }
        }
        if (workspace.getFactLedger() != null && workspace.getFactLedger().ruleEvaluationFacts() != null) {
            return workspace.getFactLedger().ruleEvaluationFacts().disputeAmount();
        }
        return null;
    }

    private static final Pattern INR_AMOUNT_PATTERN = Pattern.compile(
            "(\\d[\\d,]*(?:\\.\\d+)?)\\s*(crores?|cr\\.?|lakhs?|lacs?)?(?![a-z])"
    );
    private static final Set<String> CHARTERED_HC_IP_ORIGINAL_SIDE = Set.of("BOMBAY", "MADRAS", "CALCUTTA");

    /**
     * Parses INR amounts such as "Rs. 18,50,000/-", "INR 50 lakh" or "₹2.5 crore"; returns null when unparseable.
     */
    public static Long parseRupeeAmount(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String normalized = raw.toLowerCase(Locale.ROOT)
                .replace("₹", " ")
                .replaceAll("\\b(?:rs\\.?|inr)", " ")
                .replace("/-", " ");
        Matcher m = INR_AMOUNT_PATTERN.matcher(normalized);
        if (!m.find()) {
            return null;
        }
        BigDecimal value;
        try {
            value = new BigDecimal(m.group(1).replace(",", ""));
        } catch (NumberFormatException e) {
            return null;
        }
        String unit = m.group(2);
        if (unit != null) {
            value = value.multiply(unit.startsWith("cr") ? BigDecimal.valueOf(10_000_000L) : BigDecimal.valueOf(100_000L));
        }
        return value.signum() > 0 ? value.longValue() : null;
    }

    private void checkGstLimitationExpiry(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        if (!"tax_gst_sec107_first_appeal".equalsIgnoreCase(draft.getTemplateId())) {
            return;
        }
        String markdown = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        // Structured communication date is authoritative; a free-text fallback can only WARN, never BLOCK.
        LocalDate serviceDate = draft.getFilledParticulars() != null
                ? parseDmyDate(draft.getFilledParticulars().get("order_communication_date"))
                : null;
        boolean serviceDateFromFreeText = false;
        if (serviceDate == null) {
            serviceDate = extractDateNearKeywords(markdown, List.of("impugned order"));
            serviceDateFromFreeText = serviceDate != null;
        }
        LocalDate filingDate = extractDateNearKeywords(markdown,
                List.of("verified at", "date of verification", "presented on", "filed on", "date of filing"));
        if (filingDate == null && draft.getFilledParticulars() != null) {
            filingDate = parseDmyDate(draft.getFilledParticulars().get("filing_date"));
        }
        if (serviceDate == null || filingDate == null) {
            return;
        }
        long elapsedDays = ChronoUnit.DAYS.between(serviceDate, filingDate);
        if (elapsedDays > 125) {
            checks.add(new DraftHealthIssue(
                    "STATUTORY_LIMITATION_EXPIRED",
                    serviceDateFromFreeText ? "WARNING" : "HIGH",
                    "GST Section 107 First Appeal is dated " + elapsedDays + " days after impugned order communication ("
                            + serviceDate + " to " + filingDate + "), exceeding the non-condonable 3+1 month outer limit under Section 107(1)/(4) CGST Act.",
                    "Confirm actual date of communication of the adjudication order or evaluate Article 226 writ remedies if the statutory condonation window has lapsed.",
                    List.of("Elapsed days: " + elapsedDays + " (max ~125 days under s.107(1)/(4) CGST Act)")
            ));
        }
    }

    private LocalDate extractDateNearKeywords(String text, List<String> keywords) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String kw : keywords) {
            int from = 0;
            while (from < lower.length()) {
                int idx = lower.indexOf(kw, from);
                if (idx < 0) {
                    break;
                }
                int end = Math.min(text.length(), idx + 140);
                String window = text.substring(idx, end);
                Matcher m = DMY_DATE_PATTERN.matcher(window);
                if (m.find()) {
                    LocalDate parsed = parseDmyDate(m.group(1));
                    if (parsed != null) {
                        return parsed;
                    }
                }
                from = idx + kw.length();
            }
        }
        return null;
    }

    private LocalDate parseDmyDate(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String trimmed = token.trim();
        for (DateTimeFormatter fmt : DMY_DATE_FORMATTERS) {
            try {
                return LocalDate.parse(trimmed, fmt);
            } catch (DateTimeParseException ignored) {
            }
        }
        return null;
    }

    private void checkWeakAdvocacyHedges(WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        if (draft.getDocumentBlocks() == null || draft.getDocumentBlocks().isEmpty()) {
            return;
        }
        Set<String> hedgedItems = new LinkedHashSet<>();
        for (DocumentBlock block : draft.getDocumentBlocks()) {
            if (block.type() != BlockType.AI_SECTION || block.resolvedContent() == null) {
                continue;
            }
            String keyTitle = ((block.aiBlockKey() != null ? block.aiBlockKey() : "") + " "
                    + (block.title() != null ? block.title() : "")).toLowerCase(Locale.ROOT);
            if (!(keyTitle.contains("ground")
                    || keyTitle.contains("submission")
                    || keyTitle.contains("objection")
                    || keyTitle.contains("defense")
                    || keyTitle.contains("defence")
                    || keyTitle.contains("prayer")
                    || keyTitle.contains("relief"))) {
                continue;
            }
            Matcher m = WEAK_ADVOCACY_HEDGE_PATTERN.matcher(block.resolvedContent());
            while (m.find()) {
                String label = (block.aiBlockKey() != null && !block.aiBlockKey().isBlank() ? block.aiBlockKey() : block.blockId())
                        + ": \"" + m.group(1).trim() + "\"";
                hedgedItems.add(label);
            }
        }
        if (!hedgedItems.isEmpty()) {
            checks.add(new DraftHealthIssue(
                    "WEAK_ADVOCACY_HEDGE",
                    "INFO",
                    hedgedItems.size() + " uncertain/hedged word(s) detected in Grounds/Submissions/Prayer.",
                    "Replace speculative hedge phrasing with direct, record-backed assertions.",
                    List.copyOf(hedgedItems)
            ));
        }
    }

    private void checkCommercialStatementOfTruth(LegalWorkspace workspace, WorkspaceDraft draft, List<DraftHealthIssue> checks) {
        String templateId = draft.getTemplateId();
        if (templateId == null || !isOriginalCivilSuitTemplate(templateId)) {
            return;
        }
        String courtName = workspace.getCourtName() != null ? workspace.getCourtName() : "";
        if (courtName.isBlank() && draft.getFilledParticulars() != null) {
            courtName = draft.getFilledParticulars().getOrDefault("court_name", "");
        }
        String markdown = draft.getRenderedMarkdown() != null ? draft.getRenderedMarkdown() : "";
        String mdLower = markdown.toLowerCase(Locale.ROOT);
        boolean isCommercialForum = courtName.toLowerCase(Locale.ROOT).contains("commercial")
                || mdLower.contains("commercial court")
                || mdLower.contains("commercial courts act");
        if (!isCommercialForum) {
            return;
        }
        boolean hasStatementOfTruth = mdLower.contains("statement of truth")
                || mdLower.contains("order vi rule 15a")
                || mdLower.contains("order 6 rule 15a");
        if (!hasStatementOfTruth) {
            checks.add(new DraftHealthIssue(
                    "COMMERCIAL_STATEMENT_OF_TRUTH_REQUIRED",
                    "WARNING",
                    "Commercial Court plaints require a mandatory Statement of Truth under Order VI Rule 15A CPC (distinct from a standard Order VI Rule 15(4) affidavit).",
                    "Attach or verify a Statement of Truth conforming to Appendix I of the Commercial Courts Act, 2015 / Order VI Rule 15A CPC before filing.",
                    List.of("Order VI Rule 15A CPC Statement of Truth")
            ));
        }
    }
}
