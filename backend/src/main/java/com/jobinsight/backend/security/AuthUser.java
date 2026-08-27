package com.jobinsight.backend.security;

import java.util.List;

public record AuthUser(Long userId, String username, String displayName, List<String> roles) {
    public boolean hasRole(String role) {
        return roles != null && roles.contains(role);
    }
}
