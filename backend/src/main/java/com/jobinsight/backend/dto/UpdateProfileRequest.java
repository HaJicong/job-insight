package com.jobinsight.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record UpdateProfileRequest(
        @Pattern(regexp = "[A-Za-z0-9_.-]{3,64}") String username,
        @Size(max = 64) String displayName,
        @Email @Size(max = 128) String email
) {
}
