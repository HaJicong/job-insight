package com.jobinsight.backend.dto;

import java.util.Map;

public record ChartTarget(
        String route,
        String tab,
        String label,
        Map<String, Object> filters
) {
}
