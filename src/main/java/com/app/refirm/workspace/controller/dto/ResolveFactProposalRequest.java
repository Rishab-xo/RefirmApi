package com.app.refirm.workspace.controller.dto;

public record ResolveFactProposalRequest(
        String action,
        Boolean lockField
) {
    public boolean shouldLockField() {
        return Boolean.TRUE.equals(lockField);
    }
}
