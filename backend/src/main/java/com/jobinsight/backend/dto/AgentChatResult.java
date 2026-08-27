package com.jobinsight.backend.dto;

import java.util.List;
import java.util.Map;

public record AgentChatResult(
        Long sessionId,
        String answer,
        String intent,
        boolean dataAvailable,
        List<Map<String, Object>> citedMetrics,
        String chartSuggestion,
        ChartTarget chartTarget
) {
}
