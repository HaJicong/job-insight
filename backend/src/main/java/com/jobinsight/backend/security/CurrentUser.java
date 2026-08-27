package com.jobinsight.backend.security;

import jakarta.servlet.http.HttpServletRequest;

public final class CurrentUser {
    private CurrentUser() {
    }

    public static AuthUser from(HttpServletRequest request) {
        Object user = request.getAttribute(AuthInterceptor.AUTH_USER_ATTRIBUTE);
        if (user instanceof AuthUser authUser) {
            return authUser;
        }
        return null;
    }
}
