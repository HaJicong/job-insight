package com.jobinsight.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

public record CompareRequest(
        @NotBlank String dimension,
        @NotEmpty @Size(max = 6) List<@NotBlank String> items
) {
}
