package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.CareerService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 契约 §2.5 S2 技能体检 / S3 学习路线 / 档案（全部登录）。 */
@RestController
@RequestMapping("/api/career")
public class CareerController {
    private final CareerService career;

    public CareerController(CareerService career) {
        this.career = career;
    }

    @GetMapping("/profile")
    public ApiResponse<Map<String, Object>> profile() {
        return ApiResponse.ok(career.profile(AuthUser.current().id()));
    }

    @PutMapping("/profile")
    public ApiResponse<Map<String, Object>> save(@RequestBody CareerService.ProfileReq req) {
        return ApiResponse.ok(career.saveProfile(AuthUser.current().id(), req));
    }

    public record TextReq(String text) {
    }

    /** 原文只在内存处理：不写库、不写日志。 */
    @PostMapping("/extract-skills")
    public ApiResponse<Map<String, Object>> extract(@RequestBody TextReq req) {
        return ApiResponse.ok(career.extractSkills(AuthUser.current().id(), req.text()));
    }

    @PostMapping("/diagnose")
    public ApiResponse<Map<String, Object>> diagnose(@RequestBody CareerService.DiagnoseReq req) {
        return ApiResponse.ok(career.diagnose(AuthUser.current().id(), req));
    }

    @PostMapping("/plans")
    public ApiResponse<Map<String, Object>> plan(@RequestBody CareerService.DiagnoseReq req) {
        return ApiResponse.ok(career.createPlan(AuthUser.current().id(), req));
    }

    @GetMapping("/plans/current")
    public ApiResponse<Map<String, Object>> current() {
        return ApiResponse.ok(career.currentPlan(AuthUser.current().id()));
    }

    @PostMapping("/plans/items/{itemId}/toggle")
    public ApiResponse<Map<String, Object>> toggle(@PathVariable long itemId) {
        return ApiResponse.ok(career.toggle(AuthUser.current().id(), itemId));
    }

    @PostMapping("/compare-tracks")
    public ApiResponse<Map<String, Object>> compareTracks(@RequestBody(required = false) CareerService.CompareTracksReq req) {
        return ApiResponse.ok(career.compareTracks(AuthUser.current().id(), req));
    }

    @PostMapping("/simulate")
    public ApiResponse<Map<String, Object>> simulate(@RequestBody(required = false) CareerService.SimulateReq req) {
        return ApiResponse.ok(career.simulate(AuthUser.current().id(), req));
    }

    @PostMapping("/golden-stacks")
    public ApiResponse<Map<String, Object>> goldenStacks(@RequestBody(required = false) CareerService.GoldenStacksReq req) {
        return ApiResponse.ok(career.goldenStacks(AuthUser.current().id(), req));
    }

    @PostMapping("/profile/skills/{skillId}/promote")
    public ApiResponse<Map<String, Object>> promoteSkill(@PathVariable String skillId) {
        return ApiResponse.ok(career.promoteSkill(AuthUser.current().id(), skillId));
    }

    @GetMapping("/skills/{skillId}/guide")
    public ApiResponse<Map<String, Object>> skillGuide(@PathVariable String skillId,
                                                       @RequestParam(required = false) String category) {
        return ApiResponse.ok(career.skillGuide(AuthUser.current().id(), skillId, category));
    }

    @GetMapping("/report")
    public ApiResponse<Map<String, Object>> report(@RequestParam(required = false) Double theta) {
        return ApiResponse.ok(career.report(AuthUser.current().id(), theta));
    }
}
