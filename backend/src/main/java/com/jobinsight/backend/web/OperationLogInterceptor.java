package com.jobinsight.backend.web;

import com.jobinsight.backend.model.OperationLogRecord;
import com.jobinsight.backend.security.AuthInterceptor;
import com.jobinsight.backend.security.AuthUser;
import com.jobinsight.backend.service.OperationLogService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

@Component
public class OperationLogInterceptor implements HandlerInterceptor {
    private static final String START_TIME = "operationStartTime";

    private final OperationLogService operationLogService;

    public OperationLogInterceptor(OperationLogService operationLogService) {
        this.operationLogService = operationLogService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(START_TIME, System.currentTimeMillis());
        return true;
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        Object start = request.getAttribute(START_TIME);
        long latencyMs = start instanceof Long startTime ? System.currentTimeMillis() - startTime : 0L;
        AuthUser user = (AuthUser) request.getAttribute(AuthInterceptor.AUTH_USER_ATTRIBUTE);
        OperationLogRecord record = new OperationLogRecord();
        if (user != null) {
            record.setUserId(user.userId());
            record.setUsername(user.username());
        }
        record.setModuleName(moduleName(request.getRequestURI()));
        record.setActionName(actionName(request.getMethod(), request.getRequestURI()));
        record.setHttpMethod(request.getMethod());
        record.setRequestPath(request.getRequestURI());
        record.setResponseStatus(response.getStatus());
        record.setLatencyMs(latencyMs);
        record.setIpAddress(clientIp(request));
        record.setErrorMessage(ex == null ? null : truncate(ex.getMessage(), 512));
        operationLogService.record(record);
    }

    private String moduleName(String path) {
        if (path.startsWith("/api/auth")) {
            return "auth";
        }
        if (path.startsWith("/api/jobs") || path.startsWith("/api/overview")) {
            return "dashboard";
        }
        if (path.startsWith("/api/users") || path.startsWith("/api/roles")) {
            return "admin";
        }
        if (path.startsWith("/api/logs")) {
            return "logs";
        }
        if (path.startsWith("/api/pipeline")) {
            return "pipeline";
        }
        if (path.startsWith("/api/system")) {
            return "system";
        }
        if (path.startsWith("/api/agent")) {
            return "agent";
        }
        if (path.startsWith("/api/saved-views")) {
            return "saved-view";
        }
        return "api";
    }

    private String actionName(String method, String path) {
        return method + " " + path;
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }
}
