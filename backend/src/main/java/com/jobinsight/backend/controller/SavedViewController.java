package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.dto.SavedViewRequest;
import com.jobinsight.backend.security.CurrentUser;
import com.jobinsight.backend.service.SystemService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/saved-views")
public class SavedViewController {
    private final SystemService systemService;

    public SavedViewController(SystemService systemService) {
        this.systemService = systemService;
    }

    @GetMapping
    public ApiResponse<List<Map<String, Object>>> list(HttpServletRequest request) {
        return ApiResponse.ok(systemService.savedViews(CurrentUser.from(request).userId()));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> save(@Valid @RequestBody SavedViewRequest body,
                                                 HttpServletRequest request) {
        return ApiResponse.ok(systemService.saveView(CurrentUser.from(request).userId(), body));
    }
}
