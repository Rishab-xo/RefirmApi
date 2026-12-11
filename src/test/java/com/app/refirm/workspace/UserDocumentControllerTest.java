package com.app.refirm.workspace;

import com.app.refirm.auth.ClerkJwksProvider;
import com.app.refirm.auth.ClerkJwtAuthFilter;
import com.app.refirm.auth.SecurityConfig;
import com.app.refirm.core.config.DatabaseSchemaMigrationConfig;
import com.app.refirm.core.exception.GlobalExceptionHandler;
import com.app.refirm.workspace.controller.UserDocumentController;
import com.app.refirm.workspace.controller.dto.DocumentDownloadUrlResponse;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(
        controllers = UserDocumentController.class,
        excludeFilters = @ComponentScan.Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = DatabaseSchemaMigrationConfig.class
        )
)
@Import({SecurityConfig.class, ClerkJwtAuthFilter.class, GlobalExceptionHandler.class})
@ActiveProfiles("test")
class UserDocumentControllerTest {

    private static final String CLERK_ISSUER = "https://full-mule-12.clerk.accounts.dev";
    private static final String KEY_ID = "test-kid-1";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ClerkJwksProvider clerkJwksProvider;

    @MockitoBean
    private UserDocumentStorageService userDocumentStorageService;

    private KeyPair rsaKeyPair;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        rsaKeyPair = kpg.generateKeyPair();
        when(clerkJwksProvider.getPublicKey(KEY_ID)).thenReturn(rsaKeyPair.getPublic());
    }

    @Test
    @DisplayName("Rejects unauthenticated requests and never falls back to test_user_dev or X-User-Id")
    void rejectsUnauthenticatedRequests() throws Exception {
        UUID docId = UUID.randomUUID();

        mockMvc.perform(post("/documents/upload/initiate")
                        .header("X-User-Id", "spoofed_user")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"contract.pdf\",\"mimeType\":\"application/pdf\",\"fileSizeBytes\":1024}"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(post("/documents/" + docId + "/confirm")
                        .header("X-User-Id", "spoofed_user"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(get("/documents")
                        .header("X-User-Id", "spoofed_user"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(get("/documents/" + docId + "/download")
                        .header("X-User-Id", "spoofed_user"))
                .andExpect(status().is4xxClientError());

        mockMvc.perform(delete("/documents/" + docId)
                        .header("X-User-Id", "spoofed_user"))
                .andExpect(status().is4xxClientError());

        verifyNoInteractions(userDocumentStorageService);
    }

    @Test
    @DisplayName("Initiates upload using verified Clerk JWT subject and ignores spoofed X-User-Id header")
    void initiatesUploadWithVerifiedClerkJwt() throws Exception {
        String verifiedUserId = "user_clerk_verified_99";
        UUID docId = UUID.randomUUID();
        String expectedKey = "users/" + verifiedUserId + "/documents/" + docId + "/original";

        when(userDocumentStorageService.initiateUpload(eq(verifiedUserId), any(InitiateDocumentUploadRequest.class)))
                .thenReturn(new InitiateDocumentUploadResponse(
                        docId,
                        "https://s3.ap-south-1.amazonaws.com/bucket/" + expectedKey,
                        expectedKey,
                        900L,
                        Map.of("Content-Type", "application/pdf")
                ));

        String jwt = signClerkJwt(verifiedUserId);

        mockMvc.perform(post("/documents/upload/initiate")
                        .header("Authorization", "Bearer " + jwt)
                        .header("X-User-Id", "spoofed_attacker")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"contract.pdf\",\"mimeType\":\"application/pdf\",\"fileSizeBytes\":2048}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.documentId").value(docId.toString()))
                .andExpect(jsonPath("$.storageKey").value(expectedKey))
                .andExpect(jsonPath("$.expiresInSeconds").value(900));

        verify(userDocumentStorageService, times(1))
                .initiateUpload(eq(verifiedUserId), any(InitiateDocumentUploadRequest.class));
        verify(userDocumentStorageService, never())
                .initiateUpload(eq("spoofed_attacker"), any());
        verify(userDocumentStorageService, never())
                .initiateUpload(eq("test_user_dev"), any());
    }

    @Test
    @DisplayName("Confirms upload using verified Clerk JWT subject")
    void confirmsUploadWithVerifiedClerkJwt() throws Exception {
        String verifiedUserId = "user_clerk_verified_99";
        UUID docId = UUID.randomUUID();
        Instant now = Instant.now();

        when(userDocumentStorageService.confirmUpload(verifiedUserId, docId))
                .thenReturn(new UserDocumentResponse(
                        docId,
                        null,
                        "contract.pdf",
                        "application/pdf",
                        2048L,
                        DocumentType.EVIDENCE_OTHER,
                        IngestionStatus.READY,
                        false,
                        now,
                        now
                ));

        String jwt = signClerkJwt(verifiedUserId);

        mockMvc.perform(post("/documents/" + docId + "/confirm")
                        .header("Authorization", "Bearer " + jwt)
                        .header("X-User-Id", "spoofed_attacker"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(docId.toString()))
                .andExpect(jsonPath("$.ingestionStatus").value("READY"));

        verify(userDocumentStorageService, times(1)).confirmUpload(verifiedUserId, docId);
    }

    @Test
    @DisplayName("Lists documents and generates download URL using verified Clerk JWT subject, mapping missing S3 object to 404 without AWS details")
    void listsAndDownloadsWithVerifiedClerkJwt() throws Exception {
        String verifiedUserId = "user_clerk_verified_99";
        UUID wsId = UUID.randomUUID();
        UUID docId = UUID.randomUUID();
        Instant now = Instant.now();

        when(userDocumentStorageService.listDocuments(verifiedUserId, wsId))
                .thenReturn(List.of(new UserDocumentResponse(
                        docId,
                        wsId,
                        "contract.pdf",
                        "application/pdf",
                        2048L,
                        DocumentType.CONTRACT_AGREEMENT,
                        IngestionStatus.READY,
                        false,
                        now,
                        now
                )));

        when(userDocumentStorageService.getDownloadUrl(verifiedUserId, docId))
                .thenReturn(new DocumentDownloadUrlResponse(
                        docId,
                        "https://s3.ap-south-1.amazonaws.com/bucket/presigned-get",
                        900L,
                        "contract.pdf"
                ));

        String jwt = signClerkJwt(verifiedUserId);

        mockMvc.perform(get("/documents")
                        .param("workspaceId", wsId.toString())
                        .header("Authorization", "Bearer " + jwt)
                        .header("X-User-Id", "spoofed_attacker"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].documentId").value(docId.toString()))
                .andExpect(jsonPath("$[0].workspaceId").value(wsId.toString()))
                .andExpect(jsonPath("$[0].storageObjectKey").doesNotExist());

        mockMvc.perform(get("/documents/" + docId + "/download")
                        .header("Authorization", "Bearer " + jwt)
                        .header("X-User-Id", "spoofed_attacker"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(docId.toString()))
                .andExpect(jsonPath("$.downloadUrl").value("https://s3.ap-south-1.amazonaws.com/bucket/presigned-get"))
                .andExpect(jsonPath("$.expiresInSeconds").value(900))
                .andExpect(jsonPath("$.fileName").value("contract.pdf"));

        UUID missingObjDocId = UUID.randomUUID();
        when(userDocumentStorageService.getDownloadUrl(verifiedUserId, missingObjDocId))
                .thenThrow(new StorageObjectNotFoundException("Missing S3 key"));

        mockMvc.perform(get("/documents/" + missingObjDocId + "/download")
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("STORAGE_OBJECT_NOT_FOUND"));

        verify(userDocumentStorageService).listDocuments(verifiedUserId, wsId);
        verify(userDocumentStorageService, never()).listDocuments(eq("spoofed_attacker"), any());
        verify(userDocumentStorageService, never()).listDocuments(eq("test_user_dev"), any());
    }

    @Test
    @DisplayName("Deletes document with verified Clerk JWT returning 204 No Content and maps missing/unauthorized document to 404")
    void deletesDocumentWithVerifiedClerkJwt() throws Exception {
        String verifiedUserId = "user_clerk_verified_99";
        UUID docId = UUID.randomUUID();
        UUID missingDocId = UUID.randomUUID();
        String jwt = signClerkJwt(verifiedUserId);

        doNothing().when(userDocumentStorageService).deleteDocument(verifiedUserId, docId);
        doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND, "Document not found"))
                .when(userDocumentStorageService).deleteDocument(verifiedUserId, missingDocId);

        mockMvc.perform(delete("/documents/" + docId)
                        .header("Authorization", "Bearer " + jwt)
                        .header("X-User-Id", "spoofed_attacker"))
                .andExpect(status().isNoContent());

        mockMvc.perform(delete("/documents/" + missingDocId)
                        .header("Authorization", "Bearer " + jwt))
                .andExpect(status().isNotFound());

        verify(userDocumentStorageService).deleteDocument(verifiedUserId, docId);
        verify(userDocumentStorageService, never()).deleteDocument(eq("spoofed_attacker"), any());
        verify(userDocumentStorageService, never()).deleteDocument(eq("test_user_dev"), any());
    }

    @Test
    @DisplayName("Rejects malformed, invalid-signature, and expired Clerk JWTs with 401 across all document endpoints")
    void rejectsMalformedInvalidAndExpiredJwts() throws Exception {
        UUID docId = UUID.randomUUID();

        // 1. Malformed JWT
        mockMvc.perform(get("/documents").header("Authorization", "Bearer not.a.jwt.here"))
                .andExpect(status().isUnauthorized());

        // 2. Invalid RSA signature (signed with a different keypair)
        KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
        kpg.initialize(2048);
        KeyPair roguePair = kpg.generateKeyPair();
        String rogueJwt = Jwts.builder()
                .header().keyId(KEY_ID).and()
                .subject("user_rogue")
                .issuer(CLERK_ISSUER)
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(roguePair.getPrivate(), Jwts.SIG.RS256)
                .compact();

        mockMvc.perform(post("/documents/upload/initiate")
                        .header("Authorization", "Bearer " + rogueJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"a.pdf\",\"mimeType\":\"application/pdf\",\"fileSizeBytes\":100}"))
                .andExpect(status().isUnauthorized());

        // 3. Expired JWT
        String expiredJwt = Jwts.builder()
                .header().keyId(KEY_ID).and()
                .subject("user_expired")
                .issuer(CLERK_ISSUER)
                .issuedAt(Date.from(Instant.now().minusSeconds(600)))
                .expiration(Date.from(Instant.now().minusSeconds(300)))
                .signWith(rsaKeyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();

        mockMvc.perform(post("/documents/" + docId + "/confirm")
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/documents/" + docId + "/download")
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(delete("/documents/" + docId)
                        .header("Authorization", "Bearer " + expiredJwt))
                .andExpect(status().isUnauthorized());

        verifyNoInteractions(userDocumentStorageService);
    }

    @Test
    @DisplayName("Enforces cross-user IDOR protection (404) and omits sensitive storage fields from API JSON responses")
    void enforcesCrossUserIdorAndResponseSecurity() throws Exception {
        String userB = "user_clerk_B";
        UUID userADocId = UUID.randomUUID();
        String jwtB = signClerkJwt(userB);

        when(userDocumentStorageService.confirmUpload(userB, userADocId))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Document not found: " + userADocId));
        when(userDocumentStorageService.getDownloadUrl(userB, userADocId))
                .thenThrow(new org.springframework.web.server.ResponseStatusException(
                        org.springframework.http.HttpStatus.NOT_FOUND, "Document not found: " + userADocId));
        doThrow(new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.NOT_FOUND, "Document not found: " + userADocId))
                .when(userDocumentStorageService).deleteDocument(userB, userADocId);

        mockMvc.perform(post("/documents/" + userADocId + "/confirm")
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/documents/" + userADocId + "/download")
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        mockMvc.perform(delete("/documents/" + userADocId)
                        .header("Authorization", "Bearer " + jwtB))
                .andExpect(status().isNotFound());

        // Response security: even if client sends extra JSON fields (bucket, storageKey, clerkUserId), controller binds only safe DTO fields
        UUID docId = UUID.randomUUID();
        when(userDocumentStorageService.initiateUpload(eq(userB), any(InitiateDocumentUploadRequest.class)))
                .thenReturn(new InitiateDocumentUploadResponse(
                        docId,
                        "https://s3.ap-south-1.amazonaws.com/bucket/users/user_clerk_B/documents/" + docId + "/original",
                        "users/user_clerk_B/documents/" + docId + "/original",
                        900L,
                        Map.of("Content-Type", "application/pdf")
                ));

        String body = mockMvc.perform(post("/documents/upload/initiate")
                        .header("Authorization", "Bearer " + jwtB)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fileName\":\"a.pdf\",\"mimeType\":\"application/pdf\",\"fileSizeBytes\":100,"
                                + "\"clerkUserId\":\"user_clerk_A\",\"storageBucket\":\"evil-bucket\",\"storageKey\":\"evil/key\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.storageKey").value("users/user_clerk_B/documents/" + docId + "/original"))
                .andReturn().getResponse().getContentAsString();

        org.junit.jupiter.api.Assertions.assertFalse(body.contains("evil-bucket"));
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("AWS_ACCESS_KEY"));
        org.junit.jupiter.api.Assertions.assertFalse(body.contains("storageBucket"));
    }

    private String signClerkJwt(String subject) {
        Instant now = Instant.now();
        return Jwts.builder()
                .header().keyId(KEY_ID).and()
                .subject(subject)
                .issuer(CLERK_ISSUER)
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(rsaKeyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }
}
