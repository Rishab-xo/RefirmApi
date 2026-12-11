package com.app.refirm.core.storage;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.core.config.S3Config;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.net.URI;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in controlled 10-object proof-of-concept migration from Cloudflare R2 to AWS S3.
 * Copy-only: never deletes from R2 and never modifies database rows.
 * Run only when R2_TO_S3_TEN_OBJECT_TEST=true.
 */
@EnabledIfEnvironmentVariable(named = "R2_TO_S3_TEN_OBJECT_TEST", matches = "true")
class R2ToS3TenObjectMigrationTest {

    private static final int TARGET_OBJECT_COUNT = 10;
    private static final String JUDGMENTS_PREFIX = "judgments/";

    @Test
    @DisplayName("Migrates and verifies exactly 10 existing R2 precedent objects to AWS S3")
    void migratesAndVerifiesTenObjects() throws Exception {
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

            List<String> selectedKeys = selectTenJudgmentKeys(r2Client, r2Bucket);
            assertEquals(TARGET_OBJECT_COUNT, selectedKeys.size(),
                    "Expected exactly 10 objects in '" + JUDGMENTS_PREFIX + "', found " + selectedKeys.size());

            R2ToS3MigrationService migrationService = new R2ToS3MigrationService();

            int migratedCount = 0;
            int alreadyMatchingCount = 0;
            int skippedCount = 0;
            int failedCount = 0;
            int contentPass = 0;
            int shaPass = 0;
            int r2PreservedPass = 0;
            int metadataPass = 0;

            for (int i = 0; i < selectedKeys.size(); i++) {
                String key = selectedKeys.get(i);
                int idx = i + 1;

                // 1. Source R2 HEAD + GET + SHA-256
                HeadObjectResponse r2HeadBefore = headOrNull(r2Client, r2Bucket, key);
                assertNotNull(r2HeadBefore, "Source R2 object missing: " + key);
                long r2SizeBefore = r2HeadBefore.contentLength() != null ? r2HeadBefore.contentLength() : 0L;

                ResponseBytes<GetObjectResponse> r2Obj = r2Client.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(r2Bucket).key(key).build());
                GetObjectResponse r2GetMeta = r2Obj.response();
                byte[] r2Bytes = r2Obj.asByteArray();
                String r2Sha256 = sha256Hex(r2Bytes);
                assertEquals(r2SizeBefore, r2Bytes.length, "R2 HEAD size != GET bytes length for " + key);

                // 2. Check S3 destination before copy (idempotency & conflict safety)
                HeadObjectResponse existingS3Head = headOrNull(s3Client, judgmentsBucket, key);
                String uploadLabel;
                if (existingS3Head != null) {
                    long existingSize = existingS3Head.contentLength() != null ? existingS3Head.contentLength() : -1L;
                    byte[] existingS3Bytes = s3Client.getObjectAsBytes(
                            GetObjectRequest.builder().bucket(judgmentsBucket).key(key).build()).asByteArray();
                    String existingSha = sha256Hex(existingS3Bytes);
                    if (existingSize != r2Bytes.length || !r2Sha256.equals(existingSha) || !Arrays.equals(r2Bytes, existingS3Bytes)) {
                        failedCount++;
                        fail("Destination object exists but does not match source for key '" + key
                                + "'. Migration stopped for safety.");
                    }
                    alreadyMatchingCount++;
                    skippedCount++;
                    uploadLabel = "SKIPPED_ALREADY_MATCHING";
                } else {
                    R2ToS3MigrationService.ObjectMigrationStatus status = migrationService.migrateObject(
                            r2Client,
                            r2Bucket,
                            s3Client,
                            judgmentsBucket,
                            key,
                            R2ToS3MigrationService.MigrationOptions.defaults()
                    );
                    if (status != R2ToS3MigrationService.ObjectMigrationStatus.COPIED_AND_VERIFIED) {
                        failedCount++;
                        fail("Migration failed for key '" + key + "' with status " + status);
                    }
                    migratedCount++;
                    uploadLabel = "PASS";
                }

                // 3. Verify S3 destination exists, size, byte-for-byte, SHA-256, and metadata
                HeadObjectResponse s3HeadAfter = headOrNull(s3Client, judgmentsBucket, key);
                assertNotNull(s3HeadAfter, "S3 destination object missing after copy: " + key);
                long s3SizeAfter = s3HeadAfter.contentLength() != null ? s3HeadAfter.contentLength() : -1L;
                assertEquals(r2Bytes.length, s3SizeAfter, "Size mismatch for key: " + key);

                ResponseBytes<GetObjectResponse> s3Obj = s3Client.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(judgmentsBucket).key(key).build());
                GetObjectResponse s3GetMeta = s3Obj.response();
                byte[] s3Bytes = s3Obj.asByteArray();
                String s3Sha256 = sha256Hex(s3Bytes);

                assertArrayEquals(r2Bytes, s3Bytes, "Byte mismatch for key: " + key);
                contentPass++;
                assertEquals(r2Sha256, s3Sha256, "SHA-256 mismatch for key: " + key);
                shaPass++;

                assertMetadataMatches(key, r2GetMeta, s3GetMeta);
                metadataPass++;

                // 4. Verify R2 source still exists and unchanged
                HeadObjectResponse r2HeadAfter = headOrNull(r2Client, r2Bucket, key);
                assertNotNull(r2HeadAfter, "R2 source missing after migration: " + key);
                assertEquals(r2SizeBefore, r2HeadAfter.contentLength(), "R2 source size changed: " + key);
                r2PreservedPass++;

                System.out.println("OBJECT " + idx + "/" + TARGET_OBJECT_COUNT);
                System.out.println("R2 key: " + key);
                System.out.println("R2 size: " + r2Bytes.length);
                System.out.println("R2 SHA-256: " + r2Sha256);
                System.out.println("S3 destination: s3://" + judgmentsBucket + "/" + key);
                System.out.println("S3 upload: " + uploadLabel);
                System.out.println("S3 size: " + s3SizeAfter);
                System.out.println("S3 SHA-256: " + s3Sha256);
                System.out.println("Content verification: PASS");
                System.out.println("Metadata verification: PASS");
                System.out.println("R2 unchanged: PASS");
                System.out.println("RESULT: SUCCESS");
                System.out.println();
            }

            System.out.println("10-object migration test complete");
            System.out.println("Objects selected: " + selectedKeys.size());
            System.out.println("Objects migrated: " + migratedCount);
            System.out.println("Objects already matching: " + alreadyMatchingCount);
            System.out.println("Objects skipped: " + skippedCount);
            System.out.println("Objects failed: " + failedCount);
            System.out.println("Objects deleted from R2: 0");
            System.out.println("Database rows modified: 0");
            System.out.println("Content verification: " + contentPass + "/10 PASS");
            System.out.println("SHA-256 verification: " + shaPass + "/10 PASS");
            System.out.println("R2 source preservation: " + r2PreservedPass + "/10 PASS");
            System.out.println("Metadata verification: " + metadataPass + "/10 PASS");
            System.out.println("Overall result: SUCCESS");
        }
    }

    private static List<String> selectTenJudgmentKeys(S3Client r2Client, String r2Bucket) {
        List<String> keys = new ArrayList<>();
        String continuationToken = null;
        do {
            ListObjectsV2Request.Builder req = ListObjectsV2Request.builder()
                    .bucket(r2Bucket)
                    .prefix(JUDGMENTS_PREFIX)
                    .maxKeys(25);
            if (continuationToken != null) {
                req.continuationToken(continuationToken);
            }
            ListObjectsV2Response resp = r2Client.listObjectsV2(req.build());
            for (S3Object obj : resp.contents()) {
                String k = obj.key();
                if (k != null && !k.isBlank() && !k.endsWith("/")) {
                    keys.add(k);
                    if (keys.size() == TARGET_OBJECT_COUNT) {
                        return keys;
                    }
                }
            }
            continuationToken = Boolean.TRUE.equals(resp.isTruncated()) ? resp.nextContinuationToken() : null;
        } while (continuationToken != null && keys.size() < TARGET_OBJECT_COUNT);
        return keys;
    }

    private static void assertMetadataMatches(String key, GetObjectResponse r2Meta, GetObjectResponse s3Meta) {
        assertNotNull(r2Meta, "R2 GetObjectResponse null for " + key);
        assertNotNull(s3Meta, "S3 GetObjectResponse null for " + key);

        if (r2Meta.contentType() != null && !r2Meta.contentType().isBlank()) {
            assertEquals(r2Meta.contentType(), s3Meta.contentType(), "Content-Type mismatch for " + key);
        }
        if (r2Meta.contentEncoding() != null && !r2Meta.contentEncoding().isBlank()) {
            assertEquals(r2Meta.contentEncoding(), s3Meta.contentEncoding(), "Content-Encoding mismatch for " + key);
        }
        Map<String, String> r2UserMeta = r2Meta.metadata() != null ? r2Meta.metadata() : Map.of();
        Map<String, String> s3UserMeta = s3Meta.metadata() != null ? s3Meta.metadata() : Map.of();
        for (Map.Entry<String, String> entry : r2UserMeta.entrySet()) {
            assertTrue(Objects.equals(entry.getValue(), s3UserMeta.get(entry.getKey())),
                    "User metadata mismatch for key '" + key + "', meta '" + entry.getKey() + "'");
        }
    }

    private static HeadObjectResponse headOrNull(S3Client client, String bucket, String key) {
        try {
            return client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return null;
            }
            throw e;
        }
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
