package com.app.refirm.workspace.service;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * Dedicated Cloudflare R2 storage client for confidential workspace PDFs/images.
 * Targets strictly {@code app.storage.r2.workspace.bucket} (never the public precedent bucket)
 * and remains gracefully disabled when R2 workspace environment variables are absent.
 */
@Service
public class R2WorkspaceStorageService implements WorkspaceStoragePort {

    private static final Logger log = LoggerFactory.getLogger(R2WorkspaceStorageService.class);
    private static final String FORBIDDEN_PRECEDENT_BUCKET = "refirm-precedents";

    private final String bucketName;
    private final String accountId;
    private final String accessKeyId;
    private final String secretAccessKey;

    private S3Client s3Client;
    private S3Presigner s3Presigner;

    @Autowired
    public R2WorkspaceStorageService(
            @Value("${app.storage.r2.workspace.bucket:}") String bucketName,
            @Value("${app.storage.r2.workspace.account-id:}") String accountId,
            @Value("${app.storage.r2.workspace.access-key-id:}") String accessKeyId,
            @Value("${app.storage.r2.workspace.secret-access-key:}") String secretAccessKey
    ) {
        this.bucketName = bucketName != null ? bucketName.trim() : "";
        this.accountId = accountId != null ? accountId.trim() : "";
        this.accessKeyId = accessKeyId != null ? accessKeyId.trim() : "";
        this.secretAccessKey = secretAccessKey != null ? secretAccessKey.trim() : "";
    }

    R2WorkspaceStorageService(String bucketName, S3Client s3Client, S3Presigner s3Presigner) {
        this.bucketName = bucketName != null ? bucketName.trim() : "";
        this.accountId = "test-account";
        this.accessKeyId = "test-key";
        this.secretAccessKey = "test-secret";
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
    }

    @PostConstruct
    public void init() {
        if (bucketName.isBlank() || accountId.isBlank() || accessKeyId.isBlank() || secretAccessKey.isBlank()) {
            log.info("Private workspace R2 storage disabled (missing app.storage.r2.workspace.* credentials or bucket).");
            return;
        }
        if (FORBIDDEN_PRECEDENT_BUCKET.equalsIgnoreCase(bucketName)) {
            throw new IllegalStateException(
                    "app.storage.r2.workspace.bucket must NEVER point to public precedent bucket '" + FORBIDDEN_PRECEDENT_BUCKET + "'."
            );
        }

        String endpoint = "https://" + accountId + ".r2.cloudflarestorage.com";
        StaticCredentialsProvider creds = StaticCredentialsProvider.create(
                AwsBasicCredentials.create(accessKeyId, secretAccessKey)
        );
        S3Configuration r2Config = S3Configuration.builder()
                .pathStyleAccessEnabled(true)
                .chunkedEncodingEnabled(false)
                .build();

        this.s3Client = S3Client.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of("auto"))
                .credentialsProvider(creds)
                .serviceConfiguration(r2Config)
                .build();

        this.s3Presigner = S3Presigner.builder()
                .endpointOverride(URI.create(endpoint))
                .region(Region.of("auto"))
                .credentialsProvider(creds)
                .serviceConfiguration(r2Config)
                .build();

        log.info("Initialized private Cloudflare R2 workspace storage for bucket '{}'", bucketName);
    }

    @PreDestroy
    public void shutdown() {
        if (s3Presigner != null) {
            try {
                s3Presigner.close();
            } catch (Exception ignored) {}
        }
        if (s3Client != null) {
            try {
                s3Client.close();
            } catch (Exception ignored) {}
        }
    }

    @Override
    public boolean isConfigured() {
        return !bucketName.isBlank() && s3Client != null && s3Presigner != null;
    }

    @Override
    public PresignedUpload generatePresignedPutUrl(String key, String contentType, long contentLength, Duration expiry) {
        requireConfigured();
        validateWorkspaceKey(key);
        Duration effectiveExpiry = expiry != null && !expiry.isNegative() && !expiry.isZero()
                ? expiry
                : Duration.ofMinutes(15);
        String normalizedContentType = (contentType != null && !contentType.isBlank())
                ? contentType.trim()
                : "application/octet-stream";

        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .contentType(normalizedContentType)
                .build();

        PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                .signatureDuration(effectiveExpiry)
                .putObjectRequest(putRequest)
                .build();

        PresignedPutObjectRequest presigned = s3Presigner.presignPutObject(presignRequest);
        return new PresignedUpload(
                presigned.url().toExternalForm(),
                Map.of("Content-Type", normalizedContentType),
                effectiveExpiry.getSeconds()
        );
    }

    @Override
    public StoredObjectHead headObject(String key) {
        requireConfigured();
        validateWorkspaceKey(key);
        try {
            HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(bucketName)
                    .key(key)
                    .build());
            long bytes = head.contentLength() != null ? head.contentLength() : 0L;
            return new StoredObjectHead(bytes, head.contentType());
        } catch (NoSuchKeyException e) {
            throw new IllegalStateException("Uploaded object not found in R2 at key: " + key, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new IllegalStateException("Uploaded object not found in R2 at key: " + key, e);
            }
            throw e;
        }
    }

    @Override
    public byte[] downloadBytes(String key) {
        requireConfigured();
        validateWorkspaceKey(key);
        ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .build());
        return response.asByteArray();
    }

    @Override
    public void deleteObject(String key) {
        requireConfigured();
        validateWorkspaceKey(key);
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .build());
    }

    @Override
    public void putObjectBytes(String key, String contentType, byte[] bytes) {
        requireConfigured();
        validateWorkspaceKey(key);
        String effectiveContentType = (contentType != null && !contentType.isBlank())
                ? contentType.trim()
                : "application/octet-stream";
        PutObjectRequest putRequest = PutObjectRequest.builder()
                .bucket(bucketName)
                .key(key)
                .contentType(effectiveContentType)
                .build();
        s3Client.putObject(putRequest, RequestBody.fromBytes(bytes != null ? bytes : new byte[0]));
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new IllegalStateException("Private Cloudflare R2 workspace storage is not configured.");
        }
    }

    private void validateWorkspaceKey(String key) {
        if (key == null || !key.startsWith("workspaces/")) {
            throw new IllegalArgumentException("Invalid workspace R2 object key: must start with 'workspaces/'");
        }
    }
}
