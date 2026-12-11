package com.app.refirm.auth;

import com.app.refirm.core.config.DatabaseSchemaMigrationConfig;
import com.app.refirm.core.exception.GlobalExceptionHandler;
import com.app.refirm.templates.controller.PrecedentWeaveController;
import com.app.refirm.templates.controller.TemplateDraftController;
import com.app.refirm.templates.repository.WorkspaceDraftRepository;
import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.templates.service.PrecedentWorkspaceSearchAndRecommendService;
import com.app.refirm.templates.service.SurgicalPrecedentWeaveService;
import com.app.refirm.templates.service.TemplateRecommendationService;
import com.app.refirm.templates.service.TemplateRegistryService;
import com.app.refirm.workspace.repository.LegalWorkspaceRepository;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Pre-launch security regression: the real SecurityConfig + ClerkJwtAuthFilter chain in front of
 * a legacy controller (TemplateDraftController) and the precedent search controller.
 */
@WebMvcTest(
        controllers = {TemplateDraftController.class, PrecedentWeaveController.class},
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = DatabaseSchemaMigrationConfig.class
        )
)
@Import({SecurityConfig.class, ClerkJwtAuthFilter.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class JwtOnlyCallerSecurityTest {

    private static final String CLERK_ISSUER = "https://full-mule-12.clerk.accounts.dev";
    private static final String KEY_ID = "test-kid-sweep";
    private static final String USER_A = "user_a_owner";
    private static final String USER_B = "user_b_victim";
    private static final String ALLOWED_ORIGIN = "http://localhost:3000";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean private ClerkJwksProvider clerkJwksProvider;
    @MockitoBean private TemplateRegistryService registryService;
    @MockitoBean private TemplateRecommendationService recommendationService;
    @MockitoBean private HybridTemplateDraftService draftService;
    @MockitoBean private LegalWorkspaceRepository workspaceRepository;
    @MockitoBean private WorkspaceDraftRepository draftRepository;
    @MockitoBean private PrecedentWorkspaceSearchAndRecommendService searchAndRecommendService;
    @MockitoBean private SurgicalPrecedentWeaveService surgicalWeaveService;

    private KeyPair rsaKeyPair;
    private final UUID workspaceId = UUID.randomUUID();

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        rsaKeyPair = kpg.generateKeyPair();
        when(clerkJwksProvider.getPublicKey(KEY_ID)).thenReturn(rsaKeyPair.getPublic());
        when(draftRepository.findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(UUID.class), anyString()))
                .thenReturn(List.of());
        when(searchAndRecommendService.searchPrecedents(anyString(), org.mockito.ArgumentMatchers.anyInt()))
                .thenReturn(List.of());
    }

    private String jwtFor(String subject, Instant expiresAt) {
        return Jwts.builder()
                .header().keyId(KEY_ID).and()
                .subject(subject)
                .issuer(CLERK_ISSUER)
                .issuedAt(Date.from(expiresAt.minusSeconds(600)))
                .expiration(Date.from(expiresAt))
                .signWith(rsaKeyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private String validBearer(String subject) {
        return "Bearer " + jwtFor(subject, Instant.now().plusSeconds(300));
    }

    @Test
    @DisplayName("Missing JWT -> 401 on /precedents/search (all aliases), legacy draft routes, /ai and /admin")
    void missingJwtReturns401() throws Exception {
        for (String path : List.of("/precedents/search", "/api/precedents/search", "/api/v1.0/precedents/search")) {
            mockMvc.perform(get(path).param("q", "Sushila"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error").value("unauthorized"));
        }
        // A bare legacy header is never accepted as identity.
        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("X-Clerk-User-Id", USER_A))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/workspaces/" + workspaceId + "/drafts"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/ai/test")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/admin/ingest-laws")).andExpect(status().isUnauthorized());

        verify(draftRepository, never()).findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), any());
        verify(searchAndRecommendService, never()).searchPrecedents(any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("Expired or malformed Bearer JWT -> clean JSON 401, never 500")
    void expiredOrMalformedJwtReturns401() throws Exception {
        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("Authorization", "Bearer " + jwtFor(USER_A, Instant.now().minusSeconds(300))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));
        mockMvc.perform(get("/api/precedents/search").param("q", "Sushila")
                        .header("Authorization", "Bearer not-a-jwt"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("unauthorized"));
        mockMvc.perform(get("/api/precedents/search").param("q", "Sushila")
                        .header("Authorization", "Bearer @@@.###.$$$"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("Valid JWT + mismatched X-Clerk-User-Id -> 403 on TemplateDraftController and PrecedentWeaveController")
    void spoofedHeaderReturns403() throws Exception {
        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("Authorization", validBearer(USER_A))
                        .header("X-Clerk-User-Id", USER_B))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/workspaces/" + workspaceId + "/precedents/recommended")
                        .header("Authorization", validBearer(USER_A))
                        .header("X-Clerk-User-Id", USER_B))
                .andExpect(status().isForbidden());

        verify(draftRepository, never()).findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(any(), any());
        verify(searchAndRecommendService, never()).recommendForWorkspace(any(), any(), any(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    @DisplayName("Valid JWT with matching or absent X-Clerk-User-Id succeeds and uses the JWT subject")
    void matchingHeaderAndValidJwtSucceeds() throws Exception {
        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("Authorization", validBearer(USER_A))
                        .header("X-Clerk-User-Id", USER_A))
                .andExpect(status().isOk());
        mockMvc.perform(get("/workspaces/" + workspaceId + "/drafts")
                        .header("Authorization", validBearer(USER_A)))
                .andExpect(status().isOk());
        verify(draftRepository, org.mockito.Mockito.times(2))
                .findByWorkspaceIdAndClerkUserIdOrderByUpdatedAtDesc(eq(workspaceId), eq(USER_A));

        mockMvc.perform(get("/api/precedents/search").param("q", "Sushila")
                        .header("Authorization", validBearer(USER_A)))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("CORS: preflight allows Authorization + X-Clerk-User-Id and responses expose Content-Disposition")
    void corsAllowsAuthHeadersAndExposesContentDisposition() throws Exception {
        mockMvc.perform(options("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("Access-Control-Request-Method", "DELETE")
                        .header("Access-Control-Request-Headers", "Authorization, Content-Type, X-Clerk-User-Id"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ALLOWED_ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Methods", containsString("DELETE")))
                .andExpect(header().string("Access-Control-Allow-Headers", containsString("Authorization")))
                .andExpect(header().string("Access-Control-Allow-Headers", containsString("X-Clerk-User-Id")));

        mockMvc.perform(get("/api/v1.0/workspaces/" + workspaceId + "/drafts")
                        .header("Origin", ALLOWED_ORIGIN)
                        .header("Authorization", validBearer(USER_A)))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Expose-Headers", containsString("Content-Disposition")));
    }
}
