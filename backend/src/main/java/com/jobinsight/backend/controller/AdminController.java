package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.dto.CreateUserRequest;
import com.jobinsight.backend.dto.UpdateUserRequest;
import com.jobinsight.backend.dto.UserStatusRequest;
import com.jobinsight.backend.security.RequireRole;
import com.jobinsight.backend.service.SystemService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
@RequireRole("admin")
public class AdminController {
    private final SystemService systemService;

    public AdminController(SystemService systemService) {
        this.systemService = systemService;
    }

    @GetMapping("/users")
    public ApiResponse<List<Map<String, Object>>> users() {
        return ApiResponse.ok(systemService.users());
    }

    @PostMapping("/users")
    public ApiResponse<Map<String, Object>> createUser(@Valid @RequestBody CreateUserRequest request) {
        return ApiResponse.ok(systemService.createUser(request));
    }

    @PutMapping("/users/{userId}")
    public ApiResponse<Map<String, Object>> updateUser(@PathVariable Long userId,
                                                       @Valid @RequestBody UpdateUserRequest request) {
        return ApiResponse.ok(systemService.updateUser(userId, request));
    }

    @PatchMapping("/users/{userId}/status")
    public ApiResponse<Map<String, Object>> updateUserStatus(@PathVariable Long userId,
                                                             @Valid @RequestBody UserStatusRequest request) {
        return ApiResponse.ok(systemService.updateUserStatus(userId, request));
    }

    @GetMapping("/roles")
    public ApiResponse<List<Map<String, Object>>> roles() {
        return ApiResponse.ok(systemService.roles());
    }
}
