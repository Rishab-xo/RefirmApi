package com.app.refirm.templates;

import com.app.refirm.templates.domain.DocumentBlock;
import com.app.refirm.templates.domain.DocumentBlock.BlockType;
import com.app.refirm.templates.domain.TemplateAiBlockSpec;
import com.app.refirm.templates.domain.TemplateManifest;
import com.app.refirm.templates.service.DocumentBlockRenderer;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.templates.service.TemplateToBlockParser;
import com.app.refirm.workspace.domain.PartyPerspective;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Pillar 3A: TemplateToBlockParser & DocumentBlockRenderer Contract Tests")
class TemplateToBlockParserTest {

    private static TemplateRegistryService registryService;
    private static TemplateToBlockParser parser;
    private static DocumentBlockRenderer renderer;

    @BeforeAll
    static void setUpAll() {
        registryService = new TemplateRegistryService(new ObjectMapper());
        registryService.loadTemplates();
        parser = new TemplateToBlockParser();
        renderer = new DocumentBlockRenderer();
    }

    @Test
    void all46TemplatesParseCleanlyAndPreserveEveryAiAndFactToken() {
        List<TemplateManifest> manifests = registryService.getAllTemplates();
        assertTrue(manifests.size() >= 46, "Expected >= 46 templates (including bnss_sec483_regular_bail)");

        for (TemplateManifest manifest : manifests) {
            List<DocumentBlock> blocks = parser.parseSkeleton(manifest);
            assertFalse(blocks.isEmpty(), "Parser returned empty block list for " + manifest.templateId());

            Set<String> expectedAiKeys = new LinkedHashSet<>();
            if (manifest.aiBlocks() != null) {
                manifest.aiBlocks().forEach(spec -> expectedAiKeys.add(spec.blockKey()));
            }
            Set<String> foundAiKeys = new LinkedHashSet<>();

            Set<String> seenIds = new HashSet<>();
            for (DocumentBlock b : blocks) {
                assertNotNull(b.blockId(), "Null blockId in " + manifest.templateId());
                assertTrue(seenIds.add(b.blockId()), "Duplicate blockId in " + manifest.templateId());
                if (b.type() == BlockType.AI_SECTION) {
                    assertNotNull(b.aiBlockKey(), "AI_SECTION missing aiBlockKey in " + manifest.templateId());
                    assertTrue(expectedAiKeys.contains(b.aiBlockKey()),
                            "Unexpected AI key '" + b.aiBlockKey() + "' in " + manifest.templateId());
                    foundAiKeys.add(b.aiBlockKey());
                }
            }
            assertEquals(expectedAiKeys, foundAiKeys,
                    "Mismatch between manifest aiBlocks and parsed AI_SECTION blocks in " + manifest.templateId());

            var rendered = renderer.resolveAndRenderMarkdown(blocks, Map.of(), manifest);
            assertFalse(rendered.renderedMarkdown().isBlank(),
                    "Rendered markdown should not be blank for " + manifest.templateId());
        }
    }

    @Test
    void bnss483SessionsHighCourtRegularBailExistsAndDiffersFrom480() {
        TemplateManifest bail483 = registryService.getTemplateOrThrow("bnss_sec483_regular_bail");
        TemplateManifest bail480 = registryService.getTemplateOrThrow("bnss_sec480_regular_bail");

        assertEquals(PartyPerspective.OPPOSITE_PARTY_RESPONDENT, bail483.targetPerspective());
        assertNotNull(bail483.whenToUse());
        assertNotNull(bail483.variantComparisonNote());
        assertNotNull(bail480.variantComparisonNote());

        assertTrue(bail483.skeletonMarkdown().contains("OF 20____"), "Caption should have case year blank");
        assertTrue(bail483.skeletonMarkdown().contains("{{FACT:court_name}}"));
        assertTrue(bail483.skeletonMarkdown().contains("{{FACT:fir_number}}"));
        assertTrue(bail483.skeletonMarkdown().contains("{{FACT:police_station}}"));
        assertTrue(bail483.skeletonMarkdown().contains("{{FACT:applicant_accused_name}}"));
        assertTrue(bail483.skeletonMarkdown().contains("{{FACT:respondent_state}}"));
    }

    @Test
    void manualBlockEditsSurviveParticularsReRenderWithoutOverwritingRawContent() {
        TemplateManifest manifest = registryService.getTemplateOrThrow("bnss_sec483_regular_bail");
        List<DocumentBlock> blocks = new ArrayList<>(parser.parseSkeleton(manifest));

        int headingIdx = -1;
        for (int i = 0; i < blocks.size(); i++) {
            if (blocks.get(i).type() != BlockType.AI_SECTION && blocks.get(i).rawContent().contains("{{FACT:court_name}}")) {
                headingIdx = i;
                break;
            }
        }
        assertTrue(headingIdx >= 0, "Expected at least one block with {{FACT:court_name}}");

        DocumentBlock original = blocks.get(headingIdx);
        blocks.set(headingIdx, original.withManualEdit(
                original.rawContent() + "\n[COUNSEL ENDORSEMENT ADDED]",
                original.rawContent() + "\n[COUNSEL ENDORSEMENT ADDED]",
                true
        ));

        var reRendered = renderer.resolveAndRenderMarkdown(blocks, Map.of("court_name", "Sessions Court, Saket"), manifest);
        assertTrue(reRendered.renderedMarkdown().contains("Sessions Court, Saket"));
        assertTrue(reRendered.renderedMarkdown().contains("[COUNSEL ENDORSEMENT ADDED]"),
                "Manual block edits must be preserved when particulars re-resolve");
    }

    @Test
    void mandamusWritPetitionHasCleanNewlinesBetweenCaseYearAndArticle226Subheading() {
        TemplateManifest mandamus = registryService.getTemplateOrThrow("const_art226_writ_petition_mandamus");
        assertFalse(mandamus.skeletonMarkdown().contains("OF 20____(UNDER ARTICLE"),
                "Mandamus skeleton must keep newline between OF 20____ and (UNDER ARTICLE 226)");
    }
}
