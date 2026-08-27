package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.dto.CompareRequest;
import com.jobinsight.backend.service.AnalysisService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class AnalysisController {
    private final AnalysisService analysisService;

    public AnalysisController(AnalysisService analysisService) {
        this.analysisService = analysisService;
    }

    @GetMapping("/overview")
    public ApiResponse<Map<String, Object>> overview() {
        return ApiResponse.ok(analysisService.overview());
    }

    @GetMapping("/data-quality/summary")
    public ApiResponse<Map<String, Object>> dataQualitySummary() {
        return ApiResponse.ok(analysisService.dataQualitySummary());
    }

    @GetMapping("/jobs/category")
    public ApiResponse<List<Map<String, Object>>> categories() {
        return ApiResponse.ok(analysisService.categories());
    }

    @GetMapping("/jobs/city")
    public ApiResponse<List<Map<String, Object>>> cities(@RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(analysisService.cities(limit));
    }

    @GetMapping("/jobs/skills")
    public ApiResponse<List<Map<String, Object>>> skills(@RequestParam(defaultValue = "20") int limit) {
        return ApiResponse.ok(analysisService.skills(limit));
    }

    @GetMapping("/jobs/education")
    public ApiResponse<List<Map<String, Object>>> education() {
        return ApiResponse.ok(analysisService.education());
    }

    @GetMapping("/jobs/experience")
    public ApiResponse<List<Map<String, Object>>> experience() {
        return ApiResponse.ok(analysisService.experience());
    }

    @GetMapping("/jobs/source")
    public ApiResponse<List<Map<String, Object>>> sources() {
        return ApiResponse.ok(analysisService.sources());
    }

    @GetMapping("/jobs/details")
    public ApiResponse<Map<String, Object>> jobDetails(@RequestParam(defaultValue = "1") int page,
                                                       @RequestParam(defaultValue = "20") int pageSize,
                                                       @RequestParam(required = false) String keyword,
                                                       @RequestParam(required = false) String province,
                                                       @RequestParam(required = false) String city,
                                                       @RequestParam(required = false) String jobCategory,
                                                       @RequestParam(required = false) String educationLevel,
                                                       @RequestParam(required = false) String experienceBucket,
                                                       @RequestParam(required = false) Integer experienceMin,
                                                       @RequestParam(required = false) Integer experienceMax,
                                                       @RequestParam(required = false) Integer salaryMin,
                                                       @RequestParam(required = false) Integer salaryMax,
                                                       @RequestParam(required = false) Boolean aiRelated,
                                                       @RequestParam(required = false) Boolean llmRelated,
                                                       @RequestParam(required = false) Boolean freshGraduateFriendly) {
        return ApiResponse.ok(analysisService.jobDetails(page, pageSize, keyword, province, city, jobCategory,
                educationLevel, experienceBucket, experienceMin, experienceMax, salaryMin, salaryMax,
                aiRelated, llmRelated, freshGraduateFriendly));
    }

    @GetMapping("/jobs/salary-distribution")
    public ApiResponse<List<Map<String, Object>>> salaryDistribution() {
        return ApiResponse.ok(analysisService.salaryDistribution());
    }

    @GetMapping("/jobs/skill-cooccurrence")
    public ApiResponse<List<Map<String, Object>>> skillCooccurrence(@RequestParam(defaultValue = "50") int limit) {
        return ApiResponse.ok(analysisService.skillCooccurrence(limit));
    }

    @PostMapping("/compare")
    public ApiResponse<List<Map<String, Object>>> compare(@Valid @RequestBody CompareRequest request) {
        return ApiResponse.ok(analysisService.compare(request));
    }
}
