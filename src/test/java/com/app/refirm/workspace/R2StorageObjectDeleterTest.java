package com.app.refirm.workspace;

import com.app.refirm.workspace.repository.WorkspaceDocumentRepository;
import com.app.refirm.workspace.service.R2StorageObjectDeleter;
import com.app.refirm.workspace.service.WorkspaceStoragePort;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class R2StorageObjectDeleterTest {

    @Test
    @DisplayName("Deletes private R2 object only when reference count <= 1 and skips shared or non-workspace keys")
    void refCountedDeletionProtectsSharedClones() {
        WorkspaceStoragePort storagePort = mock(WorkspaceStoragePort.class);
        WorkspaceDocumentRepository documentRepository = mock(WorkspaceDocumentRepository.class);
        when(storagePort.isConfigured()).thenReturn(true);

        R2StorageObjectDeleter deleter = new R2StorageObjectDeleter(storagePort, documentRepository);

        String sharedKey = "workspaces/ws-1/doc-1/fir.pdf";
        when(documentRepository.countByStorageObjectKey(sharedKey)).thenReturn(2L);
        deleter.deleteObject(sharedKey);
        verify(storagePort, never()).deleteObject(sharedKey);

        when(documentRepository.countByStorageObjectKey(sharedKey)).thenReturn(1L);
        deleter.deleteObject(sharedKey);
        verify(storagePort, times(1)).deleteObject(sharedKey);

        deleter.deleteObject("precedents/sc-2024-xyz.json.gz");
        verify(storagePort, never()).deleteObject("precedents/sc-2024-xyz.json.gz");
    }
}
