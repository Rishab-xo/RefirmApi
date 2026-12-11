package com.app.refirm.templates;

import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.TemplateAiBlockSpec;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.domain.TemplateParticular;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.TemplateFactResolver;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateRenderer;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.triage.domain.LegalDomain;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Step 3.2 Automated Corpus Integrity Gate: 13-Domain Coverage, Bijectivity & 2026 Statutory Compliance")
class TemplateCorpusIntegrityTest {

    private TemplateRegistryService registryService;
    private TemplateRenderer renderer;

    private static final List<LegalDomain> ACTIVE_13_DOMAINS = List.of(
            LegalDomain.BANKING,
            LegalDomain.CIVIL_PROPERTY,
            LegalDomain.CONSTITUTIONAL,
            LegalDomain.CONSUMER,
            LegalDomain.CORPORATE,
            LegalDomain.CRIMINAL,
            LegalDomain.CYBER,
            LegalDomain.EMPLOYMENT,
            LegalDomain.ENVIRONMENTAL,
            LegalDomain.FAMILY,
            LegalDomain.IP,
            LegalDomain.TAXATION,
            LegalDomain.TENANCY
    );

    private static final List<String> BANNED_LEGACY_STRINGS = List.of(
            "Companies Act, 1956",
            "Consumer Protection Act, 1986",
            "District Consumer Forum",
            "Evidence Act, 1872",
            "65B",
            "Urban Land (Ceiling",
            "Idea Cellular",
            "ABC Bank"
    );

    private static final Pattern LEGACY_YEAR_PATTERN = Pattern.compile("of 19\\d\\d", Pattern.CASE_INSENSITIVE);
    private static final Pattern FACT_TOKEN_PATTERN = Pattern.compile("\\{\\{FACT:([^}]+)\\}\\}");
    private static final Pattern AI_BLOCK_TOKEN_PATTERN = Pattern.compile("\\{\\{AI_BLOCK:([^}]+)\\}\\}");

    @BeforeEach
    void setUp() {
        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();
        renderer = new TemplateRenderer();
    }

    @Test
    @DisplayName("Gate 1: Total template count >= 40 and all 13 substantive domains have >= 3 templates")
    void testTotalTemplateCountAnd13DomainCoverage() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();
        assertNotNull(allTemplates, "Registry templates list should not be null");
        assertTrue(allTemplates.size() >= 40,
                () -> "Expected >= 40 templates in registry, found: " + allTemplates.size());

        Map<LegalDomain, Long> domainCounts = allTemplates.stream()
                .collect(Collectors.groupingBy(TemplateManifest::primaryDomain, Collectors.counting()));

        for (LegalDomain domain : ACTIVE_13_DOMAINS) {
            long count = domainCounts.getOrDefault(domain, 0L);
            assertTrue(count >= 3,
                    () -> "Substantive legal domain " + domain.name() + " must have >= 3 templates, but found: " + count);
        }
    }

    @Test
    @DisplayName("Gate 2: Bijective 1-to-1 placeholder integrity across skeleton and manifest for all templates")
    void testBijectivePlaceholderIntegrityAcrossAllTemplates() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();

        for (TemplateManifest manifest : allTemplates) {
            String tid = manifest.templateId();
            String skeleton = manifest.skeletonMarkdown();
            assertNotNull(skeleton, () -> "Template " + tid + " must have non-null skeletonMarkdown");
            assertFalse(skeleton.isBlank(), () -> "Template " + tid + " must have non-blank skeletonMarkdown");

            // 1. Verify FACT placeholders
            Set<String> skeletonFactKeys = new HashSet<>();
            Matcher factMatcher = FACT_TOKEN_PATTERN.matcher(skeleton);
            while (factMatcher.find()) {
                skeletonFactKeys.add(factMatcher.group(1));
            }

            Set<String> manifestFactKeys = manifest.particulars().stream()
                    .map(TemplateParticular::key)
                    .collect(Collectors.toSet());

            Set<String> missingInManifest = new HashSet<>(skeletonFactKeys);
            missingInManifest.removeAll(manifestFactKeys);
            assertTrue(missingInManifest.isEmpty(),
                    () -> "Template " + tid + " has {{FACT:...}} tokens in skeleton not declared in manifest particulars: " + missingInManifest);

            Set<String> unusedInSkeleton = new HashSet<>(manifestFactKeys);
            unusedInSkeleton.removeAll(skeletonFactKeys);
            assertTrue(unusedInSkeleton.isEmpty(),
                    () -> "Template " + tid + " has particulars declared in manifest that never appear in skeleton: " + unusedInSkeleton);

            // 2. Verify AI_BLOCK placeholders
            Set<String> skeletonAiKeys = new HashSet<>();
            Matcher aiMatcher = AI_BLOCK_TOKEN_PATTERN.matcher(skeleton);
            while (aiMatcher.find()) {
                skeletonAiKeys.add(aiMatcher.group(1));
            }

            Set<String> manifestAiKeys = manifest.aiBlocks().stream()
                    .map(TemplateAiBlockSpec::blockKey)
                    .collect(Collectors.toSet());

            Set<String> missingAiInManifest = new HashSet<>(skeletonAiKeys);
            missingAiInManifest.removeAll(manifestAiKeys);
            assertTrue(missingAiInManifest.isEmpty(),
                    () -> "Template " + tid + " has {{AI_BLOCK:...}} tokens in skeleton not declared in manifest aiBlocks: " + missingAiInManifest);

            Set<String> unusedAiInSkeleton = new HashSet<>(manifestAiKeys);
            unusedAiInSkeleton.removeAll(skeletonAiKeys);
            assertTrue(unusedAiInSkeleton.isEmpty(),
                    () -> "Template " + tid + " has aiBlocks declared in manifest that never appear in skeleton: " + unusedAiInSkeleton);
        }
    }

    @Test
    @DisplayName("Gate 3: All particulars across all templates must strictly use supported ledger source keys")
    void testSupportedLedgerSourceKeysAcrossAllTemplates() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();

        for (TemplateManifest manifest : allTemplates) {
            String tid = manifest.templateId();
            for (TemplateParticular particular : manifest.particulars()) {
                String sourceKey = particular.ledgerSourceKey();
                assertNotNull(sourceKey, () -> "Template " + tid + " particular '" + particular.key() + "' has null ledgerSourceKey");
                assertTrue(TemplateFactResolver.SUPPORTED_LEDGER_KEYS.contains(sourceKey),
                        () -> "Template " + tid + " particular '" + particular.key() + "' uses unsupported ledgerSourceKey: '" + sourceKey + "'");
            }
        }
    }

    @Test
    @DisplayName("Gate 4: Zero repealed statutes, legacy forums, or hardcoded legacy strings")
    void testZeroRepealedStatutesOrLegacyHardcoding() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();

        for (TemplateManifest manifest : allTemplates) {
            String tid = manifest.templateId();
            String skeleton = manifest.skeletonMarkdown() != null ? manifest.skeletonMarkdown() : "";
            String legalBasis = manifest.legalBasis() != null ? manifest.legalBasis() : "";
            String whenToUse = manifest.whenToUse() != null ? manifest.whenToUse() : "";

            String combined = (skeleton + " " + legalBasis + " " + whenToUse).toLowerCase();

            for (String banned : BANNED_LEGACY_STRINGS) {
                assertFalse(combined.contains(banned.toLowerCase()),
                        () -> "Template " + tid + " contains banned legacy string: '" + banned + "'");
            }

            Matcher legacyYearMatcher = LEGACY_YEAR_PATTERN.matcher(combined);
            assertFalse(legacyYearMatcher.find(),
                    () -> "Template " + tid + " contains legacy 20th century year pattern 'of 19..'");
        }
    }

    @Test
    @DisplayName("Gate 5: Zero-token render produces no raw {{FACT:...}} or {{AI_BLOCK:...}} curly braces")
    void testZeroTokenRenderProducesNoRawCurlyBraces() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();

        for (TemplateManifest manifest : allTemplates) {
            String tid = manifest.templateId();
            TemplateRenderer.RenderResult result = renderer.render(manifest, Map.of(), Map.of());
            assertNotNull(result, () -> "Template " + tid + " rendering result must not be null");

            String rendered = result.renderedMarkdown();
            assertNotNull(rendered, () -> "Template " + tid + " renderedMarkdown must not be null");

            assertFalse(rendered.contains("{{FACT:"),
                    () -> "Template " + tid + " rendered text leaked raw {{FACT: token after zero-token render: " + rendered);
            assertFalse(rendered.contains("{{AI_BLOCK:"),
                    () -> "Template " + tid + " rendered text leaked raw {{AI_BLOCK: token after zero-token render: " + rendered);
        }
    }

    @Test
    @DisplayName("Gate 6: No duplicate Prayer blocks and no double 'IN THE COURT OF {{FACT:' headers")
    void testNoDuplicatePrayersOrDoubleCourtHeaders() {
        Pattern staticPrayerHeading = Pattern.compile("(?m)^\\s*\\*\\*(PRAYER|RELIEFS SOUGHT):\\*\\*");
        Pattern prayerAiSection = Pattern.compile("\\{\\{AI_BLOCK:[^}]*(prayer|relief|bail_prayer|interim_protection)[^}]*\\}\\}", Pattern.CASE_INSENSITIVE);
        Pattern duplicateParaHeading = Pattern.compile("(?im)^\\s*(?:###\\s*|\\d+\\.\\s*\\*\\*)[^\\n]*PRAYER[^\\n]*[\\r\\n]+\\s*\\{\\{AI_BLOCK:");

        for (TemplateManifest manifest : registryService.getAllTemplates()) {
            String tid = manifest.templateId();
            String skeleton = manifest.skeletonMarkdown();

            boolean hasStaticPrayer = staticPrayerHeading.matcher(skeleton).find();
            boolean hasPrayerAi = prayerAiSection.matcher(skeleton).find() || duplicateParaHeading.matcher(skeleton).find();
            assertFalse(hasStaticPrayer && hasPrayerAi,
                    () -> "Template " + tid + " has BOTH an AI prayer section/block and a hardcoded **PRAYER:**/**RELIEFS SOUGHT:** section");

            assertFalse(skeleton.contains("IN THE COURT OF {{"),
                    () -> "Template " + tid + " must use BEFORE THE HON'BLE {{FACT:...}} to avoid 'IN THE COURT OF Court of...' duplication");
            assertFalse(skeleton.contains("IN THE COURT OF HON'BLE {{"),
                    () -> "Template " + tid + " must use BEFORE THE HON'BLE {{FACT:...}} to avoid 'IN THE COURT OF Court of...' duplication");
            assertFalse(skeleton.contains("IN THE HIGH COURT OF {{"),
                    () -> "Template " + tid + " must use BEFORE THE HON'BLE {{FACT:...}} to avoid 'IN THE HIGH COURT OF High Court of...' duplication");
        }
    }

    @Test
    @DisplayName("Gate 7: Real-life legal cleanliness (statutory ingredients, no hardcoded 2026/amounts/para ranges, valid UTF-8)")
    void testRealLifeLegalCleanlinessAcrossCorpus() {
        List<String> staleVerificationPhrases = List.of(
                "paragraphs 1 to 3",
                "paragraphs 1 to 4",
                "paragraphs 1 to 5",
                "paragraphs 1 to v",
                "paragraphs i to vi"
        );
        Pattern hardcodedCaseYear = Pattern.compile("NO\\.\\s*_+\\s+OF\\s+2026", Pattern.CASE_INSENSITIVE);

        for (TemplateManifest manifest : registryService.getAllTemplates()) {
            String tid = manifest.templateId();
            String skeleton = manifest.skeletonMarkdown();
            String skeletonLower = skeleton.toLowerCase(Locale.ROOT);

            assertNotNull(manifest.mandatoryStatutoryIngredients(),
                    () -> "Template " + tid + " mandatoryStatutoryIngredients must not be null");
            assertTrue(manifest.mandatoryStatutoryIngredients().size() >= 3,
                    () -> "Template " + tid + " must declare at least 3 mandatoryStatutoryIngredients");

            assertFalse(hardcodedCaseYear.matcher(skeleton).find(),
                    () -> "Template " + tid + " hardcodes 'OF 2026' in case number instead of 'OF 20____'");

            for (String phrase : staleVerificationPhrases) {
                assertFalse(skeletonLower.contains(phrase),
                        () -> "Template " + tid + " verification hardcodes fixed range '" + phrase + "' instead of 'the foregoing paragraphs'");
            }

            assertFalse(skeleton.contains("₹1,00,000/-"),
                    () -> "Template " + tid + " hardcodes arbitrary ₹1,00,000/- claim in skeleton");
            assertFalse(skeleton.contains("₹50,000/-"),
                    () -> "Template " + tid + " hardcodes arbitrary ₹50,000/- litigation cost in skeleton");

            String combined = skeleton + " " + manifest.title() + " " + manifest.legalBasis();
            assertFalse(combined.contains("\uFFFD") || combined.contains("â‚"),
                    () -> "Template " + tid + " contains mojibake / encoding corruption");
        }
    }

    @Test
    @DisplayName("Gate 8: Respondent/Accused templates using perspectiveClient.name must not pair it with oppositeParties.primary")
    void testNoSelfVsSelfPartyMappingOnOppositePartyTemplates() {
        for (TemplateManifest manifest : registryService.getAllTemplates()) {
            if (manifest.targetPerspective() != com.app.refirm.workspace.domain.PartyPerspective.OPPOSITE_PARTY_RESPONDENT) {
                continue;
            }
            Set<String> sourceKeys = manifest.particulars().stream()
                    .map(TemplateParticular::ledgerSourceKey)
                    .collect(Collectors.toSet());
            assertFalse(sourceKeys.contains("perspectiveClient.name") && sourceKeys.contains("oppositeParties.primary"),
                    () -> "Template " + manifest.templateId() + " uses BOTH perspectiveClient.name and oppositeParties.primary, causing Client-vs-Client duplication when workspace is OPPOSITE_PARTY_RESPONDENT");
        }
    }

    @Test
    @DisplayName("Gate 9: All templates (46+) parse cleanly into DocumentBlock[] without losing FACT or AI_BLOCK placeholders")
    void testAllTemplatesParseCleanlyIntoDocumentBlocks() {
        List<TemplateManifest> allTemplates = registryService.getAllTemplates();
        assertTrue(allTemplates.size() >= 46,
                () -> "Expected >= 46 templates (including bnss_sec483_regular_bail), found: " + allTemplates.size());

        TemplateToBlockParser parser = new TemplateToBlockParser();
        DocumentBlockRenderer blockRenderer = new DocumentBlockRenderer();

        for (TemplateManifest manifest : allTemplates) {
            String tid = manifest.templateId();
            List<DocumentBlock> blocks = parser.parseSkeleton(manifest);
            assertNotNull(blocks, () -> "Blocks null for " + tid);
            assertFalse(blocks.isEmpty(), () -> "Blocks empty for " + tid);

            String combinedRaw = blocks.stream()
                    .map(DocumentBlock::rawContent)
                    .filter(Objects::nonNull)
                    .collect(Collectors.joining("\n"));

            Set<String> expectedFacts = manifest.particulars().stream().map(TemplateParticular::key).collect(Collectors.toSet());
            for (String key : expectedFacts) {
                assertTrue(combinedRaw.contains("{{FACT:" + key + "}}"),
                        () -> "Template " + tid + " lost {{FACT:" + key + "}} during DocumentBlock parsing");
            }

            Set<String> parsedAiKeys = blocks.stream()
                    .filter(b -> b.type() == DocumentBlock.BlockType.AI_SECTION)
                    .map(DocumentBlock::aiBlockKey)
                    .collect(Collectors.toSet());
            Set<String> expectedAiKeys = manifest.aiBlocks().stream().map(TemplateAiBlockSpec::blockKey).collect(Collectors.toSet());
            assertEquals(expectedAiKeys, parsedAiKeys,
                    () -> "Template " + tid + " AI_SECTION keys mismatch after DocumentBlock parsing");

            DocumentBlockRenderer.RenderedBlocksResult rendered = blockRenderer.resolveAndRenderMarkdown(blocks, Map.of(), manifest);
            assertNotNull(rendered.renderedMarkdown());
            assertFalse(rendered.renderedMarkdown().isBlank(),
                    () -> "Rendered markdown from blocks is blank for " + tid);
            assertFalse(rendered.renderedMarkdown().contains("{{FACT:"),
                    () -> "Leaked raw {{FACT: after DocumentBlockRenderer on " + tid);
        }
    }

    @Test
    @DisplayName("Gate 10: Court pleadings carry Registry clauses (NF, Jurisdiction/Limitation, Advocate/AR) & valid annexurePrefix")
    void testRegistryClausesAndAnnexurePrefixesAcrossCourtPleadings() {
        Map<String, String> expectedCourtPrefixes = Map.ofEntries(
                Map.entry("bnss_sec482_anticipatory_bail", "P-"),
                Map.entry("bnss_sec483_regular_bail", "P-"),
                Map.entry("bnss_sec528_quashing_petition", "P-"),
                Map.entry("const_art226_writ_petition_mandamus", "P-"),
                Map.entry("const_rejoinder_affidavit_writ", "P-"),
                Map.entry("civil_suit_recovery_rent_surety", "P-"),
                Map.entry("civil_money_recovery_plaint_cpc", "P-"),
                Map.entry("ip_infringement_injunction_suit", "P-"),
                Map.entry("family_bnss_sec144_maintenance_petition", "P-"),
                Map.entry("family_mutual_consent_divorce_petition", "P-"),
                Map.entry("written_statement_opposite_party", "R-"),
                Map.entry("counter_affidavit_general", "R-"),
                Map.entry("civil_written_statement_order8_cpc", "R-"),
                Map.entry("family_maintenance_written_objection", "R-"),
                Map.entry("consumer_complaint_sec35_edaakhil", "C-"),
                Map.entry("ni_act_sec138_complaint", "C-"),
                Map.entry("bnss_sec480_regular_bail", "A-"),
                Map.entry("civil_order39_temporary_injunction", "A-"),
                Map.entry("consumer_appeal_sec41_state_comm", "A-"),
                Map.entry("env_ngt_sec14_18_original_application", "A-"),
                Map.entry("employment_labour_commissioner_claim", "A-"),
                Map.entry("tax_gst_sec107_first_appeal", "A-"),
                Map.entry("tax_income_tax_rectification_application", "A-")
        );

        Set<String> requireNonFilingIds = Set.of(
                "bnss_sec480_regular_bail",
                "bnss_sec482_anticipatory_bail",
                "bnss_sec483_regular_bail",
                "bnss_sec528_quashing_petition",
                "const_art226_writ_petition_mandamus",
                "civil_money_recovery_plaint_cpc",
                "ip_infringement_injunction_suit",
                "consumer_appeal_sec41_state_comm",
                "env_ngt_sec14_18_original_application",
                "tax_gst_sec107_first_appeal",
                "family_mutual_consent_divorce_petition"
        );

        Set<String> requireJurisdictionIds = Set.of(
                "const_art226_writ_petition_mandamus",
                "civil_suit_recovery_rent_surety",
                "civil_money_recovery_plaint_cpc",
                "ip_infringement_injunction_suit",
                "consumer_complaint_sec35_edaakhil",
                "consumer_appeal_sec41_state_comm",
                "env_ngt_sec14_18_original_application",
                "employment_labour_commissioner_claim",
                "tax_gst_sec107_first_appeal",
                "ni_act_sec138_complaint",
                "family_bnss_sec144_maintenance_petition",
                "family_mutual_consent_divorce_petition"
        );

        Set<String> requireLimitationIds = Set.of(
                "const_art226_writ_petition_mandamus",
                "civil_suit_recovery_rent_surety",
                "civil_money_recovery_plaint_cpc",
                "ip_infringement_injunction_suit",
                "consumer_complaint_sec35_edaakhil",
                "consumer_appeal_sec41_state_comm",
                "env_ngt_sec14_18_original_application",
                "employment_labour_commissioner_claim",
                "tax_gst_sec107_first_appeal",
                "tax_income_tax_rectification_application",
                "ni_act_sec138_complaint"
        );

        Pattern nonFilingPattern = Pattern.compile(
                "(?i)(no\\s+other\\s+(?:similar\\s+|regular\\s+|prior\\s+)?(?:bail|writ|appeal|original\\s+application|matrimonial\\s+petition|petition|civil\\s+suit)|not\\s+(?:filed|instituted)\\s+any\\s+other\\s+(?:similar|prior)|no\\s+parallel\\s+suit|no\\s+prior\\s+suit)"
        );
        Pattern validPrefixPattern = Pattern.compile("^[PRCA]-$");

        Map<String, TemplateManifest> byId = new LinkedHashMap<>();
        for (TemplateManifest manifest : registryService.getAllTemplates()) {
            byId.put(manifest.templateId(), manifest);
            String prefix = manifest.effectiveAnnexurePrefix();
            assertTrue(validPrefixPattern.matcher(prefix).matches(),
                    () -> "Template " + manifest.templateId() + " returned invalid effectiveAnnexurePrefix: " + prefix);
        }

        for (Map.Entry<String, String> entry : expectedCourtPrefixes.entrySet()) {
            String tid = entry.getKey();
            TemplateManifest manifest = byId.get(tid);
            assertNotNull(manifest, () -> "Missing court pleading template: " + tid);
            assertEquals(entry.getValue(), manifest.effectiveAnnexurePrefix(),
                    () -> "Unexpected annexurePrefix on " + tid);

            String combined = (manifest.skeletonMarkdown() + "\n"
                    + manifest.aiBlocks().stream()
                            .map(b -> (b.title() != null ? b.title() : "") + " " + (b.draftingInstruction() != null ? b.draftingInstruction() : ""))
                            .collect(Collectors.joining("\n")))
                    .toLowerCase(Locale.ROOT);

            assertTrue(combined.contains("advocate") || combined.contains("authorized representative"),
                    () -> "Court pleading " + tid + " must contain an explicit Advocate / Authorized Representative closing block");

            if (requireNonFilingIds.contains(tid)) {
                assertTrue(nonFilingPattern.matcher(combined).find(),
                        () -> "Court pleading " + tid + " must declare non-filing / no-prior-suit status");
            }
            if (requireJurisdictionIds.contains(tid)) {
                assertTrue(combined.contains("jurisdiction"),
                        () -> "Court pleading " + tid + " must plead jurisdiction");
            }
            if (requireLimitationIds.contains(tid)) {
                assertTrue(combined.contains("limitation") || combined.contains("laches") || combined.contains("prescribed statutory period"),
                        () -> "Court pleading " + tid + " must address limitation / delay");
            }
        }
    }
}
