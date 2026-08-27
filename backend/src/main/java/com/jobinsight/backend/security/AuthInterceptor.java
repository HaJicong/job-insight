package com.jobinsight.backend.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.common.BusinessException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.nio.charset.StandardCharsets;

@Component
public class AuthInterceptor implements HandlerInterceptor {
    public static final String AUTH_USER_ATTRIBUTE = "authUser";

    private final JwtService jwtService;
    private final TokenUserValidator tokenUserValidator;
    private final ObjectMapper objectMapper;

    public AuthInterceptor(JwtService jwtService, TokenUserValidator tokenUserValidator, ObjectMapper objectMapper) {
        this.jwtService = jwtService;
        this.tokenUserValidator = tokenUserValidator;
        this.objectMapper = objectMapper;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) {
            writeUnauthorized(response, "missing token");
            return false;
        }
        try {
            AuthUser user = jwtService.parseToken(header.substring(7));
            if (!tokenUserValidator.isActive(user)) {
                writeUnauthorized(response, "user disabled or not found");
                return false;
            }
            request.setAttribute(AUTH_USER_ATTRIBUTE, user);
            return true;
        } catch (BusinessException ex) {
            writeUnauthorized(response, ex.getMessage());
            return false;
        }
    }

    private void writeUnauthorized(HttpServletResponse response, String message) throws Exception {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(objectMapper.writeValueAsString(ApiResponse.error(401, message)));
    }
}
