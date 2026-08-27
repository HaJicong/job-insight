package com.jobinsight.backend.dto;

public record PipelineStageStatus(
        String stageName,
        String status,
        String inputPath,
        String outputPath,
        Long rowCount,
        Object startedAt,
        Object finishedAt,
        String message,
        String key,
        String name,
        boolean observed,
        boolean inferred
) {
}
