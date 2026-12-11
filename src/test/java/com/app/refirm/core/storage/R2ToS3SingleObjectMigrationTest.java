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
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in controlled proof-of-concept test that migrates EXACTLY ONE existing object
 * from Cloudflare R2 to AWS_JUDGMENTS_BUCKET using {@link R2ToS3MigrationService}.
 *
 * <p>Copy-only: never deletes from R2 and never modifies database rows.</p>
 * <p>Run only when R2_TO_S3_SINGLE_OBJECT_TEST=true.</p>
 */
@EnabledIfEnvironmentVariable(named = "R2_TO_S3_SINGLE_OBJECT_TEST", matches = "true")
class R2ToS3SingleObjectMigrationTest {

    @Test
    @DisplayName("Migrates exactly one existing R2 object to AWS_JUDGMENTS_BUCKET and verifies byte-for-byte integrity")
    void migratesSingleObjectFromR2ToS3() throws Exception {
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

            String objectKey = resolveSingleObjectKey(r2Client, r2Bucket);
            assertNotNull(objectKey, "Could not find an existing R2 object key to test.");
            assertFalse(objectKey.isBlank(), "Resolved R2 object key must not be blank.");

            // 1. Verify source exists in R2 before copying
            HeadObjectResponse r2HeadBefore = headOrNull(r2Client, r2Bucket, objectKey);
            assertNotNull(r2HeadBefore, "Source R2 object does not exist: " + objectKey);
            long r2SizeBefore = r2HeadBefore.contentLength() != null ? r2HeadBefore.contentLength() : 0L;

            System.out.println("Selected R2 object:");
            System.out.println("key: " + objectKey);
            System.out.println("size: " + r2SizeBefore);

            ResponseBytes<GetObjectResponse> r2Obj = r2Client.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(r2Bucket).key(objectKey).build());
            byte[] r2Bytes = r2Obj.asByteArray();
            String r2Sha256 = sha256Hex(r2Bytes);

            System.out.println("R2 source:");
            System.out.println("bucket: " + r2Bucket);
            System.out.println("key: " + objectKey);
            System.out.println("size: " + r2Bytes.length);
            System.out.println("sha256: " + r2Sha256);

            System.out.println("S3 destination:");
            System.out.println("bucket: " + judgmentsBucket);
            System.out.println("key: " + objectKey);

            // 2. Idempotency check if already exists in S3
            HeadObjectResponse existingS3Head = headOrNull(s3Client, judgmentsBucket, objectKey);
            boolean copiedNow = false;
            if (existingS3Head != null) {
                long existingS3Size = existingS3Head.contentLength() != null ? existingS3Head.contentLength() : -1L;
                if (existingS3Size != r2Bytes.length) {
                    fail("Destination object exists but does not match source. Migration stopped for safety.");
                }
                byte[] existingS3Bytes = s3Client.getObjectAsBytes(
                        GetObjectRequest.builder().bucket(judgmentsBucket).key(objectKey).build()).asByteArray();
                if (!r2Sha256.equals(sha256Hex(existingS3Bytes))) {
                    fail("Destination object exists but does not match source. Migration stopped for safety.");
                }
                System.out.println("SKIPPED_ALREADY_EXISTS_AND_MATCHES");
            } else {
                // 3. Copy using existing R2ToS3MigrationService (never deletes from R2)
                R2ToS3MigrationService migrationService = new R2ToS3MigrationService();
                R2ToS3MigrationService.ObjectMigrationStatus status = migrationService.migrateObject(
                        r2Client,
                        r2Bucket,
                        s3Client,
                        judgmentsBucket,
                        objectKey,
                        R2ToS3MigrationService.MigrationOptions.defaults()
                );
                assertEquals(R2ToS3MigrationService.ObjectMigrationStatus.COPIED_AND_VERIFIED, status);
                copiedNow = true;
            }

            // 4. Verify S3 object exists & size matches
            HeadObjectResponse s3HeadAfter = headOrNull(s3Client, judgmentsBucket, objectKey);
            assertNotNull(s3HeadAfter, "Destination S3 object missing after migration");
            long s3SizeAfter = s3HeadAfter.contentLength() != null ? s3HeadAfter.contentLength() : -1L;
            assertEquals(r2Bytes.length, s3SizeAfter, "R2 size != S3 size");

            // 5. Strongest verification: byte-for-byte comparison
            byte[] s3Bytes = s3Client.getObjectAsBytes(
                    GetObjectRequest.builder().bucket(judgmentsBucket).key(objectKey).build()).asByteArray();
            assertArrayEquals(r2Bytes, s3Bytes, "R2 bytes != S3 bytes");
            assertEquals(r2Sha256, sha256Hex(s3Bytes), "SHA-256 digest mismatch");

            // 6. Verify R2 was NOT modified
            HeadObjectResponse r2HeadAfter = headOrNull(r2Client, r2Bucket, objectKey);
            assertNotNull(r2HeadAfter, "R2 object missing after migration!");
            assertEquals(r2SizeBefore, r2HeadAfter.contentLength(), "R2 object size changed!");

            System.out.println("========== R2 -> S3 SINGLE OBJECT TEST ==========");
            System.out.println("Source R2:");
            System.out.println("Key: " + objectKey);
            System.out.println("Size: " + r2Bytes.length + " bytes");
            System.out.println("Destination S3:");
            System.out.println("Bucket: " + judgmentsBucket);
            System.out.println("Key: " + objectKey);
            System.out.println("Source exists: PASS");
            System.out.println("S3 upload: " + (copiedNow ? "PASS" : "SKIPPED_ALREADY_EXISTS_AND_MATCHES"));
            System.out.println("S3 object exists: PASS");
            System.out.println("Size verification: PASS");
            System.out.println("Byte/content verification: PASS");
            System.out.println("R2 unchanged: PASS");
            System.out.println("Migration result: SUCCESS");
            System.out.println("Objects migrated: " + (copiedNow ? 1 : 0));
            System.out.println("Objects deleted from R2: 0");
            System.out.println("Database rows modified: 0");
        }
    }

    private static String resolveSingleObjectKey(S3Client r2Client, String r2Bucket) {
        String explicitKey = System.getenv("R2_TEST_OBJECT_KEY");
        if (explicitKey != null && !explicitKey.isBlank()) {
            return explicitKey.trim();
        }

        // Prefer one existing r2_object_key from legal_precedent_index (read-only SELECT)
        String dbUri = System.getenv("NEONDB_URI");
        String dbPass = System.getenv("NEONDB_PASS");
        if (dbUri != null && !dbUri.isBlank() && dbPass != null && !dbPass.isBlank()) {
            try (Connection conn = DriverManager.getConnection(dbUri, "neondb_owner", dbPass);
                 PreparedStatement ps = conn.prepareStatement(
                         "SELECT r2_object_key FROM legal_precedent_index " +
                         "WHERE r2_object_key IS NOT NULL AND btrim(r2_object_key) <> '' LIMIT 1");
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return rs.getString("r2_object_key").trim();
                }
            } catch (Exception ignored) {
                // Fall through to listing 1 key directly from R2
            }
        }

        ListObjectsV2Response list = r2Client.listObjectsV2(ListObjectsV2Request.builder()
                .bucket(r2Bucket)
                .maxKeys(5)
                .build());
        for (S3Object obj : list.contents()) {
            if (obj.key() != null && !obj.key().isBlank() && !obj.key().endsWith("/")) {
                return obj.key();
            }
        }
        return null;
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
