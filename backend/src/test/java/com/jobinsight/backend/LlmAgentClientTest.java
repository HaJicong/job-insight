package com.jobinsight.backend;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.service.LlmAgentClient;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

class LlmAgentClientTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void routesGeneralQuestionToDirectAnswer() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                {"choices":[{"message":{"content":"{\\"dataRelated\\":false,\\"intent\\":\\"general_chat\\",\\"directAnswer\\":\\"RAG 是检索增强生成。\\"}"}}]}
                """));

        Optional<LlmAgentClient.AgentRoute> route = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .routeQuestion("什么是 RAG？");

        assertThat(route).isPresent();
        assertThat(route.get().dataRelated()).isFalse();
        assertThat(route.get().intent()).isEqualTo("general_chat");
        assertThat(route.get().directAnswer()).contains("检索增强生成");
    }

    @Test
    void routesDataQuestionToFixedIntent() throws Exception {
        startServer(exchange -> respond(exchange, 200, """
                {"choices":[{"message":{"content":"{\\"dataRelated\\":true,\\"intent\\":\\"skill_ranking\\",\\"directAnswer\\":\\"\\"}"}}]}
                """));

        Optional<LlmAgentClient.AgentRoute> route = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .routeQuestion("我想做大模型该补哪些技能？");

        assertThat(route).isPresent();
        assertThat(route.get().dataRelated()).isTrue();
        assertThat(route.get().intent()).isEqualTo("skill_ranking");
        assertThat(route.get().directAnswer()).isEmpty();
    }

    @Test
    void generatesAnswerFromOpenAiCompatibleResponse() throws Exception {
        AtomicReference<String> authHeader = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        startServer(exchange -> {
            authHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, 200, """
                    {"choices":[{"message":{"content":"LLM 生成的技能画像回答"}}]}
                    """);
        });

        Optional<String> answer = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .generateAnswer("Python 技能怎么样？", "skill_ranking", true,
                        List.of(Map.of("skill", "Python", "skillCount", 29)));

        assertThat(answer).contains("LLM 生成的技能画像回答");
        assertThat(authHeader.get()).isEqualTo("Bearer test-key");
        assertThat(requestBody.get())
                .contains("\"model\":\"test-model\"")
                .contains("\"stream\":false")
                .contains("指标解释")
                .contains("指标速读")
                .contains("请直接回答用户")
                .contains("skill_ranking")
                .contains("Python");
    }

    @Test
    void generatesAnswerFromEventStreamResponse() throws Exception {
        startServer(exchange -> respond(exchange, 200, "text/event-stream", """
                data: {"choices":[{"delta":{"content":"先看结论，"}}]}

                data: {"choices":[{"delta":{"content":"Python 需求很高。"}}]}

                data: [DONE]

                """));

        Optional<String> answer = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .generateAnswer("Python 技能怎么样？", "skill_ranking", true,
                        List.of(Map.of("skill", "Python", "skillCount", 29)));

        assertThat(answer).contains("先看结论，Python 需求很高。");
    }

    @Test
    void fallsBackWhenRemoteReturnsError() throws Exception {
        startServer(exchange -> respond(exchange, 500, "{\"error\":\"boom\"}"));

        Optional<String> answer = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .generateAnswer("薪资分布怎么样？", "salary_distribution", true,
                        List.of(Map.of("salaryBucket", "10-20k", "jobCount", 211)));

        assertThat(answer).isEmpty();
    }

    @Test
    void fallsBackWhenRemoteTimesOut() throws Exception {
        startServer(exchange -> {
            try {
                Thread.sleep(1500);
                respond(exchange, 200, """
                        {"choices":[{"message":{"content":"太慢的回答"}}]}
                        """);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        });
        AppProperties properties = enabledProperties();
        properties.getLlm().setTimeoutMs(1000);

        Instant startedAt = Instant.now();
        Optional<String> answer = new LlmAgentClient(properties, new ObjectMapper())
                .generateAnswer("薪资分布怎么样？", "salary_distribution", true,
                        List.of(Map.of("salaryBucket", "10-20k", "jobCount", 211)));

        assertThat(answer).isEmpty();
        assertThat(Duration.between(startedAt, Instant.now())).isLessThan(Duration.ofSeconds(2));
    }

    @Test
    void skipsRemoteCallWhenApiKeyIsMissing() throws Exception {
        AtomicInteger requestCount = new AtomicInteger();
        startServer(exchange -> {
            requestCount.incrementAndGet();
            respond(exchange, 200, """
                    {"choices":[{"message":{"content":"不应该被调用"}}]}
                    """);
        });
        AppProperties properties = enabledProperties();
        properties.getLlm().setApiKey("");

        Optional<String> answer = new LlmAgentClient(properties, new ObjectMapper())
                .generateAnswer("城市机会怎么样？", "city_opportunity", true,
                        List.of(Map.of("city", "北京", "jobCount", 95)));

        assertThat(answer).isEmpty();
        assertThat(requestCount).hasValue(0);
    }

    @Test
    void skipsRemoteCallWhenDataIsUnavailable() throws Exception {
        AtomicInteger requestCount = new AtomicInteger();
        startServer(exchange -> {
            requestCount.incrementAndGet();
            respond(exchange, 200, """
                    {"choices":[{"message":{"content":"不应该被调用"}}]}
                    """);
        });

        Optional<String> answer = new LlmAgentClient(enabledProperties(), new ObjectMapper())
                .generateAnswer("未知问题", "overview", false, List.of());

        assertThat(answer).isEmpty();
        assertThat(requestCount).hasValue(0);
    }

    private AppProperties enabledProperties() {
        AppProperties properties = new AppProperties();
        properties.getLlm().setEnabled(true);
        properties.getLlm().setBaseUrl("http://127.0.0.1:" + server.getAddress().getPort());
        properties.getLlm().setApiKey("test-key");
        properties.getLlm().setModel("test-model");
        properties.getLlm().setTimeoutMs(3000);
        return properties;
    }

    private void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", handler);
        server.start();
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        respond(exchange, status, "application/json", body);
    }

    private void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
