package com.app.refirm.triage.repo;

import com.app.refirm.triage.entities.TriageSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface TriageSessionRepo extends JpaRepository<TriageSession, UUID> {
    List<TriageSession> findByClerkUserId(String clerkUserId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM TriageSession s WHERE s.sessionId = :sessionId")
    Optional<TriageSession> findBySessionIdForUpdate(@Param("sessionId") UUID sessionId);
}