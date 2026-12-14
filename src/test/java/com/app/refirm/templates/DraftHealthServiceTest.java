package com.app.refirm.templates;

import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.repository.WorkspaceArgumentSheetRepository;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.rules.model.LegalDomain;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftVerificationReport;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.DraftHealthService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.Mockito.*;

@DisplayName("Pillar 3A: Deterministic DraftHealthService Audit Tests")
class DraftHealthServiceTest {

    private LegalWorkspaceRepository workspaceRepository;
    private WorkspaceDraftRepository draftRepository;
    private WorkspaceArgumentSheetRepository argumentSheetRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private DraftHealthService healthService;

    private final UUID workspaceId = UUID.randomUUID();
    private final UUID draftId = UUID.randomUUID();
    private final String clerkUserId = "user_health_test";

    @BeforeEach
    void setUp() {
        workspaceRepository = mock(LegalWorkspaceRepository.class);
        draftRepository = mock(WorkspaceDraftRepository.class);
        argumentSheetRepository = mock(WorkspaceArgumentSheetRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);

        TemplateRegistryService registry = new TemplateRegistryService(new ObjectMapper());
        registry.loadTemplates();
        PariMateriaCrosswalkService crosswalkService = new PariMateriaCrosswalkService(new ObjectMapper());
        crosswalkService.init();

        healthService = new DraftHealthService(
                workspaceRepository,
                draftRepository,
                argumentSheetRepository,
                savedAuthorityRepository,
                precedentIndexRepository,
                registry,
                crosswalkService
        );
    }

    @Test
    void reportsAllAuditSignalsAndNeverLeaksAbstainedOrFollowedTreatmentStrings() {
        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        CaseFactLedger v4Ledger = new CaseFactLedger(
                4,
                new ExtractedFacts(com.app.refirm.triage.domain.LegalDomain.CRIMINAL, List.of(), List.of(), 0.0),
                new ExtractedFactsDTO(LegalDomain.CRIMINAL, 0L, "Delhi", "State", null),
                Set.of(),
                Instant.now(),
                Map.of()
        );
        workspace.setFactLedger(v4Ledger);

        WorkspaceArgumentSheet sheetV3 = new WorkspaceArgumentSheet();
        sheetV3.setVersion(3);

        WorkspaceDraft draft = new WorkspaceDraft();
        draft.setDraftId(draftId);
        draft.setWorkspaceId(workspaceId);
        draft.setClerkUserId(clerkUserId);
        draft.setTemplateId("bnss_sec483_regular_bail");
        draft.setMissingParticularKeys(List.of("firNumber"));
        draft.setSourceFactLedgerVersion(2); // stale vs v4
        draft.setSourceArgumentSheetVersion(1); // stale vs v3
        draft.setDocumentBlocks(List.of(
                new DocumentBlock(
                        "blk_facts", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "facts_of_case", "Facts", DocumentBlock.BlockAlign.LEFT, false,
                        DocumentBlock.BlockStatus.PENDING_AI, "", "", List.of(), List.of(), Map.of()
                )
        ));
        draft.setRenderedMarkdown("Application under Section 439 Cr.P.C. [FILL: FIR Number]");
        draft.setVerificationReport(new DraftVerificationReport(
                1, List.of("(2099) 1 SCC 10"),
                1, List.of("unverified.pdf"),
                List.of("auth_overruled", "auth_abstained"),
                List.of(), Instant.now()
        ));

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(draft));
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(sheetV3));
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of());

        PrecedentIndexRecord overruled = new PrecedentIndexRecord(
                "auth_overruled", "d1", "p1", "s1", "ENRICHED", "Overruled Ruling", "SC", "Supreme Court", 10,
                "1980-01-01", 1980, "1980 SCC 1", List.of(), LegalDomain.CRIMINAL, List.of(), List.of(),
                List.of(), List.of(), "BOTH_SIDES", "DISMISSED", "Ratio", List.of(), List.of(),
                new IracBrief("", List.of(), List.of(), "", ""), false, "", "", "v1", 1, 1, 0,
                "OVERRULED", "auth_new"
        );
        PrecedentIndexRecord abstained = new PrecedentIndexRecord(
                "auth_abstained", "d2", "p2", "s2", "ENRICHED", "Safe Abstained Ruling", "SC", "Supreme Court", 10,
                "2022-01-01", 2022, "2022 SCC 99", List.of(), LegalDomain.CRIMINAL, List.of(), List.of(),
                List.of(), List.of(), "BOTH_SIDES", "ALLOWED", "Ratio", List.of(), List.of(),
                new IracBrief("", List.of(), List.of(), "", ""), false, "", "", "v1", 5, 2, 1,
                "ABSTAINED", null
        );
        when(precedentIndexRepository.findByAuthorityIds(anyCollection())).thenReturn(List.of(overruled, abstained));

        DraftHealthReportDTO report = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);

        assertEquals("BLOCKED", report.overallStatus());
        assertTrue(report.score() < 100);

        List<String> codes = report.checks().stream().map(DraftHealthReportDTO.DraftHealthIssue::code).toList();
        assertTrue(codes.contains("MISSING_PARTICULARS"));
        assertTrue(codes.contains("EMPTY_AI_BLOCKS"));
        assertTrue(codes.contains("STALE_SOURCE_DATA"));
        assertTrue(codes.contains("CITATION_GOOD_LAW"));
        assertTrue(codes.contains("FIREWALL_ISSUES"));
        assertTrue(codes.contains("TRANSITIONAL_STATUTE_GUIDANCE"));

        String serializedReport = report.toString();
        assertFalse(serializedReport.contains("ABSTAINED"), "Health report must never expose ABSTAINED");
        assertFalse(serializedReport.contains("FOLLOWED"), "Health report must never expose FOLLOWED");
    }

    @Test
    void transitionalStatuteGuidanceAloneDoesNotBlockReadyOrMarkHigh() {
        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);

        WorkspaceDraft cleanDraft = new WorkspaceDraft();
        cleanDraft.setDraftId(draftId);
        cleanDraft.setWorkspaceId(workspaceId);
        cleanDraft.setClerkUserId(clerkUserId);
        cleanDraft.setTemplateId("bnss_sec483_regular_bail");
        cleanDraft.setMissingParticularKeys(List.of());
        cleanDraft.setDocumentBlocks(List.of(
                new DocumentBlock(
                        "blk_facts", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "facts_of_case", "Facts", DocumentBlock.BlockAlign.LEFT, false,
                        DocumentBlock.BlockStatus.READY, "Complete facts submitted.", "Complete facts submitted.",
                        List.of(), List.of(), Map.of()
                )
        ));
        cleanDraft.setRenderedMarkdown("Prior FIR under Section 420 IPC prior to July 2024.");

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(workspace));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(cleanDraft));
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());

        DraftHealthReportDTO report = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("NEEDS_ATTENTION", report.overallStatus());
        assertEquals(95, report.score());
        assertEquals(1, report.checks().size());
        assertEquals("TRANSITIONAL_STATUTE_GUIDANCE", report.checks().get(0).code());
        assertTrue(report.checks().get(0).affectedItems().get(0).contains("counterpart"),
                "Should include BNS counterpart hint from PariMateriaCrosswalkService");
    }

    @Test
    @DisplayName("Launch Calibration: routine [FILL] blanks yield NEEDS_ATTENTION while HC pecuniary mismatch / GST expiry / core blockers yield BLOCKED and hedge lint is INFO")
    void calibrationChecksPecuniaryMismatchGstExpiryRoutineBlanksAndAdvocacyHedges() {
        LegalWorkspace hcCivilWs = new LegalWorkspace();
        hcCivilWs.setWorkspaceId(workspaceId);
        hcCivilWs.setClerkUserId(clerkUserId);
        hcCivilWs.setCourtName("High Court of Delhi");
        hcCivilWs.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY);
        hcCivilWs.setFactLedger(new CaseFactLedger(
                1,
                new ExtractedFacts(com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY, null, null, List.of(), List.of(), 1_850_000.0),
                new ExtractedFactsDTO(LegalDomain.CIVIL_PROPERTY, 1_850_000L, "New Delhi", "Company", null),
                Set.of(),
                Instant.now()
        ));

        WorkspaceDraft subFloorSuit = new WorkspaceDraft();
        subFloorSuit.setDraftId(draftId);
        subFloorSuit.setWorkspaceId(workspaceId);
        subFloorSuit.setClerkUserId(clerkUserId);
        subFloorSuit.setTemplateId("civil_money_recovery_plaint_cpc");
        subFloorSuit.setSourceFactLedgerVersion(1);
        subFloorSuit.setMissingParticularKeys(List.of());
        subFloorSuit.setFilledParticulars(Map.of("principal_sum_claimed", "18,50,000"));
        subFloorSuit.setRenderedMarkdown("# BEFORE THE HON'BLE HIGH COURT OF DELHI\n\n[FILL: Father/Husband Name]");
        subFloorSuit.setDocumentBlocks(List.of(
                new DocumentBlock("B1", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "default_cause_of_action_and_limitation", "Default & Grounds", DocumentBlock.BlockAlign.JUSTIFY,
                        false, DocumentBlock.BlockStatus.READY,
                        "1. The Defendant possibly defaulted in paying Rs. 18,50,000/-.",
                        "1. The Defendant possibly defaulted in paying Rs. 18,50,000/-.",
                        List.of(), List.of(), Map.of())
        ));
        subFloorSuit.setVerificationReport(DraftVerificationReport.empty());

        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(hcCivilWs));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(subFloorSuit));
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());

        DraftHealthReportDTO floorReport = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("BLOCKED", floorReport.overallStatus());
        List<String> floorCodes = floorReport.checks().stream().map(DraftHealthReportDTO.DraftHealthIssue::code).toList();
        assertTrue(floorCodes.contains("FORUM_PECUNIARY_MISMATCH"), "Delhi HC ₹18.5L suit must emit FORUM_PECUNIARY_MISMATCH: " + floorCodes);

        // Now move to competent Commercial Court with ONLY routine affidavit [FILL] blank -> NEEDS_ATTENTION (NOT BLOCKED), including 15A warning
        hcCivilWs.setCourtName("District Judge (Commercial Court), New Delhi");
        DraftHealthReportDTO commercialReport = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("NEEDS_ATTENTION", commercialReport.overallStatus());
        assertEquals(90, commercialReport.score());
        assertTrue(commercialReport.checks().stream().anyMatch(c ->
                "COMMERCIAL_STATEMENT_OF_TRUTH_REQUIRED".equals(c.code()) && "WARNING".equals(c.severity())),
                "Commercial plaint without Statement of Truth must emit non-blocking Order VI Rule 15A WARNING");

        // Ordinary non-commercial civil court must NOT emit Commercial Statement of Truth warning
        hcCivilWs.setCourtName("Civil Judge (Senior Division), Pune");
        DraftHealthReportDTO ordinaryCivilReport = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("NEEDS_ATTENTION", ordinaryCivilReport.overallStatus());
        assertEquals(95, ordinaryCivilReport.score());
        assertFalse(ordinaryCivilReport.checks().stream().anyMatch(c ->
                "COMMERCIAL_STATEMENT_OF_TRUTH_REQUIRED".equals(c.code())));

        // Weak hedge word inside Grounds yields INFO (0 penalty); "about" in Affidavit yields 0 warnings
        WorkspaceDraft hedgeDraft = new WorkspaceDraft();
        hedgeDraft.setDraftId(draftId);
        hedgeDraft.setWorkspaceId(workspaceId);
        hedgeDraft.setClerkUserId(clerkUserId);
        hedgeDraft.setTemplateId("bnss_sec482_anticipatory_bail");
        hedgeDraft.setSourceFactLedgerVersion(1);
        hedgeDraft.setMissingParticularKeys(List.of());
        hedgeDraft.setRenderedMarkdown("# BEFORE THE HON'BLE HIGH COURT\nVerified today.");
        hedgeDraft.setDocumentBlocks(List.of(
                new DocumentBlock("G1", DocumentBlock.BlockType.AI_SECTION, DocumentBlock.BlockRole.AI_BODY,
                        "grounds_for_anticipatory_bail", "Grounds for Bail", DocumentBlock.BlockAlign.JUSTIFY,
                        false, DocumentBlock.BlockStatus.READY,
                        "1. The prosecution case is possibly exaggerated.",
                        "1. The prosecution case is possibly exaggerated.",
                        List.of(), List.of(), Map.of()),
                new DocumentBlock("A1", DocumentBlock.BlockType.AFFIDAVIT, DocumentBlock.BlockRole.CLOSING,
                        null, "Affidavit", DocumentBlock.BlockAlign.JUSTIFY,
                        false, DocumentBlock.BlockStatus.STATIC,
                        "I, Fakeer Muhammad, aged about 70 years, solemnly affirm.",
                        "I, Fakeer Muhammad, aged about 70 years, solemnly affirm.",
                        List.of(), List.of(), Map.of())
        ));
        hedgeDraft.setVerificationReport(DraftVerificationReport.empty());
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(hedgeDraft));

        DraftHealthReportDTO hedgeReport = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("READY", hedgeReport.overallStatus());
        assertEquals(100, hedgeReport.score());
        assertEquals(1, hedgeReport.checks().size());
        assertEquals("WEAK_ADVOCACY_HEDGE", hedgeReport.checks().get(0).code());
        assertEquals("INFO", hedgeReport.checks().get(0).severity());

        // GST s.107 expired limitation (>125 days) emits HIGH STATUTORY_LIMITATION_EXPIRED
        WorkspaceDraft expiredGstDraft = new WorkspaceDraft();
        expiredGstDraft.setDraftId(draftId);
        expiredGstDraft.setWorkspaceId(workspaceId);
        expiredGstDraft.setClerkUserId(clerkUserId);
        expiredGstDraft.setTemplateId("tax_gst_sec107_first_appeal");
        expiredGstDraft.setSourceFactLedgerVersion(1);
        expiredGstDraft.setMissingParticularKeys(List.of());
        expiredGstDraft.setFilledParticulars(Map.of("order_communication_date", "15.01.2025"));
        expiredGstDraft.setRenderedMarkdown("Impugned Order dated 15.01.2025 communicated on 15.01.2025.\nVerified at Bengaluru on 10.12.2026.");
        expiredGstDraft.setDocumentBlocks(List.of());
        expiredGstDraft.setVerificationReport(DraftVerificationReport.empty());
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(expiredGstDraft));

        DraftHealthReportDTO gstReport = healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
        assertEquals("BLOCKED", gstReport.overallStatus());
        assertTrue(gstReport.checks().stream().anyMatch(c -> "STATUTORY_LIMITATION_EXPIRED".equals(c.code()) && "HIGH".equals(c.severity())));
    }

    // ---------------- Audit fix regression tests ----------------

    private DraftHealthReportDTO evaluateAuditDraft(String courtName, String templateId, Map<String, String> particulars,
                                                    List<String> missingKeys, String markdown) {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(workspaceId);
        ws.setClerkUserId(clerkUserId);
        ws.setCourtName(courtName);
        ws.setPrimaryDomain(com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY);
        ws.setFactLedger(new CaseFactLedger(
                1,
                new ExtractedFacts(com.app.refirm.triage.domain.LegalDomain.CIVIL_PROPERTY, null, null, List.of(), List.of(), 0.0),
                new ExtractedFactsDTO(LegalDomain.CIVIL_PROPERTY, null, "Mumbai", "Company", null),
                Set.of(),
                Instant.now()
        ));
        WorkspaceDraft d = new WorkspaceDraft();
        d.setDraftId(draftId);
        d.setWorkspaceId(workspaceId);
        d.setClerkUserId(clerkUserId);
        d.setTemplateId(templateId);
        d.setSourceFactLedgerVersion(1);
        d.setMissingParticularKeys(missingKeys);
        d.setFilledParticulars(particulars);
        d.setRenderedMarkdown(markdown);
        d.setDocumentBlocks(List.of());
        d.setVerificationReport(DraftVerificationReport.empty());
        when(workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, clerkUserId)).thenReturn(Optional.of(ws));
        when(draftRepository.findByDraftIdAndWorkspaceIdAndClerkUserId(draftId, workspaceId, clerkUserId)).thenReturn(Optional.of(d));
        when(argumentSheetRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId)).thenReturn(List.of());
        return healthService.evaluateDraftHealth(workspaceId, draftId, clerkUserId);
    }

    private static boolean hasCode(DraftHealthReportDTO report, String code, String severity) {
        return report.checks().stream().anyMatch(c -> code.equals(c.code()) && (severity == null || severity.equals(c.severity())));
    }

    @Test
    @DisplayName("Audit P0#4/#5: Bombay HC Rs. 10 Cr floor uses valuation_amount and INR crore/lakh parsing")
    void bombayFloorBlocksFiveCroreAndAllowsTwelveCrore() {
        DraftHealthReportDTO fiveCrore = evaluateAuditDraft("High Court of Judicature at Bombay", "civil_money_recovery_plaint_cpc",
                Map.of("valuation_amount", "Rs. 5 crore", "principal_sum_claimed", "Rs. 15,00,00,000/-"), List.of(), "Plaint.");
        assertTrue(hasCode(fiveCrore, "FORUM_PECUNIARY_MISMATCH", "HIGH"));
        assertEquals("BLOCKED", fiveCrore.overallStatus());

        DraftHealthReportDTO twelveCrore = evaluateAuditDraft("High Court of Judicature at Bombay", "civil_money_recovery_plaint_cpc",
                Map.of("valuation_amount", "\u20B912 crore", "principal_sum_claimed", "Rs. 9,00,00,000/-"), List.of(), "Plaint.");
        assertFalse(hasCode(twelveCrore, "FORUM_PECUNIARY_MISMATCH", null));
    }

    @Test
    @DisplayName("Audit P0#5: Bombay IP infringement suit is exempt from the Original Side pecuniary floor")
    void bombayIpInfringementSuitIsExemptFromFloor() {
        DraftHealthReportDTO ip = evaluateAuditDraft("High Court of Judicature at Bombay", "ip_infringement_injunction_suit",
                Map.of("valuation_amount", "Rs. 5 crore"), List.of(), "Suit.");
        assertFalse(hasCode(ip, "FORUM_PECUNIARY_MISMATCH", null));
    }

    @Test
    @DisplayName("Audit P0#3: missing high_court_name blocks; inline [FILL] alone stays WARNING")
    void missingHighCourtNameIsCoreBlocker() {
        DraftHealthReportDTO missingHc = evaluateAuditDraft("", "const_art226_writ_petition_mandamus",
                Map.of(), List.of("high_court_name"), "Writ petition.");
        assertTrue(hasCode(missingHc, "MISSING_PARTICULARS", "HIGH"));
        assertEquals("BLOCKED", missingHc.overallStatus());

        DraftHealthReportDTO inlineFill = evaluateAuditDraft("", "const_art226_writ_petition_mandamus",
                Map.of(), List.of(), "Writ petition. [FILL: date of representation]");
        assertTrue(hasCode(inlineFill, "MISSING_PARTICULARS", "WARNING"));
        assertNotEquals("BLOCKED", inlineFill.overallStatus());
    }

    @Test
    @DisplayName("MISSING_PARTICULARS remediation is advocate-facing UI copy, not an API route")
    void missingParticularsRemediationUsesUiWording() {
        DraftHealthReportDTO report = evaluateAuditDraft("", "const_art226_writ_petition_mandamus",
                Map.of(), List.of(), "Writ petition. [FILL: date of representation]");
        String remediation = report.checks().stream()
                .filter(c -> "MISSING_PARTICULARS".equals(c.code()))
                .map(DraftHealthReportDTO.DraftHealthIssue::remediation)
                .findFirst()
                .orElseThrow();
        assertEquals("Fill missing fields in the Fields tab and resolve any [FILL: ...] placeholders in the draft before court export.", remediation);
        assertFalse(remediation.contains("PATCH"));
    }

    @Test
    @DisplayName("Audit P1#5: GST s.107 free-text date only WARNs; SCN service date is never read as order communication")
    void gstLimitationFreeTextFallbackIsWarningOnly() {
        DraftHealthReportDTO freeText = evaluateAuditDraft("", "tax_gst_sec107_first_appeal", Map.of(), List.of(),
                "Impugned Order dated 15.01.2025 was passed.\nVerified at Bengaluru on 10.12.2026.");
        assertTrue(hasCode(freeText, "STATUTORY_LIMITATION_EXPIRED", "WARNING"));
        assertFalse(hasCode(freeText, "STATUTORY_LIMITATION_EXPIRED", "HIGH"));

        DraftHealthReportDTO scnServed = evaluateAuditDraft("", "tax_gst_sec107_first_appeal",
                Map.of("order_communication_date", "01.12.2026"), List.of(),
                "The show cause notice was served on 01.01.2023.\nVerified at Bengaluru on 10.12.2026.");
        assertFalse(hasCode(scnServed, "STATUTORY_LIMITATION_EXPIRED", null));
    }
}
