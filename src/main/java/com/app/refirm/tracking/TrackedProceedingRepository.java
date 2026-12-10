package com.app.refirm.tracking;

import org.springframework.data.jpa.repository.JpaRepository;
import java.util.*;

public interface TrackedProceedingRepository extends JpaRepository<TrackedProceeding, UUID> {
    List<TrackedProceeding> findByOwnerOrderByUpdatedAtDesc(String owner);
    Optional<TrackedProceeding> findByIdAndOwner(UUID id, String owner);
}
