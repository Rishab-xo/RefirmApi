package com.app.refirm.workspace;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.workspace.service.DocumentStorageException;
import com.app.refirm.workspace.service.DocumentStorageKeys;
import com.app.refirm.workspace.service.S3WorkspaceStorageService;
import com.app.refirm.workspace.service.StorageObjectNotFoundException;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.CopyObjectResponse;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class S3WorkspaceStorageServiceTest {

    private static final String USER_DOCS_BUCKET = "refirmai-user-docs-prod-212810920407-ap-south-1-an";

    private S3WorkspaceStorageService createService(S3Client client, S3Presigner presigner) {
        AwsS3Properties props = new AwsS3Properties(
                "ap-south-1",
                "refirmai-judgments-prod-212810920407-ap-south-1-an",
                USER_DOCS_BUCKET
        );
        return new S3WorkspaceStorageService(props, client, presigner);
    }

    @Test
    @DisplayName("Generates private presigned PUT URL for canonical user document key and legacy workspace key")
    void generatesPresignedPutUrl() throws Exception {
        S3Client mockS3 = mock(S3Client.class);
        S3Presigner mockPresigner = mock(S3Presigner.class);
        PresignedPutObjectRequest presignedMock = mock(PresignedPutObjectRequest.class);
        when(presignedMock.url()).thenReturn(URI.create("https://example-s3.amazonaws.com/presigned-put").toURL());
        when(mockPresigner.presignPutObject(any(PutObjectPresignRequest.class))).thenReturn(presignedMock);

        S3WorkspaceStorageService service = createService(mockS3, mockPresigner);
        assertTrue(service.isConfigured());
        assertEquals(USER_DOCS_BUCKET, service.bucketName());

        String userDocKey = DocumentStorageKeys.userDocumentOriginalKey("user123", "document456");
        assertEquals("users/user123/documents/document456/original", userDocKey);

        WorkspaceStoragePort.PresignedUpload upload = service.generatePresignedPutUrl(
                userDocKey, "application/pdf", 1024L, Duration.ofMinutes(15)
        );

        assertEquals("https://example-s3.amazonaws.com/presigned-put", upload.uploadUrl());
        assertEquals(900L, upload.expiresInSeconds());
        assertEquals("application/pdf", upload.requiredHeaders().get("Content-Type"));
        assertEquals("1024", upload.requiredHeaders().get("Content-Length"));

        ArgumentCaptor<PutObjectPresignRequest> putCaptor = ArgumentCaptor.forClass(PutObjectPresignRequest.class);
        verify(mockPresigner).presignPutObject(putCaptor.capture());
        assertEquals(USER_DOCS_BUCKET, putCaptor.getValue().putObjectRequest().bucket());
        assertEquals(userDocKey, putCaptor.getValue().putObjectRequest().key());
        assertEquals("application/pdf", putCaptor.getValue().putObjectRequest().contentType());
        assertEquals(1024L, putCaptor.getValue().putObjectRequest().contentLength());

        // Staging key and legacy workspaces/ key both work
        String stagingKey = DocumentStorageKeys.stagingRawKey("user123", "session-789");
        WorkspaceStoragePort.PresignedUpload stagingUpload = service.generatePresignedPutUrl(
                stagingKey, "application/pdf", 2048L, Duration.ofMinutes(10)
        );
        assertEquals(600L, stagingUpload.expiresInSeconds());
        assertEquals("2048", stagingUpload.requiredHeaders().get("Content-Length"));

        String legacyKey = "workspaces/ws-123/doc-456/bail.pdf";
        WorkspaceStoragePort.PresignedUpload legacyUpload = service.generatePresignedPutUrl(
                legacyKey, "application/pdf", 512L, Duration.ofMinutes(10)
        );
        assertEquals(600L, legacyUpload.expiresInSeconds());

        assertThrows(IllegalArgumentException.class,
                () -> service.generatePresignedPutUrl(stagingKey, "application/pdf", 0L, Duration.ofMinutes(10)));
        assertThrows(IllegalArgumentException.class,
                () -> service.generatePresignedPutUrl(stagingKey, "application/pdf", -5L, Duration.ofMinutes(10)));
    }

    @Test
    @DisplayName("Real S3Presigner signs both Content-Type and Content-Length headers into presigned PUT URL")
    void realPresignerSignsContentTypeAndContentLength() {
        S3Client mockS3 = mock(S3Client.class);
        try (S3Presigner realPresigner = S3Presigner.builder()
                .region(Region.AP_SOUTH_1)
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create("AKIAIOSFODNN7EXAMPLE", "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY")))
                .build()) {
            S3WorkspaceStorageService service = createService(mockS3, realPresigner);
            String stagingKey = DocumentStorageKeys.stagingRawKey("user123", "session-001");

            WorkspaceStoragePort.PresignedUpload upload = service.generatePresignedPutUrl(
                    stagingKey, "application/pdf", 4096L, Duration.ofMinutes(10)
            );

            assertTrue(upload.uploadUrl().contains("X-Amz-SignedHeaders="));
            assertTrue(upload.uploadUrl().contains("content-length"));
            assertTrue(upload.uploadUrl().contains("content-type"));
            assertEquals("application/pdf", upload.requiredHeaders().get("Content-Type"));
            assertEquals("4096", upload.requiredHeaders().get("Content-Length"));
        }
    }

    @Test
    @DisplayName("Generates private presigned GET URL with configured bucket and canonical original key")
    void generatesPresignedGetUrl() throws Exception {
        S3Client mockS3 = mock(S3Client.class);
        S3Presigner mockPresigner = mock(S3Presigner.class);
        PresignedGetObjectRequest presignedGet = mock(PresignedGetObjectRequest.class);
        when(presignedGet.url()).thenReturn(URI.create("https://example-s3.amazonaws.com/presigned-get").toURL());
        when(mockPresigner.presignGetObject(any(GetObjectPresignRequest.class))).thenReturn(presignedGet);

        S3WorkspaceStorageService service = createService(mockS3, mockPresigner);
        String key = DocumentStorageKeys.userDocumentOriginalKey("user123", "document456");

        WorkspaceStoragePort.PresignedDownload download = service.generatePresignedGetUrl(
                key, "Sharma_vs_ABC.pdf", "application/pdf", Duration.ofMinutes(5)
        );

        assertEquals("https://example-s3.amazonaws.com/presigned-get", download.downloadUrl());
        assertEquals(300L, download.expiresInSeconds());

        ArgumentCaptor<GetObjectPresignRequest> getCaptor = ArgumentCaptor.forClass(GetObjectPresignRequest.class);
        verify(mockPresigner).presignGetObject(getCaptor.capture());
        GetObjectRequest getReq = getCaptor.getValue().getObjectRequest();
        assertEquals(USER_DOCS_BUCKET, getReq.bucket());
        assertEquals(key, getReq.key());
        assertEquals("attachment; filename=\"Sharma_vs_ABC.pdf\"", getReq.responseContentDisposition());
        assertEquals("application/pdf", getReq.responseContentType());
    }

    @Test
    @DisplayName("Supports existence check, head, download, delete, and rejects derived or unauthorized keys")
    void existsHeadDownloadDeleteAndValidation() {
        S3Client mockS3 = mock(S3Client.class);
        S3Presigner mockPresigner = mock(S3Presigner.class);
        S3WorkspaceStorageService service = createService(mockS3, mockPresigner);

        String userDocKey = DocumentStorageKeys.userDocumentOriginalKey("user123", "document456");

        when(mockS3.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(42L).contentType("application/pdf").eTag("\"abc123\"").build())
                .thenThrow(NoSuchKeyException.builder().message("Missing").build())
                .thenReturn(HeadObjectResponse.builder().contentLength(42L).contentType("application/pdf").eTag("\"abc123\"").build())
                .thenThrow(NoSuchKeyException.builder().message("Missing").build());

        assertTrue(service.exists(userDocKey));
        assertFalse(service.exists(userDocKey));

        WorkspaceStoragePort.StoredObjectHead head = service.headObject(userDocKey);
        assertEquals(42L, head.contentLengthBytes());
        assertEquals("application/pdf", head.contentType());
        assertEquals("\"abc123\"", head.eTag());
        assertThrows(StorageObjectNotFoundException.class, () -> service.headObject(userDocKey));

        ArgumentCaptor<HeadObjectRequest> headCaptor = ArgumentCaptor.forClass(HeadObjectRequest.class);
        verify(mockS3, times(4)).headObject(headCaptor.capture());
        assertEquals(USER_DOCS_BUCKET, headCaptor.getValue().bucket());
        assertEquals(userDocKey, headCaptor.getValue().key());

        byte[] payload = "pdf-bytes".getBytes(StandardCharsets.UTF_8);
        when(mockS3.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), payload));
        assertArrayEquals(payload, service.downloadBytes(userDocKey));

        service.deleteObject(userDocKey);
        ArgumentCaptor<DeleteObjectRequest> delCaptor = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(mockS3).deleteObject(delCaptor.capture());
        assertEquals(USER_DOCS_BUCKET, delCaptor.getValue().bucket());
        assertEquals(userDocKey, delCaptor.getValue().key());

        // Wraps non-404 S3Exception in DocumentStorageException instead of leaking SDK exception
        when(mockS3.headObject(any(HeadObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("S3 error").build());
        assertThrows(DocumentStorageException.class, () -> service.exists(userDocKey));

        // Rejects derived/matter/non-user keys
        assertThrows(IllegalArgumentException.class,
                () -> service.generatePresignedPutUrl("users/user123/documents/document456/derived", "application/pdf", 10L, Duration.ofMinutes(5)));
        assertThrows(IllegalArgumentException.class,
                () -> service.generatePresignedGetUrl("users/user123/documents/document456/derived/ocr.json.gz", Duration.ofMinutes(5)));
        assertThrows(IllegalArgumentException.class,
                () -> service.headObject("users/user123/matters/m1/documents/document456/original"));
        assertThrows(IllegalArgumentException.class, () -> service.headObject("judgments/SC/1.json.gz"));
    }

    @Test
    @DisplayName("Supports server-side copyObject from staging to permanent key and maps missing/failed responses")
    void copiesObjectBetweenValidKeys() {
        S3Client mockS3 = mock(S3Client.class);
        S3Presigner mockPresigner = mock(S3Presigner.class);
        S3WorkspaceStorageService service = createService(mockS3, mockPresigner);

        String stagingKey = DocumentStorageKeys.stagingRawKey("user123", "session-1");
        String permanentKey = DocumentStorageKeys.userDocumentOriginalKey("user123", "doc-1");

        when(mockS3.copyObject(any(CopyObjectRequest.class)))
                .thenReturn(CopyObjectResponse.builder().build());

        service.copyObject(stagingKey, permanentKey);

        ArgumentCaptor<CopyObjectRequest> copyCaptor = ArgumentCaptor.forClass(CopyObjectRequest.class);
        verify(mockS3).copyObject(copyCaptor.capture());
        assertEquals(USER_DOCS_BUCKET, copyCaptor.getValue().sourceBucket());
        assertEquals(stagingKey, copyCaptor.getValue().sourceKey());
        assertEquals(USER_DOCS_BUCKET, copyCaptor.getValue().destinationBucket());
        assertEquals(permanentKey, copyCaptor.getValue().destinationKey());

        // Missing source throws StorageObjectNotFoundException
        when(mockS3.copyObject(any(CopyObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("No such source").build());
        assertThrows(StorageObjectNotFoundException.class, () -> service.copyObject(stagingKey, permanentKey));

        // Non-404 S3 error throws DocumentStorageException
        when(mockS3.copyObject(any(CopyObjectRequest.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("Copy failed").build());
        assertThrows(DocumentStorageException.class, () -> service.copyObject(stagingKey, permanentKey));

        // Invalid destination key is rejected
        assertThrows(IllegalArgumentException.class,
                () -> service.copyObject(stagingKey, "users/user123/documents/doc-1/derived"));
    }

    @Test
    @DisplayName("Supports putObjectBytes on S3 for canonical, staging, and legacy .docx archival keys")
    void putsObjectBytesToS3() throws Exception {
        S3Client mockS3 = mock(S3Client.class);
        S3Presigner mockPresigner = mock(S3Presigner.class);
        S3WorkspaceStorageService service = createService(mockS3, mockPresigner);

        String docxKey = "workspaces/ws-123/drafts/draft-456/petition.docx";
        byte[] payload = "docx-binary-content".getBytes(StandardCharsets.UTF_8);
        String mime = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

        when(mockS3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenReturn(PutObjectResponse.builder().build());

        service.putObjectBytes(docxKey, mime, payload);

        ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        ArgumentCaptor<RequestBody> bodyCaptor = ArgumentCaptor.forClass(RequestBody.class);
        verify(mockS3).putObject(putCaptor.capture(), bodyCaptor.capture());

        assertEquals(USER_DOCS_BUCKET, putCaptor.getValue().bucket());
        assertEquals(docxKey, putCaptor.getValue().key());
        assertEquals(mime, putCaptor.getValue().contentType());
        assertEquals((long) payload.length, putCaptor.getValue().contentLength());
        assertArrayEquals(payload, bodyCaptor.getValue().contentStreamProvider().newStream().readAllBytes());

        when(mockS3.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(S3Exception.builder().statusCode(500).message("Put failed").build());
        assertThrows(DocumentStorageException.class, () -> service.putObjectBytes(docxKey, mime, payload));
    }
}
