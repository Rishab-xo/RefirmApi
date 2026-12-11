package com.app.refirm.workspace;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.model.UploadSessionStatus;
import com.app.refirm.upload.repository.UploadSessionRepository;
import com.app.refirm.workspace.controller.UserDocumentController;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadRequest;
import com.app.refirm.workspace.controller.dto.InitiateDocumentUploadResponse;
import com.app.refirm.workspace.controller.dto.UserDocumentResponse;
import com.app.refirm.workspace.domain.DocumentType;
import com.app.refirm.workspace.domain.IngestionStatus;
import com.app.refirm.workspace.entity.WorkspaceDocument;
import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetBucketLifecycleConfigurationRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.LifecycleRule;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in live end-to-end verification against real AWS S3 and Neon PostgreSQL.
 * Run only when {@code LIVE_E2E_USER_DOC_VERIFY=true}.
 */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "LIVE_E2E_USER_DOC_VERIFY", matches = "true")
class LiveUserDocumentE2EVerificationTest {

    private static final String TEST_USER_ID = "user_e2e_verify_001";

    @Autowired
    private UserDocumentController userDocumentController;

    @Autowired
    private WorkspaceDocumentRepository documentRepository;

    @Autowired
    private UploadSessionRepository uploadSessionRepository;

    @Autowired
    private AwsS3Properties awsS3Properties;

    @Autowired
    @Qualifier("awsS3Client")
    private S3Client s3Client;

    @Test
    @DisplayName("Real E2E: PDF and Image upload through presigned staging -> validation -> SHA-256 -> permanent S3 + Neon")
    void verifiesRealPdfAndImageEndToEndUpload() throws Exception {
        String pdfPathStr = System.getenv("E2E_PDF_PATH");
        String imagePathStr = System.getenv("E2E_IMAGE_PATH");
        assertNotNull(pdfPathStr, "E2E_PDF_PATH must be set");
        assertNotNull(imagePathStr, "E2E_IMAGE_PATH must be set");

        Authentication auth = new UsernamePasswordAuthenticationToken(TEST_USER_ID, "n/a", List.of());
        String bucket = awsS3Properties.userDocsBucket();

        // Check S3 bucket lifecycle configuration for staging/
        checkStagingLifecycleRule(bucket);

        // Test A: Real PDF
        verifySingleUpload(
                Path.of(pdfPathStr),
                "HC_Oral_Judgment_E2E.pdf",
                "application/pdf",
                DocumentType.JUDGMENT_PRECEDENT,
                auth,
                bucket
        );

        // Test B: Real Image (FIR JPG)
        verifySingleUpload(
                Path.of(imagePathStr),
                "FIR_Evidence_E2E.jpg",
                "image/jpeg",
                DocumentType.EVIDENCE_OTHER,
                auth,
                bucket
        );
    }

    private void verifySingleUpload(
            Path filePath,
            String fileName,
            String mimeType,
            DocumentType docType,
            Authentication auth,
            String bucket
    ) throws Exception {
        byte[] localBytes = Files.readAllBytes(filePath);
        String localSha256 = sha256Hex(localBytes);

        // 1. Initiate upload via Controller
        InitiateDocumentUploadResponse initResp = userDocumentController.initiateUpload(
                new InitiateDocumentUploadRequest(fileName, mimeType, (long) localBytes.length, null, docType),
                auth
        ).getBody();
        assertNotNull(initResp);
        assertTrue(DocumentStorageKeys.isStagingRawKey(initResp.storageKey()));

        String expectedPermanentKey = DocumentStorageKeys.userDocumentOriginalKey(TEST_USER_ID, initResp.documentId());

        // 2. Upload actual bytes directly to S3 staging via presigned PUT URL
        HttpClient httpClient = HttpClient.newHttpClient();
        HttpRequest putReq = HttpRequest.newBuilder()
                .uri(URI.create(initResp.uploadUrl()))
                .header("Content-Type", mimeType)
                .PUT(HttpRequest.BodyPublishers.ofByteArray(localBytes))
                .build();
        HttpResponse<String> putResp = httpClient.send(putReq, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, putResp.statusCode(), "Presigned PUT to S3 staging failed: " + putResp.body());

        // 3. Verify staging object EXISTS in S3 BEFORE confirm, and permanent key does NOT exist yet
        HeadObjectResponse stagingHeadBefore = s3Client.headObject(HeadObjectRequest.builder()
                .bucket(bucket)
                .key(initResp.storageKey())
                .build());
        assertEquals((long) localBytes.length, stagingHeadBefore.contentLength());
        assertFalse(s3ObjectExists(bucket, expectedPermanentKey),
                "Permanent key must NOT exist before confirmUpload");

        // 4. Confirm upload via Controller
        UserDocumentResponse confirmResp = userDocumentController.confirmUpload(initResp.documentId(), auth).getBody();
        assertNotNull(confirmResp);
        assertEquals(IngestionStatus.READY, confirmResp.ingestionStatus());

        // 5. Verify Neon WorkspaceDocument
        WorkspaceDocument doc = documentRepository
                .findByDocumentIdAndClerkUserIdAndDeletedAtIsNull(initResp.documentId(), TEST_USER_ID)
                .orElseThrow();
        assertNotNull(doc.getUploadSessionId());
        assertEquals(expectedPermanentKey, doc.getStorageObjectKey());
        assertEquals(localSha256, doc.getSha256Hash());
        assertEquals((long) localBytes.length, doc.getFileSizeBytes());
        assertNull(doc.getDeletedAt());

        // 6. Verify Neon UploadSession
        UploadSession session = uploadSessionRepository
                .findByUploadSessionIdAndClerkUserId(doc.getUploadSessionId(), TEST_USER_ID)
                .orElseThrow();
        assertEquals(UploadSessionStatus.PROMOTED, session.getStatus());
        assertEquals(initResp.storageKey(), session.getStagingKey());
        assertEquals(expectedPermanentKey, session.getPermanentKey());
        assertEquals((long) localBytes.length, session.getActualContentLength());
        assertEquals(mimeType, session.getActualContentType());
        assertNotNull(session.getETag());
        assertEquals(localSha256, session.getSha256Hash());
        assertFalse(session.isStagingCleanupPending());

        // 7. Verify S3 AFTER confirm: staging is GONE, permanent EXISTS and bytes + SHA-256 match
        assertFalse(s3ObjectExists(bucket, initResp.storageKey()),
                "Staging object must be deleted after promotion");
        assertTrue(s3ObjectExists(bucket, expectedPermanentKey),
                "Permanent object must exist after promotion");

        byte[] s3DownloadedBytes = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                .bucket(bucket)
                .key(expectedPermanentKey)
                .build()).asByteArray();
        assertEquals(localBytes.length, s3DownloadedBytes.length);
        assertArrayEquals(localBytes, s3DownloadedBytes);
        String s3Sha256 = sha256Hex(s3DownloadedBytes);
        assertEquals(localSha256, s3Sha256);

        System.out.println("=== REAL E2E VERIFIED ===");
        System.out.println("File: " + fileName);
        System.out.println("Document ID: " + doc.getDocumentId());
        System.out.println("Upload Session ID: " + session.getUploadSessionId());
        System.out.println("User ID: " + TEST_USER_ID);
        System.out.println("SHA-256: " + localSha256);
        System.out.println("S3 Permanent Key: " + expectedPermanentKey);
        System.out.println("S3 Size: " + s3DownloadedBytes.length);
        System.out.println("S3 ETag: " + session.getETag());
        System.out.println("Neon Doc Status: " + doc.getIngestionStatus());
        System.out.println("UploadSession Status: " + session.getStatus());
        System.out.println("Staging Object Exists After Confirm: false");
        System.out.println("=========================");
    }

    private void checkStagingLifecycleRule(String bucket) {
        try {
            var resp = s3Client.getBucketLifecycleConfiguration(
                    GetBucketLifecycleConfigurationRequest.builder().bucket(bucket).build());
            boolean hasStaging24h = resp.rules() != null && resp.rules().stream()
                    .anyMatch(r -> r.filter() != null
                            && "staging/".equals(r.filter().prefix())
                            && r.expiration() != null
                            && Integer.valueOf(1).equals(r.expiration().days()));
            System.out.println("S3 Lifecycle staging/ rule configured: " + hasStaging24h
                    + " (total rules=" + (resp.rules() != null ? resp.rules().size() : 0) + ")");
            if (resp.rules() != null) {
                for (LifecycleRule r : resp.rules()) {
                    System.out.println("  Rule id=" + r.id() + ", status=" + r.status()
                            + ", prefix=" + (r.filter() != null ? r.filter().prefix() : null));
                }
            }
        } catch (S3Exception e) {
            System.out.println("S3 Lifecycle check: " + e.awsErrorDetails().errorCode()
                    + " (" + e.statusCode() + ")");
        }
    }

    private boolean s3ObjectExists(String bucket, String key) {
        try {
            s3Client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
    }
}
