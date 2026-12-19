package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.JdService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 契约 §2.4 S1 JD 透镜。 */
@RestController
public class JdController {
    private final JdService jd;

    public JdController(JdService jd) {
        this.jd = jd;
    }

    public record ParseReq(String text, String title) {
    }

    @PostMapping("/api/jd/parse")
    public ApiResponse<Map<String, Object>> parse(@RequestBody ParseReq req) {
        return ApiResponse.ok(jd.parse(AuthUser.current(), req.text(), req.title()));
    }

    @PostMapping("/api/jd/advice")
    public ApiResponse<Map<String, Object>> advice(@RequestBody JdService.AdviceReq req) {
        return ApiResponse.ok(jd.advice(AuthUser.current(), req));
    }

    @GetMapping("/api/jd/history")
    public ApiResponse<List<Map<String, Object>>> history(@RequestParam(required = false) Integer limit) {
        return ApiResponse.ok(jd.history(AuthUser.current(), limit));
    }
}
