package com.jobinsight.backend.dto;

import java.util.List;

public record PipelineLatestResponse(
        Object runId,
        String pipelineName,
        String stageName,
        String status,
        String inputPath,
        String outputPath,
        Long rowCount,
        String message,
        Object startedAt,
        Object finishedAt,
        Object createdAt,
        List<PipelineStageStatus> stages,
        String cleanPath,
        String hdfsPath,
        String sparkOutputPath,
        String dataxTarget,
        Object syncedAt,
        int observedStageCount,
        int expectedStageCount,
        List<String> warnings
) {
}
