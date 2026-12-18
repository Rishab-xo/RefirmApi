package com.app.refirm.core.maintenance;

import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.upload.service.StagingUploadCleanupJob;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DatabaseSafetySweepJobTest {

    @Test
    @DisplayName("Executes all four maintenance operations in the required order")
    void executesAllFourOperationsInOrder() {
        StagingUploadCleanupJob stagingJob = mock(StagingUploadCleanupJob.class);
        UserDocumentStorageService storageService = mock(UserDocumentStorageService.class);
        WorkspaceAsyncIngestionService ingestionService = mock(WorkspaceAsyncIngestionService.class);
        HybridTemplateDraftService draftService = mock(HybridTemplateDraftService.class);

        DatabaseSafetySweepJob sweepJob = new DatabaseSafetySweepJob(
                stagingJob, storageService, ingestionService, draftService);
        sweepJob.runSafetySweep();

        InOrder inOrder = inOrder(stagingJob, storageService, ingestionService, draftService);
        inOrder.verify(stagingJob).cleanupAbandonedStagingUploads();
        inOrder.verify(storageService).retryPendingStorageDeletions();
        inOrder.verify(ingestionService).recoverStaleJobs();
        inOrder.verify(draftService).recoverStalePopulatingDrafts();
        inOrder.verifyNoMoreInteractions();
    }

    @Test
    @DisplayName("Failure in one operation does not prevent later operations from running")
    void failureIsolationAcrossOperations() {
        StagingUploadCleanupJob stagingJob = mock(StagingUploadCleanupJob.class);
        UserDocumentStorageService storageService = mock(UserDocumentStorageService.class);
        WorkspaceAsyncIngestionService ingestionService = mock(WorkspaceAsyncIngestionService.class);
        HybridTemplateDraftService draftService = mock(HybridTemplateDraftService.class);

        when(stagingJob.cleanupAbandonedStagingUploads()).thenThrow(new RuntimeException("S3 down"));
        when(storageService.retryPendingStorageDeletions()).thenThrow(new RuntimeException("DB timeout"));
        doThrow(new RuntimeException("Doc recovery error")).when(ingestionService).recoverStaleJobs();

        DatabaseSafetySweepJob sweepJob = new DatabaseSafetySweepJob(
                stagingJob, storageService, ingestionService, draftService);
        assertDoesNotThrow(sweepJob::runSafetySweep);

        verify(stagingJob).cleanupAbandonedStagingUploads();
        verify(storageService).retryPendingStorageDeletions();
        verify(ingestionService).recoverStaleJobs();
        verify(draftService).recoverStalePopulatingDrafts();
    }

    @Test
    @DisplayName("Empty run with null or idle collaborators executes safely")
    void emptyRunExecutesSafely() {
        DatabaseSafetySweepJob nullSweep = new DatabaseSafetySweepJob(null, null, null, null);
        assertDoesNotThrow(nullSweep::runSafetySweep);

        StagingUploadCleanupJob stagingJob = mock(StagingUploadCleanupJob.class);
        UserDocumentStorageService storageService = mock(UserDocumentStorageService.class);
        WorkspaceAsyncIngestionService ingestionService = mock(WorkspaceAsyncIngestionService.class);
        HybridTemplateDraftService draftService = mock(HybridTemplateDraftService.class);

        when(stagingJob.cleanupAbandonedStagingUploads()).thenReturn(0);
        when(storageService.retryPendingStorageDeletions()).thenReturn(0);

        DatabaseSafetySweepJob idleSweep = new DatabaseSafetySweepJob(
                stagingJob, storageService, ingestionService, draftService);
        assertDoesNotThrow(idleSweep::runSafetySweep);
    }

    @Test
    @DisplayName("DatabaseSafetySweepJob declares expected @Scheduled cron expression and other jobs have no @Scheduled")
    void schedulingConfigurationVerification() throws NoSuchMethodException {
        Method sweepMethod = DatabaseSafetySweepJob.class.getMethod("runSafetySweep");
        Scheduled scheduled = sweepMethod.getAnnotation(Scheduled.class);
        assertNotNull(scheduled);
        assertEquals("${refirm.maintenance.safety-sweep-cron:0 17 * * * *}", scheduled.cron());

        assertNoScheduledMethods(StagingUploadCleanupJob.class);
        assertNoScheduledMethods(UserDocumentStorageService.class);
        assertNoScheduledMethods(WorkspaceAsyncIngestionService.class);
        assertNoScheduledMethods(HybridTemplateDraftService.class);

        EventListener docReady = WorkspaceAsyncIngestionService.class
                .getMethod("recoverStaleJobs")
                .getAnnotation(EventListener.class);
        assertNotNull(docReady);
        assertTrue(Arrays.asList(docReady.value()).contains(ApplicationReadyEvent.class));

        EventListener draftReady = HybridTemplateDraftService.class
                .getMethod("recoverStalePopulatingDrafts")
                .getAnnotation(EventListener.class);
        assertNotNull(draftReady);
        assertTrue(Arrays.asList(draftReady.value()).contains(ApplicationReadyEvent.class));
    }

    @Test
    @DisplayName("application.properties configures HikariCP for scale-to-zero without keepalive pings")
    void hikariAndMaintenancePropertiesVerification() throws IOException {
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/application.properties"))) {
            props.load(in);
        }

        assertEquals("0", props.getProperty("spring.datasource.hikari.minimum-idle"));
        assertEquals("180000", props.getProperty("spring.datasource.hikari.idle-timeout"));
        assertEquals("1800000", props.getProperty("spring.datasource.hikari.max-lifetime"));
        assertNull(props.getProperty("spring.datasource.hikari.keepalive-time"));
        assertEquals("${REFIRM_SAFETY_SWEEP_CRON:0 17 * * * *}",
                props.getProperty("refirm.maintenance.safety-sweep-cron"));
        assertEquals("${REFIRM_STAGING_CLEANUP_MAX_ROUNDS:20}",
                props.getProperty("refirm.maintenance.staging-cleanup-max-rounds"));
    }

    private static void assertNoScheduledMethods(Class<?> clazz) {
        for (Method method : clazz.getDeclaredMethods()) {
            assertNull(method.getAnnotation(Scheduled.class),
                    clazz.getSimpleName() + "." + method.getName() + " must not declare @Scheduled");
        }
    }
}
