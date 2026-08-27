package com.jobinsight.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CreateUserRequest(
        @NotBlank String username,
        @NotBlank @Size(min = 8) String password,
        String displayName,
        String email,
        String status,
        List<String> roles
) {
}
