package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.common.PageResult;
import com.jobinsight.backend.security.RequireRole;
import com.jobinsight.backend.service.SystemService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/logs")
@RequireRole("admin")
public class LogController {
    private final SystemService systemService;

    public LogController(SystemService systemService) {
        this.systemService = systemService;
    }

    @GetMapping("/login")
    public ApiResponse<PageResult<Map<String, Object>>> loginLogs(@RequestParam(defaultValue = "1") int page,
                                                                  @RequestParam(defaultValue = "20") int pageSize,
                                                                  @RequestParam(required = false) String username,
                                                                  @RequestParam(required = false) Boolean success,
                                                                  @RequestParam(required = false) String startTime,
                                                                  @RequestParam(required = false) String endTime) {
        return ApiResponse.ok(systemService.loginLogs(page, pageSize, username, success, startTime, endTime));
    }

    @GetMapping("/operation")
    public ApiResponse<PageResult<Map<String, Object>>> operationLogs(@RequestParam(defaultValue = "1") int page,
                                                                      @RequestParam(defaultValue = "20") int pageSize,
                                                                      @RequestParam(required = false) String username,
                                                                      @RequestParam(required = false) String moduleName,
                                                                      @RequestParam(required = false) Integer responseStatus,
                                                                      @RequestParam(required = false) Integer responseStatusClass,
                                                                      @RequestParam(required = false) String requestPath,
                                                                      @RequestParam(required = false) String startTime,
                                                                      @RequestParam(required = false) String endTime) {
        return ApiResponse.ok(systemService.operationLogs(page, pageSize, username, moduleName, responseStatus,
                responseStatusClass, requestPath, startTime, endTime));
    }
}
