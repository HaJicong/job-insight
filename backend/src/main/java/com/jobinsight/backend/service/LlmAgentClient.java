package com.jobinsight.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

@Service
public class LlmAgentClient {
    private static final Logger log = LoggerFactory.getLogger(LlmAgentClient.class);
    private static final TypeReference<List<Map<String, Object>>> METRICS_TYPE = new TypeReference<>() {
    };

    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public LlmAgentClient(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public Optional<AgentRoute> routeQuestion(String question) {
        if (!available()) {
            return Optional.empty();
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", routeSystemPrompt()),
                Map.of("role", "user", "content", routeUserPrompt(question))
        );
        Optional<String> content = requestChat(messages, 0.1, "route_question");
        Optional<AgentRoute> route = content.flatMap(this::parseRoute);
        if (route.isPresent()) {
            log.info("LLM agent route decided dataRelated={} intent={}.",
                    route.get().dataRelated(), route.get().intent());
        } else {
            log.warn("LLM agent route response could not be parsed.");
        }
        return route;
    }

    public Optional<String> generateDirectAnswer(String question) {
        if (!available()) {
            return Optional.empty();
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", """
                        你是“智岗洞察”的通用问答助手。用户问题如果不需要查询岗位数据库，就直接自然回答。
                        如果用户明确询问本系统岗位数据、薪资、城市、技能、学历、经验或岗位明细，请提醒需要查询数据分析指标。
                        回答中文，简洁自然，不输出 JSON。
                        """),
                Map.of("role", "user", "content", question)
        );
        return requestChat(messages, 0.5, "direct_answer");
    }

    public Optional<String> generateAnswer(String question, String intent, boolean dataAvailable,
                                           List<Map<String, Object>> citedMetrics) {
        if (!available()) {
            return Optional.empty();
        }
        if (!dataAvailable) {
            return Optional.empty();
        }
        List<Map<String, Object>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt()),
                Map.of("role", "user", "content", userPrompt(question, intent, dataAvailable, citedMetrics))
        );
        Optional<String> answer = requestChat(messages, 0.35, "metric_answer");
        if (answer.isPresent()) {
            log.info("LLM agent answer generated for intent {} with {} cited metric rows.",
                    intent, citedMetrics == null ? 0 : citedMetrics.size());
        } else {
            log.warn("LLM agent response did not contain answer text for intent {}.", intent);
        }
        return answer;
    }

    public String modelLabel() {
        String model = properties.getLlm().getModel();
        return isBlank(model) ? "未配置" : model.trim();
    }

    private Optional<String> requestChat(List<Map<String, Object>> messages, double temperature, String purpose) {
        AppProperties.Llm llm = properties.getLlm();
        try {
            Map<String, Object> request = Map.of(
                    "model", llm.getModel(),
                    "messages", messages,
                    "temperature", temperature,
                    "stream", false
            );
            byte[] response = restClient(llm)
                    .post()
                    .uri("/v1/chat/completions")
                    .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM, MediaType.APPLICATION_OCTET_STREAM)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(request)
                    .exchange((requestSpec, responseSpec) -> {
                        byte[] body = responseSpec.getBody().readAllBytes();
                        if (responseSpec.getStatusCode().isError()) {
                            throw new IllegalStateException(responseSpec.getStatusCode() + ": " + decodeUtf8(body));
                        }
                        return body;
                    });
            return extractContent(decodeUtf8(response));
        } catch (RuntimeException ex) {
            log.warn("LLM agent {} failed: {}", purpose, ex.getMessage());
            return Optional.empty();
        }
    }

    private RestClient restClient(AppProperties.Llm llm) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        Duration timeout = Duration.ofMillis(Math.max(llm.getTimeoutMs(), 1000));
        requestFactory.setConnectTimeout(timeout);
        requestFactory.setReadTimeout(timeout);
        return RestClient.builder()
                .baseUrl(normalizeBaseUrl(llm.getBaseUrl()))
                .requestFactory(requestFactory)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + llm.getApiKey())
                .build();
    }

    private boolean available() {
        AppProperties.Llm llm = properties.getLlm();
        return llm.isEnabled()
                && !isBlank(llm.getApiKey())
                && !isBlank(llm.getBaseUrl())
                && !isBlank(llm.getModel());
    }

    private Optional<AgentRoute> parseRoute(String content) {
        if (content == null || content.isBlank()) {
            return Optional.empty();
        }
        try {
            Map<String, Object> payload = objectMapper.readValue(extractJsonObject(content), new TypeReference<>() {
            });
            boolean dataRelated = booleanValue(payload.get("dataRelated"));
            String intent = normalizeRouteIntent(String.valueOf(payload.getOrDefault("intent", "general_chat")));
            String directAnswer = normalizedText(payload.get("directAnswer"));
            if (!dataRelated) {
                intent = "general_chat";
            } else if ("general_chat".equals(intent)) {
                intent = "overview";
            }
            return Optional.of(new AgentRoute(dataRelated, intent, directAnswer));
        } catch (JsonProcessingException ex) {
            log.warn("LLM route response was not valid JSON: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private String extractJsonObject(String content) {
        String trimmed = content.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```[a-zA-Z]*\\s*", "").replaceFirst("\\s*```$", "").trim();
        }
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return trimmed.substring(start, end + 1);
        }
        return trimmed;
    }

    private boolean booleanValue(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        return value != null && "true".equalsIgnoreCase(value.toString());
    }

    private String normalizeRouteIntent(String intent) {
        String normalized = intent == null ? "" : intent.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "overview", "data_quality", "job_detail_search", "compare_city", "compare_category",
                    "skill_cooccurrence", "city_opportunity", "skill_ranking", "salary_distribution",
                    "education_salary", "experience_salary", "category_comparison", "llm_overview",
                    "general_chat" -> normalized;
            case "city", "city_salary" -> "city_opportunity";
            case "skills", "skill" -> "skill_ranking";
            case "salary" -> "salary_distribution";
            case "education" -> "education_salary";
            case "experience" -> "experience_salary";
            case "compare" -> "compare_city";
            default -> "general_chat";
        };
    }

    private String systemPrompt() {
        return """
                你是“智岗洞察”的岗位分析助手。只能使用给定指标，不编造岗位数、薪资、城市、技能、排名或趋势。
                不输出 SQL/JSON，不提字段名或表名。回答 120 个中文字符以内，先结论，再证据，最后给一个具体建议。
                """;
    }

    private String routeSystemPrompt() {
        return """
                你是“智岗洞察”的问题路由器。判断用户问题是否需要查询本系统岗位数据库。
                数据库只覆盖：岗位总览、城市机会、薪资分布、技能画像、技能共现、学历经验、岗位类别、岗位明细、数据质量、城市/类别对比。
                如果需要这些数据，dataRelated=true，并选择一个 intent。
                如果是闲聊、通用知识、概念解释、学习建议但不需要本系统数据，dataRelated=false，并直接给出 directAnswer。
                只能输出 JSON，不要 Markdown。
                JSON 格式：{"dataRelated":true/false,"intent":"...","directAnswer":"..."}
                intent 只能是：overview,data_quality,job_detail_search,compare_city,compare_category,skill_cooccurrence,city_opportunity,skill_ranking,salary_distribution,education_salary,experience_salary,category_comparison,llm_overview,general_chat
                """;
    }

    private String routeUserPrompt(String question) {
        return "用户问题：" + question;
    }

    private String userPrompt(String question, String intent, boolean dataAvailable,
                              List<Map<String, Object>> citedMetrics) {
        return """
                用户问题：%s
                问题类型：%s
                指标解释：%s
                指标速读：%s
                请直接回答用户，不要写标题，不要列字段清单。
                """.formatted(question, intent, metricGuide(intent), evidenceSummary(question, intent, citedMetrics));
    }

    private String answerMode(String question) {
        String normalized = question == null ? "" : question.toLowerCase();
        if (containsAny(normalized, "对比", "哪个", "vs", "还是", "比")) {
            return "对比判断：先说更倾向哪一边，再说差距依据，最后提醒需要结合个人偏好。";
        }
        if (containsAny(normalized, "怎么", "如何", "建议", "该", "适合", "准备", "学习", "简历", "投")) {
            return "行动建议：先给方向，再把建议绑定到可见指标，不要泛泛而谈。";
        }
        if (containsAny(normalized, "为什么", "原因", "说明什么", "意味着")) {
            return "解释原因：把数字背后的含义说清楚，避免只报数。";
        }
        return "快速判断：一句结论，加关键证据，再给下一步可问或可做的动作。";
    }

    private String metricGuide(String intent) {
        return switch (intent) {
            case "skill_ranking" -> "skill 是技能名，skillCount 是该技能在岗位要求中出现的次数，可用于判断技能热度。";
            case "skill_cooccurrence" -> "skillA/skillB 是同时出现的技能组合，pairCount 越高说明越常被岗位一起要求。";
            case "salary_distribution" -> "salaryBucket 是薪资区间，jobCount 是该区间岗位数，freshGraduateFriendlyCount 是对应区间对应届更友好的岗位数。";
            case "city_opportunity", "compare_city" -> "jobCount 是岗位数量，salaryAvgMean 是平均月薪，aiRelatedCount 和 llmRelatedCount 反映 AI/大模型相关机会。";
            case "education_salary" -> "educationLevel 是学历要求，jobCount 是岗位数，salaryAvgMean 是平均月薪。";
            case "experience_salary" -> "experienceBucket 是经验段，jobCount 是岗位数，salaryAvgMean 是平均月薪。";
            case "data_quality" -> "totalRows 是总记录数，duplicateCount 是重复记录数，salaryParseSuccessRate 是薪资解析成功率，qualityScore 是综合质量分。";
            case "job_detail_search" -> "岗位明细或岗位统计来自真实记录；如果问题问薪资最高，首条记录已按薪资排序；如果问题问岗位最多，jobCount 表示与该岗位关键词匹配的相关记录数，口径和岗位明细页 keyword 搜索一致。";
            default -> "totalRows 是样本总量，aiRelatedCount 是 AI 相关岗位数，llmRelatedCount 是大模型/AIGC 相关岗位数。";
        };
    }

    private String evidenceSummary(String question, String intent, List<Map<String, Object>> citedMetrics) {
        List<Map<String, Object>> rows = citedMetrics == null ? List.of() : citedMetrics;
        if (rows.isEmpty()) {
            return "没有可用指标。";
        }
        return switch (intent) {
            case "skill_ranking" -> skillEvidence(question, rows);
            case "skill_cooccurrence" -> "高频技能组合：" + joinRows(rows, 5,
                    row -> value(row, "skillA") + "+" + value(row, "skillB") + "=" + value(row, "pairCount"));
            case "salary_distribution" -> "薪资段分布：" + joinRows(rows, 6,
                    row -> value(row, "salaryBucket") + " 岗位数 " + value(row, "jobCount")
                            + "，应届友好 " + value(row, "freshGraduateFriendlyCount"));
            case "city_opportunity", "compare_city" -> "城市机会：" + joinRows(rows, 5,
                    row -> value(row, "city", "item") + " 岗位数 " + value(row, "jobCount")
                            + "，平均薪资 " + value(row, "salaryAvgMean"));
            case "education_salary" -> "学历要求：" + joinRows(rows, 5,
                    row -> value(row, "educationLevel") + " 岗位数 " + value(row, "jobCount")
                            + "，平均薪资 " + value(row, "salaryAvgMean"));
            case "experience_salary" -> "经验要求：" + joinRows(rows, 5,
                    row -> value(row, "experienceBucket") + " 岗位数 " + value(row, "jobCount")
                            + "，平均薪资 " + value(row, "salaryAvgMean"));
            case "data_quality" -> "数据质量：" + joinRows(rows, 1,
                    row -> "总行数 " + value(row, "totalRows") + "，重复 " + value(row, "duplicateCount")
                            + "，薪资解析成功率 " + value(row, "salaryParseSuccessRate")
                            + "，质量分 " + value(row, "qualityScore"));
            case "job_detail_search" -> "岗位明细：" + joinRows(rows, 3,
                    row -> value(row, "jobTitle") + "@" + value(row, "companyName", "sampleCompanies") + "(" + value(row, "city")
                            + ") 数量 " + value(row, "jobCount") + "，薪资 " + value(row, "salaryText")
                            + "，上限 " + value(row, "salaryMax") + "，平均 " + value(row, "salaryAvg", "salaryAvgMean"));
            default -> "概览指标：" + joinRows(rows, 3,
                    row -> "总岗位 " + value(row, "totalRows") + "，AI 相关 " + value(row, "aiRelatedCount")
                            + "，大模型相关 " + value(row, "llmRelatedCount"));
        };
    }

    private String skillEvidence(String question, List<Map<String, Object>> rows) {
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        Optional<Map<String, Object>> mentioned = rows.stream()
                .filter(row -> {
                    Object skill = row.get("skill");
                    return skill != null && normalized.contains(skill.toString().toLowerCase(Locale.ROOT));
                })
                .findFirst();
        String ranking = joinRows(rows, 6, row -> value(row, "skill") + "=" + value(row, "skillCount"));
        if (mentioned.isPresent()) {
            Map<String, Object> row = mentioned.get();
            return "用户提到的技能：" + value(row, "skill") + "=" + value(row, "skillCount")
                    + "；技能榜前列：" + ranking;
        }
        return "技能榜前列：" + ranking;
    }

    private String joinRows(List<Map<String, Object>> rows, int limit, Function<Map<String, Object>, String> formatter) {
        return rows.stream()
                .limit(limit)
                .map(formatter)
                .toList()
                .toString();
    }

    private String value(Map<String, Object> row, String... keys) {
        for (String key : keys) {
            Object value = row.get(key);
            if (value != null && !value.toString().isBlank()) {
                return value.toString();
            }
        }
        return "-";
    }

    private boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private String metricsJson(List<Map<String, Object>> citedMetrics) {
        List<Map<String, Object>> safeMetrics = objectMapper.convertValue(
                citedMetrics == null ? List.of() : citedMetrics,
                METRICS_TYPE
        );
        try {
            return objectMapper.writeValueAsString(safeMetrics);
        } catch (JsonProcessingException ex) {
            return "[]";
        }
    }

    private Optional<String> extractContent(String responseText) {
        if (responseText == null || responseText.isBlank()) {
            return Optional.empty();
        }
        String text = responseText.trim();
        if (text.startsWith("data:") || text.contains("\ndata:")) {
            return extractEventStreamContent(text);
        }
        try {
            Map<String, Object> response = objectMapper.readValue(text, new TypeReference<>() {
            });
            return extractContent(response);
        } catch (JsonProcessingException ex) {
            log.warn("LLM response was not valid JSON: {}", ex.getMessage());
            return Optional.empty();
        }
    }

    private Optional<String> extractEventStreamContent(String responseText) {
        StringBuilder content = new StringBuilder();
        for (String rawLine : responseText.split("\\R")) {
            String line = rawLine.trim();
            if (!line.startsWith("data:")) {
                continue;
            }
            String payload = line.substring("data:".length()).trim();
            if (payload.isBlank() || "[DONE]".equals(payload)) {
                continue;
            }
            try {
                Map<String, Object> event = objectMapper.readValue(payload, new TypeReference<>() {
                });
                extractContent(event).ifPresent(content::append);
            } catch (JsonProcessingException ex) {
                log.warn("LLM stream chunk was not valid JSON: {}", ex.getMessage());
            }
        }
        String answer = content.toString().trim();
        return answer.isBlank() ? Optional.empty() : Optional.of(answer);
    }

    private String decodeUtf8(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return "";
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private Optional<String> extractContent(Map<String, Object> response) {
        if (response == null) {
            return Optional.empty();
        }
        Object choicesValue = response.get("choices");
        if (!(choicesValue instanceof List<?> choices) || choices.isEmpty()) {
            return Optional.empty();
        }
        Object firstChoice = choices.get(0);
        if (!(firstChoice instanceof Map<?, ?> choice)) {
            return Optional.empty();
        }
        Object messageValue = choice.get("message");
        if (messageValue instanceof Map<?, ?> message) {
            Object content = message.get("content");
            String text = normalizedText(content);
            if (!text.isBlank()) {
                return Optional.of(text);
            }
        }
        Object deltaValue = choice.get("delta");
        if (deltaValue instanceof Map<?, ?> delta) {
            Object content = delta.get("content");
            String text = normalizedText(content);
            if (!text.isBlank()) {
                return Optional.of(text);
            }
        }
        return Optional.empty();
    }

    private String normalizedText(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString().trim();
        return "null".equalsIgnoreCase(text) ? "" : text;
    }

    private String normalizeBaseUrl(String baseUrl) {
        String normalized = baseUrl.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    public record AgentRoute(boolean dataRelated, String intent, String directAnswer) {
    }
}
