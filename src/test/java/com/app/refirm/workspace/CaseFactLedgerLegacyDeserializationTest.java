package com.app.refirm.workspace;

import com.app.refirm.triage.domain.ChronologyEvent;
import com.app.refirm.triage.domain.EntityRole;
import com.app.refirm.triage.domain.ExtractedFacts;
import com.app.refirm.triage.domain.FinancialRole;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.triage.domain.PartyEntity;
import com.app.refirm.triage.domain.RelationshipType;
import com.app.refirm.workspace.domain.CaseFactLedger;
import com.app.refirm.workspace.domain.FactProvenance;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class CaseFactLedgerLegacyDeserializationTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule());

    @Test
    void deserializesLegacySixFieldNeonJsonbWithSafeEmptyDefaults() throws Exception {
        String legacyLedgerJson = """
                {
                  "version": 3,
                  "extractedFacts": {
                    "domain": "CONSUMER_RIGHTS",
                    "claimant": {
                      "name": "Ananya Verma",
                      "role": "CONSUMER",
                      "relationship": "PRIMARY_CLAIMANT",
                      "financialRole": "NONE"
                    },
                    "paymentInstrumentHolder": null,
                    "oppositeParties": [
                      {
                        "name": "Metro Motors Pvt Ltd",
                        "role": "OPPOSITE_PARTY",
                        "relationship": "OPPOSING_ENTITY",
                        "financialRole": "NONE"
                      }
                    ],
                    "factualAnomalies": ["Defective engine delivered"],
                    "estimatedFinancialLoss": 250000.0
                  },
                  "ruleEvaluationFacts": {
                    "domain": "CONSUMER",
                    "disputeAmount": 250000,
                    "location": "New Delhi",
                    "counterpartyType": "Metro Motors Pvt Ltd",
                    "propertySizeSqMeters": null
                  },
                  "lawyerLockedFields": ["claimant"],
                  "lastUpdatedAt": "2026-11-20T10:15:30Z"
                }
                """;

        CaseFactLedger ledger = objectMapper.readValue(legacyLedgerJson, CaseFactLedger.class);

        assertThat(ledger.version()).isEqualTo(3);
        assertThat(ledger.isLocked("claimant")).isTrue();
        assertThat(ledger.factProvenance()).isNotNull().isEmpty();
        assertThat(ledger.extractedFacts()).isNotNull();
        assertThat(ledger.extractedFacts().claimant().name()).isEqualTo("Ananya Verma");
        assertThat(ledger.extractedFacts().chronology()).isNotNull().isEmpty();
        assertThat(ledger.extractedFacts().firOrCaseNumbers()).isNotNull().isEmpty();
        assertThat(ledger.extractedFacts().courtForum()).isNull();
        assertThat(ledger.extractedFacts().firNumber()).isNull();
        assertThat(ledger.extractedFacts().policeStation()).isNull();
        assertThat(ledger.extractedFacts().cnrNumber()).isNull();
    }

    @Test
    void roundTripsExpandedLedgerAndProvenanceCleanly() throws Exception {
        UUID docId = UUID.randomUUID();
        ExtractedFacts facts = new ExtractedFacts(
                LegalDomain.CRIMINAL,
                new PartyEntity("State", EntityRole.OPPOSITE_PARTY, RelationshipType.PRIMARY_CLAIMANT, FinancialRole.NONE),
                null,
                List.of(new PartyEntity("Rohan Das", EntityRole.OPPOSITE_PARTY, RelationshipType.OPPOSING_ENTITY, FinancialRole.NONE)),
                List.of("Delay in FIR registration"),
                0.0,
                List.of(new ChronologyEvent("12/01/2026", "FIR lodged", docId, "fir.pdf", 2)),
                List.of("FIR No. 45/2026"),
                "Sessions Court, Saket",
                "FIR No. 45/2026",
                "PS Hauz Khas",
                "DLST01-000123-2026"
        );
        CaseFactLedger original = CaseFactLedger.initial(
                facts,
                null,
                Map.of("firNumber", new FactProvenance(docId, "fir.pdf", 2, "FIR No. 45/2026 dated 12/01/2026"))
        );

        String json = objectMapper.writeValueAsString(original);
        CaseFactLedger decoded = objectMapper.readValue(json, CaseFactLedger.class);

        assertThat(decoded.extractedFacts().firNumber()).isEqualTo("FIR No. 45/2026");
        assertThat(decoded.extractedFacts().policeStation()).isEqualTo("PS Hauz Khas");
        assertThat(decoded.extractedFacts().courtForum()).isEqualTo("Sessions Court, Saket");
        assertThat(decoded.extractedFacts().cnrNumber()).isEqualTo("DLST01-000123-2026");
        assertThat(decoded.extractedFacts().chronology()).hasSize(1);
        assertThat(decoded.extractedFacts().chronology().get(0).sourcePage()).isEqualTo(2);
        assertThat(decoded.provenanceFor("firNumber")).isNotNull();
        assertThat(decoded.provenanceFor("firNumber").documentId()).isEqualTo(docId);
    }
}
