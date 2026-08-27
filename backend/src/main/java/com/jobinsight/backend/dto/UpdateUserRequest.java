package com.jobinsight.backend.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

public record UpdateUserRequest(
        @Pattern(regexp = "[A-Za-z0-9_.-]{3,64}") String username,
        @Size(max = 64) String displayName,
        @Email @Size(max = 128) String email,
        String status,
        List<String> roles,
        @Size(min = 8, max = 128) String password
) {
}
