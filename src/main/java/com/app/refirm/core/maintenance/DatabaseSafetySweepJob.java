package com.app.refirm.core.maintenance;

import com.app.refirm.templates.service.HybridTemplateDraftService;
import com.app.refirm.upload.service.StagingUploadCleanupJob;
import com.app.refirm.workspace.service.UserDocumentStorageService;
import com.app.refirm.workspace.service.WorkspaceAsyncIngestionService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Single low-frequency scheduled safety sweep combining all periodic database/storage
 * maintenance tasks so Neon PostgreSQL is not woken by multiple independent timers when idle.
 */
@Component
public class DatabaseSafetySweepJob {

    private static final Logger log = LoggerFactory.getLogger(DatabaseSafetySweepJob.class);

    private final StagingUploadCleanupJob stagingUploadCleanupJob;
    private final UserDocumentStorageService userDocumentStorageService;
    private final WorkspaceAsyncIngestionService workspaceAsyncIngestionService;
    private final HybridTemplateDraftService hybridTemplateDraftService;

    @Autowired
    public DatabaseSafetySweepJob(
            @Autowired(required = false) StagingUploadCleanupJob stagingUploadCleanupJob,
            @Autowired(required = false) UserDocumentStorageService userDocumentStorageService,
            @Autowired(required = false) WorkspaceAsyncIngestionService workspaceAsyncIngestionService,
            @Autowired(required = false) HybridTemplateDraftService hybridTemplateDraftService
    ) {
        this.stagingUploadCleanupJob = stagingUploadCleanupJob;
        this.userDocumentStorageService = userDocumentStorageService;
        this.workspaceAsyncIngestionService = workspaceAsyncIngestionService;
        this.hybridTemplateDraftService = hybridTemplateDraftService;
    }

    @Scheduled(cron = "${refirm.maintenance.safety-sweep-cron:0 17 * * * *}")
    public void runSafetySweep() {
        if (stagingUploadCleanupJob != null) {
            try {
                int cleaned = stagingUploadCleanupJob.cleanupAbandonedStagingUploads();
                if (cleaned > 0) {
                    log.info("Safety sweep staging upload cleanup resolved {} session(s).", cleaned);
                }
            } catch (Exception e) {
                log.warn("Safety sweep staging upload cleanup failed: {}", e.getMessage());
            }
        }

        if (userDocumentStorageService != null) {
            try {
                int retried = userDocumentStorageService.retryPendingStorageDeletions();
                if (retried > 0) {
                    log.info("Safety sweep S3 deletion retry resolved {} pending document(s).", retried);
                }
            } catch (Exception e) {
                log.warn("Safety sweep S3 deletion retry failed: {}", e.getMessage());
            }
        }

        if (workspaceAsyncIngestionService != null) {
            try {
                workspaceAsyncIngestionService.recoverStaleJobs();
            } catch (Exception e) {
                log.warn("Safety sweep stale document recovery failed: {}", e.getMessage());
            }
        }

        if (hybridTemplateDraftService != null) {
            try {
                hybridTemplateDraftService.recoverStalePopulatingDrafts();
            } catch (Exception e) {
                log.warn("Safety sweep stale draft recovery failed: {}", e.getMessage());
            }
        }
    }
}
