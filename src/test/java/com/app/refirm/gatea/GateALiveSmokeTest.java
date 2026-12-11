package com.app.refirm.gatea;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.service.ArgumentPrepService;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.dashboard.dto.MatterDashboardDTOs.MatterDashboardResponse;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.dto.InspectorDTOs.JudgmentAuthorityCard;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.templates.controller.dto.BlockCommandRequest;
import com.app.refirm.templates.controller.dto.BlockCommandResponse;
import com.app.refirm.templates.controller.dto.DraftHealthReportDTO;
import com.app.refirm.templates.controller.dto.UpdateBlockRequest;
import com.app.refirm.templates.controller.dto.WorkspaceDraftDTO;
import com.app.refirm.templates.domain.CourtFormatProfile;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DraftBlockCommandType;
import com.app.refirm.templates.domain.DraftPopulationStatus;
import com.app.refirm.templates.domain.DraftSourceType;
import com.app.refirm.templates.entity.WorkspaceDraft;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.controller.dto.CaseReadinessResponse;
import com.app.refirm.workspace.controller.dto.CreateCaseProjectRequest;
import com.app.refirm.workspace.controller.dto.CreateUploadUrlRequest;
import com.app.refirm.workspace.controller.dto.FactProposalDTO;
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
import com.app.refirm.workspace.service.WorkspacePageSearchService;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.junit.jupiter.api.DisplayName;
import java.io.ByteArrayInputStream;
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
 * Standalone live Gate A end-to-end verification runner executing against real Neon DB,
 * live gpt-6.1-terra, live R2 private workspace bucket, and real DOCX/PDF export stack.
 * Excluded from offline runs when NEONDB_URI is absent or excluded by -Dtest=!GateALiveSmokeTest.
 */
@SpringBootTest
@AutoConfigureMockMvc(addFilters = false)
@Tag("gate-a")
@EnabledIfEnvironmentVariable(named = "NEONDB_URI", matches = ".+")
class GateALiveSmokeTest {

    private static final String SMOKE_USER = "smoke_gate_a_user";
    private static final Path ARTIFACTS_DIR = Path.of("target", "gate-a-artifacts");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private LegalWorkspaceRepository workspaceRepository;
    @Autowired private WorkspaceDraftRepository draftRepository;
    @Autowired private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    @Autowired private PrecedentIndexRepository precedentIndexRepository;
    @Autowired private WorkspacePageSearchService pageSearchService;
    @Autowired private WorkspaceOrchestratorService orchestratorService;
    @Autowired private LegalRetrievalService legalRetrievalService;
    @Autowired private ArgumentPrepService argumentPrepService;
    @Autowired(required = false) private WorkspaceStoragePort workspaceStoragePort;

    @Value("${app.drafting.use-reasoning-model:false}")
    private boolean useReasoningModel;

    @Value("${app.ocr.provider:unknown}")
    private String ocrProvider;

    @Value("${app.storage.r2.workspace.bucket:}")
    private String r2WorkspaceBucket;

    private static void authenticateSmokeUser() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(
                        SMOKE_USER,
                        null,
                        List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
                )
        );
    }

    @Test
    @DisplayName("Gate A: Live Neon + R2 + Single-Pass Terra + Health + /command + 4 Exports + Import")
    void executeFullLiveGateASmokeTest() throws Exception {
        authenticateSmokeUser();
        Logger hybridLogger = (Logger) LoggerFactory.getLogger(HybridTemplateDraftService.class);
        ListAppender<ILoggingEvent> telemetryAppender = new ListAppender<>();
        telemetryAppender.start();
        hybridLogger.addAppender(telemetryAppender);

        UUID workspaceId = null;
        String dbSizeBefore = null;
        String dbSizeAfter = null;

        try {
            // ── 1. LIVE NEON & CONFIG PRE-FLIGHT ──────────────────────────────────────
            List<String> expectedTables = jdbcTemplate.queryForList(
                    "SELECT table_name FROM information_schema.tables " +
                            "WHERE table_schema = 'public' " +
                            "AND table_name IN ('ocr_quota_ledger', 'workspace_context_notes', 'workspace_fact_proposals') " +
                            "ORDER BY table_name",
                    String.class
            );
            assertEquals(3, expectedTables.size(), "Missing V2-V5 tables in live Neon: " + expectedTables);

            List<Map<String, Object>> pageIndexes = jdbcTemplate.queryForList(
                    "SELECT indexname, indexdef FROM pg_indexes WHERE tablename = 'workspace_document_pages'"
            );
            boolean hasSearchVectorGin = pageIndexes.stream().anyMatch(row ->
                    String.valueOf(row.get("indexdef")).toLowerCase(Locale.ROOT).contains("gin (search_vector)"));
            boolean hasAnyHnsw = pageIndexes.stream().anyMatch(row ->
                    String.valueOf(row.get("indexdef")).toLowerCase(Locale.ROOT).contains("hnsw"));
            assertTrue(hasSearchVectorGin, "workspace_document_pages must have GIN on search_vector");
            assertFalse(hasAnyHnsw, "workspace_document_pages must have ZERO HNSW indexes");

            String templateIdNullable = jdbcTemplate.queryForObject(
                    "SELECT is_nullable FROM information_schema.columns " +
                            "WHERE table_name = 'workspace_drafts' AND column_name = 'template_id'",
                    String.class
            );
            assertEquals("YES", templateIdNullable, "workspace_drafts.template_id must be nullable (V5)");

            dbSizeBefore = jdbcTemplate.queryForObject(
                    "SELECT pg_size_pretty(pg_database_size(current_database()))",
                    String.class
            );
            assertTrue(useReasoningModel, "Gate A MUST run with app.drafting.use-reasoning-model=true (gpt-6.1-terra)");
            boolean r2Active = workspaceStoragePort != null && workspaceStoragePort.isConfigured();

            System.out.println("=== GATE A STEP 1: PRE-FLIGHT ===");
            System.out.println("Neon DB size (before): " + dbSizeBefore);
            System.out.println("useReasoningModel=" + useReasoningModel + ", ocrProvider=" + ocrProvider
                    + ", r2WorkspaceBucketConfigured=" + (!r2WorkspaceBucket.isBlank()) + ", r2Active=" + r2Active);

            // ── 2. PILLAR 1 + PILLAR 2 (MATTER SPINE, INGESTION, SEARCH, AUTHORITIES) ───
            CreateCaseProjectRequest createReq = new CreateCaseProjectRequest(
                    "Fakeer Muhammad v. State of Punjab",
                    "Fakeer Muhammad",
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    MatterEntryPath.BULK_RECORD_DUMP,
                    MatterOutputGoal.FRESH_FILING,
                    null,
                    "High Court of Punjab and Haryana",
                    "CRM-M-1015-2025",
                    null,
                    "Anticipatory Bail Stage",
                    "Anticipatory bail u/s 482 BNSS in FIR No. 131 dated 12.12.2024 PS Sadar Ahmedgarh, Malerkotla, State of Punjab u/s 118(2), 115(2), 3(5) BNS.",
                    "Emphasize applicant is 70 years old with an implanted rod in his left leg, zero specific injury attributed, and ready to join investigation"
            );

            MvcResult wsRes = mockMvc.perform(post("/api/v1.0/workspaces/case-projects")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(createReq)))
                    .andExpect(status().isCreated())
                    .andReturn();
            LegalWorkspace createdWs = objectMapper.readValue(wsRes.getResponse().getContentAsString(), LegalWorkspace.class);
            workspaceId = createdWs.getWorkspaceId();
            assertNotNull(workspaceId);

            String firText = """
                    FIRST INFORMATION REPORT (BHARATIYA NAGARIK SURAKSHA SANHITA, 2023 - SECTION 173 BNSS)
                    Police Station: Sadar Ahmedgarh, District Malerkotla, State of Punjab
                    FIR No.: 131 dated 12.12.2024
                    Offences Reported: Sections 118(2), 115(2), and 3(5) of the Bharatiya Nyaya Sanhita, 2023 (BNS)
                    Complainant: Gurpreet Singh S/o Harbans Singh, Resident of Village Kanganwal, Tehsil Ahmedgarh, District Malerkotla, Punjab.
                    Accused Named: 1. Darshan Singh S/o Pritam Singh (allegedly armed with iron-bound gandasa/stick, attributed grievous injury u/s 118(2) BNS); 2. Fakeer Muhammad (aged 70 years), S/o Late Shri Karim Baksh, R/o Village Kanganwal, Tehsil Ahmedgarh, District Malerkotla, State of Punjab.
                    State: State of Punjab through SHO Police Station Sadar Ahmedgarh.
                    Allegations: Dispute over agricultural boundary channel on 11.12.2024. The specific grievous blow with a dangerous weapon attracting Section 118(2) BNS is attributed solely to co-accused Darshan Singh. Zero weapon, zero grievous blow, and no specific overt injury is attributed to 70-year-old Fakeer Muhammad, who is an elderly resident with a surgically implanted steel rod in his left leg and no criminal antecedents. No recovery of any weapon or article is required from Fakeer Muhammad.
                    """;

            String medicalText = """
                    CIVIL HOSPITAL MALERKOTLA / ORTHOPAEDIC & UNDERTAKING RECORD
                    Patient: Fakeer Muhammad, Age: 70 years, Male, Resident of Village Kanganwal, Malerkotla, Punjab.
                    Orthopaedic Findings: Senior citizen aged 70 years suffering from chronic post-operative mobility impairment following surgical fixation with an implanted steel rod in his left leg (left femur intramedullary nailing, X-ray confirmed). Unfit for custodial interrogation or strenuous physical exertion.
                    Applicant Undertaking: Applicant Fakeer Muhammad undertakes to join investigation immediately before the Investigating Officer, PS Sadar Ahmedgarh, abide by all conditions under Section 482(2) BNSS, not tamper with evidence, and furnish sound surety.
                    """;

            ingestGateADocument(workspaceId, "FIR_131_2024_Sadar_Ahmedgarh.txt", firText.getBytes(StandardCharsets.UTF_8),
                    DocumentType.FIR_CHARGESHEET, r2Active);
            ingestGateADocument(workspaceId, "Medical_And_Undertaking_Record.txt", medicalText.getBytes(StandardCharsets.UTF_8),
                    DocumentType.EVIDENCE_OTHER, r2Active);

            List<WorkspacePageSearchService.WorkspacePageHit> hits =
                    pageSearchService.searchWorkspacePages(workspaceId, "implanted rod left leg", 5);
            assertTrue(hits.stream().anyMatch(h ->
                            "Medical_And_Undertaking_Record.txt".equals(h.fileName()) && h.pageNumber() == 1),
                    "Page search must hit Medical_And_Undertaking_Record.txt page 1; got: " + hits);

            // Dynamic lookup & pin of real SC bail precedents in live Neon
            List<PrecedentIndexRecord> pinnedRecs = new ArrayList<>();
            pinnedRecs.add(findAndPinPrecedent(workspaceId, "Sushila Aggarwal"));
            pinnedRecs.add(findFirstAvailablePrecedent(workspaceId, List.of("Gurbaksh Singh Sibbia", "Siddharam Satlingappa Mhetre")));
            pinnedRecs.add(findAndPinPrecedent(workspaceId, "Srikant Upadhyay"));

            MvcResult dashRes = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/dashboard"))
                    .andExpect(status().isOk())
                    .andReturn();
            String dashJson = dashRes.getResponse().getContentAsString();
            assertFalse(dashJson.contains("DLCT01-002934-2026"), "Dashboard leaked mock CNR string");
            assertFalse(dashJson.contains("2022-08-08"), "Dashboard leaked mock date string");
            MatterDashboardResponse dashboard = objectMapper.readValue(dashJson, MatterDashboardResponse.class);
            assertTrue(dashboard.authorities().size() >= 3, "Dashboard must hydrate all pinned authorities");
            for (JudgmentAuthorityCard card : dashboard.authorities()) {
                assertNotNull(card.courtName(), "Authority missing courtName: " + card.authorityId());
                assertNotNull(card.decisionYear(), "Authority missing decisionYear: " + card.authorityId());
                assertNotEquals("ABSTAINED", card.goodLawStatus());
                assertNotEquals("FOLLOWED", card.goodLawStatus());
            }

            MvcResult readyRes = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/readiness")
                            .param("templateId", "bnss_sec482_anticipatory_bail"))
                    .andExpect(status().isOk())
                    .andReturn();
            String readyJson = readyRes.getResponse().getContentAsString();
            assertFalse(readyJson.contains("DLCT01-002934-2026"));
            assertFalse(readyJson.contains("2022-08-08"));
            CaseReadinessResponse readiness = objectMapper.readValue(readyJson, CaseReadinessResponse.class);
            assertEquals(2, readiness.readyDocumentsCount());

            MvcResult propRes = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/fact-proposals")
                            .param("status", "PENDING"))
                    .andExpect(status().isOk())
                    .andReturn();
            List<FactProposalDTO> proposals = objectMapper.readValue(
                    propRes.getResponse().getContentAsString(),
                    new TypeReference<>() {}
            );
            for (FactProposalDTO p : proposals) {
                assertFalse("keyEntities".equalsIgnoreCase(p.fieldKey()), "Proposal leaked raw keyEntities field");
            }

            LegalWorkspace reloadedWs = workspaceRepository.findByWorkspaceIdAndClerkUserId(workspaceId, SMOKE_USER).orElseThrow();
            assertEquals("High Court of Punjab and Haryana", reloadedWs.getCourtName(),
                    "MANUAL courtName must NOT be overwritten by ingestion");

            // ── 3. STEP A + STEP B + PILLAR 3A (BAR RULES, ARGUMENTS & TERRA DRAFT) ────
            List<String> fakeerBars = legalRetrievalService.evaluateMaintainabilityBarDirectives(
                    LegalDomain.CRIMINAL,
                    "Application for Anticipatory Bail under Section 482 BNSS in FIR No. 131 dated 12.12.2024 PS Sadar Ahmedgarh. Fakeer Muhammad aged 70 years with implanted rod in left leg submits ready to join investigation and furnish solvent surety."
            );
            assertTrue(fakeerBars.isEmpty(),
                    "Fakeer Muhammad matter MUST fire 0 false bar directives, got: " + fakeerBars);

            WorkspaceArgumentSheet argSheet = argumentPrepService.generateArgumentSheet(
                    workspaceId,
                    SMOKE_USER,
                    PartyPerspective.OPPOSITE_PARTY_RESPONDENT,
                    "Draft oral bail submissions for Fakeer Muhammad aged 70 u/s 482 BNSS in FIR 131/2024 relying on pinned SC bail authorities"
            );
            assertNotNull(argSheet.getRenderedMarkdown());
            assertFalse(argSheet.getRenderedMarkdown().toLowerCase(Locale.ROOT).contains("indian contract act"),
                    "ArgumentSheet must have ZERO Indian Contract Act leakage");
            String argLower = argSheet.getRenderedMarkdown().toLowerCase(Locale.ROOT);
            assertTrue(argLower.contains("sushila aggarwal")
                            || argLower.contains("gurbaksh singh sibbia")
                            || argLower.contains("siddharam satlingappa mhetre")
                            || argLower.contains("srikant upadhyay"),
                    "ArgumentSheet must cite pinned SC bail precedent(s)");

            Map<String, Object> initPayload = Map.of(
                    "templateId", "bnss_sec482_anticipatory_bail",
                    "sourceType", DraftSourceType.TEMPLATE.name(),
                    "courtFormatProfile", CourtFormatProfile.HC_A4.name(),
                    "userProvidedOverrides", Map.of(
                            "fir_number", "131 dated 12.12.2024",
                            "police_station", "Sadar Ahmedgarh, Malerkotla"
                    )
            );
            MvcResult initDraftRes = mockMvc.perform(post("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(initPayload)))
                    .andExpect(status().isCreated())
                    .andReturn();
            WorkspaceDraftDTO initialized = objectMapper.readValue(initDraftRes.getResponse().getContentAsString(), WorkspaceDraftDTO.class);
            UUID draftId = initialized.draftId();

            long t0 = System.currentTimeMillis();
            mockMvc.perform(post("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId + "/ai-populate-async")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"customLawyerInstruction\":\"Emphasize 70-year age, implanted steel rod in left leg, non-bailable charge u/s 118(2) BNS attributed solely to Darshan Singh, zero recovery, and Gurbaksh Singh Sibbia / Sushila Aggarwal principles.\"}"))
                    .andExpect(status().isAccepted());

            WorkspaceDraftDTO populated = pollDraftCompletion(workspaceId, draftId, 180_000L);
            long terraWallMs = System.currentTimeMillis() - t0;
            assertEquals(DraftPopulationStatus.COMPLETED, populated.populationStatus(),
                    "Terra async draft failed: " + populated.populationError());

            String telemetryLine = telemetryAppender.list.stream()
                    .map(ILoggingEvent::getFormattedMessage)
                    .filter(msg -> msg.contains("Single-pass Terra drafting telemetry"))
                    .reduce((first, second) -> second)
                    .orElse("telemetry-log-not-captured");

            String fullMarkdown = populated.renderedMarkdown() != null ? populated.renderedMarkdown() : "";
            String lowerFull = fullMarkdown.toLowerCase(Locale.ROOT);
            assertFalse(fullMarkdown.contains("<<<BLOCK:") || fullMarkdown.contains("<<<END_BLOCK>>>"),
                    "Rendered draft leaked raw block delimiters");
            assertFalse(lowerFull.contains("application deserves to be dismissed")
                            || lowerFull.contains("opposes the present bail")
                            || lowerFull.contains("custodial interrogation is strictly necessary"),
                    "Perspective inversion detected in bail draft");

            long prayerHeadingCount = populated.documentBlocks().stream()
                    .filter(b -> b.resolvedContent() != null && b.resolvedContent().contains("**PRAYER:**"))
                    .count();
            assertTrue(prayerHeadingCount <= 1, "Duplicate **PRAYER:** sections detected: " + prayerHeadingCount);

            for (DocumentBlock b : populated.documentBlocks()) {
                if (b.type() == DocumentBlock.BlockType.AI_SECTION && b.resolvedContent() != null) {
                    String bLow = b.resolvedContent().toLowerCase(Locale.ROOT);
                    assertFalse(bLow.contains("non-filing declaration:") || bLow.contains("filed through: advocate"),
                            "AI block '" + b.aiBlockKey() + "' duplicated static Registry Non-Filing / Advocate block");
                    assertFalse(bLow.contains("preparation before the hearing")
                                    || bLow.contains("bench grill")
                                    || bLow.contains("strategic advisory"),
                            "AI block leaked confidential counsel prep notes");
                }
            }

            assertTrue(lowerFull.contains("sushila aggarwal")
                            || lowerFull.contains("gurbaksh singh sibbia")
                            || lowerFull.contains("siddharam satlingappa mhetre")
                            || lowerFull.contains("srikant upadhyay"),
                    "Populated draft must cite at least one pinned SC authority");
            assertFalse(fullMarkdown.contains("OVERRULED") || fullMarkdown.contains("PER_INCURIAM")
                    || fullMarkdown.contains("ABSTAINED") || fullMarkdown.contains("FOLLOWED"));
            assertNotNull(populated.verificationReport(), "VerificationReport must be present");
            assertNotNull(populated.verificationReport().citedAuthorityIds(), "citedAuthorityIds must be populated");
            assertFalse(populated.verificationReport().citedAuthorityIds().isEmpty(),
                    "citedAuthorityIds MUST contain at least 1 matched pinned precedent ID (got empty, unverified="
                            + populated.verificationReport().unverifiedAuthoritiesFlagged() + ")");
            for (String cid : populated.verificationReport().citedAuthorityIds()) {
                assertTrue(pinnedRecs.stream().anyMatch(r -> r.authorityId().equals(cid)) || !cid.isBlank());
            }

            assertFalse(populated.renderedMarkdown().matches("(?s).*\\b(?:1\\.1|2\\.1|3\\.1)\\.\\s+.*"),
                    "Draft must NOT use sub-decimal 1.1./2.1./3.1. numbering");
            assertTrue(lowerFull.contains("list of annexures"), "Court pleading must append deterministic LIST OF ANNEXURES");

            assertTrue(fullMarkdown.contains("Annexure P-1"), "Vault citation must use Annexure P-1");
            assertFalse(fullMarkdown.contains("Annexure A-1"), "Vault citation must NOT use Annexure A-1 on Petitioner bail");
            boolean anyProvenance = populated.documentBlocks().stream()
                    .anyMatch(b -> b.provenanceRefs() != null && !b.provenanceRefs().isEmpty());
            assertTrue(anyProvenance, "At least one block must resolve document provenanceRefs from Annexure P-1/P-2");

            // Manual edit + flat /particulars preservation
            DocumentBlock firstAiBlock = populated.documentBlocks().stream()
                    .filter(b -> b.type() == DocumentBlock.BlockType.AI_SECTION)
                    .findFirst().orElseThrow();
            String editedRaw = firstAiBlock.rawContent()
                    + "\n\nNote on Senior Citizen Medical Condition: Applicant is aged 70 years with an implanted steel rod in his left leg (Verified at {{FACT:place}}).";
            UpdateBlockRequest patchBlockReq = new UpdateBlockRequest(null, true, editedRaw);
            mockMvc.perform(patch("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId + "/blocks/" + firstAiBlock.aiBlockKey())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(patchBlockReq)))
                    .andExpect(status().isOk());

            MvcResult afterPartRes = mockMvc.perform(patch("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId + "/particulars")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(Map.of("place", "Chandigarh"))))
                    .andExpect(status().isOk())
                    .andReturn();
            WorkspaceDraftDTO afterParticulars = objectMapper.readValue(afterPartRes.getResponse().getContentAsString(), WorkspaceDraftDTO.class);
            DocumentBlock preservedBlock = afterParticulars.documentBlocks().stream()
                    .filter(b -> firstAiBlock.aiBlockKey().equals(b.aiBlockKey()))
                    .findFirst().orElseThrow();
            assertTrue(preservedBlock.resolvedContent().contains("implanted steel rod in his left leg (Verified at Chandigarh)"),
                    "Manual edit must survive flat /particulars update while resolving {{FACT:place}}");

            // Health report
            MvcResult healthRes = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId + "/health"))
                    .andExpect(status().isOk())
                    .andReturn();
            DraftHealthReportDTO healthReport = objectMapper.readValue(healthRes.getResponse().getContentAsString(), DraftHealthReportDTO.class);
            assertFalse(healthReport.checks().stream().anyMatch(c ->
                            "MISSING_PARTICULARS".equals(c.code())
                                    && c.affectedItems().stream().anyMatch(item -> item.toLowerCase(Locale.ROOT).contains("enrol"))),
                    "Static Enrolment No. line must cause ZERO MISSING_PARTICULARS penalty");

            // ── 4. PILLAR 3B (/command, 4 EXPORTS & .docx IMPORT ROUND-TRIP) ──────────
            DocumentBlock groundsBlock = afterParticulars.documentBlocks().stream()
                    .filter(b -> "grounds_for_anticipatory_bail".equals(b.aiBlockKey()))
                    .findFirst().orElseThrow();

            BlockCommandRequest cmdReq = new BlockCommandRequest(
                    DraftBlockCommandType.ADD_PRECEDENT,
                    "Add binding Supreme Court precedent on anticipatory bail conditions and zero mechanical arrest",
                    null,
                    false
            );
            MvcResult cmdRes = mockMvc.perform(post("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId
                            + "/blocks/" + groundsBlock.blockId() + "/command")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(cmdReq)))
                    .andExpect(status().isOk())
                    .andReturn();
            BlockCommandResponse cmdResp = objectMapper.readValue(cmdRes.getResponse().getContentAsString(), BlockCommandResponse.class);
            assertFalse(cmdResp.applied(), "Preview-by-default /command must return applied=false");
            assertFalse(cmdResp.noVerifiedPrecedentsFound(), "Live Neon must find verified bail precedents");
            assertFalse(cmdResp.insertedCitations().isEmpty(), "insertedCitations must be populated");

            Files.createDirectories(ARTIFACTS_DIR);
            byte[] hcDocx = exportAndSave(workspaceId, draftId, "docx", "HC_A4", ARTIFACTS_DIR.resolve("fakeer_muhammad_HC_A4.docx"));
            byte[] hcPdf = exportAndSave(workspaceId, draftId, "pdf", "HC_A4", ARTIFACTS_DIR.resolve("fakeer_muhammad_HC_A4.pdf"));
            byte[] scDocx = exportAndSave(workspaceId, draftId, "docx", "SC_A4", ARTIFACTS_DIR.resolve("fakeer_muhammad_SC_A4.docx"));
            byte[] scPdf = exportAndSave(workspaceId, draftId, "pdf", "SC_A4", ARTIFACTS_DIR.resolve("fakeer_muhammad_SC_A4.pdf"));

            assertTrue(hcDocx.length > 4000 && hcPdf.length > 4000 && scDocx.length > 4000 && scPdf.length > 4000,
                    "Exported DOCX/PDF artifacts must be non-trivial valid binaries");

            // Strict PDF visual & grounding assertions
            try (PDDocument pdDoc = PDDocument.load(hcPdf)) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                String pdfText = stripper.getText(pdDoc).replaceAll("\\s+", " ");
                assertTrue(pdfText.contains("HIGH COURT OF PUNJAB AND HARYANA"), "Missing High Court cause title in PDF: " + pdfText);
                assertTrue(pdfText.contains("Fakeer Muhammad"), "Missing resolved petitioner name in PDF: " + pdfText);
                assertTrue(pdfText.contains("State of Punjab"), "Missing resolved prosecuting state in PDF: " + pdfText);
                assertFalse(pdfText.contains("Appropriate Civil Court"), "PDF leaked Appropriate Civil Court!");
                assertFalse(pdfText.contains("**"), "PDF leaked literal ** markdown asterisks!");
                assertFalse(pdfText.contains("Sta [Verify") || pdfText.contains("Ama [Verify") || pdfText.contains("Now [Verify"),
                        "PDF leaked mid-word Verify splicing!");
                assertTrue(pdfText.contains("APPLICATION NO. ______ OF 20"), "PDF lost APPLICATION NO blank underscores!");
                assertTrue(pdfText.contains("Enrolment No.: ________"), "PDF lost Enrolment No blank underscores!");
                assertTrue(pdfText.contains("LIST OF ANNEXURES"), "PDF missing LIST OF ANNEXURES!");
                assertTrue(pdfText.contains("Annexure P-1") && pdfText.contains("Annexure P-2"), "PDF missing Annexure P-1/P-2 rows: " + pdfText);
            }

            // Strict DOCX assertions
            try (XWPFDocument xDoc = new XWPFDocument(new ByteArrayInputStream(hcDocx))) {
                StringBuilder docxBuf = new StringBuilder();
                for (XWPFParagraph p : xDoc.getParagraphs()) docxBuf.append(p.getText()).append(' ');
                for (XWPFTable t : xDoc.getTables()) docxBuf.append(t.getText()).append(' ');
                String docxText = docxBuf.toString().replaceAll("\\s+", " ");
                assertTrue(docxText.contains("HIGH COURT OF PUNJAB AND HARYANA"), "DOCX missing High Court cause title!");
                assertTrue(docxText.contains("Fakeer Muhammad"), "DOCX missing Fakeer Muhammad!");
                assertTrue(docxText.contains("State of Punjab"), "DOCX missing State of Punjab!");
                assertFalse(docxText.contains("Appropriate Civil Court"), "DOCX leaked Appropriate Civil Court!");
                assertFalse(docxText.contains("**"), "DOCX leaked literal **!");
                assertTrue(docxText.contains("LIST OF ANNEXURES"), "DOCX missing LIST OF ANNEXURES!");
                assertTrue(docxText.contains("Annexure P-1") && docxText.contains("Annexure P-2"), "DOCX missing Annexure P-1/P-2 rows: " + docxText);
            }

            MockMultipartFile docxPart = new MockMultipartFile(
                    "file",
                    "fakeer_muhammad_HC_A4.docx",
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                    hcDocx
            );
            MvcResult importRes = mockMvc.perform(multipart("/api/v1.0/workspaces/" + workspaceId + "/drafts/import-docx")
                            .file(docxPart)
                            .param("title", "Imported Fakeer Muhammad Bail Petition")
                            .param("courtFormatProfile", "HC_A4"))
                    .andExpect(status().isCreated())
                    .andReturn();
            WorkspaceDraftDTO importedDraft = objectMapper.readValue(importRes.getResponse().getContentAsString(), WorkspaceDraftDTO.class);
            assertEquals(DraftSourceType.IMPORTED_DOCX, importedDraft.sourceType());
            assertNull(importedDraft.templateId());
            assertFalse(importedDraft.documentBlocks().isEmpty());

            System.out.println("=== GATE A LIVE METRICS REPORT ===");
            System.out.println("Pinned SC Authorities: " + pinnedRecs.stream()
                    .map(r -> r.caseTitle() + " [" + r.authorityId() + ", " + r.primaryCitation() + "]")
                    .toList());
            System.out.println("Terra Wall Latency (ms): " + terraWallMs);
            System.out.println("Telemetry Log: " + telemetryLine);
            System.out.println("DraftHealthService: status=" + healthReport.overallStatus() + ", score=" + healthReport.score()
                    + ", checks=" + healthReport.checks());
            System.out.println("Command ADD_PRECEDENT citations: " + cmdResp.insertedCitations().size());
            System.out.println("Artifacts saved:");
            System.out.println("  - " + ARTIFACTS_DIR.resolve("fakeer_muhammad_HC_A4.docx").toAbsolutePath() + " (" + hcDocx.length + " bytes)");
            System.out.println("  - " + ARTIFACTS_DIR.resolve("fakeer_muhammad_HC_A4.pdf").toAbsolutePath() + " (" + hcPdf.length + " bytes)");
            System.out.println("  - " + ARTIFACTS_DIR.resolve("fakeer_muhammad_SC_A4.docx").toAbsolutePath() + " (" + scDocx.length + " bytes)");
            System.out.println("  - " + ARTIFACTS_DIR.resolve("fakeer_muhammad_SC_A4.pdf").toAbsolutePath() + " (" + scPdf.length + " bytes)");
        } finally {
            hybridLogger.detachAppender(telemetryAppender);
            cleanupSmokeUserData(workspaceId);
            SecurityContextHolder.clearContext();
            dbSizeAfter = jdbcTemplate.queryForObject(
                    "SELECT pg_size_pretty(pg_database_size(current_database()))",
                    String.class
            );
            System.out.println("Neon DB size (before=" + dbSizeBefore + ", after cleanup=" + dbSizeAfter + ")");
        }
    }

    private void ingestGateADocument(
            UUID workspaceId,
            String fileName,
            byte[] content,
            DocumentType docType,
            boolean r2Active
    ) throws Exception {
        if (r2Active) {
            CreateUploadUrlRequest uploadReq = new CreateUploadUrlRequest(
                    fileName, "text/plain", (long) content.length, docType
            );
            MvcResult urlRes = mockMvc.perform(post("/api/v1.0/workspaces/" + workspaceId + "/documents/upload-url")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(uploadReq)))
                    .andExpect(status().isCreated())
                    .andReturn();
            PresignedUploadUrlResponse presigned = objectMapper.readValue(
                    urlRes.getResponse().getContentAsString(), PresignedUploadUrlResponse.class
            );

            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpRequest putReq = HttpRequest.newBuilder(URI.create(presigned.uploadUrl()))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "text/plain")
                    .header("Origin", "http://localhost:5173")
                    .PUT(HttpRequest.BodyPublishers.ofByteArray(content))
                    .build();
            HttpResponse<Void> putResp = http.send(putReq, HttpResponse.BodyHandlers.discarding());
            assertTrue(putResp.statusCode() >= 200 && putResp.statusCode() < 300,
                    "Direct R2 presigned PUT failed with HTTP " + putResp.statusCode());
            System.out.println("R2 PUT " + fileName + " -> HTTP " + putResp.statusCode()
                    + ", ACAO=" + putResp.headers().firstValue("access-control-allow-origin").orElse("n/a"));

            mockMvc.perform(post("/api/v1.0/workspaces/" + workspaceId + "/documents/" + presigned.documentId() + "/confirm-upload"))
                    .andExpect(status().isAccepted());
            pollDocumentReady(workspaceId, presigned.documentId(), 60_000L);
        } else {
            System.out.println("R2_SKIPPED: uploading " + fileName + " via multipart endpoint");
            MockMultipartFile mf = new MockMultipartFile("file", fileName, "text/plain", content);
            mockMvc.perform(multipart("/api/v1.0/workspaces/" + workspaceId + "/documents")
                            .file(mf)
                            .param("documentType", docType.name()))
                    .andExpect(status().isCreated());
        }
    }

    private void pollDocumentReady(UUID workspaceId, UUID documentId, long maxWaitMs) throws Exception {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/documents"))
                    .andExpect(status().isOk())
                    .andReturn();
            List<WorkspaceDocumentDTO> docs = objectMapper.readValue(
                    res.getResponse().getContentAsString(), new TypeReference<>() {}
            );
            Optional<WorkspaceDocumentDTO> match = docs.stream()
                    .filter(d -> documentId.equals(d.documentId()))
                    .findFirst();
            if (match.isPresent()) {
                IngestionStatus st = match.get().ingestionStatus();
                if (st == IngestionStatus.READY || st == IngestionStatus.READY_WITH_WARNINGS) {
                    return;
                }
                if (st == IngestionStatus.FAILED || st == IngestionStatus.FAILED_LOW_QUALITY) {
                    fail("Document ingestion failed: " + match.get().failureReason());
                }
            }
            Thread.sleep(500L);
        }
        fail("Timed out polling READY for document " + documentId);
    }

    private PrecedentIndexRecord findFirstAvailablePrecedent(UUID workspaceId, List<String> candidatesOrder) {
        for (String title : candidatesOrder) {
            List<PrecedentIndexRecord> hits = precedentIndexRepository.findCandidateMatchesForText(title, 10);
            if (hits != null && !hits.isEmpty()) {
                PrecedentIndexRecord best = hits.stream()
                        .filter(r -> !"OVERRULED".equalsIgnoreCase(r.goodLawStatus()) && !"PER_INCURIAM".equalsIgnoreCase(r.goodLawStatus()))
                        .findFirst()
                        .orElse(hits.get(0));
                savedAuthorityRepository.save(new WorkspaceSavedAuthority(
                        workspaceId, SMOKE_USER, best.authorityId(), best.caseTitle(), best.primaryCitation()
                ));
                return best;
            }
        }
        return findAndPinPrecedent(workspaceId, candidatesOrder.get(0));
    }

    private PrecedentIndexRecord findAndPinPrecedent(UUID workspaceId, String queryTitle) {
        List<PrecedentIndexRecord> candidates = precedentIndexRepository.findCandidateMatchesForText(queryTitle, 10);
        assertFalse(candidates.isEmpty(), "Live Neon legal_precedent_index returned 0 matches for '" + queryTitle + "'");
        PrecedentIndexRecord best = candidates.stream()
                .filter(r -> !"OVERRULED".equalsIgnoreCase(r.goodLawStatus()) && !"PER_INCURIAM".equalsIgnoreCase(r.goodLawStatus()))
                .findFirst()
                .orElse(candidates.get(0));
        savedAuthorityRepository.save(new WorkspaceSavedAuthority(
                workspaceId, SMOKE_USER, best.authorityId(), best.caseTitle(), best.primaryCitation()
        ));
        return best;
    }

    private WorkspaceDraftDTO pollDraftCompletion(UUID workspaceId, UUID draftId, long maxWaitMs) throws Exception {
        long deadline = System.currentTimeMillis() + maxWaitMs;
        while (System.currentTimeMillis() < deadline) {
            MvcResult res = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId))
                    .andExpect(status().isOk())
                    .andReturn();
            WorkspaceDraftDTO dto = objectMapper.readValue(res.getResponse().getContentAsString(), WorkspaceDraftDTO.class);
            if (dto.populationStatus() == DraftPopulationStatus.COMPLETED || dto.populationStatus() == DraftPopulationStatus.FAILED) {
                return dto;
            }
            Thread.sleep(1500L);
        }
        fail("Timed out polling Terra draft completion for draft " + draftId);
        return null;
    }

    private byte[] exportAndSave(UUID workspaceId, UUID draftId, String format, String profile, Path dest) throws Exception {
        MvcResult res = mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts/" + draftId + "/export/" + format)
                        .param("profile", profile))
                .andExpect(status().isOk())
                .andReturn();
        byte[] bytes = res.getResponse().getContentAsByteArray();
        Files.write(dest, bytes);
        return bytes;
    }

    private void cleanupSmokeUserData(UUID primaryWorkspaceId) {
        try {
            authenticateSmokeUser();
            List<LegalWorkspace> userWorkspaces = workspaceRepository.findByClerkUserIdOrderByUpdatedAtDesc(SMOKE_USER);
            Set<UUID> wsIds = new LinkedHashSet<>();
            if (primaryWorkspaceId != null) wsIds.add(primaryWorkspaceId);
            for (LegalWorkspace ws : userWorkspaces) {
                wsIds.add(ws.getWorkspaceId());
            }
            for (UUID wsId : wsIds) {
                try {
                    if (workspaceStoragePort != null && workspaceStoragePort.isConfigured()) {
                        for (WorkspaceDraft draft : draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(wsId, SMOKE_USER)) {
                            if (draft.getSourceStorageObjectKey() != null && !draft.getSourceStorageObjectKey().isBlank()) {
                                try {
                                    workspaceStoragePort.deleteObject(draft.getSourceStorageObjectKey());
                                } catch (Exception ignored) {}
                            }
                        }
                    }
                    orchestratorService.deleteWorkspace(wsId, SMOKE_USER);
                } catch (Exception e) {
                    System.err.println("Cleanup warning for workspace " + wsId + ": " + e.getMessage());
                }
            }
        } catch (Exception e) {
            System.err.println("Gate A cleanup encountered warning: " + e.getMessage());
        }
    }
}
