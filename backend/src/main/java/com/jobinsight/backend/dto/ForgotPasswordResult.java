package com.jobinsight.backend.dto;

import java.time.Instant;

public record ForgotPasswordResult(
        boolean accepted,
        String resetToken,
        Instant expiresAt
) {
}
