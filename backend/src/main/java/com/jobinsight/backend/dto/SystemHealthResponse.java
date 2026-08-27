package com.jobinsight.backend.dto;

public record SystemHealthResponse(
        boolean databaseConnected,
        boolean mockEnabled,
        boolean mockOnDatabaseError,
        Long cleanJobsCount,
        boolean analysisRunSummaryAvailable,
        String latestPipelineStatus,
        Object backendStartedAt,
        Object checkedAt
) {
}
