package com.app.refirm.workspace.controller.dto;

import com.app.refirm.workspace.domain.CaseFactLedger;

public record FactProposalResolutionResponse(
        FactProposalDTO proposal,
        CaseFactLedger factLedger
) {}
