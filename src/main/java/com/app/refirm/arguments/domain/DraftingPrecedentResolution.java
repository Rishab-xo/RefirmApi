package com.app.refirm.arguments.domain;

import java.util.List;

/**
 * Result of resolving precedents for court drafting: the authorities the model may use, plus advocate-facing
 * alerts for counsel-pinned authorities that were withheld (for example OVERRULED or PER_INCURIAM), so a
 * pinned case never disappears from a draft silently.
 */
public record DraftingPrecedentResolution(
        List<VerifiedPrecedentAuthority> authorities,
        List<String> exclusionAlerts
) {
    public DraftingPrecedentResolution {
        authorities = authorities != null ? List.copyOf(authorities) : List.of();
        exclusionAlerts = exclusionAlerts != null ? List.copyOf(exclusionAlerts) : List.of();
    }
}
