package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.dto.ChangePasswordRequest;
import com.jobinsight.backend.dto.ForgotPasswordRequest;
import com.jobinsight.backend.dto.ForgotPasswordResult;
import com.jobinsight.backend.dto.LoginRequest;
import com.jobinsight.backend.dto.LoginResult;
import com.jobinsight.backend.dto.RegisterRequest;
import com.jobinsight.backend.dto.ResetPasswordRequest;
import com.jobinsight.backend.dto.UpdateProfileRequest;
import com.jobinsight.backend.dto.UserProfile;
import com.jobinsight.backend.security.CurrentUser;
import com.jobinsight.backend.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    public ApiResponse<LoginResult> login(@Valid @RequestBody LoginRequest request, HttpServletRequest servletRequest) {
        return ApiResponse.ok(authService.login(request, servletRequest));
    }

    @PostMapping("/register")
    public ApiResponse<LoginResult> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest servletRequest) {
        return ApiResponse.ok(authService.register(request, servletRequest));
    }

    @PostMapping("/change-password")
    public ApiResponse<Void> changePassword(@Valid @RequestBody ChangePasswordRequest request,
                                            HttpServletRequest servletRequest) {
        authService.changePassword(request, CurrentUser.from(servletRequest));
        return ApiResponse.ok();
    }

    @PostMapping("/forgot-password")
    public ApiResponse<ForgotPasswordResult> forgotPassword(@Valid @RequestBody ForgotPasswordRequest request) {
        return ApiResponse.ok(authService.forgotPassword(request));
    }

    @PostMapping("/reset-password")
    public ApiResponse<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest request) {
        authService.resetPassword(request);
        return ApiResponse.ok();
    }

    @PostMapping("/logout")
    public ApiResponse<Void> logout() {
        return ApiResponse.ok();
    }

    @GetMapping("/me")
    public ApiResponse<UserProfile> me(HttpServletRequest request) {
        return ApiResponse.ok(authService.me(CurrentUser.from(request)));
    }

    @PutMapping("/profile")
    public ApiResponse<LoginResult> updateProfile(@Valid @RequestBody UpdateProfileRequest request,
                                                  HttpServletRequest servletRequest) {
        return ApiResponse.ok(authService.updateProfile(request, CurrentUser.from(servletRequest)));
    }

    @PostMapping(value = "/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<UserProfile> uploadAvatar(@RequestPart("file") MultipartFile file,
                                                 HttpServletRequest servletRequest) {
        return ApiResponse.ok(authService.uploadAvatar(file, CurrentUser.from(servletRequest)));
    }
}
