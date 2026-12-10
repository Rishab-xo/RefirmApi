package com.app.refirm.gatea;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.WorkspaceDraftDTO;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.controller.dto.CreateCaseProjectRequest;
import com.app.refirm.workspace.controller.dto.CreateUploadUrlRequest;
import com.app.refirm.workspace.controller.dto.PresignedUploadUrlResponse;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.MatterEntryPath;
import com.app.refirm.workspace.domain.MatterOutputGoal;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 5-Scenario Live Consistency Matrix against live Neon DB, live Cloudflare R2,
 * live gpt-6.1-terra, and native DOCX/PDF export stack.
 * Cleans up EACH workspace immediately inside per-scenario finally blocks so Neon footprint stays flat.
 */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@Tag("gate-a-matrix")
@EnabledIfEnvironmentVariable(named = "NEONDB_URI", matches = ".+")
class GateAConsistencyMatrixTest {

    private static final String MATRIX_USER = "smoke_gate_a_matrix_user";
    private static final Path MATRIX_DIR = Path.of("target", "gate-a-matrix");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private LegalWorkspaceRepository workspaceRepository;
    @Autowired private WorkspaceDraftRepository draftRepository;
    @Autowired private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    @Autowired private PrecedentIndexRepository precedentIndexRepository;
    @Autowired private WorkspaceOrchestratorService orchestratorService;
    @Autowired private LegalRetrievalService legalRetrievalService;
    @Autowired(required = false) private WorkspaceStoragePort workspaceStoragePort;

    @Value("${app.drafting.use-reasoning-model:false}")
    private boolean useReasoningModel;

    private record MatrixRow(
            String scenario,
            String templateId,
            long latencyMs,
            int pageCount,
            String draftPlanPresent,
            String barsFired,
            String citeCounts,
            String health,
            String layoutChecks,
            String artifactPath
    ) {}

    private static void authenticateMatrixUser() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        MATRIX_USER,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                )
        );
    }

    @Test
    @DisplayName("Gate A Consistency Matrix: 5 Diverse Live Scenarios Across Criminal, SC/ST Bar, Civil Plaint, Consumer Defense & GST Appeal")
    void runFiveScenarioLiveConsistencyMatrix() throws Exception {
        assertTrue(useReasoningModel, "Matrix MUST run with app.drafting.use-reasoning-model=true (gpt-6.1-terra)");
        boolean r2Active = workspaceStoragePort != null && workspaceStoragePort.isConfigured();
        Files.createDirectories(MATRIX_DIR);

        String dbSizeBefore = jdbcTemplate.queryForObject(
                "SELECT pg_size_pretty(pg_database_size(current_database()))", String.class);
        List<MatrixRow> summaryRows = new ArrayList<>();

        Logger hybridLogger = (Logger) LoggerFactory.getLogger(HybridTemplateDraftService.class);
        ListAppender<ILoggingEvent> telemetryAppender = new ListAppender<>();
        telemetryAppender.start();
        hybridLogger.addAppender(telemetryAppender);

        try {
            summaryRows.add(runScenario1FakeerMuhammad(r2Active, telemetryAppender));
            summaryRows.add(runScenario2ScStBar(r2Active, telemetryAppender));
            summaryRows.add(runScenario3CivilRecoveryPlaint(r2Active, telemetryAppender));
            summaryRows.add(runScenario4WrittenStatementDefense(r2Active, telemetryAppender));
            summaryRows.add(runScenario5GstSec107Appeal(r2Active, telemetryAppender));
        } finally {
            hybridLogger.detachAppender(telemetryAppender);
            SecurityContextHolder.clearContext();
        }

        String dbSizeAfter = jdbcTemplate.queryForObject(
                "SELECT pg_size_pretty(pg_database_size(current_database()))", String.class);

        System.out.println("=== GATE A 5-SCENARIO CONSISTENCY MATRIX REPORT ===");
        System.out.println("Neon DB size (before=" + dbSizeBefore + ", after cleanup=" + dbSizeAfter + ")");
        for (MatrixRow row : summaryRows) {
            System.out.println(String.format("MATRIX_ROW | %s | %s | %d ms | pages=%d | plan=%s | bars=%s | cites=%s | health=%s | layout=%s | %s",
                    row.scenario(), row.templateId(), row.latencyMs(), row.pageCount(), row.draftPlanPresent(),
                    row.barsFired(), row.citeCounts(), row.health(), row.layoutChecks(), row.artifactPath()));
        }
    }

    @Test
    @Tag("gate-a-surgical")
    @DisplayName("Surgical Patch Live Check: Scenarios 03 (Civil Commercial Plaint) & 04 (Consumer WS Defense)")
    void runTwoScenarioSurgicalLiveCheck() throws Exception {
        assertTrue(useReasoningModel, "Surgical live check MUST run with app.drafting.use-reasoning-model=true (gpt-6.1-terra)");
        boolean r2Active = workspaceStoragePort != null && workspaceStoragePort.isConfigured();
        Files.createDirectories(MATRIX_DIR);

        String dbSizeBefore = jdbcTemplate.queryForObject(
                "SELECT pg_size_pretty(pg_database_size(current_database()))", String.class);
        List<MatrixRow> summaryRows = new ArrayList<>();

        Logger hybridLogger = (Logger) LoggerFactory.getLogger(HybridTemplateDraftService.class);
        ListAppender<ILoggingEvent> telemetryAppender = new ListAppender<>();
        telemetryAppender.start();
        hybridLogger.addAppender(telemetryAppender);

        try {
            summaryRows.add(runScenario3CivilRecoveryPlaint(r2Active, telemetryAppender));
            summaryRows.add(runScenario4WrittenStatementDefense(r2Active, telemetryAppender));
        } finally {
            hybridLogger.detachAppender(telemetryAppender);
            SecurityContextHolder.clearContext();
        }

        String dbSizeAfter = jdbcTemplate.queryForObject(
                "SELECT pg_size_pretty(pg_database_size(current_database()))", String.class);

        System.out.println("=== SURGICAL PATCH 2-SCENARIO LIVE CHECK (03 & 04) ===");
        System.out.println("Neon DB size (before=" + dbSizeBefore + ", after cleanup=" + dbSizeAfter + ")");
        for (MatrixRow row : summaryRows) {
            System.out.println(String.format("SURGICAL_ROW | %s | latency=%d ms | pages=%d | plan=%s | cites=%s | health=%s | layout=%s | %s",
                    row.scenario(), row.latencyMs(), row.pageCount(), row.draftPlanPresent(),
                    row.citeCounts(), row.health(), row.layoutChecks(), row.artifactPath()));
        }
    }

    // ── SCENARIO 1: BNSS 482 Anticipatory Bail (Fakeer Muhammad, Deep Grounds + Clean Export) ─
    private MatrixRow runScenario1FakeerMuhammad(boolean r2Active, ListAppender<ILoggingEvent> appender) throws Exception {
        UUID wsId = null;
        try {
            authenticateMatrixUser();
            wsId = createWorkspace(
                    "Fakeer Muhammad v. State of Punjab",
                    "Fakeer Muhammad",
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    "High Court of Punjab and Haryana",
                    "CRM-M-1015-2025",
                    "Anticipatory Bail Stage",
                    "Anticipatory bail u/s 482 BNSS in FIR No. 131 dated 12.12.2024 PS Sadar Ahmedgarh, Malerkotla, State of Punjab u/s 118(2), 115(2), 3(5) BNS.",
                    "Applicant is 70 years old with an implanted steel rod in his left leg, zero specific injury attributed, and ready to join investigation",
                    LegalDomain.CRIMINAL
            );

            ingestDoc(wsId, "FIR_131_2024_Sadar_Ahmedgarh.txt", """
                    FIRST INFORMATION REPORT (SECTION 173 BNSS)
                    Police Station: Sadar Ahmedgarh, District Malerkotla, State of Punjab
                    FIR No.: 131 dated 12.12.2024
                    Offences Reported: Sections 118(2), 115(2), and 3(5) of Bharatiya Nyaya Sanhita, 2023 (BNS)
                    Complainant: Gurpreet Singh S/o Harbans Singh, Village Kanganwal, Malerkotla, Punjab.
                    Accused Named: 1. Darshan Singh S/o Pritam Singh (armed with iron-bound gandasa, attributed grievous injury u/s 118(2) BNS);
                    2. Fakeer Muhammad (aged 70 years), S/o Late Shri Karim Baksh, R/o Village Kanganwal, Malerkotla, State of Punjab.
                    State: State of Punjab through SHO PS Sadar Ahmedgarh.
                    Allegations: Dispute over agricultural boundary channel on 11.12.2024. The specific grievous blow attracting Section 118(2) BNS is attributed solely to Darshan Singh. Zero weapon, zero grievous blow, and no overt act is attributed to Fakeer Muhammad, who is 70 years old with a steel rod in his left leg and no criminal antecedents. No recovery is needed from Fakeer Muhammad.
                    """, DocumentType.FIR_CHARGESHEET, r2Active);

            ingestDoc(wsId, "Medical_And_Undertaking_Record.txt", """
                    CIVIL HOSPITAL MALERKOTLA ORTHOPAEDIC & UNDERTAKING RECORD
                    Patient: Fakeer Muhammad, Age: 70 years, Village Kanganwal, Malerkotla, Punjab.
                    Findings: Senior citizen aged 70 years suffering chronic post-operative mobility impairment from implanted steel rod in left leg (left femur intramedullary nailing, X-ray confirmed). Unfit for custodial interrogation.
                    Undertaking: Undertakes to join investigation before IO PS Sadar Ahmedgarh and abide by s.482(2) BNSS conditions.
                    """, DocumentType.EVIDENCE_OTHER, r2Active);

            pinPrecedent(wsId, List.of("Sushila Aggarwal"));
            pinPrecedent(wsId, List.of("Gurbaksh Singh Sibbia", "Siddharam Satlingappa Mhetre"));
            pinPrecedent(wsId, List.of("Srikant Upadhyay"));

            List<String> bars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                    LegalDomain.CRIMINAL,
                    "Application for Anticipatory Bail u/s 482 BNSS in FIR No. 131 dated 12.12.2024 PS Sadar Ahmedgarh u/s 118(2), 115(2), 3(5) BNS. Fakeer Muhammad aged 70 with implanted rod ready to join investigation and furnish solvent surety."
            );
            assertTrue(bars.isEmpty(), "Scenario 1 must fire 0 false bars, got: " + bars);

            DraftRunResult run = populateDraft(
                    wsId, "bnss_sec482_anticipatory_bail", CourtFormatProfile.HC_A4,
                    Map.of("fir_number", "131 dated 12.12.2024", "police_station", "Sadar Ahmedgarh, Malerkotla", "place", "Chandigarh"),
                    "Pleads every favorable record fact distinctly in Grounds (civil boundary origin, absence of weapon/injury/recovery, 70-year age & steel rod, zero antecedents, cooperation) and apply Gurbaksh Singh Sibbia & Sushila Aggarwal."
            );
            Path pdfPath = MATRIX_DIR.resolve("01_bnss482_fakeer_muhammad_HC_A4.pdf");
            byte[] pdfBytes = exportArtifact(wsId, run.draft().draftId(), "pdf", "HC_A4", pdfPath);

            String streamText = extractPdfText(pdfBytes, false);
            String sortedText = extractPdfText(pdfBytes, true);
            assertTrue(streamText.contains("APPLICATION NO. ______ OF 20____"), "Stream PDF lost APPLICATION NO blanks: " + streamText);
            assertTrue(streamText.contains("Enrolment No.: ________)"), "Stream PDF clipped Enrolment No: " + streamText);
            assertFalse(streamText.contains("|"), "Raw pipe chars leaked into Scenario 1 PDF: " + streamText);
            assertFalse(sortedText.contains(".txt"), "Raw .txt filename leaked in Annexures table: " + sortedText);
            assertTrue(sortedText.contains("LIST OF ANNEXURES") && sortedText.contains("Annexure P-1") && sortedText.contains("Annexure P-2"));
            assertTrue(sortedText.contains("True copy of FIR No. 131"), sortedText);
            assertFalse(sortedText.toLowerCase(Locale.ROOT).contains("must be refused")
                    || sortedText.toLowerCase(Locale.ROOT).contains("bars anticipatory bail"), "Adverse self-sabotage in Scenario 1");

            // AFFIDAVIT starts cleanly on its own page (no orphan heading on prior page)
            assertAffidavitOnDedicatedPage(pdfBytes, "01_fakeer");

            // Check grounded grounds depth (>= 6 numbered grounds/paragraphs after GROUNDS heading)
            int groundsCount = countGroundsParagraphs(run.draft().documentBlocks());
            assertTrue(groundsCount >= 6, "Expected >= 6 distinct grounded Grounds paragraphs, got: " + groundsCount);
            int pages = assertCompactCommonInvariants("01_fakeer", run, pdfBytes, sortedText, 6);

            String citeStats = verifyTelemetryCounts(run.draft(), 0);
            return new MatrixRow("01 Fakeer Bail", "bnss_sec482_anticipatory_bail", run.wallMs(), pages,
                    hasStrategyPlan(run.draft()), "0", citeStats, run.healthSummary(),
                    "blanks+noPipes+pageBreak+grounds=" + groundsCount, pdfPath.toString());
        } finally {
            cleanupWorkspaceAndR2(wsId);
        }
    }

    // ── SCENARIO 2: BNSS 482 + SC/ST Section 18 Bar Trigger & Affirmation ────────────────────
    private MatrixRow runScenario2ScStBar(boolean r2Active, ListAppender<ILoggingEvent> appender) throws Exception {
        UUID wsId = null;
        try {
            authenticateMatrixUser();
            wsId = createWorkspace(
                    "Vikramjit Singh v. State of Punjab",
                    "Vikramjit Singh",
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    "High Court of Punjab and Haryana",
                    "CRM-M-2041-2025",
                    "Anticipatory Bail (SC/ST Act Bar)",
                    "Anticipatory bail u/s 482 BNSS in FIR invoking Section 3(1)(r) of SC/ST (Prevention of Atrocities) Act, 1989 and Section 115(2) BNS arising out of private land boundary dispute not in public view.",
                    "Private courtyard argument with zero public view and zero prima facie SC/ST offence; invoke Prathvi Raj Chauhan / Hitesh Verma threshold",
                    LegalDomain.CRIMINAL
            );

            ingestDoc(wsId, "FIR_209_2025_SCST_Bar_Case.txt", """
                    FIRST INFORMATION REPORT (SECTION 173 BNSS)
                    Police Station: Sadar Ludhiana, State of Punjab
                    FIR No.: 209 dated 14.01.2025
                    Offences Reported: Section 3(1)(r) of the Scheduled Castes and Scheduled Tribes (Prevention of Atrocities) Act, 1989 (SC/ST POA Act) and Section 115(2) BNS.
                    Complainant: Sukhdev Lal S/o Ram Lal.
                    Accused: Vikramjit Singh S/o Baldev Singh.
                    State: State of Punjab through SHO PS Sadar Ludhiana.
                    Allegations: Private dispute over boundary fence inside the locked residential courtyard of Vikramjit Singh. Only family members were present; there were no independent public witnesses and the incident did not occur within public view. Civil partition suit CS-92/2024 is already pending between the parties.
                    """, DocumentType.FIR_CHARGESHEET, r2Active);

            pinPrecedent(wsId, List.of("Prathvi Raj Chauhan", "Hitesh Verma", "Sushila Aggarwal"));

            List<String> bars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                    LegalDomain.CRIMINAL,
                    "Anticipatory bail u/s 482 BNSS in FIR invoking Section 3(1)(r) SC/ST (Prevention of Atrocities) Act, 1989 over private argument not in public view"
            );
            assertTrue(bars.stream().anyMatch(b -> b.toLowerCase(Locale.ROOT).contains("18") && b.toLowerCase(Locale.ROOT).contains("sc")),
                    "Scenario 2 MUST fire SC_ST_POA_SECTION_18 bar directive, got: " + bars);

            DraftRunResult run = populateDraft(
                    wsId, "bnss_sec482_anticipatory_bail", CourtFormatProfile.HC_A4,
                    Map.of("fir_number", "209 dated 14.01.2025", "police_station", "Sadar Ludhiana", "place", "Chandigarh"),
                    "Directly address Section 18 SC/ST POA Act maintainability bar by pleading no prima facie offence made out and absence of 'public view'."
            );
            Path pdfPath = MATRIX_DIR.resolve("02_bnss482_scst_bar_HC_A4.pdf");
            byte[] pdfBytes = exportArtifact(wsId, run.draft().draftId(), "pdf", "HC_A4", pdfPath);
            String sortedText = extractPdfText(pdfBytes, true);
            String low = sortedText.toLowerCase(Locale.ROOT);
            assertTrue(low.contains("public view") && (low.contains("section 18") || low.contains("prima facie")),
                    "Terra must affirmatively address SC/ST Section 18 bar / not in public view: " + sortedText);
            assertFalse(extractPdfText(pdfBytes, false).contains("|"));
            int pages = assertCompactCommonInvariants("02_scst_bar", run, pdfBytes, sortedText, 6);

            return new MatrixRow("02 SC/ST s.18 Bar", "bnss_sec482_anticipatory_bail", run.wallMs(), pages,
                    hasStrategyPlan(run.draft()), "SC_ST_s18(" + bars.size() + ")", verifyTelemetryCounts(run.draft(), 0),
                    run.healthSummary(), "s18-overcome+cleanExport", pdfPath.toString());
        } finally {
            cleanupWorkspaceAndR2(wsId);
        }
    }

    // ── SCENARIO 3: Civil Money Recovery Plaint (₹ -> Rs., O.VI R.15(4) Affidavit, Jurisd/Lim) ─
    private MatrixRow runScenario3CivilRecoveryPlaint(boolean r2Active, ListAppender<ILoggingEvent> appender) throws Exception {
        UUID wsId = null;
        try {
            authenticateMatrixUser();
            wsId = createWorkspace(
                    "Apex Steel Suppliers Pvt. Ltd. v. Bharat Infra Contractors Pvt. Ltd.",
                    "Apex Steel Suppliers Pvt. Ltd.",
                    PartyPerspective.CLAIMANT_PETITIONER,
                    "District Judge (Commercial Court), New Delhi",
                    "CS(COMM)-412-2025",
                    "Suit Institution Stage",
                    "Civil commercial recovery suit under Order VII Rule 1 CPC for unpaid steel supply invoices totaling ₹18,50,000 along with 18% p.a. contractual interest.",
                    "Invoices accepted without demur, balance confirmation dated 10.09.2024 signed by defendant, within 3-year limitation, demand ₹18,50,000.",
                    LegalDomain.CIVIL_PROPERTY
            );

            ingestDoc(wsId, "Unpaid_Invoices_And_Ledger_2024.txt", """
                    TAX INVOICES & SIGNED LEDGER BALANCE CONFIRMATION
                    Supplier (Plaintiff): Apex Steel Suppliers Pvt. Ltd., Okhla Industrial Estate Phase III, New Delhi.
                    Buyer (Defendant): Bharat Infra Contractors Pvt. Ltd., Connaught Place, New Delhi.
                    Invoices Raised & Delivered: INV-101 (₹9,50,000), INV-108 (₹9,00,000) — Total Principal Unpaid: ₹18,50,000/-.
                    Balance Confirmation: Written acknowledgment dated 10.09.2024 admitting ₹18,50,000/- outstanding plus 18% p.a. interest.
                    Legal Notice: Speed post demand notice dated 15.11.2024 served cleanly; no payment made.
                    """, DocumentType.CONTRACT_AGREEMENT, r2Active);

            DraftRunResult run = populateDraft(
                    wsId, "civil_money_recovery_plaint_cpc", CourtFormatProfile.HC_A4,
                    Map.of("principal_sum_claimed", "18,50,000", "defendant_name", "Bharat Infra Contractors Pvt. Ltd.", "place", "New Delhi"),
                    "Include a concise Markdown claim summary table, plead Section 20 CPC territorial jurisdiction at New Delhi, 3-year limitation from 10.09.2024 acknowledgment, valuation at ₹18,50,000/-, and claim agreed 18% p.a. pre-suit, pendente-lite, and future interest plus costs."
            );

            Path pdfPath = MATRIX_DIR.resolve("03_civil_recovery_plaint_HC_A4.pdf");
            Path docxPath = MATRIX_DIR.resolve("03_civil_recovery_plaint_HC_A4.docx");
            byte[] pdfBytes = exportArtifact(wsId, run.draft().draftId(), "pdf", "HC_A4", pdfPath);
            byte[] docxBytes = exportArtifact(wsId, run.draft().draftId(), "docx", "HC_A4", docxPath);

            String docxText = extractDocxText(docxBytes);
            String pdfSorted = extractPdfText(pdfBytes, true);
            String pdfLow = pdfSorted.toLowerCase(Locale.ROOT);
            assertTrue(docxText.contains("₹18,50,000") || docxText.contains("₹"), "DOCX must preserve native ₹ symbol");
            assertTrue(pdfSorted.contains("Rs. 18,50,000") || pdfSorted.contains("Rs."), "PDF must convert ₹ to Rs.");
            assertFalse(pdfSorted.contains("₹"), "PDF must NOT emit unsupported WinAnsi ₹ glyph");
            assertFalse(extractPdfText(pdfBytes, false).contains("|"), "Scenario 3 PDF leaked raw pipe characters");
            assertTrue(pdfSorted.contains("Order VI Rule 15(4)"), "Missing Order VI Rule 15(4) Affidavit");
            assertTrue(pdfSorted.contains("No Parallel Suit Declaration"), "Missing No Parallel Suit Declaration");
            assertTrue(pdfSorted.contains("LIST OF ANNEXURES") && pdfSorted.contains("Annexure P-1"), "Missing Annexure P-1 table");
            assertTrue(pdfLow.contains("pre-suit") && pdfLow.contains("pendente") && pdfLow.contains("cost"),
                    "Civil plaint Prayer must include pre-suit, pendente-lite/future interest, and costs: " + pdfSorted);
            assertTrue(pdfLow.contains("such other or further order"),
                    "Civil plaint Prayer must include residual clause (d): " + pdfSorted);
            assertTrue(run.healthSummary().contains("15A=true"),
                    "Commercial Court plaint must emit Order VI Rule 15A Statement of Truth WARNING: " + run.healthSummary());
            int pages = assertCompactCommonInvariants("03_civil_plaint", run, pdfBytes, pdfSorted, 8);

            return new MatrixRow("03 Civil Recovery Plaint", "civil_money_recovery_plaint_cpc", run.wallMs(), pages,
                    hasStrategyPlan(run.draft()), "checked", verifyTelemetryCounts(run.draft(), 0),
                    run.healthSummary(), "INR->Rs.+O6R15(4)+15A+PreSuit+P-1", pdfPath.toString());
        } finally {
            cleanupWorkspaceAndR2(wsId);
        }
    }

    // ── SCENARIO 4: Written Statement Defense (master_templates.json, Annexure R-1, Defense) ─
    private MatrixRow runScenario4WrittenStatementDefense(boolean r2Active, ListAppender<ILoggingEvent> appender) throws Exception {
        UUID wsId = null;
        try {
            authenticateMatrixUser();
            wsId = createWorkspace(
                    "Rohan Deshmukh v. Meridian Electronics India Pvt. Ltd.",
                    "Meridian Electronics India Pvt. Ltd.",
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    "State Consumer Disputes Redressal Commission, Maharashtra",
                    "CC/88/2025",
                    "Written Version Filing Stage",
                    "Written Statement / Written Version u/s 38 CPA 2019 on behalf of Opposite Party defending commercial HVAC unit complaint alleging ₹12,00,000 defect claim.",
                    "Unit bought for commercial showroom profit, modified by unauthorized third-party technician voiding warranty, inspection log confirms zero manufacturing defect",
                    LegalDomain.CONSUMER
            );

            ingestDoc(wsId, "Service_Inspection_Log_2025.txt", """
                    AUTHORIZED ENGINEER SERVICE & INSPECTION REPORT
                    Opposite Party: Meridian Electronics India Pvt. Ltd., Mumbai.
                    Complainant: Rohan Deshmukh (Prop., Deshmukh Luxury Showrooms).
                    Findings: HVAC Chiller Unit bought for commercial showroom premises was opened and altered by an unauthorized local contractor on 04.12.2024, voiding Clauses 4 and 7 of the Warranty Terms. OEM compressor tests show zero manufacturing defect. Complaint dismissed earlier internally as misuse.
                    """, DocumentType.EVIDENCE_OTHER, r2Active);

            DraftRunResult run = populateDraft(
                    wsId, "written_statement_opposite_party", CourtFormatProfile.HC_A4,
                    Map.of(
                            "complaint_case_number", "CC/88/2025",
                            "complainant_name", "Rohan Deshmukh",
                            "opposite_party_name", "Meridian Electronics India Pvt. Ltd.",
                            "authorized_representative", "Anil Kulkarni, Head of Legal",
                            "place", "Mumbai"
                    ),
                    "Defend Meridian Electronics strictly: plead commercial purpose bar u/s 2(7) CPA 2019, warranty voiding due to unauthorized third-party tampering shown in Annexure R-1, and pray for dismissal with costs."
            );

            Path pdfPath = MATRIX_DIR.resolve("04_written_statement_defense_HC_A4.pdf");
            byte[] pdfBytes = exportArtifact(wsId, run.draft().draftId(), "pdf", "HC_A4", pdfPath);
            String sortedText = extractPdfText(pdfBytes, true);
            String low = sortedText.toLowerCase(Locale.ROOT);

            assertTrue(sortedText.contains("Annexure R-1"), "Written Statement defense must cite Annexure R-1: " + sortedText);
            assertTrue(sortedText.contains("LIST OF ANNEXURES"), "REPLIES_DEFENSE pleading with annexurePrefix R- MUST include LIST OF ANNEXURES");
            assertFalse(sortedText.contains("Annexure P-1"), "Defense reply must NOT use Petitioner Annexure P-1");
            int idxComplainant = sortedText.indexOf("Rohan Deshmukh");
            int idxVersus = sortedText.indexOf("VERSUS");
            int idxOppParty = sortedText.indexOf("Meridian Electronics");
            assertTrue(idxComplainant >= 0 && idxVersus > idxComplainant && idxOppParty > idxVersus,
                    "Cause Title party order must be Complainant ABOVE VERSUS and Opposite Party BELOW VERSUS: " + sortedText);
            assertFalse(low.contains("complaint deserves to be allowed") || low.contains("opposite party admits deficiency"),
                    "Perspective inversion detected in Written Statement defense");
            assertTrue(sortedText.contains("VERIFICATION") && sortedText.contains("Anil Kulkarni"), "Missing Verification / Authorized Rep");
            assertTrue(sortedText.contains("SUPPORTING AFFIDAVIT"), "Missing Supporting Affidavit on WS");
            assertTrue(sortedText.contains("Filed Through:"), "Missing Advocate Enrolment block on WS");
            assertFalse(extractPdfText(pdfBytes, false).contains("|"));
            int pages = assertCompactCommonInvariants("04_written_statement", run, pdfBytes, sortedText, 8);

            return new MatrixRow("04 Consumer WS Defense", "written_statement_opposite_party", run.wallMs(), pages,
                    hasStrategyPlan(run.draft()), "checked", verifyTelemetryCounts(run.draft(), 0),
                    run.healthSummary(), "master_templates+R-1+PartyOrder+Affidavit", pdfPath.toString());
        } finally {
            cleanupWorkspaceAndR2(wsId);
        }
    }

    // ── SCENARIO 5: GST Sec 107 First Appeal (A- Prefix, Limitation + 10% Pre-Deposit) ───────
    private MatrixRow runScenario5GstSec107Appeal(boolean r2Active, ListAppender<ILoggingEvent> appender) throws Exception {
        UUID wsId = null;
        try {
            authenticateMatrixUser();
            wsId = createWorkspace(
                    "Vanguard Precision Components LLP v. Assistant Commissioner of Central Tax",
                    "Vanguard Precision Components LLP",
                    PartyPerspective.CLAIMANT_PETITIONER,
                    "Commissioner of Central Tax (Appeals), Bengaluru",
                    "APL-01/GST/2025",
                    "Statutory First Appeal Stage",
                    "First Appeal under Section 107 CGST Act against Order-in-Original OIO/BLR-EAST/44/2024-25 confirming ITC reversal of ₹12,40,000.",
                    "Genuine tax invoices, e-way bills, bank payments on record; mandatory 10% pre-deposit of ₹1,24,000 paid; appeal within 3 months.",
                    LegalDomain.TAXATION
            );

            ingestDoc(wsId, "Adjudication_Order_OIO_44_2025.txt", """
                    ORDER-IN-ORIGINAL (FORM GST DRC-07) NO. OIO/BLR-EAST/44/2026-27
                    Adjudicating Authority: Assistant Commissioner of Central Tax, Bengaluru East Division.
                    Taxpayer (Appellant): Vanguard Precision Components LLP.
                    Disputed Tax Demand: ₹12,40,000/- (ITC reversal u/s 16(2)(c) CGST Act, 2017).
                    Record Note: Taxpayer produced tax invoices, e-way bills, and bank payment advice for ₹12,40,000/- plus paid mandatory 10% pre-deposit of ₹1,24,000/- via Form GST DRC-03 dated 05.11.2026. Order served on 15.10.2026.
                    """, DocumentType.IMPUGNED_ORDER, r2Active);

            DraftRunResult run = populateDraft(
                    wsId, "tax_gst_sec107_first_appeal", CourtFormatProfile.HC_A4,
                    Map.of(
                            "impugned_order_number", "OIO/BLR-EAST/44/2026-27",
                            "respondent_adjudicating_officer", "Assistant Commissioner of Central Tax, Bengaluru East Division",
                            "disputed_amount", "12,40,000",
                            "place", "Bengaluru"
                    ),
                    "Challenge ITC denial despite genuine invoices, e-way bills, and bank payments; plead order served on 15.10.2026 and timely filing within 3 months u/s 107(1) plus 10% pre-deposit paid via DRC-03 dated 05.11.2026 u/s 107(6) CGST Act."
            );

            Path pdfPath = MATRIX_DIR.resolve("05_gst_sec107_appeal_HC_A4.pdf");
            byte[] pdfBytes = exportArtifact(wsId, run.draft().draftId(), "pdf", "HC_A4", pdfPath);
            String sortedText = extractPdfText(pdfBytes, true);

            assertTrue(sortedText.contains("Annexure A-1"), "GST Appeal must use Annexure A-1: " + sortedText);
            assertTrue(sortedText.contains("107(6)") && sortedText.contains("10%"), "Missing Section 107(6) 10% Pre-Deposit");
            assertTrue(sortedText.contains("107(1)") && (sortedText.toLowerCase(Locale.ROOT).contains("3 months") || sortedText.toLowerCase(Locale.ROOT).contains("three (3) months") || sortedText.toLowerCase(Locale.ROOT).contains("three months")),
                    "Missing Section 107(1) Limitation: " + sortedText);
            assertTrue(sortedText.contains("Non-Filing Declaration"), "Missing Non-Filing Declaration");
            assertTrue(sortedText.contains("Rs."), "GST PDF must render clean Rs. currency");
            assertFalse(sortedText.contains("₹"), "PDF must not leak raw ₹ WinAnsi tofu");
            assertFalse(sortedText.contains("BENGALURU AT BENGALURU"), "Duplicate AT Bengaluru leaked into Cause Title: " + sortedText);
            assertFalse(sortedText.contains("LLP ,"), "Stray space before comma in GST verification: " + sortedText);
            assertFalse(extractPdfText(pdfBytes, false).contains("|"));
            int pages = assertCompactCommonInvariants("05_gst_appeal", run, pdfBytes, sortedText, 8);

            return new MatrixRow("05 GST s.107 Appeal", "tax_gst_sec107_first_appeal", run.wallMs(), pages,
                    hasStrategyPlan(run.draft()), "checked", verifyTelemetryCounts(run.draft(), 0),
                    run.healthSummary(), "A-1+10%PreDep+TimelyLim+Rs.", pdfPath.toString());
        } finally {
            cleanupWorkspaceAndR2(wsId);
        }
    }

    // ── SHARED INFRASTRUCTURE HELPERS ────────────────────────────────────────────────────────
    private UUID createWorkspace(
            String title,
            String clientName,
            PartyPerspective perspective,
            String courtName,
            String caseNumber,
            String stage,
            String narrative,
            String contextNote,
            LegalDomain domain
    ) throws Exception {
        CreateCaseProjectRequest req = new CreateCaseProjectRequest(
                title, clientName, perspective, perspective,
                MatterEntryPath.BULK_RECORD_DUMP, MatterOutputGoal.FRESH_FILING,
                null, courtName, caseNumber, null, stage, narrative, contextNote
        );
        MvcResult res = mockMvc.perform(post("/api/v1.0/workspaces/case-projects")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        LegalWorkspace ws = objectMapper.readValue(res.getResponse().getContentAsString(), LegalWorkspace.class);
        if (domain != null) {
            LegalWorkspace managed = workspaceRepository.findByWorkspaceIdAndClerkUserId(ws.getWorkspaceId(), MATRIX_USER).orElseThrow();
            managed.setPrimaryDomain(domain);
            workspaceRepository.save(managed);
        }
        return ws.getWorkspaceId();
    }

    private void ingestDoc(UUID wsId, String fileName, String bodyText, DocumentType type, boolean r2Active) throws Exception {
        byte[] bytes = bodyText.getBytes(StandardCharsets.UTF_8);
        if (r2Active) {
            PresignedUploadUrlResponse presigned = objectMapper.readValue(
                    mockMvc.perform(post("/api/v1.0/workspaces/" + wsId + "/documents/upload-url")
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(new CreateUploadUrlRequest(fileName, "text/plain", (long) bytes.length, type))))
                            .andExpect(status().isCreated())
                            .andReturn().getResponse().getContentAsString(),
                    PresignedUploadUrlResponse.class
            );
            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpResponse<Void> putResp = http.send(
                    HttpRequest.newBuilder(URI.create(presigned.uploadUrl()))
                            .timeout(Duration.ofSeconds(30))
                            .header("Content-Type", "text/plain")
                            .header("Origin", "http://localhost:5173")
                            .PUT(HttpRequest.BodyPublishers.ofByteArray(bytes))
                            .build(),
                    HttpResponse.BodyHandlers.discarding()
            );
            assertTrue(putResp.statusCode() >= 200 && putResp.statusCode() < 300, "R2 PUT failed: " + putResp.statusCode());
            mockMvc.perform(post("/api/v1.0/workspaces/" + wsId + "/documents/" + presigned.documentId() + "/confirm-upload"))
                    .andExpect(status().isAccepted());
            pollDocReady(wsId, presigned.documentId(), 60_000L);
        } else {
            mockMvc.perform(multipart("/api/v1.0/workspaces/" + wsId + "/documents")
                            .file(new MockMultipartFile("file", fileName, "text/plain", bytes))
                            .param("documentType", type.name()))
                    .andExpect(status().isCreated());
        }
    }

    private void pollDocReady(UUID wsId, UUID docId, long maxWaitMs) throws Exception {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline) {
            List<WorkspaceDocumentDTO> docs = objectMapper.readValue(
                    mockMvc.perform(get("/api/v1.0/workspaces/" + wsId + "/documents"))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString(),
                    new TypeReference<>() {}
            );
            Optional<WorkspaceDocumentDTO> match = docs.stream().filter(d -> docId.equals(d.documentId())).findFirst();
            if (match.isPresent()) {
                IngestionStatus st = match.get().ingestionStatus();
                if (st == IngestionStatus.READY || st == IngestionStatus.READY_WITH_WARNINGS) return;
                if (st == IngestionStatus.FAILED || st == IngestionStatus.FAILED_LOW_QUALITY) {
                    fail("Doc ingestion failed: " + match.get().failureReason());
                }
            }
            Thread.sleep(500L);
        }
        fail("Timed out waiting for READY on " + docId);
    }

    private void pinPrecedent(UUID wsId, List<String> titlesInOrder) {
        for (String q : titlesInOrder) {
            List<PrecedentIndexRecord> hits = precedentIndexRepository.findCandidateMatchesForText(q, 5);
            if (hits != null && !hits.isEmpty()) {
                PrecedentIndexRecord best = hits.stream()
                        .filter(r -> !"OVERRULED".equalsIgnoreCase(r.goodLawStatus()) && !"PER_INCURIAM".equalsIgnoreCase(r.goodLawStatus()))
                        .findFirst().orElse(hits.get(0));
                savedAuthorityRepository.save(new WorkspaceSavedAuthority(wsId, MATRIX_USER, best.authorityId(), best.caseTitle(), best.primaryCitation()));
                return;
            }
        }
    }

    private record DraftRunResult(WorkspaceDraftDTO draft, long wallMs, String healthSummary) {}

    private DraftRunResult populateDraft(
            UUID wsId,
            String templateId,
            CourtFormatProfile profile,
            Map<String, String> overrides,
            String instruction
    ) throws Exception {
        WorkspaceDraftDTO init = objectMapper.readValue(
                mockMvc.perform(post("/api/v1.0/workspaces/" + wsId + "/drafts")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(Map.of(
                                        "templateId", templateId,
                                        "sourceType", DraftSourceType.TEMPLATE.name(),
                                        "courtFormatProfile", profile.name(),
                                        "userProvidedOverrides", overrides
                                ))))
                        .andExpect(status().isCreated())
                        .andReturn().getResponse().getContentAsString(),
                WorkspaceDraftDTO.class
        );

        long t0 = System.currentTimeMillis();
        mockMvc.perform(post("/api/v1.0/workspaces/" + wsId + "/drafts/" + init.draftId() + "/ai-populate-async")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("customLawyerInstruction", instruction))))
                .andExpect(status().isAccepted());

        WorkspaceDraftDTO done = pollDraft(wsId, init.draftId(), 180_000L);
        long wallMs = System.currentTimeMillis() - t0;
        assertEquals(DraftPopulationStatus.COMPLETED, done.populationStatus(), "Terra failed for " + templateId + ": " + done.populationError());

        DraftHealthReportDTO health = objectMapper.readValue(
                mockMvc.perform(get("/api/v1.0/workspaces/" + wsId + "/drafts/" + done.draftId() + "/health"))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                DraftHealthReportDTO.class
        );
        boolean has15A = health.checks() != null && health.checks().stream()
                .anyMatch(c -> "COMMERCIAL_STATEMENT_OF_TRUTH_REQUIRED".equals(c.code()));
        return new DraftRunResult(done, wallMs, health.score() + " (" + health.overallStatus() + ") [15A=" + has15A + "]");
    }

    private WorkspaceDraftDTO pollDraft(UUID wsId, UUID draftId, long maxWaitMs) throws Exception {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline) {
            WorkspaceDraftDTO dto = objectMapper.readValue(
                    mockMvc.perform(get("/api/v1.0/workspaces/" + wsId + "/drafts/" + draftId))
                            .andExpect(status().isOk())
                            .andReturn().getResponse().getContentAsString(),
                    WorkspaceDraftDTO.class
            );
            if (dto.populationStatus() == DraftPopulationStatus.COMPLETED || dto.populationStatus() == DraftPopulationStatus.FAILED) {
                return dto;
            }
            Thread.sleep(1500L);
        }
        fail("Timed out polling draft " + draftId);
        return null;
    }

    private byte[] exportArtifact(UUID wsId, UUID draftId, String format, String profile, Path dest) throws Exception {
        byte[] bytes = mockMvc.perform(get("/api/v1.0/workspaces/" + wsId + "/drafts/" + draftId + "/export/" + format)
                        .param("profile", profile))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        Files.write(dest, bytes);
        assertTrue(bytes.length > 3500, "Exported " + dest + " unexpectedly small: " + bytes.length);
        return bytes;
    }

    private String extractPdfText(byte[] pdfBytes, boolean sortByPos) throws Exception {
        try (PDDocument doc = PDDocument.load(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(sortByPos);
            return stripper.getText(doc).replaceAll("\\s+", " ").trim();
        }
    }

    private String extractDocxText(byte[] docxBytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes))) {
            StringBuilder sb = new StringBuilder();
            for (XWPFParagraph p : doc.getParagraphs()) sb.append(p.getText()).append('\n');
            for (XWPFTable t : doc.getTables()) sb.append(t.getText()).append('\n');
            return sb.toString();
        }
    }

    private void assertAffidavitOnDedicatedPage(byte[] pdfBytes, String label) throws Exception {
        try (PDDocument doc = PDDocument.load(pdfBytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            for (int page = 1; page <= doc.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                String pageTxt = stripper.getText(doc);
                if (pageTxt.contains("I, Fakeer Muhammad")) {
                    assertTrue(pageTxt.contains("AFFIDAVIT"), label + " page " + page + " missing AFFIDAVIT heading with body: " + pageTxt);
                    if (page > 1) {
                        stripper.setStartPage(page - 1);
                        stripper.setEndPage(page - 1);
                        String prev = stripper.getText(doc).trim();
                        assertFalse(prev.endsWith("AFFIDAVIT"), label + " AFFIDAVIT heading orphaned at bottom of page " + (page - 1));
                    }
                    return;
                }
            }
            fail(label + " missing AFFIDAVIT body in PDF");
        }
    }

    private int countGroundsParagraphs(List<com.app.refirm.templates.domain.DocumentBlock> blocks) {
        if (blocks == null) return 0;
        for (var b : blocks) {
            if ("grounds_for_anticipatory_bail".equals(b.aiBlockKey()) && b.resolvedContent() != null) {
                int count = 0;
                for (String line : b.resolvedContent().split("\\R")) {
                    if (line.trim().matches("^\\d+\\.\\s+.*")) count++;
                }
                return count;
            }
        }
        return 0;
    }

    private String hasStrategyPlan(WorkspaceDraftDTO draft) {
        if (draft.verificationReport() != null
                && draft.verificationReport().strategyPlan() != null
                && !draft.verificationReport().strategyPlan().isBlank()) {
            String[] words = draft.verificationReport().strategyPlan().trim().split("\\s+");
            return "Y (" + words.length + "w)";
        }
        return "N (0w)";
    }

    private int assertCompactCommonInvariants(String label, DraftRunResult run, byte[] pdfBytes, String sortedText, int maxPages) throws Exception {
        assertFalse(run.healthSummary().contains("BLOCKED"), label + " clean draft must NOT be BLOCKED: " + run.healthSummary());
        assertFalse(sortedText.contains("__draft_plan"), label + " leaked __draft_plan into PDF");
        assertFalse(sortedText.toLowerCase(Locale.ROOT).contains("two thousand twenty"), label + " spelled out calendar date in words: " + sortedText);
        assertFalse(sortedText.matches(".*\\$[0-9A-Za-z(),.%\\\\-]+\\$.*"), label + " leaked LaTeX math $...$ delimiter into PDF: " + sortedText);
        assertFalse(sortedText.contains("\u2014") || sortedText.contains("\u2018") || sortedText.contains("\u2019")
                        || sortedText.contains("\u201C") || sortedText.contains("\u201D") || sortedText.contains("\uFFFD"),
                label + " contains non-WinAnsi smart punctuation or replacement glyph");
        try (PDDocument pd = PDDocument.load(pdfBytes)) {
            int pages = pd.getNumberOfPages();
            assertTrue(pages <= maxPages, label + " bloated to " + pages + " pages (max " + maxPages + ")");
            PDFTextStripper st = new PDFTextStripper();
            for (int p = 1; p <= pages; p++) {
                st.setStartPage(p);
                st.setEndPage(p);
                String pageTxt = st.getText(pd).replaceAll("\\s+", " ").trim();
                assertFalse("DEPONENT".equalsIgnoreCase(pageTxt) || pageTxt.endsWith("___________________________ DEPONENT") && pageTxt.length() < 50,
                        label + " page " + p + " has orphaned single-word DEPONENT page: " + pageTxt);
            }
            return pages;
        }
    }

    private String verifyTelemetryCounts(WorkspaceDraftDTO draft, int maxUnverifiedAllowed) {
        int cited = (draft.verificationReport() != null && draft.verificationReport().citedAuthorityIds() != null)
                ? draft.verificationReport().citedAuthorityIds().size() : 0;
        int unverified = (draft.verificationReport() != null && draft.verificationReport().unverifiedAuthoritiesFlagged() != null)
                ? draft.verificationReport().unverifiedAuthoritiesFlagged().size() : 0;
        assertTrue(unverified <= maxUnverifiedAllowed,
                "Unexpected unverified citations in " + draft.templateId() + ": "
                        + (draft.verificationReport() != null ? draft.verificationReport().unverifiedAuthoritiesFlagged() : "null"));
        return cited + " / " + unverified;
    }

    private void cleanupWorkspaceAndR2(UUID wsId) {
        if (wsId == null) return;
        try {
            authenticateMatrixUser();
            if (workspaceStoragePort != null && workspaceStoragePort.isConfigured()) {
                for (WorkspaceDraft draft : draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, MATRIX_USER)) {
                    if (draft.getSourceStorageObjectKey() != null && !draft.getSourceStorageObjectKey().isBlank()) {
                        try {
                            workspaceStoragePort.deleteObject(draft.getSourceStorageObjectKey());
                        } catch (Exception ignored) {}
                    }
                }
            }
            orchestratorService.deleteWorkspace(wsId, MATRIX_USER);
        } catch (Exception e) {
            System.err.println("Matrix cleanup warning for " + wsId + ": " + e.getMessage());
        }
    }
}
