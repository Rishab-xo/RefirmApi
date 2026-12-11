package com.app.refirm.core.storage;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.core.config.S3Config;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Opt-in live AWS S3 connectivity test using ONLY the empty user-documents bucket.
 * Never touches the judgments bucket. Run only when AWS_S3_INTEGRATION_TEST=true.
 */
@EnabledIfEnvironmentVariable(named = "AWS_S3_INTEGRATION_TEST", matches = "true")
class S3ConnectivityIntegrationTest {

    private static final String TEST_KEY = "_healthcheck/s3-connectivity-test.txt";
    private static final String PAYLOAD_TEXT = "RefirmAI AWS S3 connectivity test";

    private static boolean isSet(String val) {
        return val != null && !val.isBlank();
    }

    @Test
    @DisplayName("Verifies put, head, read, delete, and deletion confirmation on AWS_USER_DOCS_BUCKET")
    void verifiesUserDocsBucketConnectivity() {
        String region = System.getenv("AWS_REGION");
        String accessKeyId = System.getenv("AWS_ACCESS_KEY_ID");
        String secretAccessKey = System.getenv("AWS_SECRET_ACCESS_KEY");
        String judgmentsBucket = System.getenv("AWS_JUDGMENTS_BUCKET");
        String userDocsBucket = System.getenv("AWS_USER_DOCS_BUCKET");

        System.out.println("AWS S3 connectivity test");
        System.out.println("AWS_REGION configured: " + isSet(region) + (isSet(region) ? " (" + region.trim() + ")" : ""));
        System.out.println("AWS_ACCESS_KEY_ID configured: " + isSet(accessKeyId));
        System.out.println("AWS_SECRET_ACCESS_KEY configured: " + isSet(secretAccessKey));
        System.out.println("AWS_JUDGMENTS_BUCKET configured: " + isSet(judgmentsBucket));
        System.out.println("AWS_USER_DOCS_BUCKET configured: " + isSet(userDocsBucket));

        AwsS3Properties props = new AwsS3Properties(region, judgmentsBucket, userDocsBucket);
        props.validateRequired();

        S3Config config = new S3Config();
        byte[] payload = PAYLOAD_TEXT.getBytes(StandardCharsets.UTF_8);
        boolean uploaded = false;
        boolean deleted = false;

        try (S3Client s3 = config.awsS3Client(props)) {
            try {
                // 1. PUT object
                s3.putObject(
                        PutObjectRequest.builder()
                                .bucket(props.userDocsBucket())
                                .key(TEST_KEY)
                                .contentType("text/plain")
                                .build(),
                        RequestBody.fromBytes(payload)
                );
                uploaded = true;
                System.out.println("PUT object: PASS");

                // 2. HEAD object (verify exists & content length)
                HeadObjectResponse head = s3.headObject(
                        HeadObjectRequest.builder()
                                .bucket(props.userDocsBucket())
                                .key(TEST_KEY)
                                .build()
                );
                assertNotNull(head);
                assertEquals((long) payload.length, head.contentLength());
                System.out.println("HEAD object: PASS");

                // 3. GET object & verify content
                byte[] downloaded = s3.getObjectAsBytes(
                        GetObjectRequest.builder()
                                .bucket(props.userDocsBucket())
                                .key(TEST_KEY)
                                .build()
                ).asByteArray();
                System.out.println("GET object: PASS");

                assertArrayEquals(payload, downloaded);
                System.out.println("Content verification: PASS");
            } finally {
                // 4. DELETE object (always attempt cleanup if PUT succeeded)
                if (uploaded && !deleted) {
                    s3.deleteObject(DeleteObjectRequest.builder()
                            .bucket(props.userDocsBucket())
                            .key(TEST_KEY)
                            .build());
                    deleted = true;
                    System.out.println("DELETE object: PASS");
                }
            }

            // 5. Verify deletion (NoSuchKeyException or 404)
            boolean missing = false;
            try {
                s3.headObject(HeadObjectRequest.builder()
                        .bucket(props.userDocsBucket())
                        .key(TEST_KEY)
                        .build());
            } catch (NoSuchKeyException e) {
                missing = true;
            } catch (S3Exception e) {
                if (e.statusCode() == 404) {
                    missing = true;
                } else {
                    throw e;
                }
            }
            assertTrue(missing, "Expected test object to be deleted from S3");
            System.out.println("Verify deletion: PASS");
            System.out.println("AWS S3 connectivity: SUCCESS");
        }
    }
}
