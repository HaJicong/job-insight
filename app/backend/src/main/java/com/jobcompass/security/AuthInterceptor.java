package com.jobcompass.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.config.AppProps;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 访问级别（契约 §0）：公开 / 登录 / 管理员；/api/internal/** 用 X-Internal-Token。
 * 公开接口带了有效令牌也会解析出用户（不强制）。
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {
    private final JwtService jwt;
    private final AppProps props;
    private final ObjectMapper mapper = new ObjectMapper();

    public AuthInterceptor(JwtService jwt, AppProps props) {
        this.jwt = jwt;
        this.props = props;
    }

    @Override
    public boolean preHandle(HttpServletRequest req, HttpServletResponse res, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(req.getMethod())) {
            return true;
        }
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (path.startsWith("/api/internal/")) {
            String want = props.internalToken();
            String got = req.getHeader("X-Internal-Token");
            if (!AppProps.notBlank(want) || got == null
                    || !MessageDigest.isEqual(want.getBytes(StandardCharsets.UTF_8), got.getBytes(StandardCharsets.UTF_8))) {
                return deny(res, HttpStatus.FORBIDDEN, "内部令牌无效");
            }
            return true;
        }
        AuthUser user = null;
        String h = req.getHeader("Authorization");
        boolean pub = isPublic(req.getMethod(), path);
        if (h != null && h.startsWith("Bearer ")) {
            try {
                user = jwt.parse(h.substring(7).trim());
                req.setAttribute(AuthUser.ATTR, user);
            } catch (ApiException e) {
                if (!pub) {
                    return deny(res, HttpStatus.UNAUTHORIZED, e.getMessage());
                }
            }
        }
        if (pub) {
            return true;
        }
        if (user == null) {
            return deny(res, HttpStatus.UNAUTHORIZED, "未登录");
        }
        if (path.startsWith("/api/admin/") && !user.admin()) {
            return deny(res, HttpStatus.FORBIDDEN, "需要管理员权限");
        }
        return true;
    }

    static boolean isPublic(String method, String path) {
        boolean get = "GET".equalsIgnoreCase(method);
        if (path.startsWith("/api/market/") || path.startsWith("/api/skills/") || path.equals("/api/system/info")) {
            return get;
        }
        if (path.equals("/api/auth/login") || path.equals("/api/auth/register") || path.equals("/api/auth/demo")) {
            return true;
        }
        return get && path.startsWith("/api/jobs/");
    }

    private boolean deny(HttpServletResponse res, HttpStatus status, String msg) throws Exception {
        res.setStatus(status.value());
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write(mapper.writeValueAsString(ApiResponse.error(status.value(), msg)));
        return false;
    }
}
