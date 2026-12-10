package com.app.refirm.workspace;

import com.app.refirm.rules.evaluation.ExtractedFactsDTO;
import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.ProposalType;
import com.app.refirm.workspace.service.FactReconcilerService;
import com.app.refirm.workspace.service.FactReconcilerService.FactSourceContext;
import com.app.refirm.workspace.service.FactReconcilerService.ReconciliationOutcome;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class FactReconcilerTwoLaneTest {

    private final FactReconcilerService reconciler = new FactReconcilerService();

    @Test
    void lane1AutoFillsBlankFieldsWithProvenanceAndNeverFabricatesPages() {
        UUID doc1 = UUID.randomUUID();
        ExtractedFacts doc1Facts = new ExtractedFacts(
                LegalDomain.BANKING,
                new PartyEntity("Meera Nair", EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(new PartyEntity("State Bank of India", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of(),
                0.0,
                List.of(),
                List.of(),
                null,
                null,
                null,
                null
        );
        ReconciliationOutcome v1 = reconciler.reconcileWithProposals(
                null,
                doc1Facts,
                new ExtractedFactsDTO(null, null, "Kochi", null, null),
                new FactSourceContext(doc1, "notice.pdf", Map.of("claimant", 2), Map.of())
        );

        assertThat(v1.ledgerMutated()).isTrue();
        assertThat(v1.proposals()).isEmpty();
        assertThat(v1.updatedLedger().provenanceFor("claimant").pageNumber()).isEqualTo(2);
        // No page recorded for oppositeParties -> remains null, never faked to 1
        assertThat(v1.updatedLedger().provenanceFor("oppositeParties").pageNumber()).isNull();

        UUID doc2 = UUID.randomUUID();
        ExtractedFacts doc2Facts = new ExtractedFacts(
                LegalDomain.BANKING,
                null,
                null,
                List.of(),
                List.of("Cheque dishonoured for insufficient funds"),
                120000.0,
                List.of(new ChronologyEvent("05/01/2026", "Cheque presented")),
                List.of("CC No. 88/2026"),
                "JMFC Ernakulam",
                null,
                null,
                null
        );
        ReconciliationOutcome v2 = reconciler.reconcileWithProposals(
                v1.updatedLedger(),
                doc2Facts,
                new ExtractedFactsDTO(null, 120000L, null, null, null),
                new FactSourceContext(doc2, "complaint.pdf", Map.of("courtForum", 3), Map.of())
        );

        assertThat(v2.ledgerMutated()).isTrue();
        assertThat(v2.proposals()).isEmpty();
        assertThat(v2.updatedLedger().version()).isEqualTo(2);
        assertThat(v2.updatedLedger().extractedFacts().estimatedFinancialLoss()).isEqualTo(120000.0);
        assertThat(v2.updatedLedger().extractedFacts().courtForum()).isEqualTo("JMFC Ernakulam");
        assertThat(v2.updatedLedger().extractedFacts().chronology()).hasSize(1);
        assertThat(v2.updatedLedger().extractedFacts().chronology().get(0).sourceDocumentId()).isEqualTo(doc2);
        assertThat(v2.updatedLedger().provenanceFor("courtForum").pageNumber()).isEqualTo(3);
    }

    @Test
    void lane2EmitsProposalsWithoutOverwritingExistingOrLockedFieldsAndNormalizesNoise() {
        CaseFactLedger lockedLedger = new CaseFactLedger(
                2,
                new ExtractedFacts(
                        LegalDomain.CRIMINAL,
                        new PartyEntity("Rahul Sharma", EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                        null,
                        List.of(new PartyEntity("State of Punjab", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                        List.of("Delay in medical report"),
                        50000.0
                ),
                new ExtractedFactsDTO(com.app.refirm.rules.model.LegalDomain.CRIMINAL, 50000L, "Chandigarh", "State of Punjab", null),
                Set.of("claimant"),
                Instant.now(),
                Map.of()
        );

        UUID docId = UUID.randomUUID();
        ExtractedFacts incoming = new ExtractedFacts(
                LegalDomain.CRIMINAL,
                new PartyEntity("R. K. Sharma", EntityRole.CONSUMER, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(
                        new PartyEntity("  state  of punjab. ", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE),
                        new PartyEntity("SHO Sector 17", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)
                ),
                List.of("Delay in medical report", "CCTV footage missing"),
                95000.0
        );

        ReconciliationOutcome outcome = reconciler.reconcileWithProposals(
                lockedLedger,
                incoming,
                new ExtractedFactsDTO(null, 95000L, "Mohali", null, null),
                new FactSourceContext(docId, "chargesheet.pdf", Map.of("estimatedFinancialLoss", 4), Map.of())
        );

        // Zero blank unlocked fields were filled -> existing ledger NOT mutated
        assertThat(outcome.ledgerMutated()).isFalse();
        assertThat(outcome.updatedLedger().version()).isEqualTo(2);
        assertThat(outcome.updatedLedger().extractedFacts().claimant().name()).isEqualTo("Rahul Sharma");
        assertThat(outcome.updatedLedger().extractedFacts().estimatedFinancialLoss()).isEqualTo(50000.0);
        assertThat(outcome.updatedLedger().extractedFacts().oppositeParties()).hasSize(1);

        // Expect: claimant -> CONFLICT_LOCKED; estimatedFinancialLoss -> CONFLICT_SCALAR; location -> CONFLICT_SCALAR;
        // oppositeParties -> ONLY 1 ADD_LIST_ITEM (SHO Sector 17), NOT "state of punjab." after normalization;
        // factualAnomalies -> ONLY 1 ADD_LIST_ITEM ("CCTV footage missing").
        assertThat(outcome.proposals())
                .extracting(FactReconcilerService.FactProposalDraft::fieldKey, FactReconcilerService.FactProposalDraft::proposalType)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("claimant", ProposalType.CONFLICT_LOCKED),
                        org.assertj.core.groups.Tuple.tuple("estimatedFinancialLoss", ProposalType.CONFLICT_SCALAR),
                        org.assertj.core.groups.Tuple.tuple("location", ProposalType.CONFLICT_SCALAR),
                        org.assertj.core.groups.Tuple.tuple("oppositeParties", ProposalType.ADD_LIST_ITEM),
                        org.assertj.core.groups.Tuple.tuple("factualAnomalies", ProposalType.ADD_LIST_ITEM)
                );
    }
}
