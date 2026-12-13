package com.jobcompass.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.security.AuthUser;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.service.AgentService;
import com.jobcompass.service.JdService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.KeyHolder;

import javax.net.ssl.SSLSession;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Flow;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmGatewayResilienceTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static AppProps llmProps(int rpm, int timeoutMs) {
        return new AppProps("0.3.0", "127.0.0.1", 3306, "", "", "test-jwt-placeholder", "test-internal-placeholder",
                "test-admin-placeholder", false, 30, "prompts", "nonexistent.jsonl",
                "http://llm.test.local/v1", "test-llm-placeholder", "deepseek-flash", rpm, timeoutMs);
    }

    private static PromptStore mockPromptStore(int maxTokens) {
        PromptStore prompts = mock(PromptStore.class);
        PromptStore.Template tpl = new PromptStore.Template(
                "demo", "v1", Map.of("temperature", 0.1, "max_tokens", maxTokens, "json", true), "sys", "usr");
        when(prompts.load("demo.v1")).thenReturn(tpl);
        when(prompts.messages(eq(tpl), anyMap())).thenReturn(List.of(
                Map.of("role", "system", "content", "sys"),
                Map.of("role", "user", "content", "usr")
        ));
        return prompts;
    }

    private static ExecutorService directExecutor() {
        return new AbstractExecutorService() {
            private volatile boolean shutdown = false;

            @Override
            public void shutdown() {
                shutdown = true;
            }

            @Override
            public List<Runnable> shutdownNow() {
                shutdown = true;
                return List.of();
            }

            @Override
            public boolean isShutdown() {
                return shutdown;
            }

            @Override
            public boolean isTerminated() {
                return shutdown;
            }

            @Override
            public boolean awaitTermination(long timeout, TimeUnit unit) {
                return true;
            }

            @Override
            public void execute(Runnable command) {
                command.run();
            }
        };
    }

    private static String completionBody(String content, String finishReason) {
        try {
            Map<String, Object> msg = new LinkedHashMap<>();
            msg.put("role", "assistant");
            msg.put("content", content);
            Map<String, Object> choice = new LinkedHashMap<>();
            choice.put("index", 0);
            choice.put("finish_reason", finishReason);
            choice.put("message", msg);
            Map<String, Object> usage = Map.of("prompt_tokens", 12, "completion_tokens", 24);
            return MAPPER.writeValueAsString(Map.of("choices", List.of(choice), "usage", usage));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String readBody(HttpRequest req) {
        HttpRequest.BodyPublisher pub = req.bodyPublisher().orElseThrow();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CountDownLatch done = new CountDownLatch(1);
        pub.subscribe(new Flow.Subscriber<>() {
            @Override
            public void onSubscribe(Flow.Subscription s) {
                s.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                out.write(bytes, 0, bytes.length);
            }

            @Override
            public void onError(Throwable t) {
                done.countDown();
            }

            @Override
            public void onComplete() {
                done.countDown();
            }
        });
        try {
            done.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static final class StubResponse implements HttpResponse<String> {
        private final int status;
        private final String body;
        private final Map<String, List<String>> headers;

        private StubResponse(int status, String body) {
            this(status, body, Collections.emptyMap());
        }

        private StubResponse(int status, String body, Map<String, List<String>> headers) {
            this.status = status;
            this.body = body;
            this.headers = headers == null ? Collections.emptyMap() : headers;
        }

        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public HttpRequest request() {
            return null;
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(headers, (a, b) -> true);
        }

        @Override
        public String body() {
            return body;
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return URI.create("http://llm.test.local/v1/chat/completions");
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    private static Snapshot richSnapshot(String batchId) {
        return richSnapshot(batchId, true);
    }

    private static Snapshot richSnapshot(String batchId, boolean ok) {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK0001", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK0002", "MySQL", "tool", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK0003", "Java", "language", "lang", "编程语言", "none", 3, "active"),
                new SkillDict.Skill("SK0004", "Redis", "tool", "database", "数据库", "none", 2, "active")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());
        List<Map.Entry<String, String>> terms = new ArrayList<>(dict.terms().entrySet());
        terms.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> -e.getKey().length()).thenComparing(Map.Entry::getKey));

        Map<String, Snapshot.Market> market = Map.of(
                "SK0001", new Snapshot.Market("SK0001", 0.55, 0.80, 0.12, 22000.0, 500, List.of()),
                "SK0002", new Snapshot.Market("SK0002", 0.48, 0.75, 0.05, 19000.0, 420, List.of()),
                "SK0003", new Snapshot.Market("SK0003", 0.52, 0.85, 0.10, 21000.0, 480, List.of()),
                "SK0004", new Snapshot.Market("SK0004", 0.35, 0.65, 0.15, 24000.0, 310, List.of())
        );

        Map<String, String> categoryCn = new LinkedHashMap<>();
        categoryCn.put("backend_dev", "后端/服务端");
        categoryCn.put("other", "其他");

        List<Snapshot.CityMeta> cities = List.of(
                new Snapshot.CityMeta("北京", "北京", "华北", "一线"),
                new Snapshot.CityMeta("上海", "上海", "华东", "一线")
        );
        Map<String, Snapshot.CityMeta> cityByName = new LinkedHashMap<>();
        cities.forEach(c -> cityByName.put(c.city(), c));

        Snapshot.Batch batch = new Snapshot.Batch(1L, batchId, "2026-05-01", LocalDateTime.of(2026, 5, 1, 10, 0), "demo");
        return new Snapshot(ok, LocalDateTime.now(), batch, dict, terms, Map.of(), market, Map.of(),
                List.of(), Map.of(), Map.of(), Map.of(), categoryCn, Map.of("本科", 2),
                cities, cityByName, Map.of("backend_dev", true), Map.of(), Map.of());
    }

    // ================================================================ 1. Thinking Auto-Downgrade & Length Guard

    @Test
    void sendsThinkingDisabledByDefaultAndDowngradesOnHttp400RememberingFlag() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(900);
        AtomicLong clock = new AtomicLong(1_000_000L);
        List<JsonNode> sentPayloads = new ArrayList<>();
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    sentPayloads.add(MAPPER.readTree(readBody(req)));
                    int n = callNo.incrementAndGet();
                    if (n == 1) {
                        return new StubResponse(400, "{\"error\":\"unknown parameter: thinking\"}");
                    }
                    return new StubResponse(200, completionBody("{\"ok\":true,\"call\":" + n + "}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(10, 20_000), prompts, jdbc, http, clock::get, directExecutor());

        // First call: attempt 1 sends thinking+response_format -> 400 -> retries without thinking -> 200
        JsonNode first = gateway.callJson("test", "demo.v1", Map.of(), 1L);
        assertTrue(first.path("ok").asBoolean());
        assertEquals(2, sentPayloads.size());
        assertEquals("disabled", sentPayloads.get(0).path("thinking").path("type").asText());
        assertEquals("json_object", sentPayloads.get(0).path("response_format").path("type").asText());
        assertFalse(sentPayloads.get(1).has("thinking"), "retry after HTTP 400 must omit thinking");
        assertEquals("json_object", sentPayloads.get(1).path("response_format").path("type").asText());
        assertEquals("CLOSED", gateway.circuitState());

        // Second call: remembers thinkingSupported=false and omits thinking immediately
        JsonNode second = gateway.callJson("test", "demo.v1", Map.of(), 1L);
        assertEquals(3, second.path("call").asInt());
        assertEquals(3, sentPayloads.size());
        assertFalse(sentPayloads.get(2).has("thinking"), "subsequent calls must remember thinkingSupported=false");
        assertEquals("json_object", sentPayloads.get(2).path("response_format").path("type").asText());
    }

    @Test
    void cascadesDowngradeFromThinkingToResponseFormatAndHandlesEmptyLengthExhaustion() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(900);
        AtomicLong clock = new AtomicLong(2_000_000L);
        List<JsonNode> sentPayloads = new ArrayList<>();
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    sentPayloads.add(MAPPER.readTree(readBody(req)));
                    int n = callNo.incrementAndGet();
                    if (n == 1 || n == 2) {
                        return new StubResponse(400, "{\"error\":\"unsupported param\"}");
                    }
                    if (n == 3) {
                        return new StubResponse(200, completionBody("", "length"));
                    }
                    return new StubResponse(200, completionBody("{\"recovered\":true}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(10, 20_000), prompts, jdbc, http, clock::get, directExecutor());

        JsonNode res = gateway.callJson("test", "demo.v1", Map.of(), 1L);
        assertTrue(res.path("recovered").asBoolean());
        assertEquals(4, sentPayloads.size());
        // Attempt 1: thinking + response_format
        assertTrue(sentPayloads.get(0).has("thinking"));
        assertTrue(sentPayloads.get(0).has("response_format"));
        // Attempt 2: no thinking, still has response_format
        assertFalse(sentPayloads.get(1).has("thinking"));
        assertTrue(sentPayloads.get(1).has("response_format"));
        // Attempt 3: neither thinking nor response_format, max_tokens=900 -> empty content with finish_reason=length
        assertFalse(sentPayloads.get(2).has("thinking"));
        assertFalse(sentPayloads.get(2).has("response_format"));
        assertEquals(900, sentPayloads.get(2).path("max_tokens").asInt());
        // Attempt 4: doubled max_tokens = max(1800, 1600) = 1800 -> valid JSON
        assertEquals(1800, sentPayloads.get(3).path("max_tokens").asInt());
        assertEquals("CLOSED", gateway.circuitState());
    }

    // ================================================================ 2. Transient 503 Single Retry

    @Test
    void transient503RetriesOnceWithoutDoubleChargingBucketOrOpeningCircuit() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(3_000_000L);
        AtomicInteger attempts = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    if (attempts.incrementAndGet() == 1) {
                        return new StubResponse(503, "Service Unavailable");
                    }
                    return new StubResponse(200, completionBody("{\"status\":\"ok\"}", "stop"));
                });

        // RPM=1 proves the transient retry does not re-acquire a second rate-limit token
        LlmGateway gateway = new LlmGateway(llmProps(1, 20_000), prompts, jdbc, http, clock::get, directExecutor());

        JsonNode res = gateway.callJson("text2sql", "demo.v1", Map.of(), 7L);
        assertEquals("ok", res.path("status").asText());
        assertEquals(2, attempts.get());
        assertEquals("CLOSED", gateway.circuitState());
    }

    // ================================================================ 3. Circuit Breaker Open / Half-Open / Closed

    @Test
    void circuitBreakerOpensAfterThreeInfraFailuresFailsFastAndRecoversViaHalfOpenProbe() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(5_000_000L);
        AtomicInteger httpCalls = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    int n = httpCalls.incrementAndGet();
                    if (n == 1) {
                        throw new HttpTimeoutException("read timed out");
                    }
                    if (n == 2) {
                        return new StubResponse(500, "Internal Server Error");
                    }
                    if (n == 3) {
                        throw new HttpTimeoutException("read timed out");
                    }
                    return new StubResponse(200, completionBody("{\"recovered\":true}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 15_000), prompts, jdbc, http, clock::get, directExecutor());
        assertEquals("CLOSED", gateway.circuitState());

        // 3 consecutive infra failures -> OPEN
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L));
        assertEquals("CLOSED", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L));
        assertEquals("CLOSED", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L));
        assertEquals("OPEN", gateway.circuitState());
        assertEquals(3, httpCalls.get());

        // 4th call fails fast without touching HttpClient and logs circuit_open
        LlmGateway.Unavailable openEx = assertThrows(LlmGateway.Unavailable.class,
                () -> gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L));
        assertTrue(openEx.getMessage().contains("熔断"));
        assertEquals(3, httpCalls.get(), "circuit_open must fail fast without calling HttpClient");
        verify(jdbc).update(anyString(), eq("jd_advice"), eq("deepseek-flash"), eq("demo.v1"), eq(1L),
                eq(0), eq("circuit_open"), eq(0), isNull(), isNull());

        // 29.999s elapsed -> still OPEN
        clock.addAndGet(LlmGateway.CIRCUIT_OPEN_MS - 1L);
        assertEquals("OPEN", gateway.circuitState());

        // 30.000s elapsed -> HALF_OPEN
        clock.addAndGet(1L);
        assertEquals("HALF_OPEN", gateway.circuitState());

        // Single probe succeeds -> CLOSED
        JsonNode probeRes = gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L);
        assertTrue(probeRes.path("recovered").asBoolean());
        assertEquals(4, httpCalls.get());
        assertEquals("CLOSED", gateway.circuitState());
    }

    @Test
    void nonInfraErrorsDoNotOpenCircuitBreakerAndFailedHalfOpenProbeReopensCircuit() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(6_000_000L);
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    int n = callNo.incrementAndGet();
                    // First 3 calls return bad_json -> must NOT open circuit
                    if (n <= 3) {
                        return new StubResponse(200, completionBody("not a json object", "stop"));
                    }
                    // Next 4 calls return HTTP 500 -> 3 open circuit, 4th is failed half-open probe
                    return new StubResponse(500, "Internal Server Error");
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 15_000), prompts, jdbc, http, clock::get, directExecutor());

        for (int i = 0; i < 3; i++) {
            assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
            assertEquals("CLOSED", gateway.circuitState(), "bad_json must not open circuit breaker");
        }

        // 3 consecutive HTTP 500 -> OPEN
        for (int i = 0; i < 3; i++) {
            assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        }
        assertEquals("OPEN", gateway.circuitState());

        // Advance 30s -> HALF_OPEN -> probe fails with 500 -> immediately re-opens for another 30s
        clock.addAndGet(LlmGateway.CIRCUIT_OPEN_MS);
        assertEquals("HALF_OPEN", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("OPEN", gateway.circuitState());
    }

    // ================================================================ 4. JdService.advice() LRU Cache & Reload Invalidation

    @Test
    @SuppressWarnings("unchecked")
    void jdServiceAdviceCachesLlmResultAndInvalidatesOnIndexReload() throws Exception {
        IndexService index = mock(IndexService.class);
        LlmGateway llm = mock(LlmGateway.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);

        AtomicReference<Consumer<Snapshot>> reloadListener = new AtomicReference<>();
        doAnswer(inv -> {
            reloadListener.set(inv.getArgument(0));
            return null;
        }).when(index).onReload(any());

        Snapshot snap = richSnapshot("batch-A");
        when(index.get()).thenReturn(snap);
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("deepseek-flash");
        when(jdbc.queryForList(eq("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?"), eq(9L)))
                .thenReturn(List.of(Map.of("skill_id", "SK0003", "level", "proficient")));

        JsonNode llmAdviceJson = MAPPER.readTree("""
                {
                  "summary": "高度匹配后端岗位，可重点突出 Java 并发实战。",
                  "resumeTips": [{"skill": "Java", "tip": "量化核心接口 QPS 与耗时优化"}],
                  "interviewQuestions": [{"skill": "MySQL", "question": "B+Tree 索引为何适合磁盘页？", "focus": "高频必备"}],
                  "actionPlan": "1 周内补齐 MySQL 索引与锁机制复盘后直接投递。"
                }
                """);
        when(llm.callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L)))
                .thenReturn(llmAdviceJson);

        JdService svc = new JdService(index, llm, jdbc, named, llmProps(20, 20_000), new RateLimiter());
        assertNotNull(reloadListener.get(), "JdService must register an index reload listener");

        AuthUser user = new AuthUser(9L, "alice", "student");
        JdService.AdviceReq req = new JdService.AdviceReq("Java 后端开发工程师", "backend_dev", List.of(
                new JdService.AdviceSkill("SK0003", "Java", "required", "熟练掌握 Java 核心编程与多线程"),
                new JdService.AdviceSkill("SK0002", "MySQL", "required", "熟悉 MySQL 索引与事务调优")
        ));

        Map<String, Object> first = svc.advice(user, req);
        Map<String, Object> second = svc.advice(user, req);

        assertEquals("llm", first.get("method"));
        assertEquals("llm", second.get("method"));
        assertEquals(first.get("summary"), second.get("summary"));
        assertNotNull(second.get("fit"));
        verify(llm, times(1)).callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L));

        // Privacy guarantee: still zero DB writes
        assertTrue(mockingDetails(jdbc).getInvocations().stream()
                .noneMatch(inv -> inv.getMethod().getName().equals("update")));

        // Trigger index reload -> advice cache must be cleared
        reloadListener.get().accept(snap);
        Map<String, Object> third = svc.advice(user, req);
        assertEquals("llm", third.get("method"));
        verify(llm, times(2)).callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L));
    }

    // ================================================================ 5. AgentService.ask() LRU Cache & Reload Invalidation

    @Test
    @SuppressWarnings("unchecked")
    void agentServiceAskCachesLlmSqlAndSummaryAndInvalidatesOnIndexReload() throws Exception {
        IndexService index = mock(IndexService.class);
        LlmGateway llm = mock(LlmGateway.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        JdbcTemplate reader = mock(JdbcTemplate.class);

        AtomicReference<Consumer<Snapshot>> reloadListener = new AtomicReference<>();
        doAnswer(inv -> {
            reloadListener.set(inv.getArgument(0));
            return null;
        }).when(index).onReload(any());

        Snapshot snap = richSnapshot("batch-A");
        when(index.get()).thenReturn(snap);
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("deepseek-flash");

        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 10L));
            return 1;
        });

        when(reader.query(anyString(), any(ResultSetExtractor.class))).thenAnswer(inv -> {
            ResultSetExtractor<?> rse = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            ResultSetMetaData md = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(md);
            when(md.getColumnCount()).thenReturn(2);
            when(md.getColumnLabel(1)).thenReturn("城市");
            when(md.getColumnLabel(2)).thenReturn("岗位数");
            when(rs.next()).thenReturn(true, false);
            when(rs.getObject(1)).thenReturn("北京");
            when(rs.getObject(2)).thenReturn(120L);
            return rse.extractData(rs);
        });

        String safeSql = "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job GROUP BY city LIMIT 10";
        when(llm.callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L)))
                .thenReturn(MAPPER.readTree("{\"sql\":\"" + safeSql + "\",\"chart_hint\":\"bar\"}"));
        when(llm.callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L)))
                .thenReturn(MAPPER.readTree("{\"answer\":\"北京共有 120 个岗位。\",\"follow_ups\":[\"那上海呢？\"]}"));

        AgentService svc = new AgentService(jdbc, reader, llm, llmProps(20, 20_000), new RateLimiter(), index);
        assertNotNull(reloadListener.get(), "AgentService must register an index reload listener");

        Map<String, Object> first = svc.ask(1L, "各城市岗位数分布", null, false);
        Map<String, Object> second = svc.ask(1L, "各城市岗位数分布", null, false);

        assertEquals("llm", first.get("route"));
        assertEquals("llm", second.get("route"));
        assertEquals(safeSql, second.get("sql"));
        assertEquals("北京共有 120 个岗位。", second.get("answer"));
        assertEquals(List.of("那上海呢？"), second.get("suggestions"));

        // Both Text2SQL and summary hit cache on the second call, while SQL still executes fresh on ji_reader
        verify(llm, times(1)).callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L));
        verify(llm, times(1)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));
        verify(reader, times(2)).query(anyString(), any(ResultSetExtractor.class));

        // Trigger index reload -> both SQL and summary caches must be cleared
        reloadListener.get().accept(snap);
        Map<String, Object> third = svc.ask(1L, "各城市岗位数分布", null, false);
        assertEquals("llm", third.get("route"));
        verify(llm, times(2)).callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L));
        verify(llm, times(2)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));
        verify(reader, times(3)).query(anyString(), any(ResultSetExtractor.class));
    }

    // ================================================================ 6. Polish Audit Fixes Verification

    @Test
    void unrelatedHttp400DoesNotPoisonGlobalThinkingOrJsonModeFlags() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(900);
        AtomicLong clock = new AtomicLong(7_000_000L);
        List<JsonNode> sentPayloads = new ArrayList<>();
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    sentPayloads.add(MAPPER.readTree(readBody(req)));
                    int n = callNo.incrementAndGet();
                    // Call 1: all 3 attempts fail with unrelated HTTP 400 (e.g., context length exceeded)
                    if (n <= 3) {
                        return new StubResponse(400, "{\"error\":\"context_length_exceeded\"}");
                    }
                    // Call 2: healthy request succeeds on attempt 4 with both flags still enabled
                    if (n == 4) {
                        return new StubResponse(200, completionBody("{\"healthy\":true}", "stop"));
                    }
                    // Call 3: another unrelated HTTP 400 after confirmation must fail immediately without downgrade retries
                    return new StubResponse(400, "{\"error\":\"context_length_exceeded\"}");
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 20_000), prompts, jdbc, http, clock::get, directExecutor());

        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals(3, sentPayloads.size());
        assertTrue(sentPayloads.get(0).has("thinking"));
        assertTrue(sentPayloads.get(0).has("response_format"));
        assertFalse(sentPayloads.get(1).has("thinking"));
        assertTrue(sentPayloads.get(1).has("response_format"));
        assertFalse(sentPayloads.get(2).has("thinking"));
        assertFalse(sentPayloads.get(2).has("response_format"));

        // Subsequent healthy call must STILL send both thinking & response_format
        JsonNode healthy = gateway.callJson("test", "demo.v1", Map.of(), 1L);
        assertTrue(healthy.path("healthy").asBoolean());
        assertEquals(4, sentPayloads.size());
        assertEquals("disabled", sentPayloads.get(3).path("thinking").path("type").asText());
        assertEquals("json_object", sentPayloads.get(3).path("response_format").path("type").asText());

        // Now that both flags are confirmed, a later unrelated 400 fails immediately in 1 HTTP attempt
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals(5, sentPayloads.size());
        assertEquals("disabled", sentPayloads.get(4).path("thinking").path("type").asText());
        assertEquals("json_object", sentPayloads.get(4).path("response_format").path("type").asText());
    }

    @Test
    void http401And403OpenCircuitBreakerAndReopenHalfOpenProbeWith30sBackoff() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(8_000_000L);
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    int n = callNo.incrementAndGet();
                    if (n == 1) {
                        return new StubResponse(401, "{\"error\":\"invalid_api_key\"}");
                    }
                    if (n == 2) {
                        return new StubResponse(403, "{\"error\":\"forbidden\"}");
                    }
                    if (n == 3) {
                        return new StubResponse(401, "{\"error\":\"invalid_api_key\"}");
                    }
                    if (n == 4) {
                        return new StubResponse(403, "{\"error\":\"still_forbidden\"}");
                    }
                    return new StubResponse(200, completionBody("{\"recovered\":true}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 15_000), prompts, jdbc, http, clock::get, directExecutor());

        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("CLOSED", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("CLOSED", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("OPEN", gateway.circuitState());

        // Advance 30s -> HALF_OPEN -> probe gets HTTP 403 -> re-opens for another 30s
        clock.addAndGet(LlmGateway.CIRCUIT_OPEN_MS);
        assertEquals("HALF_OPEN", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("OPEN", gateway.circuitState());

        clock.addAndGet(LlmGateway.CIRCUIT_OPEN_MS - 1L);
        assertEquals("OPEN", gateway.circuitState());
        clock.addAndGet(1L);
        assertEquals("HALF_OPEN", gateway.circuitState());

        JsonNode res = gateway.callJson("test", "demo.v1", Map.of(), 1L);
        assertTrue(res.path("recovered").asBoolean());
        assertEquals("CLOSED", gateway.circuitState());
    }

    @Test
    void html200EnvelopeAndHttp429RetryAfterExceedingBudgetTriggerCircuitBreaker() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(8_500_000L);
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    int n = callNo.incrementAndGet();
                    if (n == 1) {
                        // Retry-After: 60s exceeds 15s timeout budget -> must NOT retry
                        return new StubResponse(429, "Too Many Requests", Map.of("Retry-After", List.of("60")));
                    }
                    // HTML 200 envelope error -> must count as infra failure
                    return new StubResponse(200, "<html><body>502 Bad Gateway</body></html>");
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 15_000), prompts, jdbc, http, clock::get, directExecutor());

        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals(1, callNo.get(), "429 with Retry-After exceeding budget must fail fast without retry");
        assertEquals("CLOSED", gateway.circuitState());

        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("CLOSED", gateway.circuitState());
        assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        assertEquals("OPEN", gateway.circuitState(), "HTML 200 envelope errors must open circuit breaker");
    }

    @Test
    void truncatedNonBlankJsonWithFinishReasonLengthRetriesWithBoostedMaxTokens() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(900);
        AtomicLong clock = new AtomicLong(9_000_000L);
        List<JsonNode> sentPayloads = new ArrayList<>();
        AtomicInteger callNo = new AtomicInteger(0);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    HttpRequest req = inv.getArgument(0);
                    sentPayloads.add(MAPPER.readTree(readBody(req)));
                    if (callNo.incrementAndGet() == 1) {
                        return new StubResponse(200, completionBody("{\"summary\":\"截断...", "length"));
                    }
                    return new StubResponse(200, completionBody("{\"summary\":\"完整结果\"}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(10, 20_000), prompts, jdbc, http, clock::get, directExecutor());
        JsonNode res = gateway.callJson("jd_advice", "demo.v1", Map.of(), 1L);

        assertEquals("完整结果", res.path("summary").asText());
        assertEquals(2, sentPayloads.size());
        assertEquals(900, sentPayloads.get(0).path("max_tokens").asInt());
        assertEquals(1800, sentPayloads.get(1).path("max_tokens").asInt());
        assertEquals("CLOSED", gateway.circuitState());
    }

    @Test
    void concurrentHalfOpenSingleProbeGateRejectsSecondThreadImmediately() throws Exception {
        HttpClient http = mock(HttpClient.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        PromptStore prompts = mockPromptStore(800);
        AtomicLong clock = new AtomicLong(10_000_000L);
        AtomicInteger httpCalls = new AtomicInteger(0);
        CountDownLatch probeEntered = new CountDownLatch(1);
        CountDownLatch allowProbeFinish = new CountDownLatch(1);

        when(http.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<String>>any()))
                .thenAnswer(inv -> {
                    int n = httpCalls.incrementAndGet();
                    if (n <= 3) {
                        return new StubResponse(500, "Internal Server Error");
                    }
                    probeEntered.countDown();
                    assertTrue(allowProbeFinish.await(5, TimeUnit.SECONDS));
                    return new StubResponse(200, completionBody("{\"ok\":true}", "stop"));
                });

        LlmGateway gateway = new LlmGateway(llmProps(20, 15_000), prompts, jdbc, http, clock::get, directExecutor());

        // Open circuit with 3 failures
        for (int i = 0; i < 3; i++) {
            assertThrows(LlmGateway.Unavailable.class, () -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
        }
        assertEquals("OPEN", gateway.circuitState());

        // Move to HALF_OPEN
        clock.addAndGet(LlmGateway.CIRCUIT_OPEN_MS);
        assertEquals("HALF_OPEN", gateway.circuitState());

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<JsonNode> probeFuture = pool.submit(() -> gateway.callJson("test", "demo.v1", Map.of(), 1L));
            assertTrue(probeEntered.await(5, TimeUnit.SECONDS), "first probe must enter HttpClient");

            // Second concurrent thread must be rejected immediately without invoking HttpClient
            LlmGateway.Unavailable rejected = assertThrows(LlmGateway.Unavailable.class,
                    () -> gateway.callJson("test", "demo.v1", Map.of(), 2L));
            assertEquals("大模型半开探测中，已快速降级", rejected.getMessage());
            assertEquals(4, httpCalls.get(), "concurrent call during HALF_OPEN probe must not invoke HttpClient");

            allowProbeFinish.countDown();
            JsonNode probeRes = probeFuture.get(5, TimeUnit.SECONDS);
            assertTrue(probeRes.path("ok").asBoolean());
            assertEquals("CLOSED", gateway.circuitState());
        } finally {
            allowProbeFinish.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void jdServiceAdviceCacheEnforcesImmutabilitySkipsNotOkSnapshotAndPreservesDailyQuotaOnHit() throws Exception {
        IndexService index = mock(IndexService.class);
        LlmGateway llm = mock(LlmGateway.class);
        JdbcTemplate jdbc = mock(JdbcTemplate.class);
        NamedParameterJdbcTemplate named = mock(NamedParameterJdbcTemplate.class);

        Snapshot okSnap = richSnapshot("batch-A", true);
        when(index.get()).thenReturn(okSnap);
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("deepseek-flash");
        when(jdbc.queryForList(eq("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?"), eq(9L)))
                .thenReturn(List.of(Map.of("skill_id", "SK0003", "level", "proficient")));

        JsonNode llmAdviceJson = MAPPER.readTree("""
                {
                  "summary": "高度匹配后端岗位，可重点突出 Java 并发实战。",
                  "resumeTips": [{"skill": "Java", "tip": "量化核心接口 QPS 与耗时优化"}],
                  "interviewQuestions": [{"skill": "MySQL", "question": "B+Tree 索引为何适合磁盘页？", "focus": "高频必备"}],
                  "actionPlan": "1 周内补齐 MySQL 索引与锁机制复盘后直接投递。"
                }
                """);
        when(llm.callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L)))
                .thenReturn(llmAdviceJson);

        RateLimiter rl = new RateLimiter();
        JdService svc = new JdService(index, llm, jdbc, named, llmProps(20, 20_000), rl);
        AuthUser user = new AuthUser(9L, "alice", "student");
        JdService.AdviceReq req = new JdService.AdviceReq("Java 后端开发工程师", "backend_dev", List.of(
                new JdService.AdviceSkill("SK0003", "Java", "required", "熟练掌握 Java 核心编程与多线程"),
                new JdService.AdviceSkill("SK0002", "MySQL", "required", "熟悉 MySQL 索引与事务调优")
        ));

        // 1. Blank-skills 400 must not burn minute or daily quota
        ApiException blankBad = assertThrows(ApiException.class,
                () -> svc.advice(user, new JdService.AdviceReq("Java", "backend_dev",
                        List.of(new JdService.AdviceSkill("", "   ", "required", "")))));
        assertEquals(HttpStatus.BAD_REQUEST, blankBad.status());
        assertFalse(rl.isBlocked("jd_advice:min:9", 1, 60_000L));
        assertFalse(rl.isBlocked("jd_advice:day:9", 1, 24L * 60 * 60_000L));

        // 2. First call (cache miss) -> returns deeply immutable nested lists & maps, burns 1 daily quota
        Map<String, Object> first = svc.advice(user, req);
        List<Map<String, String>> tips = (List<Map<String, String>>) first.get("resumeTips");
        List<Map<String, String>> qs = (List<Map<String, String>>) first.get("interviewQuestions");
        assertThrows(UnsupportedOperationException.class, () -> tips.add(Map.of("skill", "X", "tip", "Y")));
        assertThrows(UnsupportedOperationException.class, () -> tips.get(0).put("tip", "mutated"));
        assertThrows(UnsupportedOperationException.class, () -> qs.add(Map.of("skill", "X", "question", "Q", "focus", "F")));
        assertThrows(UnsupportedOperationException.class, () -> qs.get(0).put("question", "mutated"));
        assertTrue(rl.isBlocked("jd_advice:day:9", 1, 24L * 60 * 60_000L));
        assertFalse(rl.isBlocked("jd_advice:day:9", 2, 24L * 60 * 60_000L));

        // 3. Subsequent cache hits must NOT burn daily quota
        Map<String, Object> second = svc.advice(user, req);
        Map<String, Object> third = svc.advice(user, req);
        assertEquals(first.get("summary"), second.get("summary"));
        assertEquals(first.get("summary"), third.get("summary"));
        verify(llm, times(1)).callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L));
        assertFalse(rl.isBlocked("jd_advice:day:9", 2, 24L * 60 * 60_000L),
                "cache hits must not consume jd_advice:day quota");

        // Even when daily quota reaches 60/60, cache hit still succeeds while cache miss gets 429
        for (int i = 0; i < 59; i++) {
            assertTrue(rl.tryAcquire("jd_advice:day:9", 60, 24L * 60 * 60_000L));
        }
        assertNotNull(svc.advice(user, req), "cache hit must succeed even when daily quota is exhausted");
        JdService.AdviceReq missReq = new JdService.AdviceReq("Go 后端开发工程师", "backend_dev", req.skills());
        ApiException dayExceeded = assertThrows(ApiException.class, () -> svc.advice(user, missReq));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, dayExceeded.status());

        // 4. When !snap.ok, caching must be skipped completely
        IndexService notOkIndex = mock(IndexService.class);
        LlmGateway notOkLlm = mock(LlmGateway.class);
        when(notOkIndex.get()).thenReturn(richSnapshot("batch-A", false));
        when(notOkLlm.enabled()).thenReturn(true);
        when(notOkLlm.model()).thenReturn("deepseek-flash");
        when(notOkLlm.callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L)))
                .thenReturn(llmAdviceJson);

        JdService notOkSvc = new JdService(notOkIndex, notOkLlm, jdbc, named, llmProps(20, 20_000), new RateLimiter());
        notOkSvc.advice(user, req);
        notOkSvc.advice(user, req);
        verify(notOkLlm, times(2)).callJson(eq("jd_advice"), eq("jd_advice.v1"), anyMap(), eq(9L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void agentServiceMultiTurnCacheHitPreservesContextUsedAndSkipsStaleWriteAfterReload() throws Exception {
        // Part A: Multi-turn llmSqlCache hit preserves contextUsed == true
        IndexService mtIndex = mock(IndexService.class);
        LlmGateway mtLlm = mock(LlmGateway.class);
        JdbcTemplate mtJdbc = mock(JdbcTemplate.class);
        JdbcTemplate mtReader = mock(JdbcTemplate.class);

        Snapshot snapA = richSnapshot("batch-A", true);
        when(mtIndex.get()).thenReturn(snapA);
        when(mtLlm.enabled()).thenReturn(true);
        when(mtLlm.model()).thenReturn("deepseek-flash");

        when(mtJdbc.queryForObject("SELECT COUNT(*) FROM agent_chat_session WHERE id = ? AND user_id = ?", Integer.class, 10L, 1L))
                .thenReturn(1);
        Map<String, Object> prevUser = new LinkedHashMap<>();
        prevUser.put("id", 1L);
        prevUser.put("role", "user");
        prevUser.put("content", "北京岗位数有多少？");
        prevUser.put("sql_text", null);
        prevUser.put("route_level", null);
        Map<String, Object> prevAssistant = new LinkedHashMap<>();
        prevAssistant.put("id", 2L);
        prevAssistant.put("role", "assistant");
        prevAssistant.put("content", "北京共有 120 个岗位。");
        prevAssistant.put("sql_text", "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job WHERE city = '北京' GROUP BY city LIMIT 10");
        prevAssistant.put("route_level", "llm");
        when(mtJdbc.queryForList(
                "SELECT id, role, content, sql_text, route_level FROM agent_chat_message WHERE session_id = ? ORDER BY id DESC LIMIT 8",
                10L)).thenReturn(List.of(prevAssistant, prevUser));
        when(mtJdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 20L));
            return 1;
        });
        when(mtReader.query(anyString(), any(ResultSetExtractor.class))).thenAnswer(inv -> {
            ResultSetExtractor<?> rse = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            ResultSetMetaData md = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(md);
            when(md.getColumnCount()).thenReturn(2);
            when(md.getColumnLabel(1)).thenReturn("城市");
            when(md.getColumnLabel(2)).thenReturn("岗位数");
            when(rs.next()).thenReturn(true, false);
            when(rs.getObject(1)).thenReturn("上海");
            when(rs.getObject(2)).thenReturn(95L);
            return rse.extractData(rs);
        });

        String mtSql = "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job WHERE city = '上海' GROUP BY city LIMIT 10";
        when(mtLlm.callJson(eq("text2sql"), eq("text2sql_mt.v1"), anyMap(), eq(1L)))
                .thenReturn(MAPPER.readTree("{\"sql\":\"" + mtSql + "\",\"chart_hint\":\"bar\"}"));
        when(mtLlm.callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L)))
                .thenReturn(MAPPER.readTree("{\"answer\":\"上海共有 95 个岗位。\",\"follow_ups\":[\"深圳呢？\"]}"));

        AgentService mtSvc = new AgentService(mtJdbc, mtReader, mtLlm, llmProps(20, 20_000), new RateLimiter(), mtIndex);
        Map<String, Object> turn1 = mtSvc.ask(1L, "那上海呢？", 10L, false);
        Map<String, Object> turn2 = mtSvc.ask(1L, "那上海呢？", 10L, false);

        assertEquals("llm", turn1.get("route"));
        assertEquals(true, turn1.get("contextUsed"));
        assertEquals("llm", turn2.get("route"));
        assertEquals(true, turn2.get("contextUsed"), "multi-turn llmSqlCache hit must preserve contextUsed == true");
        verify(mtLlm, times(1)).callJson(eq("text2sql"), eq("text2sql_mt.v1"), anyMap(), eq(1L));
        verify(mtLlm, times(1)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));

        // Part B: Stale pre-reload completion must NOT write back into cleared cache after index.reload()
        IndexService reloadIndex = mock(IndexService.class);
        LlmGateway reloadLlm = mock(LlmGateway.class);
        JdbcTemplate reloadJdbc = mock(JdbcTemplate.class);
        JdbcTemplate reloadReader = mock(JdbcTemplate.class);

        AtomicReference<Consumer<Snapshot>> reloadListener = new AtomicReference<>();
        doAnswer(inv -> {
            reloadListener.set(inv.getArgument(0));
            return null;
        }).when(reloadIndex).onReload(any());

        AtomicReference<Snapshot> currentSnap = new AtomicReference<>(richSnapshot("batch-A", true));
        when(reloadIndex.get()).thenAnswer(inv -> currentSnap.get());
        when(reloadLlm.enabled()).thenReturn(true);
        when(reloadLlm.model()).thenReturn("deepseek-flash");

        when(reloadJdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 30L));
            return 1;
        });
        when(reloadReader.query(anyString(), any(ResultSetExtractor.class))).thenAnswer(inv -> {
            ResultSetExtractor<?> rse = inv.getArgument(1);
            ResultSet rs = mock(ResultSet.class);
            ResultSetMetaData md = mock(ResultSetMetaData.class);
            when(rs.getMetaData()).thenReturn(md);
            when(md.getColumnCount()).thenReturn(2);
            when(md.getColumnLabel(1)).thenReturn("城市");
            when(md.getColumnLabel(2)).thenReturn("岗位数");
            when(rs.next()).thenReturn(true, false);
            when(rs.getObject(1)).thenReturn("北京");
            when(rs.getObject(2)).thenReturn(120L);
            return rse.extractData(rs);
        });

        String safeSql = "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job GROUP BY city LIMIT 10";
        AtomicInteger sqlCallCount = new AtomicInteger(0);
        when(reloadLlm.callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L)))
                .thenAnswer(inv -> {
                    if (sqlCallCount.incrementAndGet() == 1) {
                        // Simulate concurrent index.reload() while first request is in-flight
                        Snapshot reloadedSnap = richSnapshot("batch-A", true);
                        currentSnap.set(reloadedSnap);
                        reloadListener.get().accept(reloadedSnap);
                    }
                    return MAPPER.readTree("{\"sql\":\"" + safeSql + "\",\"chart_hint\":\"bar\"}");
                });
        when(reloadLlm.callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L)))
                .thenReturn(MAPPER.readTree("{\"answer\":\"北京共有 120 个岗位。\",\"follow_ups\":[\"那上海呢？\"]}"));

        AgentService reloadSvc = new AgentService(reloadJdbc, reloadReader, reloadLlm, llmProps(20, 20_000), new RateLimiter(), reloadIndex);

        // Call 1 finishes on stale snapshot after reload -> must NOT populate cleared caches
        Map<String, Object> staleRes = reloadSvc.ask(1L, "各城市岗位数分布", null, false);
        assertEquals("llm", staleRes.get("route"));
        verify(reloadLlm, times(1)).callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L));
        verify(reloadLlm, times(1)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));

        // Call 2 on post-reload snapshot must miss cache and invoke LLM fresh
        Map<String, Object> freshRes = reloadSvc.ask(1L, "各城市岗位数分布", null, false);
        assertEquals("llm", freshRes.get("route"));
        verify(reloadLlm, times(2)).callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L));
        verify(reloadLlm, times(2)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));

        // Call 3 on same post-reload snapshot hits cache cleanly
        reloadSvc.ask(1L, "各城市岗位数分布", null, false);
        verify(reloadLlm, times(2)).callJson(eq("text2sql"), eq("text2sql.v1"), anyMap(), eq(1L));
        verify(reloadLlm, times(2)).callJson(eq("answer_summary"), eq("answer_summary.v1"), anyMap(), eq(1L));
    }
}
