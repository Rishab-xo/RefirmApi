package com.app.refirm.arguments;

import com.app.refirm.arguments.domain.ArgumentDossier;
import com.app.refirm.arguments.domain.ArgumentSubmission;
import com.app.refirm.arguments.service.ArgumentMarkdownRenderer;
import com.app.refirm.triage.domain.StatutePin;
import com.app.refirm.workspace.domain.PartyPerspective;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Un-cited OKF statute packs must never appear as "Verified in Local OKF Pack" coverage on an
 * argument sheet, while dossier-derived pins and the draft Statutes drawer keep the lenient filter.
 */
class ArgumentStatuteCoverageFilterTest {

    private static final String COVERAGE_HEADER = "Statutory Source Coverage";

    private final ArgumentMarkdownRenderer renderer = new ArgumentMarkdownRenderer();

    /** A GENERAL_CIVIL-style universal pack: nothing here is relevant to a "hi" turn. */
    private static List<StatutePin> unrelatedOkfPack() {
        return List.of(
                new StatutePin("The Food Safety and Standards Act, 2006", "section_3", "operative"),
                new StatutePin("The Consumer Protection Act, 2019", "section_35", "operative"),
                new StatutePin("The Information Technology Act, 2000", "section_43", "operative")
        );
    }

    private static ArgumentDossier emptyDossier() {
        return new ArgumentDossier("", List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static ArgumentDossier dossierPinning(String pinnedStatute) {
        return new ArgumentDossier(
                "Opening pitch",
                List.of(),
                List.of(new ArgumentSubmission(
                        "CS1",
                        "Deficiency in service",
                        "The opposite party is liable for deficiency in service.",
                        List.of(pinnedStatute),
                        List.of(),
                        "",
                        "")),
                List.of(),
                List.of(),
                List.of());
    }

    @Test
    @DisplayName("Strict filter returns no pins when nothing is cited or nothing matches")
    void strictFilterNeverFallsBackToWholePack() {
        List<StatutePin> pack = unrelatedOkfPack();

        assertTrue(ArgumentMarkdownRenderer.filterToStrictlyCitedStatutes(pack, Set.of()).isEmpty());
        assertTrue(ArgumentMarkdownRenderer.filterToStrictlyCitedStatutes(pack, null).isEmpty());
        assertTrue(ArgumentMarkdownRenderer.filterToStrictlyCitedStatutes(pack, Set.of("999")).isEmpty());
        assertTrue(ArgumentMarkdownRenderer.filterToStrictlyCitedStatutes(List.of(), Set.of("35")).isEmpty());

        List<StatutePin> cited = ArgumentMarkdownRenderer.filterToStrictlyCitedStatutes(pack, Set.of("35"));
        assertEquals(1, cited.size());
        assertEquals("section_35", cited.get(0).sectionNumber());
    }

    @Test
    @DisplayName("Lenient filter keeps its whole-pack fallback for the draft Statutes drawer")
    void lenientFilterKeepsFallback() {
        List<StatutePin> pack = unrelatedOkfPack();

        assertEquals(pack, ArgumentMarkdownRenderer.filterToActivelyCitedStatutes(pack, Set.of()));
        assertEquals(pack, ArgumentMarkdownRenderer.filterToActivelyCitedStatutes(pack, Set.of("999")));
        assertEquals(1, ArgumentMarkdownRenderer.filterToActivelyCitedStatutes(pack, Set.of("35")).size());
        assertTrue(ArgumentMarkdownRenderer.filterToActivelyCitedStatutes(List.of(), Set.of("35")).isEmpty());
    }

    @Test
    @DisplayName("Terra sheet: a conversational 'hi' turn with zero citations gets no OKF coverage footer")
    void terraSheetWithoutCitationsHasNoCoverageFooter() {
        String markdown = renderer.enrichTerraMarkdownWithStatuteTable(
                "Courtroom Argument Sheet",
                PartyPerspective.CLAIMANT_PETITIONER,
                "Hello! Tell me about your matter and I will prepare the argument sheet.",
                emptyDossier(),
                false,
                unrelatedOkfPack(),
                "hi");

        assertFalse(markdown.contains(COVERAGE_HEADER), "Un-cited OKF pack must not leak:\n" + markdown);
        assertFalse(markdown.contains("Food Safety"));
        assertFalse(markdown.contains("Information Technology"));
    }

    @Test
    @DisplayName("Terra sheet: only the actually cited OKF pin is listed as verified coverage")
    void terraSheetListsOnlyCitedPins() {
        String markdown = renderer.enrichTerraMarkdownWithStatuteTable(
                "Courtroom Argument Sheet",
                PartyPerspective.CLAIMANT_PETITIONER,
                "The complaint lies before the District Commission.",
                dossierPinning("Consumer Protection Act, 2019, Section 35"),
                false,
                unrelatedOkfPack(),
                "consumer complaint");

        assertTrue(markdown.contains(COVERAGE_HEADER), "Cited pin must still be shown:\n" + markdown);
        assertTrue(markdown.contains("Consumer Protection"));
        assertFalse(markdown.contains("Food Safety"), "Un-cited FSSAI pin must not leak");
        assertFalse(markdown.contains("Information Technology"), "Un-cited IT Act pin must not leak");
    }

    @Test
    @DisplayName("Structured sheet with an explicit OKF pack and zero citations renders no 2B table or coverage")
    void structuredSheetWithExplicitPackAndNoCitationsOmitsStatuteTable() {
        String markdown = renderer.renderToMarkdown(
                "Courtroom Argument Sheet",
                PartyPerspective.CLAIMANT_PETITIONER,
                emptyDossier(),
                false,
                unrelatedOkfPack(),
                "hi");

        assertFalse(markdown.contains("APPLICABLE STATUTORY FRAMEWORK"), markdown);
        assertFalse(markdown.contains(COVERAGE_HEADER), markdown);
        assertFalse(markdown.contains("Food Safety"));
    }

    @Test
    @DisplayName("Structured sheet without an OKF pack still renders the 2B table from the dossier's pinned statutes")
    void structuredSheetKeepsDossierDerivedStatuteTable() {
        String markdown = renderer.renderToMarkdown(
                "Courtroom Argument Sheet",
                PartyPerspective.CLAIMANT_PETITIONER,
                dossierPinning("Consumer Protection Act, 2019, Section 35"),
                false,
                List.of(),
                "");

        assertTrue(markdown.contains("APPLICABLE STATUTORY FRAMEWORK"), markdown);
    }
}
