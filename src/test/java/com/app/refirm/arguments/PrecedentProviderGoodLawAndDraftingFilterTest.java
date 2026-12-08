package com.app.refirm.arguments;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.WorkspaceUploadedPrecedentProvider;
import com.app.refirm.inspector.domain.PrecedentIndexRecord;
import com.app.refirm.inspector.domain.PrecedentSearchCriteria;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.app.refirm.inspector.service.CorpusPrecedentRegistryService;
import com.app.refirm.inspector.service.PariMateriaCrosswalkService;
import com.app.refirm.triage.domain.DraftingContext;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.domain.IracBrief;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceSavedAuthority;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.repository.WorkspaceSavedAuthorityRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

@DisplayName("Precedent Provider Good-Law Filtering & Drafting Posture Tests")
class PrecedentProviderGoodLawAndDraftingFilterTest {

    private WorkspaceDocumentRepository documentRepository;
    private WorkspaceSavedAuthorityRepository savedAuthorityRepository;
    private PrecedentIndexRepository precedentIndexRepository;
    private CorpusPrecedentRegistryService corpusRegistry;
    private PariMateriaCrosswalkService crosswalkService;
    private WorkspaceUploadedPrecedentProvider provider;

    private UUID workspaceId;
    private String clerkUserId = "adv_user_1";

    @BeforeEach
    void setUp() {
        documentRepository = mock(WorkspaceDocumentRepository.class);
        savedAuthorityRepository = mock(WorkspaceSavedAuthorityRepository.class);
        precedentIndexRepository = mock(PrecedentIndexRepository.class);
        corpusRegistry = mock(CorpusPrecedentRegistryService.class);

        crosswalkService = new PariMateriaCrosswalkService(new ObjectMapper());
        crosswalkService.init();

        provider = new WorkspaceUploadedPrecedentProvider(
                documentRepository,
                corpusRegistry,
                precedentIndexRepository,
                crosswalkService,
                null,
                savedAuthorityRepository
        );

        workspaceId = UUID.randomUUID();
    }

    @Test
    void searchPrecedentsSqlExcludesOverruledAndPerIncuriamWhileKeepingPotentiallyOverruled() {
        NamedParameterJdbcTemplate namedJdbc = mock(NamedParameterJdbcTemplate.class);
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        PrecedentIndexRepository realRepo = new PrecedentIndexRepository(namedJdbc, jdbcTemplate, new ObjectMapper());

        ArgumentCaptor<String> sqlCaptor = ArgumentCaptor.forClass(String.class);
        when(namedJdbc.query(sqlCaptor.capture(), any(SqlParameterSource.class), any(RowMapper.class)))
                .thenReturn(List.of());

        realRepo.searchPrecedents(new PrecedentSearchCriteria(
                List.of("BNSS:483"), "bail principles", "CRIMINAL", null, null, null, 8
        ));

        String sql = sqlCaptor.getValue();
        assertTrue(sql.contains("UPPER(COALESCE(lpi.good_law_status, '')) NOT IN ('OVERRULED', 'PER_INCURIAM')"),
                "Priority 2 SQL WHERE clause must exclude OVERRULED and PER_INCURIAM precedents");
        assertFalse(sql.contains("POTENTIALLY_OVERRULED"),
                "POTENTIALLY_OVERRULED precedents must remain eligible in SQL search so negativeAlerts can surface");
    }

    @Test
    void verifiedPrecedentAuthoritySanitizesAbstainedAndFollowedAndPreservesNullOn5Arg() {
        VerifiedPrecedentAuthority legacy = new VerifiedPrecedentAuthority(
                "auth_legacy", "Legacy Case (2020) 1 SCC 1", List.of(), "Ratio", "VERIFIED_CORPUS"
        );
        assertNull(legacy.goodLawStatus(), "5-arg constructor must preserve null goodLawStatus for equality compatibility");
        assertNull(legacy.priorityTier());

        VerifiedPrecedentAuthority abstained = new VerifiedPrecedentAuthority(
                "auth_1", "Case A", List.of(), "Ratio", "VERIFIED_CORPUS", "ABSTAINED", 2
        );
        VerifiedPrecedentAuthority followed = new VerifiedPrecedentAuthority(
                "auth_2", "Case B", List.of(), "Ratio", "VERIFIED_CORPUS", "FOLLOWED", 2
        );
        VerifiedPrecedentAuthority caution = new VerifiedPrecedentAuthority(
                "auth_3", "Case C", List.of(), "Ratio", "VERIFIED_CORPUS", "POTENTIALLY_OVERRULED", 0
        );

        assertEquals("GOOD_LAW", abstained.goodLawStatus());
        assertEquals("GOOD_LAW", followed.goodLawStatus());
        assertEquals("POTENTIALLY_OVERRULED", caution.goodLawStatus());
        assertEquals(2, abstained.priorityTier());
        assertEquals(0, caution.priorityTier());
    }

    @Test
    void draftingProviderUsesOnlyPostFilterStatutesKeepsAmbiguousPosturePreservesPriority0And1AndSkipsPriority3() {
        LegalWorkspace workspace = new LegalWorkspace();
        workspace.setWorkspaceId(workspaceId);
        workspace.setClerkUserId(clerkUserId);
        workspace.setPrimaryDomain(LegalDomain.CRIMINAL);

        // Polluted raw draftingContext contains foreign Consumer statute -> MUST BE IGNORED
        workspace.setLatestDraftingContext(new DraftingContext(
                "Consumer narrative",
                (com.app.refirm.triage.domain.ExtractedFacts) null,
                List.of(new StatutePin("Consumer Protection Act, 2019", "Section 35", "Foreign statutory text")),
                null,
                null
        ));

        // Priority 0: Pinned OPPOSITE_PARTY + OVERRULED + PER_INCURIAM
        WorkspaceSavedAuthority pinnedValid = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "p0_keep", "Pinned Valid", "(2020) 1 SCC 10");
        WorkspaceSavedAuthority pinnedOverruled = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "p0_overruled", "Pinned Overruled", "(1995) 1 SCC 1");
        WorkspaceSavedAuthority pinnedPerIncuriam = new WorkspaceSavedAuthority(workspaceId, clerkUserId, "p0_incuriam", "Pinned Incuriam", "(1998) 2 SCC 2");
        when(savedAuthorityRepository.findByWorkspaceIdAndClerkUserIdOrderByCreatedAtDesc(workspaceId, clerkUserId))
                .thenReturn(List.of(pinnedValid, pinnedOverruled, pinnedPerIncuriam));

        PrecedentIndexRecord recP0Valid = rec("p0_keep", "Pinned Valid", "OPPOSITE_PARTY_RESPONDENT", "FOLLOWED");
        PrecedentIndexRecord recP0Overruled = rec("p0_overruled", "Pinned Overruled", "BOTH_SIDES", "OVERRULED");
        PrecedentIndexRecord recP0Incuriam = rec("p0_incuriam", "Pinned Incuriam", "BOTH_SIDES", "PER_INCURIAM");
        when(precedentIndexRepository.findByAuthorityIds(anyCollection()))
                .thenReturn(List.of(recP0Valid, recP0Overruled, recP0Incuriam));

        // Priority 1: Uploaded JUDGMENT_PRECEDENT doc (must NEVER be dropped by posture filter)
        WorkspaceDocument uploadedJudgment = new WorkspaceDocument();
        uploadedJudgment.setDocumentId(UUID.randomUUID());
        uploadedJudgment.setWorkspaceId(workspaceId);
        uploadedJudgment.setClerkUserId(clerkUserId);
        uploadedJudgment.setFileName("SC_Bail_Precedent.pdf");
        uploadedJudgment.setDocumentType(DocumentType.JUDGMENT_PRECEDENT);
        uploadedJudgment.setIngestionStatus(IngestionStatus.READY);
        when(documentRepository.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(workspaceId, clerkUserId))
                .thenReturn(List.of(uploadedJudgment));

        // Priority 2: Mix of postures & treatment statuses
        PrecedentIndexRecord p2Moving = rec("p2_moving", "Accused Bail Case", "CLAIMANT_PETITIONER", "ABSTAINED");
        PrecedentIndexRecord p2Defense = rec("p2_defense", "Prosecution Cancellation Case", "OPPOSITE_PARTY_RESPONDENT", "GOOD_LAW");
        PrecedentIndexRecord p2BothCaution = rec("p2_both", "General Constitution Bench", "BOTH_SIDES", "POTENTIALLY_OVERRULED");
        PrecedentIndexRecord p2NullNeutral = rec("p2_neutral", "Neutral Unclassified Case", null, "GOOD_LAW");
        PrecedentIndexRecord p2Overruled = rec("p2_overruled", "Bad Overruled Index", "BOTH_SIDES", "OVERRULED");
        PrecedentIndexRecord p2PerIncuriam = rec("p2_incuriam", "Bad Per Incuriam Index", "CLAIMANT_PETITIONER", "PER_INCURIAM");
        when(precedentIndexRepository.searchPrecedents(any(PrecedentSearchCriteria.class)))
                .thenReturn(List.of(p2Moving, p2Defense, p2BothCaution, p2NullNeutral, p2Overruled, p2PerIncuriam));

        ArgumentCaptor<PrecedentSearchCriteria> criteriaCaptor = ArgumentCaptor.forClass(PrecedentSearchCriteria.class);

        List<VerifiedPrecedentAuthority> movingResults = provider.resolveVerifiedPrecedentsForDrafting(
                workspace,
                LegalDomain.CRIMINAL,
                List.of("Bharatiya Nagarik Suraksha Sanhita, 2023 Section 483"),
                "Regular bail query",
                DraftingFilingPosture.MOVING
        );

        verify(precedentIndexRepository).searchPrecedents(criteriaCaptor.capture());
        List<String> sentTuples = criteriaCaptor.getValue().expandedActSectionTuples();
        assertTrue(sentTuples.stream().anyMatch(t -> t.contains("BNSS:483") || t.contains("CRPC:439")),
                "Must query post-filter BNSS 483 statute");
        assertTrue(sentTuples.stream().noneMatch(t -> t.contains("CPA:35")),
                "Must NEVER re-read raw foreign CPA statute from workspace drafting context");

        List<String> idsMoving = movingResults.stream().map(VerifiedPrecedentAuthority::authorityId).toList();
        assertTrue(idsMoving.contains("p0_keep"), "Priority 0 valid pinned authority preserved regardless of posture");
        assertFalse(idsMoving.contains("p0_overruled"), "Priority 0 OVERRULED excluded");
        assertFalse(idsMoving.contains("p0_incuriam"), "Priority 0 PER_INCURIAM excluded");
        assertTrue(idsMoving.contains(uploadedJudgment.getDocumentId().toString()), "Priority 1 uploaded judgment preserved");
        // M8: supporting_posture is tagged relative to each judgment's nominal appellant, so drafting never hard-drops on it.
        assertTrue(idsMoving.contains("p2_moving"), "CLAIMANT_PETITIONER kept for MOVING");
        assertTrue(idsMoving.contains("p2_defense"), "OPPOSITE_PARTY_RESPONDENT also kept for MOVING (ambiguous tag, no hard drop)");
        assertTrue(idsMoving.contains("p2_both"), "BOTH_SIDES kept for MOVING");
        assertTrue(idsMoving.contains("p2_neutral"), "null supporting_posture treated as neutral and kept");
        assertFalse(idsMoving.contains("p2_overruled"), "OVERRULED dropped defensively");
        assertFalse(idsMoving.contains("p2_incuriam"), "PER_INCURIAM dropped defensively");

        // Verify sanitized statuses & tiers
        VerifiedPrecedentAuthority cautionAuth = movingResults.stream()
                .filter(a -> "p2_both".equals(a.authorityId())).findFirst().orElseThrow();
        assertEquals("POTENTIALLY_OVERRULED", cautionAuth.goodLawStatus());
        assertEquals(2, cautionAuth.priorityTier());

        assertTrue(movingResults.stream().noneMatch(a -> "ABSTAINED".equalsIgnoreCase(a.goodLawStatus())
                || "FOLLOWED".equalsIgnoreCase(a.goodLawStatus())), "ABSTAINED/FOLLOWED must never leak");

        // Drafting ratios omit the misleading [Supports: ...] tag and never print a GOOD_LAW tag
        assertTrue(movingResults.stream().noneMatch(a -> a.ratioSummary().contains("[Supports:")),
                "Drafting ratios must not carry nominal-appellant posture tags");
        VerifiedPrecedentAuthority pinnedKeep = movingResults.stream()
                .filter(a -> "p0_keep".equals(a.authorityId())).findFirst().orElseThrow();
        assertFalse(pinnedKeep.ratioSummary().contains("GOOD_LAW"),
                "Drafting prompt must not label a pinned authority GOOD_LAW (null status also sanitizes to GOOD_LAW)");

        // DEFENSE keeps both ambiguous postures too
        DraftingPrecedentResolution defenseResolution = provider.resolveDraftingPrecedents(
                workspace,
                LegalDomain.CRIMINAL,
                List.of("BNSS:483"),
                "Cancel bail reply",
                DraftingFilingPosture.DEFENSE
        );
        List<String> idsDefense = defenseResolution.authorities().stream().map(VerifiedPrecedentAuthority::authorityId).toList();
        assertTrue(idsDefense.contains("p2_moving"), "CLAIMANT_PETITIONER kept for DEFENSE (ambiguous tag, no hard drop)");
        assertTrue(idsDefense.contains("p2_defense"), "OPPOSITE_PARTY_RESPONDENT kept for DEFENSE");

        // M5: withheld pinned authorities are reported, never dropped silently
        assertTrue(defenseResolution.exclusionAlerts().contains("Excluded OVERRULED pinned authority: Pinned Overruled"));
        assertTrue(defenseResolution.exclusionAlerts().contains("Excluded PER_INCURIAM pinned authority: Pinned Incuriam"));
        assertEquals(2, defenseResolution.exclusionAlerts().size());

        // Priority 3 Corpus fallback must NEVER be called even if DB search returns empty!
        when(precedentIndexRepository.searchPrecedents(any())).thenReturn(List.of());
        provider.resolveVerifiedPrecedentsForDrafting(
                workspace, LegalDomain.CRIMINAL, List.of("BNSS:483"), "Bail", DraftingFilingPosture.MOVING
        );
        verifyNoInteractions(corpusRegistry);
    }

    private PrecedentIndexRecord rec(String id, String title, String posture, String goodLawStatus) {
        return new PrecedentIndexRecord(
                id, "dedup-" + id, "p-" + id, "s-" + id, "ENRICHED",
                title, "SC", "Supreme Court", 10, "2020-01-01", 2020,
                "(2020) 1 SCC 1", List.of(), com.app.refirm.rules.model.LegalDomain.CRIMINAL, List.of(),
                List.of("BNSS:483"), List.of(), List.of(), posture, "ALLOWED",
                "Ratio for " + title, List.of(), List.of(),
                new IracBrief("", List.of(), List.of(), "", ""),
                false, "", "", "v1", 50, 1, 5, goodLawStatus, null
        );
    }
}
