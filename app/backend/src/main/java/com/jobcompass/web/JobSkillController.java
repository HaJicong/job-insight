package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.common.PageResult;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.JobService;
import com.jobcompass.service.MarketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 契约 §2.3 岗位与技能字典。 */
@RestController
public class JobSkillController {
    private final JobService jobs;
    private final MarketService market;

    public JobSkillController(JobService jobs, MarketService market) {
        this.jobs = jobs;
        this.market = market;
    }

    @GetMapping("/api/jobs/search")
    public ApiResponse<PageResult<Map<String, Object>>> search(@RequestParam(required = false) String keyword,
                                                               @RequestParam(required = false) String category,
                                                               @RequestParam(required = false) String city,
                                                               @RequestParam(required = false) String tier,
                                                               @RequestParam(required = false) String education,
                                                               @RequestParam(required = false) String skillId,
                                                               @RequestParam(required = false) String industry,
                                                               @RequestParam(required = false) String exp,
                                                               @RequestParam(required = false) String companySize,
                                                               @RequestParam(required = false) Boolean fresh,
                                                               @RequestParam(required = false) Integer page,
                                                               @RequestParam(required = false) Integer size) {
        return ApiResponse.ok(jobs.search(new JobService.SearchQuery(keyword, category, city, tier, education, skillId,
                industry, exp, companySize, fresh, page, size)));
    }

    @GetMapping("/api/jobs/{jobId}")
    public ApiResponse<Map<String, Object>> detail(@PathVariable String jobId) {
        return ApiResponse.ok(jobs.detail(jobId));
    }

    public record CompareReq(List<String> jobIds, Double theta) {
    }

    @PostMapping("/api/jobs/match")
    public ApiResponse<PageResult<Map<String, Object>>> match(@RequestBody JobService.MatchQuery q) {
        return ApiResponse.ok(jobs.match(AuthUser.current().id(), q));
    }

    @PostMapping("/api/jobs/compare")
    public ApiResponse<Map<String, Object>> compare(@RequestBody CompareReq req) {
        return ApiResponse.ok(jobs.compare(AuthUser.current().id(),
                req == null ? null : req.jobIds(),
                req == null ? null : req.theta()));
    }

    @GetMapping("/api/skills/suggest")
    public ApiResponse<List<Map<String, Object>>> suggest(@RequestParam String q, @RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(market.suggest(q, limit));
    }

    @GetMapping("/api/skills/all")
    public ApiResponse<List<Map<String, Object>>> all() {
        return ApiResponse.ok(market.allSkills());
    }
}
