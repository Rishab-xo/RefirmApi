package com.app.refirm.upload.policy;

import com.app.refirm.workspace.service.DocumentUploadPolicy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Default {@link UploadPolicy} backed by existing {@code refirm.ingestion.*} and
 * {@code app.storage.document.*} configuration properties and {@link DocumentUploadPolicy}.
 */
@Component
public class DefaultUploadPolicy implements UploadPolicy {

    private static final long DEFAULT_MAX_FILE_SIZE_BYTES = 78_643_200L;
    private static final long DEFAULT_PRESIGN_EXPIRY_SECONDS = 900L;
    private static final long DEFAULT_SESSION_EXPIRY_SECONDS = 1800L;

    private final long maxFileSizeBytes;
    private final Duration presignExpiry;
    private final Duration sessionExpiry;

    @Autowired
    public DefaultUploadPolicy(
            @Value("${refirm.ingestion.max-file-size-bytes:78643200}") long maxFileSizeBytes,
            @Value("${app.storage.document.presign-expiry-seconds:900}") long presignExpirySeconds,
            @Value("${app.upload.session-expiry-seconds:1800}") long sessionExpirySeconds
    ) {
        this.maxFileSizeBytes = maxFileSizeBytes > 0 ? maxFileSizeBytes : DEFAULT_MAX_FILE_SIZE_BYTES;
        long effectivePresign = presignExpirySeconds > 0 ? presignExpirySeconds : DEFAULT_PRESIGN_EXPIRY_SECONDS;
        long effectiveSession = sessionExpirySeconds > 0 ? sessionExpirySeconds : DEFAULT_SESSION_EXPIRY_SECONDS;
        this.presignExpiry = Duration.ofSeconds(effectivePresign);
        this.sessionExpiry = Duration.ofSeconds(effectiveSession);
    }

    @Override
    public long maxFileSizeBytes() {
        return maxFileSizeBytes;
    }

    @Override
    public Duration presignExpiry() {
        return presignExpiry;
    }

    @Override
    public Duration sessionExpiry() {
        return sessionExpiry;
    }

    @Override
    public DocumentUploadPolicy.ValidatedMetadata validateInitiation(
            String fileName,
            String contentType,
            Long contentLengthBytes
    ) {
        return DocumentUploadPolicy.validateInitiation(fileName, contentType, contentLengthBytes, maxFileSizeBytes);
    }
}
