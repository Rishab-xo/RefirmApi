package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.MatterEntryPath;
import com.app.refirm.workspace.domain.MatterOutputGoal;

import java.time.LocalDate;

public record UpdateWorkspaceMetadataRequest(
        String cnrNumber,
        String courtName,
        String caseNumber,
        LocalDate nextHearingDate,
        String litigationStage,
        MatterEntryPath entryPath,
        MatterOutputGoal outputGoal
) {}
