package com.app.refirm.core.storage;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class R2ToS3MigrationServiceTest {

    private final R2ToS3MigrationService migrationService = new R2ToS3MigrationService();

    @Test
    @DisplayName("Copies object preserving key and metadata, reuses source HeadObject, and never deletes from R2")
    void copyAndVerifyPreservingKeyAndAvoidingDuplicateHead() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        String key = "some/existing/path/123.json.gz";
        byte[] content = "compressed-json-bytes".getBytes(StandardCharsets.UTF_8);

        when(r2Client.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder()
                        .contents(S3Object.builder().key(key).size((long) content.length).build())
                        .isTruncated(false)
                        .build());

        HeadObjectResponse r2Head = HeadObjectResponse.builder()
                .contentLength((long) content.length)
                .eTag("\"abc123\"")
                .contentType("application/json")
                .contentEncoding("gzip")
                .metadata(Map.of("parser", "sc-v1.0"))
                .build();
        when(r2Client.headObject(any(HeadObjectRequest.class))).thenReturn(r2Head);

        HeadObjectResponse s3HeadAfter = HeadObjectResponse.builder()
                .contentLength((long) content.length)
                .eTag("\"abc123\"")
                .contentType("application/json")
                .contentEncoding("gzip")
                .metadata(Map.of("parser", "sc-v1.0"))
                .build();
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenThrow(NoSuchKeyException.builder().message("Missing").build())
                .thenReturn(s3HeadAfter);

        GetObjectResponse r2Meta = GetObjectResponse.builder()
                .eTag("\"abc123\"")
                .contentType("application/json")
                .contentEncoding("gzip")
                .metadata(Map.of("parser", "sc-v1.0"))
                .build();
        when(r2Client.getObjectAsBytes(any(GetObjectRequest.class)))
                .thenReturn(ResponseBytes.fromByteArray(r2Meta, content));

        R2ToS3MigrationService.MigrationSummary summary = migrationService.migrateBucket(
                r2Client, "r2-bucket", s3Client, "s3-bucket", R2ToS3MigrationService.MigrationOptions.defaults()
        );

        assertEquals(1, summary.totalScanned());
        assertEquals(1, summary.copiedAndVerified());
        assertEquals(0, summary.skippedAlreadyExists());
        assertEquals(0, summary.conflictCount());
        assertEquals(0, summary.failedCount());
        assertTrue(summary.completedNormally());
        assertFalse(summary.abortedByCircuitBreaker());

        ArgumentCaptor<PutObjectRequest> putCaptor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(putCaptor.capture(), any(RequestBody.class));
        assertEquals("s3-bucket", putCaptor.getValue().bucket());
        assertEquals(key, putCaptor.getValue().key());
        assertEquals("application/json", putCaptor.getValue().contentType());
        assertEquals("gzip", putCaptor.getValue().contentEncoding());
        assertEquals("sc-v1.0", putCaptor.getValue().metadata().get("parser"));

        // Duplicate HEAD reduction: R2 headObject called only once (reused for verification)
        verify(r2Client, times(1)).headObject(any(HeadObjectRequest.class));
        // Copy-only safety guarantee
        verify(r2Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    @DisplayName("Existing S3 object: same size + matching ETag -> SKIPPED_ALREADY_EXISTS")
    void skipsWhenSameSizeAndMatchingEtag() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        String key = "judgments/SC/SC_2020_10.json.gz";
        HeadObjectResponse head = HeadObjectResponse.builder().contentLength(512L).eTag("\"etag1\"").build();
        when(r2Client.headObject(any(HeadObjectRequest.class))).thenReturn(head);
        when(s3Client.headObject(any(HeadObjectRequest.class))).thenReturn(head);

        R2ToS3MigrationService.ObjectMigrationStatus status = migrationService.migrateObject(
                r2Client, "r2-bucket", s3Client, "s3-bucket", key, R2ToS3MigrationService.MigrationOptions.defaults()
        );

        assertEquals(R2ToS3MigrationService.ObjectMigrationStatus.SKIPPED_ALREADY_EXISTS, status);
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    @DisplayName("Existing S3 object: same size + conflicting single-part ETag -> CONFLICT")
    void detectsConflictWhenSameSizeDifferentEtag() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        String key = "judgments/SC/SC_CONFLICT_ETAG.json.gz";
        when(r2Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(512L).eTag("\"etagA\"").build());
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(512L).eTag("\"etagB\"").build());

        R2ToS3MigrationService.ObjectMigrationStatus status = migrationService.migrateObject(
                r2Client, "r2-bucket", s3Client, "s3-bucket", key, R2ToS3MigrationService.MigrationOptions.defaults()
        );

        assertEquals(R2ToS3MigrationService.ObjectMigrationStatus.CONFLICT, status);
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    @DisplayName("Existing S3 object: different size -> CONFLICT")
    void detectsConflictWhenDifferentSize() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        String key = "judgments/SC/SC_CONFLICT_SIZE.json.gz";
        when(r2Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(512L).eTag("\"etagA\"").build());
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(999L).eTag("\"etagA\"").build());

        R2ToS3MigrationService.ObjectMigrationStatus status = migrationService.migrateObject(
                r2Client, "r2-bucket", s3Client, "s3-bucket", key, R2ToS3MigrationService.MigrationOptions.defaults()
        );

        assertEquals(R2ToS3MigrationService.ObjectMigrationStatus.CONFLICT, status);
        verify(s3Client, never()).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    }

    @Test
    @DisplayName("Verification checks Content-Type, Content-Encoding, user metadata, size, and ETag")
    void verificationChecksMetadataAndHeaders() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        when(r2Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder()
                        .contentLength(500L)
                        .eTag("\"aaa\"")
                        .contentType("application/json")
                        .contentEncoding("gzip")
                        .metadata(Map.of("parser", "sc-v1.0"))
                        .build());

        // Metadata matches
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder()
                        .contentLength(500L)
                        .eTag("\"aaa\"")
                        .contentType("application/json")
                        .contentEncoding("gzip")
                        .metadata(Map.of("parser", "sc-v1.0"))
                        .build())
                // Missing contentEncoding on destination
                .thenReturn(HeadObjectResponse.builder()
                        .contentLength(500L)
                        .eTag("\"aaa\"")
                        .contentType("application/json")
                        .metadata(Map.of("parser", "sc-v1.0"))
                        .build());

        R2ToS3MigrationService.VerificationResult ok = migrationService.verifyObject(
                r2Client, "r2-bucket", s3Client, "s3-bucket", "judgments/SC/ok.json.gz");
        assertTrue(ok.verified());
        assertTrue(ok.metadataMatches());
        assertTrue(ok.sizeMatches());
        assertTrue(ok.etagMatches());

        R2ToS3MigrationService.VerificationResult metaMismatch = migrationService.verifyObject(
                r2Client, "r2-bucket", s3Client, "s3-bucket", "judgments/SC/bad-meta.json.gz");
        assertFalse(metaMismatch.verified());
        assertFalse(metaMismatch.metadataMatches());
        assertTrue(metaMismatch.sizeMatches());
    }

    @Test
    @DisplayName("Circuit breaker trips on consecutive failures, resets on success, and stops bucket migration")
    void circuitBreakerTripsAndResets() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        // Page 1: fail, ok (resets streak), fail, fail -> trips threshold=2; Page 2 must not be listed
        List<S3Object> page1 = List.of(
                S3Object.builder().key("k1").size(10L).build(),
                S3Object.builder().key("k2").size(10L).build(),
                S3Object.builder().key("k3").size(10L).build(),
                S3Object.builder().key("k4").size(10L).build()
        );
        when(r2Client.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder()
                        .contents(page1)
                        .isTruncated(true)
                        .nextContinuationToken("tok-2")
                        .build());

        when(r2Client.headObject(any(HeadObjectRequest.class))).thenAnswer(inv -> {
            String key = ((HeadObjectRequest) inv.getArgument(0)).key();
            if ("k2".equals(key)) {
                return HeadObjectResponse.builder().contentLength(10L).eTag("\"e2\"").build();
            }
            return null; // k1, k3, k4 missing -> FAILED
        });
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(10L).eTag("\"e2\"").build());

        R2ToS3MigrationService.MigrationOptions opts = new R2ToS3MigrationService.MigrationOptions(
                "", false, false, 1, 2, 10
        );
        R2ToS3MigrationService.MigrationSummary summary = migrationService.migrateBucket(
                r2Client, "r2-bucket", s3Client, "s3-bucket", opts
        );

        assertTrue(summary.abortedByCircuitBreaker());
        assertFalse(summary.completedNormally());
        assertNotNull(summary.abortReason());
        assertEquals(1, summary.skippedAlreadyExists());
        assertEquals(3, summary.failedCount());
        // Stopped before page 2
        verify(r2Client, times(1)).listObjectsV2(any(ListObjectsV2Request.class));
    }

    @Test
    @DisplayName("Respects bounded concurrency and explicit maxKeys(1000) across multiple pages")
    void boundedConcurrencyAndMultiPagePagination() {
        S3Client r2Client = mock(S3Client.class);
        S3Client s3Client = mock(S3Client.class);

        List<S3Object> page1 = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            page1.add(S3Object.builder().key("p1/k" + i).size(10L).build());
        }
        List<S3Object> page2 = new ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            page2.add(S3Object.builder().key("p2/k" + i).size(10L).build());
        }

        when(r2Client.listObjectsV2(any(ListObjectsV2Request.class)))
                .thenReturn(ListObjectsV2Response.builder()
                        .contents(page1)
                        .isTruncated(true)
                        .nextContinuationToken("page-2-token")
                        .build())
                .thenReturn(ListObjectsV2Response.builder()
                        .contents(page2)
                        .isTruncated(false)
                        .build());

        AtomicInteger active = new AtomicInteger(0);
        AtomicInteger maxObserved = new AtomicInteger(0);

        when(r2Client.headObject(any(HeadObjectRequest.class))).thenAnswer(inv -> {
            int cur = active.incrementAndGet();
            maxObserved.accumulateAndGet(cur, Math::max);
            try {
                return HeadObjectResponse.builder().contentLength(10L).eTag("\"e\"").build();
            } finally {
                active.decrementAndGet();
            }
        });
        when(s3Client.headObject(any(HeadObjectRequest.class)))
                .thenReturn(HeadObjectResponse.builder().contentLength(10L).eTag("\"e\"").build());

        R2ToS3MigrationService.MigrationOptions opts = new R2ToS3MigrationService.MigrationOptions(
                "", false, false, 3, 25, 5
        );
        R2ToS3MigrationService.MigrationSummary summary = migrationService.migrateBucket(
                r2Client, "r2-bucket", s3Client, "s3-bucket", opts
        );

        assertEquals(12, summary.totalScanned());
        assertEquals(12, summary.skippedAlreadyExists());
        assertEquals(0, summary.failedCount());
        assertTrue(summary.completedNormally());
        assertFalse(summary.abortedByCircuitBreaker());
        assertTrue(maxObserved.get() <= 3, "Max concurrent tasks exceeded maxConcurrency=3: " + maxObserved.get());

        ArgumentCaptor<ListObjectsV2Request> listCaptor = ArgumentCaptor.forClass(ListObjectsV2Request.class);
        verify(r2Client, times(2)).listObjectsV2(listCaptor.capture());
        assertEquals(1000, listCaptor.getAllValues().get(0).maxKeys());
        assertEquals(1000, listCaptor.getAllValues().get(1).maxKeys());
        assertEquals("page-2-token", listCaptor.getAllValues().get(1).continuationToken());
    }
}
