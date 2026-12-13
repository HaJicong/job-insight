package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.AgentService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** 契约 §2.6 S5 问数助手（登录）。 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {
    private final AgentService agent;

    public AgentController(AgentService agent) {
        this.agent = agent;
    }

    public record AskReq(String question, Long sessionId, Boolean resetContext) {
    }

    public record SqlReq(String sql) {
    }

    @PostMapping("/ask")
    public ApiResponse<Map<String, Object>> ask(@RequestBody AskReq req) {
        return ApiResponse.ok(agent.ask(AuthUser.current().id(), req.question(), req.sessionId(), req.resetContext()));
    }

    @PostMapping("/validate")
    public ApiResponse<Map<String, Object>> validate(@RequestBody SqlReq req) {
        return ApiResponse.ok(agent.validate(req.sql()));
    }

    @GetMapping("/examples")
    public ApiResponse<List<Map<String, Object>>> examples() {
        return ApiResponse.ok(agent.examples());
    }

    @GetMapping("/sessions")
    public ApiResponse<List<Map<String, Object>>> sessions() {
        return ApiResponse.ok(agent.sessions(AuthUser.current().id()));
    }

    @GetMapping("/sessions/{id}/messages")
    public ApiResponse<List<Map<String, Object>>> messages(@PathVariable long id) {
        return ApiResponse.ok(agent.messages(AuthUser.current().id(), id));
    }

    @DeleteMapping("/sessions/{id}")
    public ApiResponse<Object> delete(@PathVariable long id) {
        agent.deleteSession(AuthUser.current().id(), id);
        return ApiResponse.ok(null);
    }
}
