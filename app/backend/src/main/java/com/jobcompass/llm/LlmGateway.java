package com.jobcompass.llm;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.config.AppProps;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * 大模型网关：OpenAI 兼容 POST {LLM_BASE_URL}/chat/completions。
 * 特性：
 * - 推理模型自动兼容：JSON 提示词默认携带 thinking={type:disabled} 与 response_format={type:json_object}，
 *   遇 HTTP 400 仅在本次请求降级重试，成功收到 HTTP 200 后才确认或记忆全局降级，防止无关 400 污染全局开关；
 *   若 finish_reason=length 且输出被截断无法解析为完整 JSON，则倍增 max_tokens 重试一次。
 * - 全局令牌桶（LLM_RPM 次/分钟）与超时预算（LLM_TIMEOUT_MS）；429（尊重 Retry-After）/502/503/504 预算充足时短间隔重试一次。
 * - 连续失败熔断器（3 次基础故障含 401/403/429/5xx/超时/非 JSON 响应体熔断 30 秒，半开单探测单调 probeId 恢复）。
 * - 异步非阻塞写 ji_app.llm_call_log（场景、模型、提示词版本、耗时、token、成败），不记录提示词与原文；
 *   密钥只从环境变量读，不进日志、不进响应。
 */
@Service
public class LlmGateway {
    private static final Logger log = LoggerFactory.getLogger(LlmGateway.class);

    static final int CIRCUIT_FAILURE_THRESHOLD = 3;
    static final long CIRCUIT_OPEN_MS = 30_000L;
    private static final long DEFAULT_RETRY_DELAY_MS = 300L;
    private static final long TRANSIENT_MIN_BUDGET_MS = 2500L;
    private static final long RETRY_MIN_BUDGET_MS = 500L;
    private static final int MAX_LENGTH_RETRY_TOKENS = 4096;

    /** 不可用（未配置 / 熔断 / 限流 / 超时 / 上游错误 / 返回格式不对），reason 给 degradedReason 用。 */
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
    private final LongSupplier clock;
    private final ExecutorService logExecutor;
    private final boolean ownsLogExecutor;
    private final long retryDelayMs;
    private final AtomicBoolean thinkingSupported = new AtomicBoolean(true);
    private final AtomicBoolean jsonModeSupported = new AtomicBoolean(true);
    private final AtomicBoolean thinkingConfirmed = new AtomicBoolean(false);
    private final AtomicBoolean jsonModeConfirmed = new AtomicBoolean(false);

    private final Object circuitLock = new Object();
    private int consecutiveFailures = 0;
    private long circuitOpenUntilMs = 0L;
    private long nextProbeId = 1L;
    private long activeProbeId = 0L;

    private double tokens;
    private long refillAt;

    @Autowired
    public LlmGateway(AppProps props, PromptStore prompts, JdbcTemplate jdbc) {
        this(props, prompts, jdbc,
                HttpClient.newBuilder().connectTimeout(Duration.ofMillis(Math.min(5000, resolveTimeoutMs(props)))).build(),
                System::currentTimeMillis,
                defaultLogExecutor(),
                true,
                DEFAULT_RETRY_DELAY_MS);
    }

    LlmGateway(AppProps props, PromptStore prompts, JdbcTemplate jdbc, HttpClient http,
               LongSupplier clock, ExecutorService logExecutor) {
        this(props, prompts, jdbc, http, clock, logExecutor, false, 0L);
    }

    LlmGateway(AppProps props, PromptStore prompts, JdbcTemplate jdbc, HttpClient http,
               LongSupplier clock, ExecutorService logExecutor, long retryDelayMs) {
        this(props, prompts, jdbc, http, clock, logExecutor, false, retryDelayMs);
    }

    private LlmGateway(AppProps props, PromptStore prompts, JdbcTemplate jdbc, HttpClient http,
                       LongSupplier clock, ExecutorService logExecutor, boolean ownsLogExecutor, long retryDelayMs) {
        this.props = props;
        this.prompts = prompts;
        this.jdbc = jdbc;
        this.http = http;
        this.clock = clock == null ? System::currentTimeMillis : clock;
        this.logExecutor = logExecutor;
        this.ownsLogExecutor = ownsLogExecutor;
        this.retryDelayMs = Math.max(0L, retryDelayMs);
        this.tokens = Math.max(1, props.llmRpm());
        this.refillAt = this.clock.getAsLong();
    }

    private static ExecutorService defaultLogExecutor() {
        return new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(256),
                r -> {
                    Thread th = new Thread(r, "jc-llm-log");
                    th.setDaemon(true);
                    return th;
                },
                new ThreadPoolExecutor.DiscardOldestPolicy()
        );
    }

    private static int resolveTimeoutMs(AppProps props) {
        return props.llmTimeoutMs() > 0 ? props.llmTimeoutMs() : 20000;
    }

    @PreDestroy
    void shutdown() {
        if (!ownsLogExecutor || logExecutor == null) {
            return;
        }
        logExecutor.shutdown();
        try {
            if (!logExecutor.awaitTermination(2, TimeUnit.SECONDS)) {
                logExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logExecutor.shutdownNow();
        }
    }

    public boolean enabled() {
        return props.llmEnabled();
    }

    public String model() {
        return enabled() ? props.llmModel() : null;
    }

    public String circuitState() {
        long now = clock.getAsLong();
        synchronized (circuitLock) {
            if (circuitOpenUntilMs == 0L) {
                return "CLOSED";
            }
            return now < circuitOpenUntilMs ? "OPEN" : "HALF_OPEN";
        }
    }

    private int timeoutMs() {
        return resolveTimeoutMs(props);
    }

    private synchronized boolean tryAcquire() {
        int rpm = Math.max(1, props.llmRpm());
        long now = clock.getAsLong();
        if (now > refillAt) {
            tokens = Math.min(rpm, tokens + (now - refillAt) * rpm / 60000.0);
            refillAt = now;
        }
        if (tokens < 1) {
            return false;
        }
        tokens -= 1;
        return true;
    }

    private long enterCircuit(String scene, String promptVersion, Long userId) throws Unavailable {
        long now = clock.getAsLong();
        String rejectReason = null;
        long probeId = 0L;
        synchronized (circuitLock) {
            if (circuitOpenUntilMs > 0L) {
                if (now < circuitOpenUntilMs) {
                    rejectReason = "大模型熔断保护中，已快速降级";
                } else if (activeProbeId != 0L) {
                    rejectReason = "大模型半开探测中，已快速降级";
                } else {
                    probeId = nextProbeId++;
                    if (probeId <= 0L) {
                        nextProbeId = 2L;
                        probeId = 1L;
                    }
                    activeProbeId = probeId;
                }
            }
        }
        if (rejectReason != null) {
            logCall(scene, promptVersion, userId, false, "circuit_open", 0, null, null);
            throw new Unavailable(rejectReason);
        }
        return probeId;
    }

    private void recordCircuitSuccess(long probeId) {
        synchronized (circuitLock) {
            if (probeId != 0L) {
                if (activeProbeId == probeId) {
                    consecutiveFailures = 0;
                    circuitOpenUntilMs = 0L;
                    activeProbeId = 0L;
                }
            } else if (circuitOpenUntilMs == 0L) {
                consecutiveFailures = 0;
            }
        }
    }

    private void recordCircuitInfraFailure(long probeId) {
        long now = clock.getAsLong();
        synchronized (circuitLock) {
            if (probeId != 0L) {
                if (activeProbeId == probeId) {
                    consecutiveFailures++;
                    circuitOpenUntilMs = now + CIRCUIT_OPEN_MS;
                    activeProbeId = 0L;
                }
            } else if (circuitOpenUntilMs == 0L && activeProbeId == 0L) {
                consecutiveFailures++;
                if (consecutiveFailures >= CIRCUIT_FAILURE_THRESHOLD) {
                    circuitOpenUntilMs = now + CIRCUIT_OPEN_MS;
                }
            }
        }
    }

    private void releaseHalfOpenProbe(long probeId) {
        if (probeId == 0L) {
            return;
        }
        synchronized (circuitLock) {
            if (activeProbeId == probeId) {
                activeProbeId = 0L;
            }
        }
    }

    private static boolean isTransientRetryStatus(int status) {
        return status == 429 || status == 502 || status == 503 || status == 504;
    }

    private static boolean isInfraHttpStatus(int status) {
        return status == 401 || status == 403 || status == 429 || status >= 500;
    }

    private static Long parseRetryAfterMs(HttpResponse<String> res) {
        if (res == null || res.headers() == null) {
            return null;
        }
        Optional<String> raw = res.headers().firstValue("Retry-After");
        if (raw.isEmpty()) {
            return null;
        }
        String s = raw.get().strip();
        if (s.isEmpty()) {
            return null;
        }
        try {
            long sec = Long.parseLong(s);
            if (sec < 0L) {
                return null;
            }
            return sec > Long.MAX_VALUE / 1000L ? Long.MAX_VALUE : sec * 1000L;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** 渲染提示词并调用，返回模型输出解析出的 JSON 对象。 */
    public JsonNode callJson(String scene, String promptName, Map<String, String> values, Long userId) throws Unavailable {
        if (!enabled()) {
            throw new Unavailable("未配置大模型");
        }
        long probeId = enterCircuit(scene, promptName, userId);
        try {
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

            long t0 = clock.getAsLong();
            long deadlineMs = t0 + timeoutMs();
            String endpoint = props.llmBaseUrl().replaceAll("/+$", "") + "/chat/completions";
            int effectiveMaxTokens = t.maxTokens();
            boolean attemptThinking = t.json() && thinkingSupported.get();
            boolean attemptJsonMode = t.json() && jsonModeSupported.get();
            boolean downgradedThinking = false;
            boolean downgradedJson = false;
            boolean retriedThinkingDowngrade = false;
            boolean retriedJsonDowngrade = false;
            boolean retriedTransient = false;
            boolean retriedLengthExhaustion = false;

            try {
                while (true) {
                    long remainingMs = deadlineMs - clock.getAsLong();
                    if (remainingMs <= 0L) {
                        int ms = (int) Math.max(0L, clock.getAsLong() - t0);
                        recordCircuitInfraFailure(probeId);
                        probeId = 0L;
                        logCall(scene, t.name(), userId, false, "timeout", ms, null, null);
                        throw new Unavailable("大模型调用超时");
                    }

                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("model", props.llmModel());
                    body.put("messages", messages);
                    body.put("temperature", t.temperature());
                    body.put("max_tokens", effectiveMaxTokens);
                    if (attemptJsonMode) {
                        body.put("response_format", Map.of("type", "json_object"));
                    }
                    if (attemptThinking) {
                        body.put("thinking", Map.of("type", "disabled"));
                    }

                    HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                            .timeout(Duration.ofMillis(remainingMs))
                            .header("Content-Type", "application/json")
                            .header("Authorization", "Bearer " + props.llmApiKey())
                            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                            .build();

                    HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                    int status = res.statusCode();
                    int ms = (int) Math.max(0L, clock.getAsLong() - t0);

                    if (status == 400) {
                        long budgetLeft = deadlineMs - clock.getAsLong();
                        if (attemptThinking && !thinkingConfirmed.get() && !retriedThinkingDowngrade && budgetLeft >= RETRY_MIN_BUDGET_MS) {
                            attemptThinking = false;
                            downgradedThinking = true;
                            retriedThinkingDowngrade = true;
                            log.info("上游返回 HTTP 400，本次请求尝试关闭 thinking 参数并重试一次");
                            continue;
                        }
                        if (attemptJsonMode && !jsonModeConfirmed.get() && !retriedJsonDowngrade && budgetLeft >= RETRY_MIN_BUDGET_MS) {
                            attemptJsonMode = false;
                            downgradedJson = true;
                            retriedJsonDowngrade = true;
                            log.info("上游返回 HTTP 400，本次请求尝试关闭 response_format 参数并重试一次");
                            continue;
                        }
                        logCall(scene, t.name(), userId, false, "http_400", ms, null, null);
                        throw new Unavailable("大模型返回 HTTP 400");
                    }

                    if (isTransientRetryStatus(status) && !retriedTransient) {
                        long budgetLeft = deadlineMs - clock.getAsLong();
                        if (budgetLeft > TRANSIENT_MIN_BUDGET_MS) {
                            long sleepMs = retryDelayMs > 0L ? Math.min(retryDelayMs, budgetLeft - 1000L) : 0L;
                            boolean allowRetry = true;
                            if (status == 429) {
                                Long retryAfterMs = parseRetryAfterMs(res);
                                if (retryAfterMs != null) {
                                    if (retryAfterMs > budgetLeft - 1000L) {
                                        allowRetry = false;
                                    } else {
                                        sleepMs = Math.min(Math.max(retryDelayMs, retryAfterMs), budgetLeft - 1000L);
                                    }
                                }
                            }
                            if (allowRetry) {
                                retriedTransient = true;
                                if (sleepMs > 0L) {
                                    Thread.sleep(sleepMs);
                                }
                                continue;
                            }
                        }
                    }

                    if (status != 200) {
                        if (isInfraHttpStatus(status)) {
                            recordCircuitInfraFailure(probeId);
                            probeId = 0L;
                        }
                        logCall(scene, t.name(), userId, false, "http_" + status, ms, null, null);
                        throw new Unavailable("大模型返回 HTTP " + status);
                    }

                    JsonNode root;
                    try {
                        root = mapper.readTree(res.body() == null ? "" : res.body());
                    } catch (JsonProcessingException e) {
                        recordCircuitInfraFailure(probeId);
                        probeId = 0L;
                        logCall(scene, t.name(), userId, false, "bad_json", ms, null, null);
                        throw new Unavailable("大模型输出不是合法 JSON");
                    }
                    if (root == null || !root.isObject()) {
                        recordCircuitInfraFailure(probeId);
                        probeId = 0L;
                        logCall(scene, t.name(), userId, false, "bad_json", ms, null, null);
                        throw new Unavailable("大模型输出不是合法 JSON");
                    }

                    if (attemptThinking) {
                        thinkingConfirmed.set(true);
                    } else if (downgradedThinking && !thinkingConfirmed.get()) {
                        thinkingSupported.set(false);
                    }
                    if (attemptJsonMode) {
                        jsonModeConfirmed.set(true);
                    } else if (downgradedJson && !jsonModeConfirmed.get()) {
                        jsonModeSupported.set(false);
                    }

                    JsonNode usage = root.path("usage");
                    Integer tin = usage.path("prompt_tokens").isNumber() ? usage.path("prompt_tokens").asInt() : null;
                    Integer tout = usage.path("completion_tokens").isNumber() ? usage.path("completion_tokens").asInt() : null;
                    JsonNode firstChoice = root.path("choices").path(0);
                    String finishReason = firstChoice.path("finish_reason").asText("");
                    String content = firstChoice.path("message").path("content").asText("");

                    JsonNode obj = parseObject(content);
                    if (obj == null && "length".equals(finishReason)
                            && !retriedLengthExhaustion && effectiveMaxTokens < MAX_LENGTH_RETRY_TOKENS) {
                        long budgetLeft = deadlineMs - clock.getAsLong();
                        if (budgetLeft >= RETRY_MIN_BUDGET_MS) {
                            retriedLengthExhaustion = true;
                            effectiveMaxTokens = Math.min(MAX_LENGTH_RETRY_TOKENS, Math.max(effectiveMaxTokens * 2, 1600));
                            log.info("大模型输出因 finish_reason=length 被截断，提升 max_tokens={} 重试一次", effectiveMaxTokens);
                            continue;
                        }
                    }

                    if (obj == null) {
                        logCall(scene, t.name(), userId, false, "bad_json", ms, tin, tout);
                        throw new Unavailable("大模型输出不是合法 JSON");
                    }

                    recordCircuitSuccess(probeId);
                    probeId = 0L;
                    logCall(scene, t.name(), userId, true, null, ms, tin, tout);
                    return obj;
                }
            } catch (Unavailable e) {
                throw e;
            } catch (HttpTimeoutException e) {
                recordCircuitInfraFailure(probeId);
                probeId = 0L;
                logCall(scene, t.name(), userId, false, "timeout", (int) Math.max(0L, clock.getAsLong() - t0), null, null);
                throw new Unavailable("大模型调用超时");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Unavailable("调用被中断");
            } catch (Exception e) {
                recordCircuitInfraFailure(probeId);
                probeId = 0L;
                logCall(scene, t.name(), userId, false, "error", (int) Math.max(0L, clock.getAsLong() - t0), null, null);
                throw new Unavailable("大模型调用失败");
            }
        } finally {
            if (probeId != 0L) {
                releaseHalfOpenProbe(probeId);
            }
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
        if (jdbc == null || logExecutor == null || logExecutor.isShutdown()) {
            return;
        }
        String model = props.llmModel();
        Runnable task = () -> {
            try {
                jdbc.update("INSERT INTO llm_call_log (scene, model, prompt_version, user_id, ok, error_code, latency_ms, tokens_in, tokens_out) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", scene, model, promptVersion, userId, ok ? 1 : 0, error, ms, tin, tout);
            } catch (Exception e) {
                log.warn("写 llm_call_log 失败：{}", e.getMessage());
            }
        };
        try {
            logExecutor.execute(task);
        } catch (RejectedExecutionException e) {
            log.warn("丢弃 llm_call_log 写入任务：{}", e.getMessage());
        }
    }
}
