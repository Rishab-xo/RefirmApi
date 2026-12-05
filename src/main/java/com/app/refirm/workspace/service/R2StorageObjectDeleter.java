package com.app.refirm.workspace.service;

import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Reference-counted {@link StorageObjectDeleter} backed by private Cloudflare R2 storage.
 * Ensures cross-workspace SHA-256 cached clones never delete a shared R2 object while
 * another {@code WorkspaceDocument} row still references it.
 */
@Component
public class R2StorageObjectDeleter implements StorageObjectDeleter {

    private static final Logger log = LoggerFactory.getLogger(R2StorageObjectDeleter.class);

    private final WorkspaceStoragePort storagePort;
    private final WorkspaceDocumentRepository documentRepository;

    @Autowired
    public R2StorageObjectDeleter(
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            WorkspaceDocumentRepository documentRepository
    ) {
        this.storagePort = storagePort;
        this.documentRepository = documentRepository;
    }

    @Override
    public void deleteObject(String storageObjectKey) {
        if (storageObjectKey == null || storageObjectKey.isBlank()) {
            return;
        }
        if (!storageObjectKey.startsWith("workspaces/")) {
            log.warn("Refusing to delete non-workspace R2 key '{}'", storageObjectKey);
            return;
        }
        if (storagePort == null || !storagePort.isConfigured()) {
            log.debug("Skipping R2 delete for '{}' — private workspace storage not configured.", storageObjectKey);
            return;
        }

        long refCount = documentRepository.countByStorageObjectKey(storageObjectKey);
        if (refCount > 1L) {
            log.info("Preserving R2 object '{}' (still referenced by {} workspace_documents rows)", storageObjectKey, refCount);
            return;
        }

        try {
            storagePort.deleteObject(storageObjectKey);
            log.info("Deleted unreferenced workspace R2 object '{}'", storageObjectKey);
        } catch (Exception e) {
            log.warn("Failed to delete workspace R2 object '{}': {}", storageObjectKey, e.getMessage());
        }
    }
}
