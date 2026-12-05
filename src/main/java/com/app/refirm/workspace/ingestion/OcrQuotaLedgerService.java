package com.app.refirm.workspace.ingestion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;

/**
 * Atomic PostgreSQL quota ledger guarding monthly external OCR usage (e.g. Google Document AI
 * free/budget page ceiling) via single-statement {@code INSERT ... ON CONFLICT DO UPDATE}
 * conditional increments and failure refunds.
 */
@Service
public class OcrQuotaLedgerService {

    private static final Logger log = LoggerFactory.getLogger(OcrQuotaLedgerService.class);
    private static final int RESERVE_UP_TO_MAX_ATTEMPTS = 5;

    private final NamedParameterJdbcTemplate namedJdbcTemplate;
    private final int monthlyPageCap;
    private final Clock clock;

    @Autowired
    public OcrQuotaLedgerService(
            @Autowired(required = false) NamedParameterJdbcTemplate namedJdbcTemplate,
            @Value("${app.ocr.docai.monthly-page-cap:950}") int monthlyPageCap
    ) {
        this(namedJdbcTemplate, monthlyPageCap, Clock.systemUTC());
    }

    public OcrQuotaLedgerService(NamedParameterJdbcTemplate namedJdbcTemplate, int monthlyPageCap, Clock clock) {
        this.namedJdbcTemplate = namedJdbcTemplate;
        this.monthlyPageCap = Math.max(0, monthlyPageCap);
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public int getMonthlyPageCap() {
        return monthlyPageCap;
    }

    public String currentYearMonth() {
        return YearMonth.now(clock).toString();
    }

    public boolean tryReservePages(String provider, int delta) {
        return tryReservePages(currentYearMonth(), provider, delta, monthlyPageCap);
    }

    public boolean tryReservePages(String yearMonth, String provider, int delta, int cap) {
        if (delta <= 0 || cap <= 0 || delta > cap) {
            return false;
        }
        String effectiveProvider = normalizeProvider(provider);
        if (namedJdbcTemplate == null) {
            log.debug("NamedParameterJdbcTemplate unavailable; skipping persistent quota check for {}", effectiveProvider);
            return true;
        }

        String sql = """
                INSERT INTO ocr_quota_ledger (year_month, provider, pages_used, updated_at)
                VALUES (:ym, :provider, :delta, NOW())
                ON CONFLICT (year_month, provider) DO UPDATE
                SET pages_used = ocr_quota_ledger.pages_used + EXCLUDED.pages_used,
                    updated_at = NOW()
                WHERE ocr_quota_ledger.pages_used + EXCLUDED.pages_used <= :cap
                RETURNING pages_used
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ym", yearMonth)
                .addValue("provider", effectiveProvider)
                .addValue("delta", delta)
                .addValue("cap", cap);

        List<Integer> updated = namedJdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getInt(1));
        return !updated.isEmpty();
    }

    /**
     * Atomically reserves up to {@code desiredPages} under the configured monthly cap so
     * multi-page documents near the cap can complete partially rather than fail outright.
     */
    public int reserveUpTo(String provider, int desiredPages) {
        return reserveUpTo(currentYearMonth(), provider, desiredPages, monthlyPageCap);
    }

    public int reserveUpTo(String yearMonth, String provider, int desiredPages, int cap) {
        if (desiredPages <= 0 || cap <= 0) {
            return 0;
        }
        if (namedJdbcTemplate == null) {
            return Math.min(desiredPages, cap);
        }

        String effectiveProvider = normalizeProvider(provider);
        int candidate = Math.min(desiredPages, cap);
        if (tryReservePages(yearMonth, effectiveProvider, candidate, cap)) {
            return candidate;
        }

        for (int attempt = 0; attempt < RESERVE_UP_TO_MAX_ATTEMPTS; attempt++) {
            int used = getPagesUsed(yearMonth, effectiveProvider);
            int remaining = Math.min(desiredPages, Math.max(0, cap - used));
            if (remaining <= 0) {
                return 0;
            }
            if (tryReservePages(yearMonth, effectiveProvider, remaining, cap)) {
                return remaining;
            }
        }
        return 0;
    }

    public void refundPages(String provider, int delta) {
        refundPages(currentYearMonth(), provider, delta);
    }

    public void refundPages(String yearMonth, String provider, int delta) {
        if (delta <= 0 || namedJdbcTemplate == null) {
            return;
        }
        String effectiveProvider = normalizeProvider(provider);
        String sql = """
                UPDATE ocr_quota_ledger
                SET pages_used = GREATEST(0, pages_used - :delta),
                    updated_at = NOW()
                WHERE year_month = :ym AND provider = :provider
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ym", yearMonth)
                .addValue("provider", effectiveProvider)
                .addValue("delta", delta);
        namedJdbcTemplate.update(sql, params);
    }

    public int getPagesUsed(String yearMonth, String provider) {
        if (namedJdbcTemplate == null) {
            return 0;
        }
        String sql = "SELECT pages_used FROM ocr_quota_ledger WHERE year_month = :ym AND provider = :provider";
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("ym", yearMonth)
                .addValue("provider", normalizeProvider(provider));
        List<Integer> rows = namedJdbcTemplate.query(sql, params, (rs, rowNum) -> rs.getInt(1));
        return rows.isEmpty() ? 0 : Math.max(0, rows.get(0));
    }

    private String normalizeProvider(String provider) {
        return (provider != null && !provider.isBlank()) ? provider.trim().toLowerCase() : "unknown";
    }
}
