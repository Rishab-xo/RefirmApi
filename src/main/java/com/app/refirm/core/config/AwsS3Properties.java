package com.app.refirm.core.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Centralized AWS S3 configuration properties for private judgments and user-document buckets.
 * Credentials are never stored here; {@link software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider}
 * resolves {@code AWS_ACCESS_KEY_ID} and {@code AWS_SECRET_ACCESS_KEY} from the environment.
 */
@ConfigurationProperties(prefix = "aws.s3")
public record AwsS3Properties(
        String region,
        String judgmentsBucket,
        String userDocsBucket
) {
    public AwsS3Properties {
        region = region != null ? region.trim() : "";
        judgmentsBucket = judgmentsBucket != null ? judgmentsBucket.trim() : "";
        userDocsBucket = userDocsBucket != null ? userDocsBucket.trim() : "";
    }

    public void validateRequired() {
        if (region.isBlank()) {
            throw new IllegalStateException("Missing required AWS configuration: AWS_REGION (aws.s3.region)");
        }
        if (judgmentsBucket.isBlank()) {
            throw new IllegalStateException("Missing required AWS configuration: AWS_JUDGMENTS_BUCKET (aws.s3.judgments-bucket)");
        }
        if (userDocsBucket.isBlank()) {
            throw new IllegalStateException("Missing required AWS configuration: AWS_USER_DOCS_BUCKET (aws.s3.user-docs-bucket)");
        }
        if (judgmentsBucket.equalsIgnoreCase(userDocsBucket)) {
            throw new IllegalStateException("AWS_JUDGMENTS_BUCKET and AWS_USER_DOCS_BUCKET must be distinct buckets.");
        }
    }
}
