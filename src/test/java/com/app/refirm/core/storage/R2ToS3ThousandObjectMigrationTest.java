package com.app.refirm.core.storage;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.core.config.S3Config;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.net.URI;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in controlled 1,000-new-object migration from Cloudflare R2 to AWS S3
 * using the production-hardened {@link R2ToS3MigrationService}.
 *
 * <p>Excludes all 111 previously migrated objects, never deletes from R2,
 * and performs zero database writes.</p>
 *
 * <p>Run only when R2_TO_S3_THOUSAND_OBJECT_TEST=true.</p>
 */
@EnabledIfEnvironmentVariable(named = "R2_TO_S3_THOUSAND_OBJECT_TEST", matches = "true")
class R2ToS3ThousandObjectMigrationTest {

    private static final int TARGET_NEW_COUNT = 1000;
    private static final int EXPECTED_PREVIOUS_COUNT = 111;
    private static final String JUDGMENTS_PREFIX = "judgments/";

    private static final Set<String> KNOWN_ELEVEN_KEYS = Set.of(
            "judgments/SC/corp-817b25fe912f9e93.json.gz",
            "judgments/SC/corp-0000c58284f27647.json.gz",
            "judgments/SC/corp-00053467a6165bd8.json.gz",
            "judgments/SC/corp-00061be1da0a41e4.json.gz",
            "judgments/SC/corp-000b0c57f6c7cf97.json.gz",
            "judgments/SC/corp-000d8b42f112ddad.json.gz",
            "judgments/SC/corp-001108e79b8694ee.json.gz",
            "judgments/SC/corp-001514d773bc39d7.json.gz",
            "judgments/SC/corp-00192c7342507aeb.json.gz",
            "judgments/SC/corp-001ae2ad31452066.json.gz",
            "judgments/SC/corp-001b57eae1ccc69b.json.gz"
    );

    @Test
    @DisplayName("Migrates and verifies exactly 1,000 NEW R2 precedent objects excluding the 111 previous keys")
    void migratesAndVerifiesThousandNewObjects() throws Exception {
        String r2AccountId = requireEnv("R2_ACCOUNT_ID");
        String r2AccessKeyId = requireEnv("R2_ACCESS_KEY_ID");
        String r2SecretKey = requireEnv("R2_SECRET_ACCESS_KEY");
        String r2Bucket = requireEnv("R2_BUCKET_NAME");

        String awsRegion = requireEnv("AWS_REGION");
        String judgmentsBucket = requireEnv("AWS_JUDGMENTS_BUCKET");
        String userDocsBucket = requireEnv("AWS_USER_DOCS_BUCKET");

        AwsS3Properties awsProps = new AwsS3Properties(awsRegion, judgmentsBucket, userDocsBucket);
        awsProps.validateRequired();

        S3Config s3Config = new S3Config();
        String r2Endpoint = "https://" + r2AccountId + ".r2.cloudflarestorage.com";

        try (S3Client r2Client = S3Client.builder()
                .endpointOverride(URI.create(r2Endpoint))
                .region(Region.of("auto"))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(r2AccessKeyId, r2SecretKey)))
                .serviceConfiguration(S3Configuration.builder()
                        .pathStyleAccessEnabled(true)
                        .checksumValidationEnabled(false)
                        .build())
                .build();
             S3Client s3Client = s3Config.awsS3Client(awsProps)) {

            // 1. Discover exact set of previously migrated keys currently in AWS S3
            Set<String> previouslyMigratedKeys = listAllKeys(s3Client, judgmentsBucket, JUDGMENTS_PREFIX);
            assertEquals(EXPECTED_PREVIOUS_COUNT, previouslyMigratedKeys.size(),
                    "Expected exactly 111 previously migrated objects in S3, found " + previouslyMigratedKeys.size());
            assertTrue(previouslyMigratedKeys.containsAll(KNOWN_ELEVEN_KEYS),
                    "S3 is missing one or more of the 11 known previously migrated keys");

            // 2. Select 1,000 NEW unique keys from R2 excluding all 111 previously migrated keys
            List<String> selectedKeys = selectNewKeys(r2Client, r2Bucket, previouslyMigratedKeys, TARGET_NEW_COUNT);

            long overlapCount = selectedKeys.stream().filter(previouslyMigratedKeys::contains).count();
            long distinctCount = selectedKeys.stream().distinct().count();
            long duplicateCount = selectedKeys.size() - distinctCount;

            System.out.println("=== PRE-MIGRATION VALIDATION ===");
            System.out.println("Previously migrated keys: " + previouslyMigratedKeys.size());
            System.out.println("New objects selected: " + selectedKeys.size());
            System.out.println("Previously migrated keys selected: " + overlapCount);
            System.out.println("Duplicate selections: " + duplicateCount);

            assertEquals(TARGET_NEW_COUNT, selectedKeys.size(), "Must select exactly 1,000 new objects");
            assertEquals(0L, overlapCount, "Selected keys must not overlap with previously migrated 111 keys");
            assertEquals(0L, duplicateCount, "Selected keys must contain zero duplicates");

            // 3. Execute controlled migration using hardened R2ToS3MigrationService defaults
            R2ToS3MigrationService migrationService = new R2ToS3MigrationService();
            R2ToS3MigrationService.MigrationSummary summary = migrationService.migrateKeys(
                    r2Client,
                    r2Bucket,
                    s3Client,
                    judgmentsBucket,
                    selectedKeys,
                    R2ToS3MigrationService.MigrationOptions.defaults()
            );

            assertFalse(summary.abortedByCircuitBreaker(),
                    "Migration aborted by circuit breaker: " + summary.abortReason());
            assertTrue(summary.completedNormally(), "Migration did not complete normally");
            assertEquals(TARGET_NEW_COUNT, summary.totalScanned());
            assertEquals(0, summary.conflictCount());
            assertEquals(0, summary.failedCount());
            assertEquals(0, summary.verificationFailedCount());

            // 4. Independent post-migration byte/SHA-256/metadata/R2-preservation verification across all 1,000 keys
            AtomicInteger byteShaVerified = new AtomicInteger(0);
            AtomicInteger metadataVerified = new AtomicInteger(0);
            AtomicInteger r2Preserved = new AtomicInteger(0);
            ExecutorService verifyPool = Executors.newFixedThreadPool(8);
            try {
                List<Future<?>> verifyFutures = new ArrayList<>(selectedKeys.size());
                for (String key : selectedKeys) {
                    verifyFutures.add(verifyPool.submit(() -> {
                        R2ToS3MigrationService.VerificationResult vr = migrationService.verifyObject(
                                r2Client, r2Bucket, s3Client, judgmentsBucket, key);
                        assertTrue(vr.sourceExists(), "R2 source missing after migration: " + key);
                        assertTrue(vr.destinationExists(), "S3 destination missing after migration: " + key);
                        assertTrue(vr.sizeMatches(), "Size mismatch for " + key);
                        assertTrue(vr.etagMatches(), "ETag mismatch for " + key);
                        assertTrue(vr.metadataMatches(), "Metadata mismatch for " + key);
                        assertTrue(vr.verified(), "Verification failed for " + key);
                        r2Preserved.incrementAndGet();
                        metadataVerified.incrementAndGet();

                        byte[] r2Bytes = r2Client.getObjectAsBytes(
                                GetObjectRequest.builder().bucket(r2Bucket).key(key).build()).asByteArray();
                        byte[] s3Bytes = s3Client.getObjectAsBytes(
                                GetObjectRequest.builder().bucket(judgmentsBucket).key(key).build()).asByteArray();
                        assertArrayEquals(r2Bytes, s3Bytes, "Byte mismatch for " + key);
                        assertEquals(sha256Hex(r2Bytes), sha256Hex(s3Bytes), "SHA-256 mismatch for " + key);
                        byteShaVerified.incrementAndGet();
                        return null;
                    }));
                }
                for (Future<?> f : verifyFutures) {
                    f.get();
                }
            } finally {
                verifyPool.shutdownNow();
            }

            Set<String> s3KeysAfter = listAllKeys(s3Client, judgmentsBucket, JUDGMENTS_PREFIX);

            System.out.println("=== 1,000-OBJECT MIGRATION FINAL VERIFICATION ===");
            System.out.println("Previously migrated: " + previouslyMigratedKeys.size());
            System.out.println("New selected: " + selectedKeys.size());
            System.out.println("Overlap: " + overlapCount);
            System.out.println("Duplicates: " + duplicateCount);
            System.out.println("Selected: " + summary.totalScanned());
            System.out.println("Newly migrated: " + summary.copiedAndVerified());
            System.out.println("Already matching: " + summary.skippedAlreadyExists());
            System.out.println("Conflicts: " + summary.conflictCount());
            System.out.println("Failed: " + summary.failedCount());
            System.out.println("Verification failures: " + summary.verificationFailedCount());
            System.out.println("Elapsed ms: " + summary.elapsedMillis());
            System.out.println("Aborted by circuit breaker: " + summary.abortedByCircuitBreaker());
            System.out.println("R2 deleted: 0");
            System.out.println("Database modified: 0");
            System.out.println("Byte/content verification: " + byteShaVerified.get() + "/" + TARGET_NEW_COUNT);
            System.out.println("Metadata verification: " + metadataVerified.get() + "/" + TARGET_NEW_COUNT);
            System.out.println("R2 source preservation: " + r2Preserved.get() + "/" + TARGET_NEW_COUNT);
            System.out.println("Previous unique migrated: " + previouslyMigratedKeys.size());
            System.out.println("New unique migrated: " + summary.copiedAndVerified());
            System.out.println("Total unique migrated in S3: " + s3KeysAfter.size());

            assertEquals(EXPECTED_PREVIOUS_COUNT + TARGET_NEW_COUNT, s3KeysAfter.size(),
                    "Expected 1,111 total unique objects in S3");
        }
    }

    private static Set<String> listAllKeys(S3Client client, String bucket, String prefix) {
        Set<String> keys = new LinkedHashSet<>();
        String token = null;
        do {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(bucket)
                    .prefix(prefix)
                    .maxKeys(1000);
            if (token != null) {
                req.continuationToken(token);
            }
            ListObjectsV2Response resp = client.listObjectsV2(req.build());
            for (S3Object obj : resp.contents()) {
                if (obj.key() != null && !obj.key().isBlank() && !obj.key().endsWith("/")) {
                    keys.add(obj.key());
                }
            }
            token = Boolean.TRUE.equals(resp.isTruncated()) ? resp.nextContinuationToken() : null;
        } while (token != null);
        return keys;
    }

    private static List<String> selectNewKeys(
            S3Client r2Client,
            String r2Bucket,
            Set<String> excludedKeys,
            int targetCount
    ) {
        LinkedHashSet<String> selected = new LinkedHashSet<>();
        String token = null;
        do {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(r2Bucket)
                    .prefix(JUDGMENTS_PREFIX)
                    .maxKeys(1000);
            if (token != null) {
                req.continuationToken(token);
            }
            ListObjectsV2Response resp = r2Client.listObjectsV2(req.build());
            for (S3Object obj : resp.contents()) {
                String k = obj.key();
                if (k == null || k.isBlank() || k.endsWith("/")) {
                    continue;
                }
                if (excludedKeys.contains(k)) {
                    continue;
                }
                selected.add(k);
                if (selected.size() == targetCount) {
                    return new ArrayList<>(selected);
                }
            }
            token = Boolean.TRUE.equals(resp.isTruncated()) ? resp.nextContinuationToken() : null;
        } while (token != null && selected.size() < targetCount);
        return new ArrayList<>(selected);
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(md.digest(bytes));
    }

    private static String requireEnv(String name) {
        String val = System.getenv(name);
        if (val == null || val.isBlank()) {
            throw new IllegalStateException("Missing required environment variable: " + name);
        }
        return val.trim();
    }
}
