package com.app.refirm.core.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

import static org.junit.jupiter.api.Assertions.*;

class AwsS3ConfigTest {

    @Test
    @DisplayName("AwsS3Properties validates required region and distinct buckets")
    void validatesRequiredProperties() {
        AwsS3Properties valid = new AwsS3Properties(
                "ap-south-1",
                "refirmai-judgments-prod-212810920407-ap-south-1-an",
                "refirmai-user-docs-prod-212810920407-ap-south-1-an"
        );
        assertDoesNotThrow(valid::validateRequired);

        assertThrows(IllegalStateException.class,
                () -> new AwsS3Properties("", "j-bucket", "u-bucket").validateRequired());
        assertThrows(IllegalStateException.class,
                () -> new AwsS3Properties("ap-south-1", "", "u-bucket").validateRequired());
        assertThrows(IllegalStateException.class,
                () -> new AwsS3Properties("ap-south-1", "j-bucket", "").validateRequired());
        assertThrows(IllegalStateException.class,
                () -> new AwsS3Properties("ap-south-1", "same-bucket", "same-bucket").validateRequired());
    }

    @Test
    @DisplayName("S3Config builds singleton S3Client and S3Presigner using DefaultCredentialsProvider")
    void buildsS3ClientAndPresigner() {
        AwsS3Properties props = new AwsS3Properties(
                "ap-south-1",
                "refirmai-judgments-prod-212810920407-ap-south-1-an",
                "refirmai-user-docs-prod-212810920407-ap-south-1-an"
        );
        S3Config config = new S3Config();

        try (S3Client client = config.awsS3Client(props);
             S3Presigner presigner = config.awsS3Presigner(props)) {
            assertNotNull(client);
            assertNotNull(presigner);
        }
    }
}
