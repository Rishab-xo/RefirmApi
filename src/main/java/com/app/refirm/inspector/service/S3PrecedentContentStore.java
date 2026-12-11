package com.app.refirm.inspector.service;

import com.app.refirm.core.config.AwsS3Properties;
import com.app.refirm.inspector.dto.InspectorDTOs.DrawerPage;
import com.app.refirm.inspector.repository.PrecedentIndexRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * AWS S3 implementation of {@link PrecedentContentStore}.
 * Preserves existing object keys and {@code List<DrawerPage>} JSON / {@code .json.gz} structure.
 * Supports optional dual-read fallback to Cloudflare R2 during migration cutover, followed by PostgreSQL Table 2.
 */
@Service
@Primary
@ConditionalOnProperty(name = "storage.provider", havingValue = "s3")
public class S3PrecedentContentStore implements PrecedentContentStore {

    private static final Logger log = LoggerFactory.getLogger(S3PrecedentContentStore.class);

    private final S3Client s3Client;
    private final String judgmentsBucket;
    private final ObjectMapper objectMapper;
    private final PrecedentIndexRepository precedentIndexRepository;
    private final R2PrecedentContentStore r2FallbackStore;
    private final boolean r2FallbackEnabled;

    @Autowired
    public S3PrecedentContentStore(
            @Qualifier("awsS3Client") S3Client s3Client,
            AwsS3Properties properties,
            ObjectMapper objectMapper,
            @Autowired(required = false) PrecedentIndexRepository precedentIndexRepository,
            @Autowired(required = false) R2PrecedentContentStore r2FallbackStore,
            @Value("${storage.r2.fallback-enabled:true}") boolean r2FallbackEnabled
    ) {
        this.s3Client = s3Client;
        this.judgmentsBucket = properties != null ? properties.judgmentsBucket() : "";
        this.objectMapper = objectMapper;
        this.precedentIndexRepository = precedentIndexRepository;
        this.r2FallbackStore = r2FallbackStore;
        this.r2FallbackEnabled = r2FallbackEnabled;
    }

    @Override
    public Optional<List<DrawerPage>> loadPages(String authorityId, @Nullable String objectKey) {
        if (s3Client != null && objectKey != null && !objectKey.isBlank() && !judgmentsBucket.isBlank()) {
            try {
                Optional<List<DrawerPage>> fromS3 = readPagesFromS3(objectKey);
                if (fromS3.isPresent()) {
                    return fromS3;
                }
            } catch (NoSuchKeyException e) {
                log.debug("Precedent key '{}' not yet in AWS S3; checking fallback.", objectKey);
            } catch (S3Exception e) {
                if (e.statusCode() == 404) {
                    log.debug("Precedent key '{}' returned 404 in AWS S3; checking fallback.", objectKey);
                } else {
                    log.warn("Failed to load precedent key '{}' from AWS S3 (status {}): {}",
                            objectKey, e.statusCode(), e.getMessage());
                }
            } catch (Exception e) {
                log.warn("Failed to load precedent key '{}' from AWS S3: {}", objectKey, e.getMessage());
            }
        }

        if (r2FallbackEnabled && r2FallbackStore != null) {
            Optional<List<DrawerPage>> fromR2 = r2FallbackStore.loadPages(authorityId, objectKey);
            if (fromR2.isPresent()) {
                return fromR2;
            }
        }

        return loadFromPostgresFallback(authorityId);
    }

    public boolean exists(String objectKey) {
        if (s3Client == null || objectKey == null || objectKey.isBlank() || judgmentsBucket.isBlank()) {
            return false;
        }
        try {
            s3Client.headObject(HeadObjectRequest.builder()
                    .bucket(judgmentsBucket)
                    .key(objectKey)
                    .build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw e;
        }
    }

    public void writePages(String objectKey, List<DrawerPage> pages, boolean gzip) throws IOException {
        if (s3Client == null || judgmentsBucket.isBlank()) {
            throw new IllegalStateException("AWS S3 judgments bucket is not configured.");
        }
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("Precedent objectKey must not be blank.");
        }
        if (pages == null || pages.isEmpty()) {
            throw new IllegalArgumentException("Precedent pages must not be empty.");
        }

        byte[] jsonBytes = objectMapper.writeValueAsBytes(pages);
        byte[] payload = gzip ? gzip(jsonBytes) : jsonBytes;

        PutObjectRequest.Builder putBuilder = PutObjectRequest.builder()
                .bucket(judgmentsBucket)
                .key(objectKey)
                .contentType("application/json");
        if (gzip) {
            putBuilder.contentEncoding("gzip");
        }

        s3Client.putObject(putBuilder.build(), RequestBody.fromBytes(payload));
    }

    public void deleteObject(String objectKey) {
        if (s3Client == null || objectKey == null || objectKey.isBlank() || judgmentsBucket.isBlank()) {
            return;
        }
        s3Client.deleteObject(DeleteObjectRequest.builder()
                .bucket(judgmentsBucket)
                .key(objectKey)
                .build());
    }

    private Optional<List<DrawerPage>> readPagesFromS3(String objectKey) throws IOException {
        GetObjectRequest getReq = GetObjectRequest.builder()
                .bucket(judgmentsBucket)
                .key(objectKey)
                .build();

        try (ResponseInputStream<GetObjectResponse> rawIn = s3Client.getObject(getReq)) {
            InputStream in = rawIn;
            String encoding = rawIn.response() != null ? rawIn.response().contentEncoding() : null;
            boolean isGzip = objectKey.endsWith(".gz")
                    || (encoding != null && encoding.equalsIgnoreCase("gzip"));
            if (isGzip) {
                in = new GZIPInputStream(rawIn);
            }
            List<DrawerPage> pages = objectMapper.readValue(in, new TypeReference<List<DrawerPage>>() {});
            if (pages != null && !pages.isEmpty()) {
                return Optional.of(pages);
            }
        }
        return Optional.empty();
    }

    private Optional<List<DrawerPage>> loadFromPostgresFallback(String authorityId) {
        if (precedentIndexRepository == null || authorityId == null || authorityId.isBlank()) {
            return Optional.empty();
        }
        try {
            List<DrawerPage> pages = precedentIndexRepository.findDrawerPagesByAuthorityId(authorityId);
            if (pages != null && !pages.isEmpty()) {
                return Optional.of(pages);
            }
        } catch (Exception e) {
            log.error("PostgreSQL Table 2 fallback failed for authorityId {}: {}", authorityId, e.getMessage());
        }
        return Optional.empty();
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (GZIPOutputStream gzipOut = new GZIPOutputStream(baos)) {
            gzipOut.write(raw);
        }
        return baos.toByteArray();
    }
}
