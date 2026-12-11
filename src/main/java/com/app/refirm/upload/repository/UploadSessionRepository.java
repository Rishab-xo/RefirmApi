package com.app.refirm.upload.repository;

import com.app.refirm.upload.entity.UploadSession;
import com.app.refirm.upload.model.UploadSessionStatus;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UploadSessionRepository extends JpaRepository<UploadSession, UUID> {

    Optional<UploadSession> findByUploadSessionIdAndClerkUserId(UUID uploadSessionId, String clerkUserId);

    List<UploadSession> findByStatusAndExpiresAtBeforeOrderByExpiresAtAsc(
            UploadSessionStatus status,
            Instant cutoff,
            Pageable pageable
    );

    List<UploadSession> findByStagingCleanupPendingTrueOrderByUpdatedAtAsc(Pageable pageable);
}
