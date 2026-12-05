package com.app.refirm.workspace;

import com.app.refirm.workspace.domain.ExtractedPage;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.ingestion.OcrQualityGate;
import com.app.refirm.workspace.ingestion.OcrQuotaLedgerService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OcrQuotaLedgerServiceTest {

    @Test
    @DisplayName("Atomic quota reservation enforces monthly cap under concurrent threads and supports refund floor at 0")
    @SuppressWarnings("unchecked")
    void concurrentReservationsNeverExceedCapAndRefundWorks() throws Exception {
        AtomicInteger dbPagesUsed = new AtomicInteger(900);
        NamedParameterJdbcTemplate jdbc = mock(NamedParameterJdbcTemplate.class);

        when(jdbc.query(anyString(), any(MapSqlParameterSource.class), any(RowMapper.class)))
                .thenAnswer(inv -> {
                    String sql = inv.getArgument(0, String.class);
                    MapSqlParameterSource params = inv.getArgument(1, MapSqlParameterSource.class);
                    if (sql.contains("SELECT pages_used")) {
                        return List.of(dbPagesUsed.get());
                    }
                    int delta = (int) params.getValue("delta");
                    int cap = (int) params.getValue("cap");
                    while (true) {
                        int cur = dbPagesUsed.get();
                        if (cur + delta > cap) {
                            return List.of();
                        }
                        if (dbPagesUsed.compareAndSet(cur, cur + delta)) {
                            return List.of(cur + delta);
                        }
                    }
                });

        when(jdbc.update(anyString(), any(MapSqlParameterSource.class)))
                .thenAnswer(inv -> {
                    MapSqlParameterSource params = inv.getArgument(1, MapSqlParameterSource.class);
                    int delta = (int) params.getValue("delta");
                    dbPagesUsed.updateAndGet(cur -> Math.max(0, cur - delta));
                    return 1;
                });

        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"), ZoneOffset.UTC);
        OcrQuotaLedgerService service = new OcrQuotaLedgerService(jdbc, 950, fixedClock);

        int threads = 12;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);
        AtomicInteger totalGranted = new AtomicInteger(0);

        for (int i = 0; i < threads; i++) {
            pool.submit(() -> {
                try {
                    startLatch.await();
                    if (service.tryReservePages("google-docai", 10)) {
                        totalGranted.addAndGet(10);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        startLatch.countDown();
        doneLatch.await();
        pool.shutdownNow();

        assertThat(totalGranted.get()).isEqualTo(50);
        assertThat(dbPagesUsed.get()).isEqualTo(950);

        // Refund frees quota and floors safely at 0
        service.refundPages("google-docai", 20);
        assertThat(dbPagesUsed.get()).isEqualTo(930);

        int partial = service.reserveUpTo("google-docai", 50);
        assertThat(partial).isEqualTo(20);
        assertThat(dbPagesUsed.get()).isEqualTo(950);

        service.refundPages("google-docai", 5000);
        assertThat(dbPagesUsed.get()).isZero();
    }

    @Test
    @DisplayName("Mid-doc OCR quota exhaustion preserves completed digital and OCR pages with READY_WITH_WARNINGS")
    void midDocumentQuotaExhaustionPreservesCompletedPages() {
        OcrQualityGate gate = new OcrQualityGate();
        List<ExtractedPage> pages = List.of(
                new ExtractedPage(1, "IN THE HIGH COURT OF JUDICATURE\nNotice dated 12.01.2025 under Section 138 NI Act.", ExtractedPage.SOURCE_PDFBOX, false),
                new ExtractedPage(2, "Cheque dishonour memo issued by HDFC Bank for INR 2,50,000/- on 18.01.2025.", ExtractedPage.SOURCE_DOCAI_OCR, false),
                new ExtractedPage(3, "[OCR_QUOTA_EXCEEDED_PAGE_3]", ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED, true),
                new ExtractedPage(4, "[OCR_QUOTA_EXCEEDED_PAGE_4]", ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED, true)
        );

        OcrQualityGate.QualityCheckResult result = gate.evaluate(pages);

        assertThat(result.passed()).isTrue();
        assertThat(result.recommendedStatus()).isEqualTo(IngestionStatus.READY_WITH_WARNINGS);
        assertThat(result.failureReason()).contains("quota limit reached");
        assertThat(result.sanitizedPages()).hasSize(4);
        assertThat(result.sanitizedPages().get(0).illegible()).isFalse();
        assertThat(result.sanitizedPages().get(1).illegible()).isFalse();
        assertThat(result.sanitizedPages().get(2).illegible()).isTrue();
        assertThat(result.sanitizedPages().get(2).extractionSource()).isEqualTo(ExtractedPage.SOURCE_OCR_QUOTA_SKIPPED);
    }
}
