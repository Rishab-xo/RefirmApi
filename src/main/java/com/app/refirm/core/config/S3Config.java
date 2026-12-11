package com.app.refirm.core.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * Spring configuration for AWS S3 client and presigner beans.
 * Uses {@link DefaultCredentialsProvider} so {@code AWS_ACCESS_KEY_ID} and {@code AWS_SECRET_ACCESS_KEY}
 * are resolved from environment variables / IAM roles without hardcoding credentials.
 */
@Configuration
@EnableConfigurationProperties(AwsS3Properties.class)
@ConditionalOnProperty(name = "storage.provider", havingValue = "s3")
public class S3Config {

    private static final Logger log = LoggerFactory.getLogger(S3Config.class);

    @Bean(destroyMethod = "close")
    public S3Client awsS3Client(AwsS3Properties properties) {
        properties.validateRequired();
        Region region = Region.of(properties.region());
        log.info("Initializing AWS S3Client for region '{}' (judgmentsBucket='{}', userDocsBucket='{}')",
                region.id(), properties.judgmentsBucket(), properties.userDocsBucket());
        return S3Client.builder()
                .region(region)
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }

    @Bean(destroyMethod = "close")
    public S3Presigner awsS3Presigner(AwsS3Properties properties) {
        properties.validateRequired();
        Region region = Region.of(properties.region());
        return S3Presigner.builder()
                .region(region)
                .credentialsProvider(DefaultCredentialsProvider.create())
                .build();
    }
}
