package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.common.PageResult;
import com.jobinsight.backend.dto.PipelineLatestResponse;
import com.jobinsight.backend.service.SystemService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/pipeline")
public class PipelineController {
    private final SystemService systemService;

    public PipelineController(SystemService systemService) {
        this.systemService = systemService;
    }

    @GetMapping("/latest")
    public ApiResponse<PipelineLatestResponse> latest() {
        return ApiResponse.ok(systemService.latestPipeline());
    }

    @GetMapping("/runs")
    public ApiResponse<PageResult<Map<String, Object>>> runs(@RequestParam(defaultValue = "1") int page,
                                                             @RequestParam(defaultValue = "20") int pageSize) {
        return ApiResponse.ok(systemService.pipelineRuns(page, pageSize));
    }
}
