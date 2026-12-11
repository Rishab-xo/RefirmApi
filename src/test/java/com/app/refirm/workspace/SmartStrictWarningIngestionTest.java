package com.app.refirm.workspace;

import com.app.refirm.arguments.service.WorkspaceUploadedPrecedentProvider;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.pipeline.TriagePipelineOrchestrator;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentDTO;
import com.app.refirm.workspace.controller.dto.WorkspaceDocumentSummary;
import com.app.refirm.workspace.domain.*;
import com.app.refirm.workspace.entity.LegalWorkspace;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.entity.WorkspaceDocumentPage;
import com.app.refirm.workspace.ingestion.DocumentOkfIndexer;
import com.app.refirm.workspace.ingestion.DocumentPageExtractor;
import com.app.refirm.workspace.ingestion.OcrProviderUnavailableException;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentPageRepository;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.CaseDocumentOkfRetriever;
import com.app.refirm.workspace.service.DocumentIntegrityPromptFormatter;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.StorageObjectDeleter;
import com.app.refirm.workspace.service.WorkspaceOrchestratorService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.returnsFirstArg;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SmartStrictWarningIngestionTest {

    private final OcrQualityGate qualityGate = new OcrQualityGate(0.10, 5);

    @Test
    @DisplayName("3-tier rule rejects 1-4 non-blank page docs with any illegible page (excluding BLANK_SKIPPED)")
    void shortDocumentZeroToleranceExcludesBlankPages() {
        List<ExtractedPage> pages = List.of(
                readablePage(1, "PLAINT BEFORE THE CIVIL COURT: Claim for recovery of Rs. 5,00,000/- under commercial supply invoice."),
                blankPage(2),
                blankPage(3),
                readablePage(4, "DEFENDANT ACKNOWLEDGED LIABILITY ON 12.08.2025 VIDE EMAIL CONFIRMATION."),
                illegiblePage(5)
        );

        // Total pages = 5, but nonBlankPages = 3 (< 5) -> maxAllowedBadPages = 0 -> FAILED_LOW_QUALITY
        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);

        assertThat(result.passed()).isFalse();
        assertThat(result.recommendedStatus()).isEqualTo(IngestionStatus.FAILED_LOW_QUALITY);
        assertThat(result.illegiblePageNumbers()).containsExactly(5);
        assertThat(result.failureReason()).contains("1 of 3 non-blank page(s) are illegible");
    }

    @Test
    @DisplayName("3-tier rule allows 1 illegible page in 5-19 non-blank page docs as READY_WITH_WARNINGS and rejects 2+")
    void mediumDocumentThresholdAllowsOneAndRejectsTwo() {
        List<ExtractedPage> fivePagesOneBad = List.of(
                readablePage(1, "Commercial Plaint Page 1 detailing supply contract dated 14.01.2024."),
                readablePage(2, "Commercial Plaint Page 2 detailing unpaid Tax Invoice No. 841."),
                illegiblePage(3),
                readablePage(4, "Commercial Plaint Page 4 detailing legal demand notice dated 18.10.2025."),
                readablePage(5, "Commercial Plaint Page 5 prayer for decree of Rs. 19,33,690/-.")
        );

        OcrQualityGate.QualityCheckResult warnResult = qualityGate.evaluate(fivePagesOneBad);
        assertThat(warnResult.passed()).isTrue();
        assertThat(warnResult.recommendedStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(warnResult.illegiblePageNumbers()).containsExactly(3);
        assertThat(warnResult.partialIllegiblePageNumbers()).isEmpty();
        assertThat(warnResult.redactedPageNumbers()).isEmpty();

        List<ExtractedPage> fivePagesTwoBad = new ArrayList<>(fivePagesOneBad);
        fivePagesTwoBad.set(3, illegiblePage(4));

        OcrQualityGate.QualityCheckResult failResult = qualityGate.evaluate(fivePagesTwoBad);
        assertThat(failResult.passed()).isFalse();
        assertThat(failResult.recommendedStatus()).isEqualTo(IngestionStatus.FAILED_LOW_QUALITY);
        assertThat(failResult.illegiblePageNumbers()).containsExactly(3, 4);
    }

    @Test
    @DisplayName("3-tier rule scales at floor(nonBlank * 0.10) for >= 20 non-blank pages")
    void twentyPageDocumentAllowsTwoAndRejectsThree() {
        List<ExtractedPage> twoBad = buildReadablePages(20);
        twoBad.set(4, illegiblePage(5));
        twoBad.set(14, illegiblePage(15));

        OcrQualityGate.QualityCheckResult warnResult = qualityGate.evaluate(twoBad);
        assertThat(warnResult.passed()).isTrue();
        assertThat(warnResult.recommendedStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(warnResult.illegiblePageNumbers()).containsExactly(5, 15);

        List<ExtractedPage> threeBad = new ArrayList<>(twoBad);
        threeBad.set(18, illegiblePage(19));

        OcrQualityGate.QualityCheckResult failResult = qualityGate.evaluate(threeBad);
        assertThat(failResult.passed()).isFalse();
        assertThat(failResult.recommendedStatus()).isEqualTo(IngestionStatus.FAILED_LOW_QUALITY);
        assertThat(failResult.illegiblePageNumbers()).containsExactly(5, 15, 19);
    }

    @Test
    @DisplayName("Inline [ILLEGIBLE] and [REDACTED] spans trigger READY_WITH_WARNINGS while [ILLEGIBLE_SCAN_PAGE_X] stays separate")
    void partialIllegibleAndRedactedTriggerWarningsWithoutCrossContamination() {
        List<ExtractedPage> pages = List.of(
                readablePage(1, "AGREEMENT FOR LEASE executed on 01.10.2025 between Lessor [REDACTED] and Lessee Zenith Cloud."),
                readablePage(2, "Clause 4 payment schedule: Rs. 1,45,000/- monthly rent; signature block [illegible] by witness.")
        );

        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);
        assertThat(result.passed()).isTrue();
        assertThat(result.recommendedStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(result.illegiblePageNumbers()).isEmpty();
        assertThat(result.partialIllegiblePageNumbers()).containsExactly(2);
        assertThat(result.redactedPageNumbers()).containsExactly(1);
    }

    @Test
    @DisplayName("Redacted-only clean scan stays READY with failureReason=null and redactedPageNumbers=[1]")
    void redactedOnlyCleanScanRemainsReadyWithRedactedTelemetry() {
        List<ExtractedPage> pages = List.of(
                readablePage(1, "AMENDED LEASE DEED dated 01.10.2025 between Lessor [REDACTED] and Lessee Zenith Cloud Technologies."),
                readablePage(2, "Clause 5 security deposit Rs. 12,00,000/- refundable upon peaceful handover of Unit 4B.")
        );

        OcrQualityGate.QualityCheckResult result = qualityGate.evaluate(pages);
        assertThat(result.passed()).isTrue();
        assertThat(result.recommendedStatus()).isEqualTo(IngestionStatus.READY);
        assertThat(result.failureReason()).isNull();
        assertThat(result.illegiblePageNumbers()).isEmpty();
        assertThat(result.partialIllegiblePageNumbers()).isEmpty();
        assertThat(result.redactedPageNumbers()).containsExactly(1);
    }

    @Test
    @DisplayName("DocumentIntegrityPromptFormatter has zero-token fast path for clean docs and compact header for flagged docs")
    void documentIntegrityPromptFormatterZeroWasteAndCompactHeader() {
        DocumentIntegrityPromptFormatter formatter = new DocumentIntegrityPromptFormatter();

        WorkspaceDocument cleanDoc = new WorkspaceDocument();
        cleanDoc.setFileName("clean_plaint.pdf");
        cleanDoc.setTotalPages(10);
        cleanDoc.setIngestionStatus(IngestionStatus.READY);
        cleanDoc.setIngestionTelemetry(new DocumentIngestionTelemetry(
                10, 0, 0, 0, 0, "none", 25L, List.of(), 0, false,
                List.of(), List.of(), List.of()
        ));

        assertThat(formatter.formatIntegrityHeader(List.of(cleanDoc))).isEmpty();
        assertThat(formatter.formatIntegrityHeader(List.of())).isEmpty();

        WorkspaceDocument flaggedDoc = new WorkspaceDocument();
        flaggedDoc.setFileName("bundle_scan.pdf");
        flaggedDoc.setTotalPages(20);
        flaggedDoc.setIngestionStatus(IngestionStatus.READY_WITH_WARNINGS);
        flaggedDoc.setIngestionTelemetry(new DocumentIngestionTelemetry(
                10, 10, 0, 2, 1, "gemini-3.5-flash-lite", 1200L,
                List.of("gemini-3.5-flash-lite"), 1, true,
                List.of(8, 12), List.of(4), List.of(10)
        ));

        String header = formatter.formatIntegrityHeader(List.of(cleanDoc, flaggedDoc));
        assertThat(header)
                .startsWith("[EVIDENCE INTEGRITY & OCR WARNINGS]")
                .contains("bundle_scan.pdf (20 pages, READY_WITH_WARNINGS):")
                .contains("Unreadable pages (NOT searchable): [8, 12]")
                .contains("Partial [ILLEGIBLE] ink on pages: [4]")
                .contains("Redacted pages: [10]")
                .contains("Fallback OCR used: true")
                .doesNotContain("clean_plaint.pdf");

        WorkspaceDocument redactedOnlyReady = new WorkspaceDocument();
        redactedOnlyReady.setFileName("lease_redacted.pdf");
        redactedOnlyReady.setTotalPages(2);
        redactedOnlyReady.setIngestionStatus(IngestionStatus.READY);
        redactedOnlyReady.setIngestionTelemetry(new DocumentIngestionTelemetry(
                0, 2, 0, 0, 0, "gemini-4-hydrogen", 500L,
                List.of("gemini-4-hydrogen"), 0, false,
                List.of(), List.of(), List.of(1)
        ));
        String redactedHeader = formatter.formatIntegrityHeader(List.of(redactedOnlyReady));
        assertThat(redactedHeader)
                .contains("lease_redacted.pdf (2 pages, READY): Redacted pages: [1]")
                .doesNotContain("Unreadable pages")
                .doesNotContain("Partial [ILLEGIBLE]")
                .doesNotContain("Fallback OCR used");
    }

    @Test
    @DisplayName("Orchestrator, DTOs, SHA-256 cache, retriever, and JUDGMENT_PRECEDENT guardrail preserve READY_WITH_WARNINGS parity")
    void orchestratorCacheRetrieverAndPrecedentParityForReadyWithWarnings() throws Exception {
        UUID wsId1 = UUID.randomUUID();
        UUID wsId2 = UUID.randomUUID();
        String userId = "advocate_warnings";

        LegalWorkspace ws1 = createWorkspace(wsId1, userId);
        LegalWorkspace ws2 = createWorkspace(wsId2, userId);

        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        TriagePipelineOrchestrator triage = mock(TriagePipelineOrchestrator.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId1, userId)).thenReturn(Optional.of(ws1));
        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId2, userId)).thenReturn(Optional.of(ws2));
        when(wsRepo.save(any())).thenAnswer(returnsFirstArg());

        List<WorkspaceDocument> docStore = Collections.synchronizedList(new ArrayList<>());
        List<WorkspaceDocumentPage> pageStore = Collections.synchronizedList(new ArrayList<>());

        when(docRepo.save(any(WorkspaceDocument.class))).thenAnswer(inv -> {
            WorkspaceDocument d = inv.getArgument(0);
            if (d.getDocumentId() == null) d.setDocumentId(UUID.randomUUID());
            docStore.removeIf(x -> x.getDocumentId().equals(d.getDocumentId()));
            docStore.add(d);
            return d;
        });
        when(docRepo.findFirstByWorkspaceIdAndClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                any(), anyString(), anyString(), anyCollection()))
                .thenAnswer(inv -> {
                    UUID wid = inv.getArgument(0);
                    String uid = inv.getArgument(1);
                    String hash = inv.getArgument(2);
                    Collection<IngestionStatus> st = inv.getArgument(3);
                    return docStore.stream()
                            .filter(d -> wid.equals(d.getWorkspaceId()) && uid.equals(d.getClerkUserId())
                                    && hash.equals(d.getSha256Hash()) && st.contains(d.getIngestionStatus()))
                            .findFirst();
                });
        when(docRepo.findFirstByClerkUserIdAndSha256HashAndIngestionStatusInOrderByCreatedAtDesc(
                anyString(), anyString(), anyCollection()))
                .thenAnswer(inv -> {
                    String uid = inv.getArgument(0);
                    String hash = inv.getArgument(1);
                    Collection<IngestionStatus> st = inv.getArgument(2);
                    return docStore.stream()
                            .filter(d -> uid.equals(d.getClerkUserId())
                                    && hash.equals(d.getSha256Hash()) && st.contains(d.getIngestionStatus()))
                            .findFirst();
                });
        when(docRepo.findByWorkspaceIdAndClerkUserIdAndIncludedInCaseContextTrueOrderByCreatedAtAsc(any(), anyString()))
                .thenAnswer(inv -> {
                    UUID wid = inv.getArgument(0);
                    String uid = inv.getArgument(1);
                    return docStore.stream()
                            .filter(d -> wid.equals(d.getWorkspaceId()) && uid.equals(d.getClerkUserId()) && d.isIncludedInCaseContext())
                            .toList();
                });
        when(pageRepo.saveAll(any())).thenAnswer(inv -> {
            List<WorkspaceDocumentPage> out = new ArrayList<>();
            ((Iterable<WorkspaceDocumentPage>) inv.getArgument(0)).forEach(p -> {
                if (p.getPageId() == null) p.setPageId(UUID.randomUUID());
                out.add(p);
                pageStore.add(p);
            });
            return out;
        });
        when(pageRepo.findByDocumentIdOrderByPageNumberAsc(any())).thenAnswer(inv -> {
            UUID did = inv.getArgument(0);
            return pageStore.stream().filter(p -> did.equals(p.getDocumentId())).toList();
        });
        when(pageRepo.findByDocumentIdAndPageNumberInOrderByPageNumberAsc(any(), anyCollection()))
                .thenAnswer(inv -> {
                    UUID did = inv.getArgument(0);
                    Collection<Integer> nums = inv.getArgument(1);
                    return pageStore.stream()
                            .filter(p -> did.equals(p.getDocumentId()) && nums.contains(p.getPageNumber()))
                            .toList();
                });

        List<ExtractedPage> hybridWarningPages = List.of(
                new ExtractedPage(1, "COMMERCIAL LEASE AGREEMENT [REDACTED] Unit 4B Indiranagar.",
                        ExtractedPage.SOURCE_VISION_LLM, false, 0.08, 1, "gemini-3.5-flash-lite", true),
                new ExtractedPage(2, "RENT SCHEDULE: Rs. 1,45,000/- per month; signature [ILLEGIBLE].",
                        ExtractedPage.SOURCE_VISION_LLM, false, 0.08, 0, "gemini-3.5-flash-lite", true)
        );
        DocumentPageExtractor extractor = (fn, bytes) -> hybridWarningPages;
        DocumentOkfIndexer indexer = (fn, dt, p) -> new DocumentOkfIndexer.IndexingOutput(
                new DocumentOkfManifest(
                        "Amended lease agreement",
                        List.of("Zenith Cloud"),
                        List.of("Rs. 1,45,000/-"),
                        List.of("01.10.2025"),
                        Map.of("lease_rent", List.of(2))
                ),
                new StructuredDocumentSummary(dt, "Lease Deed", "Summary", List.of("Zenith Cloud"), List.of(), List.of(), null),
                dt == DocumentType.JUDGMENT_PRECEDENT ? null : new ExtractedFacts(
                        LegalDomain.TENANCY,
                        List.of(new PartyEntity("Lessor", EntityRole.CONSUMER, null, null)),
                        List.of("Rent default"),
                        145000.0
                ),
                null
        );

        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                extractor, qualityGate, indexer, null, null, null, null, null, null
        );

        byte[] payload = "%PDF-1.4-warning-doc".getBytes();
        WorkspaceDocument doc = orchestrator.ingestDocument(wsId1, userId, "amended_lease.pdf", DocumentType.CONTRACT_AGREEMENT, payload);

        assertThat(doc.getIngestionStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(doc.isIncludedInCaseContext()).isTrue();
        assertThat(doc.getIngestionTelemetry().partialIllegiblePageNumbers()).containsExactly(2);
        assertThat(doc.getIngestionTelemetry().redactedPageNumbers()).containsExactly(1);
        assertThat(doc.getIngestionTelemetry().usedFallbackOcr()).isTrue();

        WorkspaceDocumentDTO dto = WorkspaceDocumentDTO.from(doc, 1);
        WorkspaceDocumentSummary summary = WorkspaceDocumentSummary.fromEntity(doc);
        assertThat(dto.partialIllegiblePageNumbers()).containsExactly(2);
        assertThat(dto.redactedPageNumbers()).containsExactly(1);
        assertThat(dto.usedFallbackOcr()).isTrue();
        assertThat(summary.partialIllegiblePageNumbers()).containsExactly(2);
        assertThat(summary.redactedPageNumbers()).containsExactly(1);
        assertThat(summary.usedFallbackOcr()).isTrue();

        // Retriever finds pinned pages on READY_WITH_WARNINGS docs
        CaseDocumentOkfRetriever retriever = new CaseDocumentOkfRetriever(docRepo, pageRepo);
        List<WorkspaceDocumentPage> retrieved = retriever.retrievePinnedPages(wsId1, userId, "lease_rent 1,45,000");
        assertThat(retrieved).isNotEmpty();

        // Cross-workspace SHA-256 cache hit preserves READY_WITH_WARNINGS at zero AI cost
        DocumentPageExtractor failIfCalled = (fn, b) -> { throw new AssertionError("Should hit cache"); };
        WorkspaceOrchestratorService cacheOrchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), triage,
                failIfCalled, qualityGate, indexer, null, null, null, null, null, null
        );
        WorkspaceDocument cloned = cacheOrchestrator.ingestDocument(wsId2, userId, "amended_lease_copy.pdf", DocumentType.CONTRACT_AGREEMENT, payload);
        assertThat(cloned.getIngestionStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(cloned.getFailureReason()).isEqualTo(doc.getFailureReason());

        // JUDGMENT_PRECEDENT with READY_WITH_WARNINGS still skips CaseFactLedger and is visible in WorkspaceUploadedPrecedentProvider
        byte[] precedentPayload = "%PDF-1.4-precedent-warning".getBytes();
        WorkspaceDocument precedentDoc = orchestrator.ingestDocument(wsId1, userId, "precedent.pdf", DocumentType.JUDGMENT_PRECEDENT, precedentPayload);
        assertThat(precedentDoc.getIngestionStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(ws1.getFactLedger().version()).isEqualTo(1);

        WorkspaceUploadedPrecedentProvider precedentProvider = new WorkspaceUploadedPrecedentProvider(docRepo);
        var verifiedAuthorities = precedentProvider.resolveVerifiedPrecedents(ws1, "lease", List.of(), false);
        assertThat(verifiedAuthorities).hasSize(1);
    }

    @Test
    @DisplayName("Outage guardrail: OcrProviderUnavailableException never degrades to READY_WITH_WARNINGS and persists zero DB rows")
    void upstreamOutageStillThrowsWithoutDbWrites() {
        UUID wsId = UUID.randomUUID();
        LegalWorkspace ws = createWorkspace(wsId, "advocate_outage");
        LegalWorkspaceRepository wsRepo = mock(LegalWorkspaceRepository.class);
        WorkspaceDocumentRepository docRepo = mock(WorkspaceDocumentRepository.class);
        WorkspaceDocumentPageRepository pageRepo = mock(WorkspaceDocumentPageRepository.class);
        StorageObjectDeleter deleter = mock(StorageObjectDeleter.class);

        when(wsRepo.findByWorkspaceIdAndClerkUserId(wsId, "advocate_outage")).thenReturn(Optional.of(ws));
        DocumentPageExtractor outageExtractor = (fn, b) -> {
            throw new OcrProviderUnavailableException(List.of("gemini-4-hydrogen", "gemini-3.5-flash-lite"), 60, "503", null);
        };
        WorkspaceOrchestratorService orchestrator = new WorkspaceOrchestratorService(
                wsRepo, docRepo, pageRepo, new FactReconcilerService(), mock(TriagePipelineOrchestrator.class),
                outageExtractor, qualityGate, mock(DocumentOkfIndexer.class), null, null, null, null, null, deleter
        );

        assertThatThrownBy(() -> orchestrator.ingestDocument(
                wsId, "advocate_outage", "scan.pdf", DocumentType.EVIDENCE_OTHER,
                "%PDF-1.4".getBytes(), "r2://bucket/scan.pdf"))
                .isInstanceOf(OcrProviderUnavailableException.class);

        verify(docRepo, never()).save(any());
        verify(pageRepo, never()).saveAll(any());
        verify(deleter, times(1)).deleteObject("r2://bucket/scan.pdf");
    }

    private static ExtractedPage readablePage(int pageNum, String text) {
        return new ExtractedPage(pageNum, text, ExtractedPage.SOURCE_PDFBOX, false, 0.05, 0);
    }

    private static ExtractedPage blankPage(int pageNum) {
        return new ExtractedPage(pageNum, "[BLANK_PAGE_" + pageNum + "]", ExtractedPage.SOURCE_BLANK_SKIPPED, false, 0.0, 0);
    }

    private static ExtractedPage illegiblePage(int pageNum) {
        return new ExtractedPage(pageNum, "[ILLEGIBLE]", ExtractedPage.SOURCE_ILLEGIBLE, true, 0.08, 0);
    }

    private static List<ExtractedPage> buildReadablePages(int count) {
        List<ExtractedPage> list = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            list.add(readablePage(i, "Commercial Appeal Volume I Page " + i + " certified RA bill agreement details."));
        }
        return list;
    }

    private static LegalWorkspace createWorkspace(UUID wsId, String userId) {
        LegalWorkspace ws = new LegalWorkspace();
        ws.setWorkspaceId(wsId);
        ws.setClerkUserId(userId);
        ws.setMode(WorkspaceMode.CASE_PROJECT);
        ws.setFactLedger(CaseFactLedger.empty());
        ws.setCreatedAt(Instant.now());
        return ws;
    }
}
