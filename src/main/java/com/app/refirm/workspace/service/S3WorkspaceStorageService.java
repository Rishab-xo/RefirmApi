package com.app.refirm.workspace.service;

import com.app.refirm.core.config.AwsS3Properties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.CopyObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.GetObjectPresignRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedGetObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

import java.time.Duration;
import java.util.Map;

/**
 * Private AWS S3 implementation of {@link WorkspaceStoragePort} for confidential user and workspace documents.
 * Supports canonical {@code users/{clerkUserId}/documents/{documentId}/original} keys and legacy
 * {@code workspaces/...} keys using private presigned URLs without public access or ACLs.
 */
@Service
@Primary
@ConditionalOnProperty(name = "storage.provider", havingValue = "s3")
public class S3WorkspaceStorageService implements WorkspaceStoragePort {

    private static final Duration DEFAULT_PRESIGN_EXPIRY = Duration.ofMinutes(15);

    private final String userDocsBucket;
    private final S3Client s3Client;
    private final S3Presigner s3Presigner;

    @Autowired
    public S3WorkspaceStorageService(
            AwsS3Properties properties,
            @Qualifier("awsS3Client") S3Client s3Client,
            @Qualifier("awsS3Presigner") S3Presigner s3Presigner
    ) {
        if (properties == null) {
            throw new IllegalStateException("AwsS3Properties must not be null.");
        }
        properties.validateRequired();
        this.userDocsBucket = properties.userDocsBucket();
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
    }

    S3WorkspaceStorageService(String userDocsBucket, S3Client s3Client, S3Presigner s3Presigner) {
        this.userDocsBucket = userDocsBucket != null ? userDocsBucket.trim() : "";
        this.s3Client = s3Client;
        this.s3Presigner = s3Presigner;
    }

    @Override
    public boolean isConfigured() {
        return !userDocsBucket.isBlank() && s3Client != null && s3Presigner != null;
    }

    @Override
    public String bucketName() {
        return userDocsBucket;
    }

    @Override
    public PresignedUpload generatePresignedPutUrl(String key, String contentType, long contentLength, Duration expiry) {
        requireConfigured();
        validateStorageKey(key);
        if (contentLength <= 0L) {
            throw new IllegalArgumentException("contentLength must be greater than 0");
        }
        Duration effectiveExpiry = normalizeExpiry(expiry);
        String normalizedContentType = normalizeContentType(contentType);

        try {
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .contentType(normalizedContentType)
                    .contentLength(contentLength)
                    .build();

            PutObjectPresignRequest presignRequest = PutObjectPresignRequest.builder()
                    .signatureDuration(effectiveExpiry)
                    .putObjectRequest(putRequest)
                    .build();

            PresignedPutObjectRequest presigned = s3Presigner.presignPutObject(presignRequest);
            return new PresignedUpload(
                    presigned.url().toExternalForm(),
                    Map.of(
                            "Content-Type", normalizedContentType,
                            "Content-Length", String.valueOf(contentLength)
                    ),
                    effectiveExpiry.getSeconds()
            );
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to generate S3 presigned PUT URL for key: " + key, e);
        }
    }

    @Override
    public PresignedDownload generatePresignedGetUrl(String key, Duration expiry) {
        return generatePresignedGetUrl(key, null, null, expiry);
    }

    @Override
    public PresignedDownload generatePresignedGetUrl(
            String key,
            String downloadFileName,
            String contentType,
            Duration expiry
    ) {
        requireConfigured();
        validateStorageKey(key);
        Duration effectiveExpiry = normalizeExpiry(expiry);

        try {
            GetObjectRequest.Builder getBuilder = GetObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key);

            if (downloadFileName != null && !downloadFileName.isBlank()) {
                String safeName = sanitizeDispositionFileName(downloadFileName);
                getBuilder.responseContentDisposition("attachment; filename=\"" + safeName + "\"");
            }
            if (contentType != null && !contentType.isBlank()) {
                getBuilder.responseContentType(contentType.trim());
            }

            GetObjectPresignRequest presignRequest = GetObjectPresignRequest.builder()
                    .signatureDuration(effectiveExpiry)
                    .getObjectRequest(getBuilder.build())
                    .build();

            PresignedGetObjectRequest presigned = s3Presigner.presignGetObject(presignRequest);
            return new PresignedDownload(
                    presigned.url().toExternalForm(),
                    effectiveExpiry.getSeconds()
            );
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to generate S3 presigned GET URL for key: " + key, e);
        }
    }

    @Override
    public boolean exists(String key) {
        requireConfigured();
        validateStorageKey(key);
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw new DocumentStorageException("Failed to check S3 object existence for key: " + key, e);
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to check S3 object existence for key: " + key, e);
        }
    }

    @Override
    public StoredObjectHead headObject(String key) {
        requireConfigured();
        validateStorageKey(key);
        try {
            HeadObjectResponse head = s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .build());
            long bytes = head.contentLength() != null ? head.contentLength() : 0L;
            return new StoredObjectHead(bytes, head.contentType(), head.eTag());
        } catch (NoSuchKeyException e) {
            throw new StorageObjectNotFoundException("Uploaded object not found in S3 at key: " + key, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new StorageObjectNotFoundException("Uploaded object not found in S3 at key: " + key, e);
            }
            throw new DocumentStorageException("Failed to inspect S3 object metadata for key: " + key, e);
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to inspect S3 object metadata for key: " + key, e);
        }
    }

    @Override
    public byte[] downloadBytes(String key) {
        requireConfigured();
        validateStorageKey(key);
        try {
            ResponseBytes<GetObjectResponse> response = s3Client.getObjectAsBytes(GetObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .build());
            return response.asByteArray();
        } catch (NoSuchKeyException e) {
            throw new StorageObjectNotFoundException("Object not found in S3 at key: " + key, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new StorageObjectNotFoundException("Object not found in S3 at key: " + key, e);
            }
            throw new DocumentStorageException("Failed to download S3 object at key: " + key, e);
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to download S3 object at key: " + key, e);
        }
    }

    @Override
    public void deleteObject(String key) {
        requireConfigured();
        validateStorageKey(key);
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .build());
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to delete S3 object at key: " + key, e);
        }
    }

    @Override
    public void copyObject(String sourceKey, String destinationKey) {
        requireConfigured();
        validateStorageKey(sourceKey);
        validateStorageKey(destinationKey);
        if (sourceKey.equals(destinationKey)) {
            headObject(sourceKey);
            return;
        }
        try {
            s3Client.copyObject(CopyObjectRequest.builder()
                    .sourceBucket(userDocsBucket)
                    .sourceKey(sourceKey)
                    .destinationBucket(userDocsBucket)
                    .destinationKey(destinationKey)
                    .build());
        } catch (NoSuchKeyException e) {
            throw new StorageObjectNotFoundException("Source object not found in S3 at key: " + sourceKey, e);
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                throw new StorageObjectNotFoundException("Source object not found in S3 at key: " + sourceKey, e);
            }
            throw new DocumentStorageException(
                    "Failed to copy S3 object from '" + sourceKey + "' to '" + destinationKey + "'", e);
        } catch (SdkException e) {
            throw new DocumentStorageException(
                    "Failed to copy S3 object from '" + sourceKey + "' to '" + destinationKey + "'", e);
        }
    }

    @Override
    public void putObjectBytes(String key, String contentType, byte[] bytes) {
        requireConfigured();
        validateStorageKey(key);
        byte[] payload = bytes != null ? bytes : new byte[0];
        String normalizedContentType = normalizeContentType(contentType);
        try {
            PutObjectRequest putRequest = PutObjectRequest.builder()
                    .bucket(userDocsBucket)
                    .key(key)
                    .contentType(normalizedContentType)
                    .contentLength((long) payload.length)
                    .build();
            s3Client.putObject(putRequest, RequestBody.fromBytes(payload));
        } catch (SdkException e) {
            throw new DocumentStorageException("Failed to upload S3 object bytes at key: " + key, e);
        }
    }

    private void requireConfigured() {
        if (!isConfigured()) {
            throw new DocumentStorageException("Private AWS S3 workspace storage is not configured.");
        }
    }

    private void validateStorageKey(String key) {
        if (!DocumentStorageKeys.isValidStorageKey(key)) {
            throw new IllegalArgumentException(
                    "Invalid S3 storage key: must match 'users/{clerkUserId}/documents/{documentId}/original', "
                            + "'staging/{clerkUserId}/{uploadSessionId}/raw', or legacy 'workspaces/...'"
            );
        }
    }

    private String normalizeContentType(String contentType) {
        return (contentType != null && !contentType.isBlank())
                ? contentType.trim()
                : "application/octet-stream";
    }

    private Duration normalizeExpiry(Duration expiry) {
        return expiry != null && !expiry.isNegative() && !expiry.isZero()
                ? expiry
                : DEFAULT_PRESIGN_EXPIRY;
    }

    private String sanitizeDispositionFileName(String fileName) {
        String clean = fileName.replaceAll("[\\r\\n\"\\\\]+", "_").trim();
        return clean.isBlank() ? "document" : clean;
    }
}
