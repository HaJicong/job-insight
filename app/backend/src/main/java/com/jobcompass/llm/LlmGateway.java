package com.jobcompass.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.config.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 大模型网关：OpenAI 兼容 POST {LLM_BASE_URL}/chat/completions。
 * 全局令牌桶（LLM_RPM 次/分钟）、超时（LLM_TIMEOUT_MS）、失败即抛 Unavailable 由调用方降级；不重试。
 * 每次调用写 ji_app.llm_call_log（场景、模型、提示词版本、耗时、token、成败），不记录提示词与原文；
 * 密钥只从环境变量读，不进日志、不进响应。
 */
@Service
public class LlmGateway {
    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    /** 不可用（未配置 / 限流 / 超时 / 上游错误 / 返回格式不对），reason 给 degradedReason 用。 */
    public static class Unavailable extends Exception {
        public Unavailable(String reason) {
            super(reason, null, false, false);
        }
    }

    private final AppProps props;
    private final PromptStore prompts;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http;
    private double tokens;
    private long refillAt = System.currentTimeMillis();

    public LlmGateway(AppProps props, PromptStore prompts, JdbcTemplate jdbc) {
        this.props = props;
        this.prompts = prompts;
        this.jdbc = jdbc;
        this.tokens = Math.max(1, props.llmRpm());
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofMillis(Math.min(5000, timeoutMs()))).build();
    }

    public boolean enabled() {
        return props.llmEnabled();
    }

    public String model() {
        return enabled() ? props.llmModel() : null;
    }

    private int timeoutMs() {
        return props.llmTimeoutMs() > 0 ? props.llmTimeoutMs() : 20000;
    }

    private synchronized boolean tryAcquire() {
        int rpm = Math.max(1, props.llmRpm());
        long now = System.currentTimeMillis();
        tokens = Math.min(rpm, tokens + (now - refillAt) * rpm / 60000.0);
        refillAt = now;
        if (tokens < 1) {
            return false;
        }
        tokens -= 1;
        return true;
    }

    /** 渲染提示词并调用，返回模型输出解析出的 JSON 对象。 */
    public JsonNode callJson(String scene, String promptName, Map<String, String> values, Long userId) throws Unavailable {
        if (!enabled()) {
            throw new Unavailable("未配置大模型");
        }
        PromptStore.Template t;
        List<Map<String, String>> messages;
        try {
            t = prompts.load(promptName);
            messages = prompts.messages(t, values);
        } catch (Exception e) {
            log.warn("提示词不可用：{}", e.getMessage());
            throw new Unavailable("提示词不可用");
        }
        if (!tryAcquire()) {
            logCall(scene, t.name(), userId, false, "rate_limited", 0, null, null);
            throw new Unavailable("大模型全局限流（LLM_RPM）");
        }
        long t0 = System.currentTimeMillis();
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", props.llmModel());
            body.put("messages", messages);
            body.put("temperature", t.temperature());
            body.put("max_tokens", t.maxTokens());
            if (t.json()) {
                body.put("response_format", Map.of("type", "json_object"));
            }
            String base = props.llmBaseUrl().replaceAll("/+$", "");
            HttpRequest req = HttpRequest.newBuilder(URI.create(base + "/chat/completions"))
                    .timeout(Duration.ofMillis(timeoutMs()))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + props.llmApiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            int ms = (int) (System.currentTimeMillis() - t0);
            if (res.statusCode() != 200) {
                logCall(scene, t.name(), userId, false, "http_" + res.statusCode(), ms, null, null);
                throw new Unavailable("大模型返回 HTTP " + res.statusCode());
            }
            JsonNode root = mapper.readTree(res.body());
            JsonNode usage = root.path("usage");
            Integer tin = usage.has("prompt_tokens") ? usage.get("prompt_tokens").asInt() : null;
            Integer tout = usage.has("completion_tokens") ? usage.get("completion_tokens").asInt() : null;
            String content = root.path("choices").path(0).path("message").path("content").asText("");
            JsonNode obj = parseObject(content);
            if (obj == null) {
                logCall(scene, t.name(), userId, false, "bad_json", ms, tin, tout);
                throw new Unavailable("大模型输出不是合法 JSON");
            }
            logCall(scene, t.name(), userId, true, null, ms, tin, tout);
            return obj;
        } catch (Unavailable e) {
            throw e;
        } catch (HttpTimeoutException e) {
            logCall(scene, t.name(), userId, false, "timeout", (int) (System.currentTimeMillis() - t0), null, null);
            throw new Unavailable("大模型调用超时");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("调用被中断");
        } catch (Exception e) {
            logCall(scene, t.name(), userId, false, "error", (int) (System.currentTimeMillis() - t0), null, null);
            throw new Unavailable("大模型调用失败");
        }
    }

    /** 去掉 ``` 代码块包裹，取第一个 { 到最后一个 } 解析。 */
    JsonNode parseObject(String content) {
        if (content == null) {
            return null;
        }
        int a = content.indexOf('{');
        int b = content.lastIndexOf('}');
        if (a < 0 || b <= a) {
            return null;
        }
        try {
            JsonNode n = mapper.readTree(content.substring(a, b + 1));
            return n.isObject() ? n : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void logCall(String scene, String promptVersion, Long userId, boolean ok, String error, int ms, Integer tin, Integer tout) {
        try {
            jdbc.update("INSERT INTO llm_call_log (scene, model, prompt_version, user_id, ok, error_code, latency_ms, tokens_in, tokens_out) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", scene, props.llmModel(), promptVersion, userId, ok ? 1 : 0, error, ms, tin, tout);
        } catch (Exception e) {
            log.warn("写 llm_call_log 失败：{}", e.getMessage());
        }
    }
}
