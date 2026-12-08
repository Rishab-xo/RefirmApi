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
}
