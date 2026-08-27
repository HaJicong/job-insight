package com.jobinsight.backend.model;

import java.time.LocalDateTime;

public class SavedViewRecord {
    private Long viewId;
    private Long userId;
    private String viewName;
    private String pageKey;
    private String filtersJson;
    private String chartConfigJson;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Long getViewId() {
        return viewId;
    }

    public void setViewId(Long viewId) {
        this.viewId = viewId;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getViewName() {
        return viewName;
    }

    public void setViewName(String viewName) {
        this.viewName = viewName;
    }

    public String getPageKey() {
        return pageKey;
    }

    public void setPageKey(String pageKey) {
        this.pageKey = pageKey;
    }

    public String getFiltersJson() {
        return filtersJson;
    }

    public void setFiltersJson(String filtersJson) {
        this.filtersJson = filtersJson;
    }

    public String getChartConfigJson() {
        return chartConfigJson;
    }

    public void setChartConfigJson(String chartConfigJson) {
        this.chartConfigJson = chartConfigJson;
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
