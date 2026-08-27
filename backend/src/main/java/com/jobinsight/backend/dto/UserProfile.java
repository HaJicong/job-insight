package com.jobinsight.backend.dto;

import java.util.List;

public record UserProfile(Long userId, String username, String displayName, List<String> roles,
                          String email, String status, String avatarUrl) {
}
