package com.jobcompass.security;

import com.jobcompass.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** 令牌里解析出的当前用户。 */
public record AuthUser(long id, String username, String role) {
    public static final String ATTR = "jc.authUser";

    public boolean admin() {
        return "admin".equals(role);
    }

    /** 当前请求的登录用户；拦截器已保证需要登录的接口一定有值。 */
    public static AuthUser current() {
        AuthUser u = currentOrNull();
        if (u == null) {
            throw ApiException.unauthorized("未登录");
        }
        return u;
    }

    public static AuthUser currentOrNull() {
        var attrs = RequestContextHolder.getRequestAttributes();
        if (!(attrs instanceof ServletRequestAttributes sra)) {
            return null;
        }
        HttpServletRequest req = sra.getRequest();
        return (AuthUser) req.getAttribute(ATTR);
    }
}
