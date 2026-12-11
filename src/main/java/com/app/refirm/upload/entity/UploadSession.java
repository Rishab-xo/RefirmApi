package com.app.refirm.upload.entity;

import com.app.refirm.upload.model.UploadSessionStatus;
import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.springframework.data.domain.Persistable;

import java.time.Instant;
import java.util.UUID;

/**
 * Persistent tracking record for a staged S3 upload session.
 * Enables confirmation, validation tracking, idempotent promotion, and staging cleanup.
 */
@Entity
@Table(name = "upload_sessions", indexes = {
        @Index(name = "idx_upload_sessions_user_status", columnList = "clerk_user_id, status"),
        @Index(name = "idx_upload_sessions_expires_at", columnList = "expires_at")
})
@Getter
@Setter
public class UploadSession implements Persistable<UUID> {

    @Id
    @Column(name = "upload_session_id")
    private UUID uploadSessionId = UUID.randomUUID();

    @Column(name = "clerk_user_id", nullable = false, length = 128)
    private String clerkUserId;

    @Column(name = "original_filename", nullable = false, length = 255)
    private String originalFilename;

    @Column(name = "content_type", nullable = false, length = 150)
    private String contentType;

    @Column(name = "expected_content_length", nullable = false)
    private long expectedContentLength;

    @Column(name = "staging_key", nullable = false, length = 512)
    private String stagingKey;

    @Column(name = "permanent_key", length = 512)
    private String permanentKey;

    @Column(name = "actual_content_length")
    private Long actualContentLength;

    @Column(name = "actual_content_type", length = 150)
    private String actualContentType;

    @Column(name = "etag", length = 128)
    private String eTag;

    @Column(name = "sha256_hash", length = 64)
    private String sha256Hash;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private UploadSessionStatus status = UploadSessionStatus.INITIATED;

    @Column(name = "rejection_code", length = 64)
    private String rejectionCode;

    @Column(name = "rejection_message", length = 500)
    private String rejectionMessage;

    @Column(name = "staging_cleanup_pending", nullable = false)
    private boolean stagingCleanupPending = false;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        if (createdAt == null) {
            createdAt = now;
        }
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }

    @Transient
    private boolean isNew = true;

    @Override
    @Transient
    public UUID getId() {
        return uploadSessionId;
    }

    @Override
    @Transient
    @JsonIgnore
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PostPersist
    void markNotNew() {
        this.isNew = false;
    }
}
