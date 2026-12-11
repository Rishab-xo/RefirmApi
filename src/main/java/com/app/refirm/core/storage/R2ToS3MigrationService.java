package com.app.refirm.core.storage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Safe, resumable, idempotent, COPY-ONLY migration and verification service
 * for transferring objects from Cloudflare R2 to AWS S3 while preserving exact object keys.
 *
 * <p>Never deletes objects from R2, never modifies database state, and never logs credentials or document contents.</p>
 */
@Service
public class R2ToS3MigrationService {

    private static final Logger log = LoggerFactory.getLogger(R2ToS3MigrationService.class);
    static final int LIST_PAGE_SIZE = 1000;

    public enum ObjectMigrationStatus {
        COPIED_AND_VERIFIED,
        SKIPPED_ALREADY_EXISTS,
        DRY_RUN_WOULD_COPY,
        CONFLICT,
        FAILED
    }

    public record MigrationOptions(
            String prefix,
            boolean dryRun,
            boolean overwriteOnSizeMismatch,
            int maxConcurrency,
            int maxConsecutiveFailures,
            int progressInterval
    ) {
        public static final int DEFAULT_MAX_CONCURRENCY = 8;
        public static final int DEFAULT_MAX_CONSECUTIVE_FAILURES = 25;
        public static final int DEFAULT_PROGRESS_INTERVAL = 500;

        public MigrationOptions {
            prefix = prefix != null ? prefix.trim() : "";
            maxConcurrency = maxConcurrency > 0 ? maxConcurrency : DEFAULT_MAX_CONCURRENCY;
            maxConsecutiveFailures = maxConsecutiveFailures > 0
                    ? maxConsecutiveFailures
                    : DEFAULT_MAX_CONSECUTIVE_FAILURES;
            progressInterval = progressInterval > 0 ? progressInterval : DEFAULT_PROGRESS_INTERVAL;
        }

        public MigrationOptions(String prefix, boolean dryRun, boolean overwriteOnSizeMismatch) {
            this(
                    prefix,
                    dryRun,
                    overwriteOnSizeMismatch,
                    DEFAULT_MAX_CONCURRENCY,
                    DEFAULT_MAX_CONSECUTIVE_FAILURES,
                    DEFAULT_PROGRESS_INTERVAL
            );
        }

        public static MigrationOptions defaults() {
            return new MigrationOptions("", false, false);
        }
    }

    public record VerificationResult(
            String key,
            boolean sourceExists,
            boolean destinationExists,
            long sourceSizeBytes,
            long destinationSizeBytes,
            boolean sizeMatches,
            boolean etagMatches,
            boolean metadataMatches,
            boolean verified,
            String message
    ) {}

    public record MigrationSummary(
            String sourceBucket,
            String destinationBucket,
            int totalScanned,
            int copiedAndVerified,
            int skippedAlreadyExists,
            int dryRunCount,
            int conflictCount,
            int verificationFailedCount,
            int failedCount,
            List<String> failedKeys,
            List<String> conflictKeys,
            List<String> verificationFailedKeys,
            long elapsedMillis,
            boolean completedNormally,
            boolean abortedByCircuitBreaker,
            String abortReason
    ) {
        public MigrationSummary(
                String sourceBucket,
                String destinationBucket,
                int totalScanned,
                int copiedAndVerified,
                int skippedAlreadyExists,
                int dryRunCount,
                int failedCount,
                List<String> failedKeys
        ) {
            this(
                    sourceBucket,
                    destinationBucket,
                    totalScanned,
                    copiedAndVerified,
                    skippedAlreadyExists,
                    dryRunCount,
                    0,
                    0,
                    failedCount,
                    failedKeys != null ? List.copyOf(failedKeys) : List.of(),
                    List.of(),
                    List.of(),
                    0L,
                    true,
                    false,
                    null
            );
        }
    }

    private record ObjectMigrationOutcome(
            String key,
            ObjectMigrationStatus status,
            boolean verificationFailed,
            String errorMessage
    ) {}

    public MigrationSummary migrateKeys(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            List<String> keys,
            MigrationOptions options
    ) {
        validateClientsAndBuckets(sourceR2Client, sourceBucket, destS3Client, destBucket);
        List<String> safeKeys = keys != null ? keys : List.of();
        MigrationOptions effective = options != null ? options : MigrationOptions.defaults();
        long startNanos = System.nanoTime();

        log.info("Key-list migration started: sourceBucket='{}', destinationBucket='{}', keyCount={}, dryRun={}, maxConcurrency={}, maxConsecutiveFailures={}",
                sourceBucket, destBucket, safeKeys.size(), effective.dryRun(),
                effective.maxConcurrency(), effective.maxConsecutiveFailures());

        MigrationRunState state = new MigrationRunState(startNanos);
        ExecutorService executor = newBoundedExecutor(effective);

        try {
            int pageNumber = 0;
            for (int start = 0; start < safeKeys.size(); start += LIST_PAGE_SIZE) {
                if (state.circuitBreakerTripped.get()) {
                    break;
                }
                pageNumber++;
                int end = Math.min(start + LIST_PAGE_SIZE, safeKeys.size());
                List<String> pageKeys = new ArrayList<>(end - start);
                for (int i = start; i < end; i++) {
                    String k = safeKeys.get(i);
                    if (k != null && !k.isBlank() && !k.endsWith("/")) {
                        pageKeys.add(k);
                    }
                }
                processPage(sourceR2Client, sourceBucket, destS3Client, destBucket,
                        pageKeys, pageNumber, effective, executor, state);
            }
        } finally {
            shutdownExecutor(executor);
        }

        return finishRun(sourceBucket, destBucket, state);
    }

    public MigrationSummary migrateBucket(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            MigrationOptions options
    ) {
        validateClientsAndBuckets(sourceR2Client, sourceBucket, destS3Client, destBucket);
        MigrationOptions effective = options != null ? options : MigrationOptions.defaults();
        String prefix = effective.prefix();
        long startNanos = System.nanoTime();

        log.info("Migration started: sourceBucket='{}', destinationBucket='{}', prefix='{}', dryRun={}, maxConcurrency={}, maxConsecutiveFailures={}",
                sourceBucket, destBucket, prefix, effective.dryRun(),
                effective.maxConcurrency(), effective.maxConsecutiveFailures());

        MigrationRunState state = new MigrationRunState(startNanos);
        ExecutorService executor = newBoundedExecutor(effective);

        try {
            int pageNumber = 0;
            String continuationToken = null;
            do {
                if (state.circuitBreakerTripped.get()) {
                    break;
                }

                pageNumber++;
                ListObjectsV2Request.Builder listReq = ListObjectsV2Request.builder()
                        .bucket(sourceBucket)
                        .maxKeys(LIST_PAGE_SIZE);
                if (!prefix.isBlank()) {
                    listReq.prefix(prefix);
                }
                if (continuationToken != null) {
                    listReq.continuationToken(continuationToken);
                }

                ListObjectsV2Response listResp = sourceR2Client.listObjectsV2(listReq.build());
                List<String> pageKeys = new ArrayList<>();
                for (S3Object obj : listResp.contents()) {
                    String key = obj.key();
                    if (key != null && !key.isBlank() && !key.endsWith("/")) {
                        pageKeys.add(key);
                    }
                }

                processPage(sourceR2Client, sourceBucket, destS3Client, destBucket,
                        pageKeys, pageNumber, effective, executor, state);

                continuationToken = Boolean.TRUE.equals(listResp.isTruncated())
                        ? listResp.nextContinuationToken()
                        : null;
            } while (continuationToken != null && !state.circuitBreakerTripped.get());
        } finally {
            shutdownExecutor(executor);
        }

        return finishRun(sourceBucket, destBucket, state);
    }

    private static final class MigrationRunState {
        final long startNanos;
        final AtomicInteger totalScanned = new AtomicInteger(0);
        final AtomicInteger copied = new AtomicInteger(0);
        final AtomicInteger skipped = new AtomicInteger(0);
        final AtomicInteger dryRunCount = new AtomicInteger(0);
        final AtomicInteger conflicts = new AtomicInteger(0);
        final AtomicInteger verificationFailed = new AtomicInteger(0);
        final AtomicInteger failed = new AtomicInteger(0);
        final AtomicInteger consecutiveFailures = new AtomicInteger(0);
        final AtomicBoolean circuitBreakerTripped = new AtomicBoolean(false);
        final List<String> failedKeys = new ArrayList<>();
        final List<String> conflictKeys = new ArrayList<>();
        final List<String> verificationFailedKeys = new ArrayList<>();
        volatile String abortReason = null;

        MigrationRunState(long startNanos) {
            this.startNanos = startNanos;
        }
    }

    private static ExecutorService newBoundedExecutor(MigrationOptions effective) {
        return Executors.newFixedThreadPool(effective.maxConcurrency(), r -> {
            Thread t = new Thread(r, "r2-to-s3-migrator");
            t.setDaemon(true);
            return t;
        });
    }

    private static void shutdownExecutor(ExecutorService executor) {
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void processPage(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            List<String> pageKeys,
            int pageNumber,
            MigrationOptions effective,
            ExecutorService executor,
            MigrationRunState state
    ) {
        if (!pageKeys.isEmpty()) {
            List<Future<ObjectMigrationOutcome>> futures = new ArrayList<>(pageKeys.size());
            for (String key : pageKeys) {
                if (state.circuitBreakerTripped.get()) {
                    break;
                }
                futures.add(executor.submit(() -> {
                    if (state.circuitBreakerTripped.get()) {
                        return new ObjectMigrationOutcome(key, ObjectMigrationStatus.FAILED, false,
                                "Skipped after circuit breaker tripped");
                    }
                    try {
                        return migrateObjectInternal(
                                sourceR2Client, sourceBucket, destS3Client, destBucket, key, effective);
                    } catch (Exception e) {
                        log.warn("Migration failed for key '{}': {}", key, e.getMessage());
                        return new ObjectMigrationOutcome(key, ObjectMigrationStatus.FAILED, false, e.getMessage());
                    }
                }));
            }

            for (Future<ObjectMigrationOutcome> future : futures) {
                ObjectMigrationOutcome outcome;
                try {
                    outcome = future.get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    state.circuitBreakerTripped.set(true);
                    state.abortReason = "Migration interrupted";
                    break;
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    outcome = new ObjectMigrationOutcome("unknown", ObjectMigrationStatus.FAILED, false,
                            cause.getMessage());
                }

                if (state.circuitBreakerTripped.get()
                        && "Skipped after circuit breaker tripped".equals(outcome.errorMessage())) {
                    continue;
                }

                int scannedNow = state.totalScanned.incrementAndGet();
                switch (outcome.status()) {
                    case COPIED_AND_VERIFIED -> {
                        state.copied.incrementAndGet();
                        state.consecutiveFailures.set(0);
                    }
                    case SKIPPED_ALREADY_EXISTS -> {
                        state.skipped.incrementAndGet();
                        state.consecutiveFailures.set(0);
                    }
                    case DRY_RUN_WOULD_COPY -> {
                        state.dryRunCount.incrementAndGet();
                        state.consecutiveFailures.set(0);
                    }
                    case CONFLICT -> {
                        state.conflicts.incrementAndGet();
                        state.conflictKeys.add(outcome.key());
                        int streak = state.consecutiveFailures.incrementAndGet();
                        if (streak >= effective.maxConsecutiveFailures()
                                && state.circuitBreakerTripped.compareAndSet(false, true)) {
                            state.abortReason = "Circuit breaker triggered after " + streak
                                    + " consecutive failures/conflicts";
                            log.error("{}", state.abortReason);
                        }
                    }
                    case FAILED -> {
                        state.failed.incrementAndGet();
                        state.failedKeys.add(outcome.key());
                        if (outcome.verificationFailed()) {
                            state.verificationFailed.incrementAndGet();
                            state.verificationFailedKeys.add(outcome.key());
                        }
                        int streak = state.consecutiveFailures.incrementAndGet();
                        if (streak >= effective.maxConsecutiveFailures()
                                && state.circuitBreakerTripped.compareAndSet(false, true)) {
                            state.abortReason = "Circuit breaker triggered after " + streak
                                    + " consecutive failures/conflicts";
                            log.error("{}", state.abortReason);
                        }
                    }
                }

                if (scannedNow % effective.progressInterval() == 0) {
                    long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - state.startNanos);
                    log.info("Migration progress: page={}, processed={}, migrated={}, skipped={}, conflicts={}, failed={}, elapsedMs={}",
                            pageNumber, scannedNow, state.copied.get(), state.skipped.get(),
                            state.conflicts.get(), state.failed.get(), elapsedMs);
                }
            }
        }

        long pageElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - state.startNanos);
        log.info("Page {} finished: processed={}, migrated={}, skipped={}, conflicts={}, failed={}, elapsedMs={}",
                pageNumber, state.totalScanned.get(), state.copied.get(), state.skipped.get(),
                state.conflicts.get(), state.failed.get(), pageElapsedMs);
    }

    private static MigrationSummary finishRun(String sourceBucket, String destBucket, MigrationRunState state) {
        long totalElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - state.startNanos);
        boolean completedNormally = !state.circuitBreakerTripped.get();

        log.info("Migration finished: completedNormally={}, abortedByCircuitBreaker={}, processed={}, migrated={}, skipped={}, dryRun={}, conflicts={}, verificationFailed={}, failed={}, elapsedMs={}",
                completedNormally, state.circuitBreakerTripped.get(), state.totalScanned.get(), state.copied.get(),
                state.skipped.get(), state.dryRunCount.get(), state.conflicts.get(), state.verificationFailed.get(),
                state.failed.get(), totalElapsedMs);

        return new MigrationSummary(
                sourceBucket,
                destBucket,
                state.totalScanned.get(),
                state.copied.get(),
                state.skipped.get(),
                state.dryRunCount.get(),
                state.conflicts.get(),
                state.verificationFailed.get(),
                state.failed.get(),
                List.copyOf(state.failedKeys),
                List.copyOf(state.conflictKeys),
                List.copyOf(state.verificationFailedKeys),
                totalElapsedMs,
                completedNormally,
                state.circuitBreakerTripped.get(),
                state.abortReason
        );
    }

    public ObjectMigrationStatus migrateObject(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            String key,
            MigrationOptions options
    ) {
        return migrateObjectInternal(sourceR2Client, sourceBucket, destS3Client, destBucket, key, options).status();
    }

    private ObjectMigrationOutcome migrateObjectInternal(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            String key,
            MigrationOptions options
    ) {
        validateClientsAndBuckets(sourceR2Client, sourceBucket, destS3Client, destBucket);
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("Object key must not be blank.");
        }
        MigrationOptions effective = options != null ? options : MigrationOptions.defaults();

        log.debug("Source object: s3://{}/{}", sourceBucket, key);
        log.debug("Destination object: s3://{}/{}", destBucket, key);

        HeadObjectResponse sourceHead = headOrNull(sourceR2Client, sourceBucket, key);
        if (sourceHead == null) {
            log.warn("Source object missing: s3://{}/{}", sourceBucket, key);
            return new ObjectMigrationOutcome(key, ObjectMigrationStatus.FAILED, false, "Source object missing");
        }

        HeadObjectResponse destHead = headOrNull(destS3Client, destBucket, key);
        if (destHead != null) {
            long srcLen = safeLength(sourceHead);
            long dstLen = safeLength(destHead);
            if (srcLen != dstLen) {
                if (!effective.overwriteOnSizeMismatch()) {
                    log.warn("Conflict for existing S3 object '{}': destination size {} != source size {} (overwriteOnSizeMismatch=false)",
                            key, dstLen, srcLen);
                    return new ObjectMigrationOutcome(key, ObjectMigrationStatus.CONFLICT, false,
                            "Destination size differs from source");
                }
            } else {
                boolean etagMatches = etagsMatchOrMultipart(sourceHead.eTag(), destHead.eTag());
                if (etagMatches) {
                    log.debug("Skipping existing verified object in S3: '{}' ({} bytes)", key, dstLen);
                    return new ObjectMigrationOutcome(key, ObjectMigrationStatus.SKIPPED_ALREADY_EXISTS, false, null);
                }
                log.warn("Conflict for existing S3 object '{}': size {} matches but single-part ETag differs (source={}, dest={})",
                        key, dstLen, normalizeEtag(sourceHead.eTag()), normalizeEtag(destHead.eTag()));
                return new ObjectMigrationOutcome(key, ObjectMigrationStatus.CONFLICT, false,
                        "Destination ETag differs from source");
            }
        }

        if (effective.dryRun()) {
            log.debug("[DRY-RUN] Would copy '{}' ({} bytes) to s3://{}/{}",
                    key, safeLength(sourceHead), destBucket, key);
            return new ObjectMigrationOutcome(key, ObjectMigrationStatus.DRY_RUN_WOULD_COPY, false, null);
        }

        ResponseBytes<GetObjectResponse> sourceData = sourceR2Client.getObjectAsBytes(
                GetObjectRequest.builder()
                        .bucket(sourceBucket)
                        .key(key)
                        .build()
        );
        GetObjectResponse getMeta = sourceData.response();
        byte[] bytes = sourceData.asByteArray();

        PutObjectRequest.Builder putBuilder = PutObjectRequest.builder()
                .bucket(destBucket)
                .key(key)
                .contentLength((long) bytes.length);

        if (getMeta != null) {
            if (getMeta.contentType() != null && !getMeta.contentType().isBlank()) {
                putBuilder.contentType(getMeta.contentType());
            }
            if (getMeta.contentEncoding() != null && !getMeta.contentEncoding().isBlank()) {
                putBuilder.contentEncoding(getMeta.contentEncoding());
            }
            Map<String, String> metadata = getMeta.metadata();
            if (metadata != null && !metadata.isEmpty()) {
                putBuilder.metadata(metadata);
            }
        }

        destS3Client.putObject(putBuilder.build(), RequestBody.fromBytes(bytes));
        log.debug("Copied successfully: '{}' ({} bytes)", key, bytes.length);

        // Reuse already-fetched sourceHead & getMeta to avoid duplicate R2 HeadObject call
        HeadObjectResponse verifiedDestHead = headOrNull(destS3Client, destBucket, key);
        VerificationResult verification = verifyUsingSourceMetadata(sourceHead, getMeta, verifiedDestHead, key);
        if (!verification.verified()) {
            log.warn("Verification failed for '{}': {}", key, verification.message());
            return new ObjectMigrationOutcome(key, ObjectMigrationStatus.FAILED, true, verification.message());
        }
        log.debug("Verified successfully: '{}' ({} bytes)", key, verification.destinationSizeBytes());
        return new ObjectMigrationOutcome(key, ObjectMigrationStatus.COPIED_AND_VERIFIED, false, null);
    }

    public VerificationResult verifyObject(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket,
            String key
    ) {
        validateClientsAndBuckets(sourceR2Client, sourceBucket, destS3Client, destBucket);
        HeadObjectResponse src = headOrNull(sourceR2Client, sourceBucket, key);
        HeadObjectResponse dst = headOrNull(destS3Client, destBucket, key);
        return verifyUsingSourceMetadata(src, null, dst, key);
    }

    private static VerificationResult verifyUsingSourceMetadata(
            HeadObjectResponse srcHead,
            GetObjectResponse srcGetMeta,
            HeadObjectResponse dstHead,
            String key
    ) {
        if (srcHead == null) {
            return new VerificationResult(key, false, dstHead != null, -1L,
                    dstHead != null ? safeLength(dstHead) : -1L, false, false, false, false,
                    "Source object missing");
        }
        if (dstHead == null) {
            return new VerificationResult(key, true, false, safeLength(srcHead), -1L,
                    false, false, false, false, "Destination object missing");
        }

        long srcSize = safeLength(srcHead);
        long dstSize = safeLength(dstHead);
        boolean sizeMatches = srcSize == dstSize;

        String srcEtag = firstNonBlank(
                srcGetMeta != null ? srcGetMeta.eTag() : null,
                srcHead.eTag()
        );
        boolean etagMatches = etagsMatchOrMultipart(srcEtag, dstHead.eTag());

        String expectedContentType = firstNonBlank(
                srcGetMeta != null ? srcGetMeta.contentType() : null,
                srcHead.contentType()
        );
        String expectedContentEncoding = firstNonBlank(
                srcGetMeta != null ? srcGetMeta.contentEncoding() : null,
                srcHead.contentEncoding()
        );
        Map<String, String> expectedUserMeta = (srcGetMeta != null && srcGetMeta.metadata() != null && !srcGetMeta.metadata().isEmpty())
                ? srcGetMeta.metadata()
                : (srcHead.metadata() != null ? srcHead.metadata() : Map.of());

        boolean metadataMatches = verifyHeadersAndMetadata(
                expectedContentType,
                expectedContentEncoding,
                expectedUserMeta,
                dstHead
        );

        boolean verified = sizeMatches && etagMatches && metadataMatches;
        String msg = verified
                ? "Verified size=" + dstSize
                + (isSinglePartEtag(srcEtag) && isSinglePartEtag(dstHead.eTag()) ? ", etagMatch=true" : ", multipart-size-verified")
                + ", metadataMatch=true"
                : "Mismatch: sizeMatches=" + sizeMatches
                + " (src=" + srcSize + ", dst=" + dstSize + ")"
                + ", etagMatches=" + etagMatches
                + ", metadataMatches=" + metadataMatches;

        return new VerificationResult(
                key,
                true,
                true,
                srcSize,
                dstSize,
                sizeMatches,
                etagMatches,
                metadataMatches,
                verified,
                msg
        );
    }

    private static boolean verifyHeadersAndMetadata(
            String expectedContentType,
            String expectedContentEncoding,
            Map<String, String> expectedUserMeta,
            HeadObjectResponse dstHead
    ) {
        if (!expectedContentType.isBlank()
                && !expectedContentType.equalsIgnoreCase(firstNonBlank(dstHead.contentType(), null))) {
            return false;
        }
        if (!expectedContentEncoding.isBlank()
                && !expectedContentEncoding.equalsIgnoreCase(firstNonBlank(dstHead.contentEncoding(), null))) {
            return false;
        }
        if (expectedUserMeta != null && !expectedUserMeta.isEmpty()) {
            Map<String, String> dstMeta = dstHead.metadata() != null ? dstHead.metadata() : Map.of();
            for (Map.Entry<String, String> entry : expectedUserMeta.entrySet()) {
                if (!Objects.equals(entry.getValue(), dstMeta.get(entry.getKey()))) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean etagsMatchOrMultipart(String rawSrcEtag, String rawDstEtag) {
        String srcEtag = normalizeEtag(rawSrcEtag);
        String dstEtag = normalizeEtag(rawDstEtag);
        boolean bothSinglePart = isSinglePartEtag(srcEtag) && isSinglePartEtag(dstEtag);
        return !bothSinglePart || srcEtag.equalsIgnoreCase(dstEtag);
    }

    private static boolean isSinglePartEtag(String rawEtag) {
        String e = normalizeEtag(rawEtag);
        return !e.isBlank() && !e.contains("-");
    }

    private static String firstNonBlank(String primary, String secondary) {
        if (primary != null && !primary.isBlank()) {
            return primary.trim();
        }
        if (secondary != null && !secondary.isBlank()) {
            return secondary.trim();
        }
        return "";
    }

    private static HeadObjectResponse headOrNull(S3Client client, String bucket, String key) {
        try {
            return client.headObject(HeadObjectRequest.builder()
                    .bucket(bucket)
                    .key(key)
                    .build());
        } catch (NoSuchKeyException e) {
            return null;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return null;
            }
            throw e;
        }
    }

    private static long safeLength(HeadObjectResponse head) {
        return head.contentLength() != null ? head.contentLength() : 0L;
    }

    private static String normalizeEtag(String etag) {
        if (etag == null) {
            return "";
        }
        return etag.replace("\"", "").trim();
    }

    private static void validateClientsAndBuckets(
            S3Client sourceR2Client,
            String sourceBucket,
            S3Client destS3Client,
            String destBucket
    ) {
        if (sourceR2Client == null || destS3Client == null) {
            throw new IllegalArgumentException("Both source R2 S3Client and destination AWS S3Client are required.");
        }
        if (sourceBucket == null || sourceBucket.isBlank() || destBucket == null || destBucket.isBlank()) {
            throw new IllegalArgumentException("Both source and destination bucket names are required.");
        }
    }
}
