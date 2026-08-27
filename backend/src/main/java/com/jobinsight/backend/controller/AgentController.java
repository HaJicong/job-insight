package com.jobinsight.backend.controller;

import com.jobinsight.backend.common.ApiResponse;
import com.jobinsight.backend.dto.AgentChatRequest;
import com.jobinsight.backend.dto.AgentChatResult;
import com.jobinsight.backend.security.CurrentUser;
import com.jobinsight.backend.service.AgentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/agent")
public class AgentController {
    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    @PostMapping("/chat")
    public ApiResponse<AgentChatResult> chat(@Valid @RequestBody AgentChatRequest body,
                                             HttpServletRequest request) {
        return ApiResponse.ok(agentService.chat(CurrentUser.from(request), body));
    }

    @GetMapping("/sessions")
    public ApiResponse<List<Map<String, Object>>> sessions(@RequestParam(defaultValue = "20") int limit,
                                                           HttpServletRequest request) {
        return ApiResponse.ok(agentService.sessions(CurrentUser.from(request), limit));
    }

    @GetMapping("/sessions/{sessionId}/messages")
    public ApiResponse<List<Map<String, Object>>> messages(@PathVariable Long sessionId,
                                                           HttpServletRequest request) {
        return ApiResponse.ok(agentService.messages(CurrentUser.from(request), sessionId));
    }
}
