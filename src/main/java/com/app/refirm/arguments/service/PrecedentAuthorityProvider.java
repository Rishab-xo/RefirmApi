package com.app.refirm.arguments.service;

import com.app.refirm.arguments.domain.DraftingFilingPosture;
import com.app.refirm.arguments.domain.DraftingPrecedentResolution;
import com.app.refirm.arguments.domain.VerifiedPrecedentAuthority;
import com.app.refirm.triage.domain.LegalDomain;
import com.app.refirm.workspace.entity.LegalWorkspace;

import java.util.Collection;
import java.util.List;

/**
 * Strategy interface for resolving verified precedent authorities for a workspace.
 * Follows the Open-Closed Principle so Step 5 (Precedent Finder Engine) can plug in seamlessly.
 */
public interface PrecedentAuthorityProvider {

    List<VerifiedPrecedentAuthority> resolveVerifiedPrecedents(LegalWorkspace workspace);

    default List<VerifiedPrecedentAuthority> resolveVerifiedPrecedents(
            LegalWorkspace workspace,
            String activeQueryText,
            Collection<String> resolvedActSectionTuples,
            boolean isStandaloneQuery
    ) {
        return resolveVerifiedPrecedents(workspace);
    }

    /**
     * Resolves verified precedents specifically for court drafting using post-filter domain statutes,
     * typed filing posture, and Priority 0–2 grounding (never Priority 3 corpus fallback).
     */
    default List<VerifiedPrecedentAuthority> resolveVerifiedPrecedentsForDrafting(
            LegalWorkspace workspace,
            LegalDomain effectiveDomain,
            List<String> postFilterStatutes,
            String queryText,
            DraftingFilingPosture filingPosture
    ) {
        return resolveVerifiedPrecedents(workspace, queryText, postFilterStatutes, false);
    }

    /**
     * Drafting resolution with exclusion alerts for withheld counsel-pinned authorities.
     * Default keeps existing providers working (no alerts); implementations that withhold pinned authorities
     * should override this so the advocate is told why a pinned case is absent.
     */
    default DraftingPrecedentResolution resolveDraftingPrecedents(
            LegalWorkspace workspace,
            LegalDomain effectiveDomain,
            List<String> postFilterStatutes,
            String queryText,
            DraftingFilingPosture filingPosture
    ) {
        return new DraftingPrecedentResolution(
                resolveVerifiedPrecedentsForDrafting(workspace, effectiveDomain, postFilterStatutes, queryText, filingPosture),
                List.of()
        );
    }
}
