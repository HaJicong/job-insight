package com.jobinsight.backend.model;

import java.time.LocalDateTime;

public class AgentSessionRecord {
    private Long sessionId;
    private Long userId;
    private String title;
    private String intentSummary;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getSessionId() {
        return sessionId;
    }

    public void setSessionId(Long sessionId) {
        this.sessionId = sessionId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getIntentSummary() {
        return intentSummary;
    }

    public void setIntentSummary(String intentSummary) {
        this.intentSummary = intentSummary;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
