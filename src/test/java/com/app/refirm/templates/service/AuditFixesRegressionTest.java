package com.app.refirm.templates.service;

import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.arguments.service.AuthorityFirewallSanitizer;
import com.app.refirm.core.service.LegalRetrievalService;
import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Draft audit fixes: plan leak, bar keywords, INR parsing, firewall, annexure index")
class AuditFixesRegressionTest {

    @Test
    @DisplayName("P0#1: __draft_plan (closed or unclosed) is stripped before single-block refine fallback")
    void draftPlanIsStrippedFromRefineOutput() {
        String closed = "<<<BLOCK:__draft_plan>>>\n- Case Theory: weak on custody\n<<<END_BLOCK>>>\n1. The Applicant is innocent.";
        String stripped = HybridTemplateDraftService.stripDraftPlanBlock(closed);
        assertFalse(stripped.contains("Case Theory"));
        assertTrue(stripped.contains("The Applicant is innocent."));

        String unclosedBeforeBlock = "<<<BLOCK:__draft_plan>>>\n- Anticipated Objections: delay\n<<<BLOCK:grounds>>>\nA. Ground.\n<<<END_BLOCK>>>";
        String s2 = HybridTemplateDraftService.stripDraftPlanBlock(unclosedBeforeBlock);
        assertFalse(s2.contains("Anticipated Objections"));
        assertTrue(s2.contains("<<<BLOCK:grounds>>>"));

        String planOnlyUnclosed = "<<<BLOCK:__draft_plan>>>\n- Case Theory: concede limitation";
        assertTrue(HybridTemplateDraftService.stripDraftPlanBlock(planOnlyUnclosed).isBlank(),
                "Plan-only output must leave nothing usable, so refine refuses it");
    }

    @Test
    @DisplayName("P0#2: bar keywords match whole tokens only")
    void barKeywordsUseTokenBoundaries() {
        assertFalse(LegalRetrievalService.containsBarKeyword("complaint under section 138 of the ni act", "section 13"));
        assertTrue(LegalRetrievalService.containsBarKeyword("notice under section 13(2) of sarfaesi", "section 13"));
        assertFalse(LegalRetrievalService.containsBarKeyword("maintenance under section 144 bnss", "section 14"));
        assertTrue(LegalRetrievalService.containsBarKeyword("petition under section 14(1) hma", "section 14"));
        assertFalse(LegalRetrievalService.containsBarKeyword("the respondent and the inspector", "sp"));
        assertFalse(LegalRetrievalService.containsBarKeyword("the principal sum of rs. 5 lakh", "principal debtor"));
        assertTrue(LegalRetrievalService.containsBarKeyword("liability of the principal debtor", "principal debtor"));
    }

    @Test
    @DisplayName("P0#4: INR parser handles Rs./INR/₹ prefixes and lakh/crore multipliers")
    void parsesIndianRupeeAmounts() {
        assertEquals(1_850_000L, DraftHealthService.parseRupeeAmount("Rs. 18,50,000"));
        assertEquals(1_850_000L, DraftHealthService.parseRupeeAmount("Rs.18,50,000/-"));
        assertEquals(25_000_000L, DraftHealthService.parseRupeeAmount("2.5 crore"));
        assertEquals(5_000_000L, DraftHealthService.parseRupeeAmount("INR 50 lakh"));
        assertEquals(120_000_000L, DraftHealthService.parseRupeeAmount("₹12 Cr."));
        assertNull(DraftHealthService.parseRupeeAmount("Rupees Eighteen Lakh"));
        assertNull(DraftHealthService.parseRupeeAmount("  "));
    }

    @Test
    @DisplayName("P1#2: lowercase prose like 'landlord vs tenant' is not treated as a case citation")
    void lowercaseProseIsNotBadgedAsAuthority() {
        AuthorityFirewallSanitizer sanitizer = new AuthorityFirewallSanitizer();
        AuthorityFirewallSanitizer.FirewallAuditResult result = sanitizer.auditAndSanitizeMarkdown(
                "1. The dispute is landlord vs tenant over arrears of rent.", List.of(), List.of(), List.of());
        assertFalse(result.cleanedText().contains(AuthorityFirewallSanitizer.BADGE_VERIFY_REPORTED));
        assertTrue(result.unverifiedAuthoritiesFlagged().stream().noneMatch(s -> s.toLowerCase().contains("landlord")));
    }

    @Test
    @DisplayName("P1#3: swapped-party citation does not verify against the allowed authority")
    void swappedPartyCitationIsRejected() {
        String allowed = "Union of India v. Raghubir Singh";
        assertTrue(AuthorityFirewallSanitizer.matchesAllowedAuthority("as held in Union of India v. Raghubir Singh", allowed));
        assertFalse(AuthorityFirewallSanitizer.matchesAllowedAuthority("Raghubir Singh v. Union of India", allowed));
    }

    @Test
    @DisplayName("P1#4: regenerating refreshes the annexure index even though the heading block exists")
    void annexureIndexRefreshesOnRegenerate() {
        TemplateRegistryService registry = new TemplateRegistryService(new ObjectMapper());
        registry.loadTemplates();
        TemplateManifest manifest = registry.findTemplate("civil_money_recovery_plaint_cpc").orElseThrow();

        List<DocumentBlock> blocks = new ArrayList<>();
        HybridTemplateDraftService.appendAnnexuresIndexIfApplicable(blocks, manifest, List.of(doc("Loan_Agreement.pdf")));
        assertEquals(1, indexRows(blocks).size());

        HybridTemplateDraftService.appendAnnexuresIndexIfApplicable(blocks, manifest,
                List.of(doc("Loan_Agreement.pdf"), doc("Legal_Notice.pdf")));
        assertEquals(2, indexRows(blocks).size(), "Index must be rebuilt with the new document list");
        assertEquals(2, blocks.size(), "No duplicate heading/index blocks");
    }

    private static WorkspaceDocument doc(String name) {
        WorkspaceDocument d = new WorkspaceDocument();
        d.setFileName(name);
        d.setTotalPages(2);
        return d;
    }

    @SuppressWarnings("unchecked")
    private static List<?> indexRows(List<DocumentBlock> blocks) {
        DocumentBlock index = blocks.stream().filter(b -> "blk_annexures_index".equals(b.blockId())).findFirst().orElseThrow();
        Map<String, Object> meta = (Map<String, Object>) (Map<?, ?>) index.meta();
        return (List<?>) meta.get("rows");
    }
}
