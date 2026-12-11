package com.app.refirm.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

/**
 * Single source of truth for resolving the calling user in controllers.
 *
 * <p>The user id is taken strictly from the authenticated JWT principal placed in the
 * {@link SecurityContextHolder} by {@link ClerkJwtAuthFilter}. The legacy {@code X-Clerk-User-Id}
 * header is never trusted as identity; while ParichayWeb still sends it, a matching value is
 * accepted and a mismatching value is rejected.
 *
 * <ul>
 *   <li>No authenticated principal -> {@code 401 Unauthorized}</li>
 *   <li>{@code X-Clerk-User-Id} present and different from the principal -> {@code 403 Forbidden}</li>
 *   <li>Otherwise -> the principal's user id</li>
 * </ul>
 */
public final class AuthenticatedUserResolver {

    public static final String LEGACY_USER_HEADER = "X-Clerk-User-Id";

    private AuthenticatedUserResolver() {
    }

    /** Resolves the authenticated user id, ignoring any legacy header. */
    public static String requireUserId() {
        return requireUserId(null);
    }

    /**
     * Resolves the authenticated user id and cross-checks the optional legacy header.
     *
     * @param legacyHeaderUserId value of {@code X-Clerk-User-Id}, or {@code null} when absent
     */
    public static String requireUserId(String legacyHeaderUserId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || authentication instanceof AnonymousAuthenticationToken
                || !authentication.isAuthenticated()
                || authentication.getName() == null
                || authentication.getName().isBlank()
                || "anonymousUser".equalsIgnoreCase(authentication.getName().trim())) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required.");
        }
        String principalUserId = authentication.getName().trim();
        if (legacyHeaderUserId != null && !legacyHeaderUserId.isBlank()
                && !principalUserId.equals(legacyHeaderUserId.trim())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    LEGACY_USER_HEADER + " does not match the authenticated user.");
        }
        return principalUserId;
    }
}
