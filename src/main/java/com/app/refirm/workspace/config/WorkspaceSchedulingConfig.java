package com.app.refirm.workspace.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Enables scheduled background maintenance tasks (such as stale async OCR job recovery)
 * with clean property gating for isolated unit tests.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "refirm.scheduling.enabled", havingValue = "true", matchIfMissing = true)
public class WorkspaceSchedulingConfig {
}
