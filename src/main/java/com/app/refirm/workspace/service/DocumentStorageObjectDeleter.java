package com.app.refirm.workspace.service;

import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * Primary {@link StorageObjectDeleter} routing legacy {@code workspaces/...} keys to {@link R2StorageObjectDeleter}
 * and user-document {@code users/{clerkUserId}/documents/{documentId}/original} keys to private AWS S3 cleanup
 * only after confirming zero active ({@code deleted_at IS NULL}) document references remain.
 */
@Component
@Primary
public class DocumentStorageObjectDeleter implements StorageObjectDeleter {

    private static final Logger log = LoggerFactory.getLogger(DocumentStorageObjectDeleter.class);

    private final R2StorageObjectDeleter r2StorageObjectDeleter;
    private final WorkspaceStoragePort storagePort;
    private final WorkspaceDocumentRepository documentRepository;

    @Autowired
    public DocumentStorageObjectDeleter(
            @Autowired(required = false) R2StorageObjectDeleter r2StorageObjectDeleter,
            @Autowired(required = false) WorkspaceStoragePort storagePort,
            WorkspaceDocumentRepository documentRepository
    ) {
        this.r2StorageObjectDeleter = r2StorageObjectDeleter;
        this.storagePort = storagePort;
        this.documentRepository = documentRepository;
    }

    @Override
    public void deleteObject(String storageObjectKey) {
        if (storageObjectKey == null || storageObjectKey.isBlank()) {
            return;
        }

        if (DocumentStorageKeys.isLegacyWorkspaceKey(storageObjectKey)) {
            if (r2StorageObjectDeleter != null) {
                r2StorageObjectDeleter.deleteObject(storageObjectKey);
                return;
            }
            deleteLegacyWorkspaceKeyDirectly(storageObjectKey);
            return;
        }

        if (DocumentStorageKeys.isUserDocumentOriginalKey(storageObjectKey)) {
            deleteUnreferencedUserDocumentObject(storageObjectKey);
            return;
        }

        log.warn("Refusing to delete non-document storage key '{}'", storageObjectKey);
    }

    private void deleteUnreferencedUserDocumentObject(String storageObjectKey) {
        if (storagePort == null || !storagePort.isConfigured()) {
            log.debug("Skipping S3 user-document delete for '{}' — storage port not configured.", storageObjectKey);
            return;
        }
        if (documentRepository != null) {
            long activeRefs = documentRepository.countByStorageObjectKeyAndDeletedAtIsNull(storageObjectKey);
            if (activeRefs > 0L) {
                log.info("Preserving S3 user-document object '{}' (still referenced by {} active workspace_documents rows)",
                        storageObjectKey, activeRefs);
                return;
            }
        }
        try {
            storagePort.deleteObject(storageObjectKey);
            log.info("Deleted unreferenced user-document S3 object '{}'", storageObjectKey);
        } catch (StorageObjectNotFoundException missing) {
            log.info("User-document S3 object '{}' already absent during cleanup.", storageObjectKey);
        } catch (Exception e) {
            log.warn("Failed to delete user-document S3 object '{}': {}", storageObjectKey, e.getMessage());
        }
    }

    private void deleteLegacyWorkspaceKeyDirectly(String storageObjectKey) {
        if (storagePort == null || !storagePort.isConfigured()) {
            return;
        }
        if (documentRepository != null && documentRepository.countByStorageObjectKey(storageObjectKey) > 1L) {
            return;
        }
        try {
            storagePort.deleteObject(storageObjectKey);
        } catch (Exception e) {
            log.warn("Failed to delete legacy workspace object '{}': {}", storageObjectKey, e.getMessage());
        }
    }
}
