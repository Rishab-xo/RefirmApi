package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.MatterEntryPath;
import com.app.refirm.workspace.domain.MatterOutputGoal;
import com.app.refirm.workspace.domain.PartyPerspective;

import java.time.LocalDate;

public record CreateCaseProjectRequest(
        String caseTitle,
        String clientName,
        PartyPerspective perspective,
        PartyPerspective partyPerspective,
        MatterEntryPath entryPath,
        MatterOutputGoal outputGoal,
        String cnrNumber,
        String courtName,
        String caseNumber,
        LocalDate nextHearingDate,
        String litigationStage,
        String initialNarrative,
        String initialContextNote
) {
    public CreateCaseProjectRequest(String caseTitle, String clientName, PartyPerspective perspective) {
        this(caseTitle, clientName, perspective, null, null, null, null, null, null, null, null, null, null);
    }

    public PartyPerspective resolvedPerspective() {
        if (partyPerspective != null) {
            return partyPerspective;
        }
        return perspective != null ? perspective : PartyPerspective.CLAIMANT_PETITIONER;
    }
}
