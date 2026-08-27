package com.jobinsight.backend.dto;

import jakarta.validation.constraints.NotBlank;

import java.util.Map;

public record AgentChatRequest(@NotBlank String question, Long sessionId, Map<String, Object> filters) {
}
