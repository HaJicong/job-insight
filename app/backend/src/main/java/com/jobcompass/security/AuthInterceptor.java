package com.jobcompass.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.config.AppProps;
import com.jobcompass.web.AdminController;
import com.jobcompass.web.InternalController;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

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
        String rawUri = req.getRequestURI();
        if (isMalformedUri(rawUri)) {
            return deny(res, HttpStatus.BAD_REQUEST, "请求路径无效");
        }
        if ("OPTIONS".equalsIgnoreCase(req.getMethod())) {
            return true;
        }
        final String path;
        try {
            path = normalizedPath(req);
        } catch (IllegalArgumentException e) {
            return deny(res, HttpStatus.BAD_REQUEST, "请求路径无效");
        }
        Class<?> controllerType = (handler instanceof HandlerMethod hm) ? hm.getBeanType() : null;
        boolean isInternal = (controllerType != null && InternalController.class.isAssignableFrom(controllerType))
                || path.equals("/api/internal") || path.startsWith("/api/internal/");
        boolean isAdmin = (controllerType != null && AdminController.class.isAssignableFrom(controllerType))
                || path.equals("/api/admin") || path.startsWith("/api/admin/");
        if (isInternal) {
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
        boolean pub = !isAdmin && isPublic(req.getMethod(), path);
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
        if (isAdmin && !user.admin()) {
            return deny(res, HttpStatus.FORBIDDEN, "需要管理员权限");
        }
        return true;
    }

    static boolean isMalformedUri(String rawUri) {
        if (rawUri == null || rawUri.indexOf('\0') >= 0) {
            return true;
        }
        String lower = rawUri.toLowerCase(Locale.ROOT);
        return lower.contains(";")
                || lower.contains("\\")
                || lower.contains("//")
                || lower.contains("..")
                || lower.contains("%2f")
                || lower.contains("%5c")
                || lower.contains("%3b")
                || lower.contains("%2e")
                || lower.contains("%00");
    }

    /** 与 Spring MVC 6 PathPattern 一致的路径规范化：解码百分号编码并剥离路径参数。 */
    static String normalizedPath(HttpServletRequest req) {
        String rawUri = req.getRequestURI();
        String ctx = req.getContextPath();
        String rawSubPath = (ctx != null && !ctx.isEmpty() && rawUri.startsWith(ctx))
                ? rawUri.substring(ctx.length())
                : rawUri;
        PathContainer pc = PathContainer.parsePath(rawSubPath, PathContainer.Options.HTTP_PATH);
        StringBuilder sb = new StringBuilder();
        for (PathContainer.Element el : pc.elements()) {
            if (el instanceof PathContainer.PathSegment seg) {
                sb.append('/').append(seg.valueToMatch());
            }
        }
        if (sb.length() == 0) {
            return "/";
        }
        if (rawSubPath.endsWith("/") && sb.charAt(sb.length() - 1) != '/') {
            sb.append('/');
        }
        return sb.toString();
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
