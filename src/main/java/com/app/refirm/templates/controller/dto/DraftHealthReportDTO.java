package com.app.refirm.templates.controller.dto;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

public record DraftHealthReportDTO(
        UUID draftId,
        UUID workspaceId,
        String overallStatus, // READY | NEEDS_ATTENTION | BLOCKED
        int score,
        List<DraftHealthIssue> checks
) {
    public DraftHealthReportDTO {
        checks = checks != null ? Collections.unmodifiableList(checks) : Collections.emptyList();
    }

    public record DraftHealthIssue(
            String code,
            String severity, // HIGH | MEDIUM | WARNING | INFO
            String message,
            String remediation,
            List<String> affectedItems
    ) {
        public DraftHealthIssue {
            affectedItems = affectedItems != null ? Collections.unmodifiableList(affectedItems) : Collections.emptyList();
        }
    }
}
