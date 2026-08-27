package com.jobinsight.backend.security;

public record PasswordResetToken(Long userId, String username) {
}
