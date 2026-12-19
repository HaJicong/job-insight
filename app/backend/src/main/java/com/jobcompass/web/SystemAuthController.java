package com.jobcompass.web;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.common.Rows;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.AuthUser;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.service.AuthService;
import com.jobcompass.service.BootstrapService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/** 契约 §2.1 系统与认证。 */
@RestController
@RequestMapping("/api")
public class SystemAuthController {
    private final AuthService auth;
    private final IndexService index;
    private final LlmGateway llm;
    private final AppProps props;
    private final BootstrapService bootstrap;
    private final RateLimiter rateLimiter;

    public SystemAuthController(AuthService auth, IndexService index, LlmGateway llm, AppProps props) {
        this(auth, index, llm, props, null, null);
    }

    @Autowired
    public SystemAuthController(AuthService auth, IndexService index, LlmGateway llm, AppProps props,
                                BootstrapService bootstrap, RateLimiter rateLimiter) {
        this.auth = auth;
        this.index = index;
        this.llm = llm;
        this.props = props;
        this.bootstrap = bootstrap;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/system/info")
    public ApiResponse<Map<String, Object>> info() {
        Snapshot s = index.get();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("dataMode", s.dataMode());
        m.put("batchId", s.batch == null ? null : s.batch.batchId());
        m.put("dt", s.batch == null ? null : s.batch.dt());
        m.put("syncedAt", s.batch == null ? null : Rows.iso(s.batch.syncedAt()));
        m.put("llmEnabled", llm.enabled());
        m.put("llmModel", llm.model());
        m.put("llmCircuit", llm.enabled() ? llm.circuitState() : null);
        m.put("demoLogin", auth.demoAvailable());
        m.put("version", props.version());
        m.put("indexJobs", s.jobs.size());
        m.put("indexLoadedAt", Rows.iso(s.loadedAt));
        return ApiResponse.ok(m);
    }

    public record LoginReq(String username, String password) {
    }

    public record RegisterReq(String username, String password, String displayName) {
    }

    @PostMapping("/auth/login")
    public ApiResponse<Map<String, Object>> login(@RequestBody LoginReq req, HttpServletRequest httpReq) {
        return ApiResponse.ok(auth.login(req.username(), req.password(), RateLimiter.clientIp(httpReq)));
    }

    @PostMapping("/auth/register")
    public ApiResponse<Map<String, Object>> register(@RequestBody RegisterReq req, HttpServletRequest httpReq) {
        return ApiResponse.ok(auth.register(req.username(), req.password(), req.displayName(), RateLimiter.clientIp(httpReq)));
    }

    @PostMapping("/auth/demo")
    public ApiResponse<Map<String, Object>> demo(HttpServletRequest httpReq) {
        return ApiResponse.ok(auth.demo(RateLimiter.clientIp(httpReq)));
    }

    @PostMapping("/auth/demo/reset")
    public ApiResponse<Map<String, Object>> resetDemo() {
        AuthUser u = AuthUser.current();
        if (!u.admin() && !AuthService.DEMO_USER.equals(u.username())) {
            throw ApiException.forbidden("仅体验账号或管理员可重置演示数据");
        }
        if (!rateLimiter.tryAcquire("demo:reset:" + u.id(), 5, 60_000L)) {
            throw ApiException.tooMany("重置过于频繁，请稍后再试");
        }
        return ApiResponse.ok(bootstrap.resetDemoUser());
    }

    @GetMapping("/auth/me")
    public ApiResponse<Map<String, Object>> me() {
        return ApiResponse.ok(auth.me(AuthUser.current().id()));
    }
}
