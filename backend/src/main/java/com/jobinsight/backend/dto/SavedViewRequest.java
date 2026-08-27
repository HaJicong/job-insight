package com.jobinsight.backend.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record SavedViewRequest(
        @NotBlank String viewName,
        @NotBlank String pageKey,
        Map<String, Object> filters,
        Map<String, Object> chartConfig
) {
}
