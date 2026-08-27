package com.jobinsight.backend.dto;

public record LoginResult(String token, UserProfile user) {
}
