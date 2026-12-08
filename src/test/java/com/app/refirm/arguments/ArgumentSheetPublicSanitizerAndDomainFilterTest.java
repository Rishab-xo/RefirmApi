package com.app.refirm.arguments;

import com.app.refirm.arguments.domain.ArgumentDossier;
import com.app.refirm.arguments.domain.ArgumentSubmission;
import com.app.refirm.arguments.entity.WorkspaceArgumentSheet;
import com.app.refirm.arguments.service.ArgumentSheetPublicSanitizer;
import com.app.refirm.core.service.DomainStatuteFilter;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.StatutePin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Pillar 3A: ArgumentSheetPublicSanitizer & DomainStatuteFilter Tests")
class ArgumentSheetPublicSanitizerAndDomainFilterTest {

    private final ArgumentSheetPublicSanitizer sanitizer = new ArgumentSheetPublicSanitizer();
    private final DomainStatuteFilter domainFilter = new DomainStatuteFilter();

    @Test
    void stripsPrivateCounselSectionsButPreservesPositiveSubmissions() {
        WorkspaceArgumentSheet sheet = new WorkspaceArgumentSheet();
        sheet.setSheetId(UUID.randomUUID());
        sheet.setWorkspaceId(UUID.randomUUID());
        sheet.setClerkUserId("user_1");
        sheet.setRenderedMarkdown("""
                ## CORE COURTROOM SUBMISSIONS
                1. **No Prima Facie Cheating Under Section 318 BNS**: The dispute is purely civil/commercial in nature.
                2. **Triple Test Satisfied Under Section 483 BNSS**: Accused has deep roots in society and cooperated with investigation.

                ## PREPARATION BEFORE THE HEARING
                Collect certified bank statements and call records before next listing.

                ### Bench Grill Simulator
                Q: Why did the Petitioner transfer Rs. 50 Lakhs without written agreement?

                ### Clarifications to Sharpen This Brief
                - Confirm exact arrest memo timestamp.
                """);

        String safe = sanitizer.extractCourtSafeSubmissions(sheet);
        assertTrue(safe.contains("No Prima Facie Cheating Under Section 318 BNS"));
        assertTrue(safe.contains("Triple Test Satisfied Under Section 483 BNSS"));
        assertFalse(safe.contains("PREPARATION BEFORE THE HEARING"));
        assertFalse(safe.contains("Bench Grill"));
        assertFalse(safe.contains("Clarifications to Sharpen"));
        assertFalse(safe.contains("Confirm exact arrest memo timestamp"));
    }

    @Test
    void fallsBackToStructuredCoreSubmissionsWhenMarkdownStrippedCompletely() {
        WorkspaceArgumentSheet sheet = new WorkspaceArgumentSheet();
        sheet.setSheetId(UUID.randomUUID());
        sheet.setWorkspaceId(UUID.randomUUID());
        sheet.setClerkUserId("user_1");
        sheet.setRenderedMarkdown("## Internal Bench Grill\nPrivate risk note only.");
        ArgumentSubmission sub = new ArgumentSubmission(
                "sub_1",
                "Right to Default Bail Under Section 187(3) BNSS",
                "Detention beyond statutory period without chargesheet confers indefeasible right.",
                List.of(),
                List.of(),
                "",
                ""
        );
        sheet.setArgumentDossier(new ArgumentDossier(null, null, List.of(sub), List.of(), List.of(), List.of()));

        String safe = sanitizer.extractCourtSafeSubmissions(sheet);
        assertTrue(safe.contains("Right to Default Bail Under Section 187(3) BNSS"));
        assertFalse(safe.contains("Private risk note only"));
    }

    @Test
    void filtersOutForeignDomainActsUnlessExplicitlyMentionedInQuery() {
        StatutePin bnss = new StatutePin("Bharatiya Nagarik Suraksha Sanhita, 2023", "483", "Powers of High Court or Court of Session regarding bail");
        StatutePin bsa = new StatutePin("Bharatiya Sakshya Adhiniyam, 2023", "63", "Admissibility of electronic records");
        StatutePin consumer = new StatutePin("Consumer Protection Act, 2019", "35", "Complaint before District Commission");
        StatutePin contract = new StatutePin("Indian Contract Act, 1872", "73", "Compensation for loss");

        List<StatutePin> filtered = domainFilter.filterByDomain(
                List.of(bnss, bsa, consumer, contract),
                LegalDomain.CRIMINAL,
                "Regular bail application before Sessions Judge under Section 483 BNSS"
        );

        assertTrue(filtered.contains(bnss), "Criminal statute BNSS must stay");
        assertTrue(filtered.contains(bsa), "Universal evidence statute BSA must stay");
        assertFalse(filtered.contains(consumer), "Leaked Consumer Protection Act must be stripped in Criminal bail");
        assertFalse(filtered.contains(contract), "Leaked Contract Act must be stripped when not mentioned in Criminal bail");

        List<StatutePin> withExplicitContract = domainFilter.filterByDomain(
                List.of(bnss, contract),
                LegalDomain.CRIMINAL,
                "Bail in commercial cheating arising from breach under Indian Contract Act"
        );
        assertTrue(withExplicitContract.contains(contract),
                "Explicitly mentioned Act in active narrative must be preserved");
    }
}
