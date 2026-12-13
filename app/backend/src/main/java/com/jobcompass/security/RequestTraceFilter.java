package com.jobcompass.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * 请求链路追踪、基础安全响应头与慢请求日志过滤器：
 * 1) 注入并透传合法的 X-Request-Id（否则生成 8 位随机十六进制），写入 SLF4J MDC("reqId")；
 * 2) 统一附加 X-Content-Type-Options / X-Frame-Options / Referrer-Policy，并对敏感路径加 Cache-Control: no-store；
 * 3) 记录耗时达到阈值的慢请求（仅记方法、路径、状态码与耗时，不记录查询串与请求体）。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestTraceFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RequestTraceFilter.class);
    private static final Pattern SAFE_REQ_ID = Pattern.compile("^[A-Za-z0-9_-]{1,32}$");
    private static final long SLOW_MS = 500L;

    private final long slowThresholdMs;

    @Autowired
    public RequestTraceFilter() {
        this(SLOW_MS);
    }

    RequestTraceFilter(long slowThresholdMs) {
        this.slowThresholdMs = slowThresholdMs;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String incoming = request.getHeader("X-Request-Id");
        String reqId = (incoming != null && SAFE_REQ_ID.matcher(incoming).matches())
                ? incoming
                : String.format(Locale.ROOT, "%08x", ThreadLocalRandom.current().nextInt());
        MDC.put("reqId", reqId);
        long t0 = System.nanoTime();
        try {
            response.setHeader("X-Request-Id", reqId);
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader("X-Frame-Options", "DENY");
            response.setHeader("Referrer-Policy", "no-referrer");
            if (shouldNoStore(request)) {
                response.setHeader("Cache-Control", "no-store");
            }
            filterChain.doFilter(request, response);
        } finally {
            long elapsed = (System.nanoTime() - t0) / 1_000_000L;
            if (elapsed >= slowThresholdMs) {
                log.warn("慢请求 {} {} status={} elapsedMs={}",
                        request.getMethod(), request.getRequestURI(), response.getStatus(), elapsed);
            }
            MDC.remove("reqId");
        }
    }

    private static boolean shouldNoStore(HttpServletRequest request) {
        String rawUri = request.getRequestURI();
        if (rawUri == null) {
            return false;
        }
        if (AuthInterceptor.isMalformedUri(rawUri)) {
            return true;
        }
        try {
            return isNoStorePath(AuthInterceptor.normalizedPath(request));
        } catch (IllegalArgumentException e) {
            return true;
        }
    }

    private static boolean matchesPrefix(String path, String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    private static boolean isNoStorePath(String path) {
        if (path == null) {
            return false;
        }
        return matchesPrefix(path, "/api/auth")
                || matchesPrefix(path, "/api/career")
                || matchesPrefix(path, "/api/admin")
                || matchesPrefix(path, "/api/agent")
                || matchesPrefix(path, "/api/jd")
                || matchesPrefix(path, "/api/internal")
                || matchesPrefix(path, "/api/jobs/match")
                || matchesPrefix(path, "/api/jobs/compare");
    }
}
