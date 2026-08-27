package com.jobinsight.backend.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.common.BusinessException;
import com.jobinsight.backend.dto.AgentChatRequest;
import com.jobinsight.backend.dto.AgentChatResult;
import com.jobinsight.backend.dto.ChartTarget;
import com.jobinsight.backend.dto.CompareRequest;
import com.jobinsight.backend.mapper.AgentMapper;
import com.jobinsight.backend.mock.MockDataStore;
import com.jobinsight.backend.model.AgentMessageRecord;
import com.jobinsight.backend.model.AgentSessionRecord;
import com.jobinsight.backend.security.AuthUser;
import com.jobinsight.backend.service.LlmAgentClient.AgentRoute;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AgentService {
    private final AgentMapper agentMapper;
    private final AnalysisService analysisService;
    private final MockDataStore mockDataStore;
    private final ObjectMapper objectMapper;
    private final LlmAgentClient llmAgentClient;

    public AgentService(AgentMapper agentMapper, AnalysisService analysisService,
                        MockDataStore mockDataStore, ObjectMapper objectMapper, LlmAgentClient llmAgentClient) {
        this.agentMapper = agentMapper;
        this.analysisService = analysisService;
        this.mockDataStore = mockDataStore;
        this.objectMapper = objectMapper;
        this.llmAgentClient = llmAgentClient;
    }

    public AgentChatResult chat(AuthUser user, AgentChatRequest request) {
        String fallbackIntent = detectIntent(request.question());
        AgentRoute route = routeQuestion(request.question(), fallbackIntent);
        String intent = route.dataRelated() ? route.intent() : nonDataIntent(fallbackIntent);
        AgentAnswer answer = route.dataRelated() ? answer(intent, request) : directChatAnswer();
        Long sessionId = request.sessionId();
        if (sessionId != null) {
            ensureSessionBelongsToUser(sessionId, user.userId());
        }
        String responseAnswer = route.dataRelated()
                ? dataAnswer(request, intent, answer)
                : directAnswer(request.question(), route, fallbackIntent);
        if (!hasUsefulText(responseAnswer)) {
            responseAnswer = hasUsefulText(answer.answer()) ? answer.answer()
                    : localDirectAnswer(request.question(), fallbackIntent);
        }
        boolean showRecommendation = showRecommendation(intent);
        if (sessionId == null) {
            sessionId = createSession(user.userId(), title(request.question()), intent);
        } else {
            touchSession(sessionId, user.userId(), intent);
        }
        saveMessage(sessionId, user.userId(), "user", request.question(), intent, null, null);
        saveMessage(sessionId, user.userId(), "assistant", responseAnswer, intent,
                answer.dataAvailable(), answer.citedMetrics());
        return new AgentChatResult(sessionId, responseAnswer, intent, answer.dataAvailable(),
                answer.citedMetrics(), showRecommendation ? answer.chartSuggestion() : "",
                showRecommendation ? chartTargetForIntent(intent, request, answer) : null);
    }

    private AgentRoute fallbackRoute(String fallbackIntent) {
        boolean dataRelated = !containsAny(fallbackIntent, "small_talk", "agent_help", "general_chat");
        return new AgentRoute(dataRelated, dataRelated ? fallbackIntent : "general_chat", "");
    }

    private AgentRoute routeQuestion(String question, String fallbackIntent) {
        if (isDataIntent(fallbackIntent)) {
            return new AgentRoute(true, fallbackIntent, "");
        }
        if ("small_talk".equals(fallbackIntent) || "agent_help".equals(fallbackIntent) || isClearlyGeneralQuestion(question)) {
            return new AgentRoute(false, "general_chat", "");
        }
        return llmAgentClient.routeQuestion(question)
                .orElseGet(() -> fallbackRoute(fallbackIntent));
    }

    private boolean isDataIntent(String intent) {
        return !containsAny(intent, "small_talk", "agent_help", "general_chat");
    }

    private boolean isClearlyGeneralQuestion(String question) {
        String normalized = question.toLowerCase(Locale.ROOT);
        boolean asksConcept = containsAny(normalized, "什么是", "解释", "介绍", "原理", "概念", "怎么理解", "why", "what is");
        boolean mentionsProjectData = containsAny(normalized, "岗位", "招聘", "薪资", "工资", "城市", "学历", "经验",
                "应届", "投递", "公司", "职位", "当前数据", "样本", "图表", "数据质量");
        return asksConcept && !mentionsProjectData;
    }

    private String nonDataIntent(String fallbackIntent) {
        if ("small_talk".equals(fallbackIntent) || "agent_help".equals(fallbackIntent)) {
            return fallbackIntent;
        }
        return "general_chat";
    }

    private String directAnswer(String question, AgentRoute route, String fallbackIntent) {
        if (route.dataRelated()) {
            return "";
        }
        if (hasUsefulText(route.directAnswer())) {
            return route.directAnswer();
        }
        if ("small_talk".equals(fallbackIntent) || "agent_help".equals(fallbackIntent)) {
            return localDirectAnswer(question, fallbackIntent);
        }
        return llmAgentClient.generateDirectAnswer(question)
                .filter(this::hasUsefulText)
                .orElseGet(() -> localDirectAnswer(question, fallbackIntent));
    }

    private String localDirectAnswer(String question, String fallbackIntent) {
        if ("small_talk".equals(fallbackIntent)) {
            return smallTalkAnswer().answer();
        }
        if ("agent_help".equals(fallbackIntent)) {
            return helpAnswer().answer();
        }
        return localGeneralAnswer(question);
    }

    private String localGeneralAnswer(String question) {
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        if (containsAny(normalized, "rag", "检索增强")) {
            return "RAG 是“检索增强生成”：先从资料库里找相关内容，再把检索到的证据交给大模型组织回答。它适合做知识库问答、文档助手和数据分析说明，因为能减少纯靠模型记忆带来的胡编。";
        }
        if (containsAny(normalized, "笑话", "段子")) {
            return "讲个程序员冷笑话：为什么数据库很少迷路？因为它总能 SELECT 到正确方向。";
        }
        if (containsAny(normalized, "学习", "怎么学", "如何学", "建议")) {
            return "可以先把目标拆成三层：基础概念、能跑通的小项目、能解释清楚的复盘。你也可以把具体方向告诉我，我会尽量按你的背景给一条更实际的学习路线。";
        }
        return "这个问题不一定需要查询岗位数据库。我这边会优先直接回答；如果你问到岗位、薪资、城市、技能或学历经验，我再去查当前数据。";
    }

    private String dataAnswer(AgentChatRequest request, String intent, AgentAnswer answer) {
        if (!shouldTryLlm(intent)) {
            return answer.answer();
        }
        return llmAgentClient.generateAnswer(request.question(), intent, answer.dataAvailable(), answer.citedMetrics())
                .orElse(answer.answer());
    }

    public List<Map<String, Object>> sessions(AuthUser user, int limit) {
        int normalized = limit <= 0 ? 20 : Math.min(limit, 100);
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.agentSessions(user.userId(), normalized);
        }
        try {
            List<Map<String, Object>> rows = agentMapper.listSessions(user.userId(), normalized);
            if (rows != null && !rows.isEmpty()) {
                return rows;
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
        }
        return mockDataStore.mockEnabled() ? mockDataStore.agentSessions(user.userId(), normalized) : List.of();
    }

    public List<Map<String, Object>> messages(AuthUser user, Long sessionId) {
        if (mockDataStore.mockEnabled()) {
            ensureSessionBelongsToUser(sessionId, user.userId());
            return mockDataStore.agentMessages(sessionId);
        }
        try {
            ensureSessionBelongsToUser(sessionId, user.userId());
            List<Map<String, Object>> rows = agentMapper.listMessages(sessionId, user.userId());
            if (rows != null && !rows.isEmpty()) {
                return rows;
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
        }
        return mockDataStore.mockEnabled() ? mockDataStore.agentMessages(sessionId) : List.of();
    }

    private AgentAnswer answer(String intent, AgentChatRequest request) {
        return switch (intent) {
            case "small_talk" -> smallTalkAnswer();
            case "agent_help" -> helpAnswer();
            case "data_quality" -> dataQualityAnswer();
            case "job_detail_search" -> jobDetailSearchAnswer(request);
            case "compare_city" -> compareCityAnswer();
            case "compare_category" -> compareCategoryAnswer();
            case "skill_cooccurrence" -> skillCooccurrenceAnswer();
            case "city_opportunity" -> cityAnswer();
            case "skill_ranking" -> skillAnswer(request);
            case "salary_distribution" -> salaryDistributionAnswer();
            case "education_salary" -> educationAnswer();
            case "experience_salary" -> experienceAnswer();
            case "category_comparison" -> categoryAnswer();
            case "llm_overview" -> llmAnswer();
            default -> overviewAnswer();
        };
    }

    private AgentAnswer overviewAnswer() {
        Map<String, Object> overview = analysisService.overview();
        boolean available = !overview.isEmpty();
        String answer = available
                ? "我先看了一下当前岗位样本：一共有 " + value(overview, "totalRows")
                + " 条岗位，其中 AI 相关 " + value(overview, "aiRelatedCount")
                + " 条，LLM/AIGC 相关 " + value(overview, "llmRelatedCount")
                + " 条；能解析薪资的记录有 " + value(overview, "salaryRecordCount")
                + " 条。你可以继续问我城市、薪资、技能、学历或应届友好岗位。"
                : "我现在还没拿到总览指标。你可以稍后再问我岗位规模、城市热度、薪资分布或技能画像。";
        return new AgentAnswer(answer, available, List.of(overview), "overview KPI cards");
    }

    private AgentAnswer smallTalkAnswer() {
        String answer = "在的。我可以把岗位数据翻成更好懂的求职判断，不只是念图表。"
                + "你可以直接问：我想做大模型该补哪些技能、北京和深圳哪个更适合投 AI 岗、应届生看哪些薪资段更现实。";
        return new AgentAnswer(answer, false, List.of(), "overview KPI cards");
    }

    private AgentAnswer helpAnswer() {
        String answer = "你可以把我当成岗位数据分析助手：问城市机会、薪资区间、技能画像、学历经验门槛、岗位方向对比、"
                + "数据质量或具体岗位搜索都行。当前配置的大模型是 " + llmAgentClient.modelLabel()
                + "；我会先让后端检索真实岗位指标，再组织成自然语言回答。最好像聊天一样问，比如“Python 值不值得重点准备？”"
                + "“北京和深圳哪个更适合 AI 岗？”";
        return new AgentAnswer(answer, false, List.of(), "overview KPI cards");
    }

    private AgentAnswer directChatAnswer() {
        return new AgentAnswer("", false, List.of(), "");
    }

    private AgentAnswer dataQualityAnswer() {
        Map<String, Object> quality = analysisService.dataQualitySummary();
        if (quality.isEmpty()) {
            return unavailable("我暂时没拿到数据质量指标，所以还不能判断缺失、重复和薪资解析情况。", "data quality KPI cards");
        }
        String answer = "这批数据整体可用：总行数 " + value(quality, "totalRows")
                + "，去重后岗位数 " + value(quality, "distinctJobIds")
                + "，重复记录 " + value(quality, "duplicateCount")
                + " 条。薪资解析成功率是 " + value(quality, "salaryParseSuccessRate")
                + "，城市缺失 " + value(quality, "cityMissingCount")
                + " 条，技能为空 " + value(quality, "skillsEmptyCount")
                + " 条，综合质量分大约 " + value(quality, "qualityScore") + "。";
        return new AgentAnswer(answer, true, List.of(quality), "data quality KPI cards");
    }

    private AgentAnswer jobDetailSearchAnswer(AgentChatRequest request) {
        if (isTopSalaryJobQuestion(request.question())) {
            return topSalaryJobAnswer(request);
        }
        if (isTopJobCountQuestion(request.question())) {
            return topJobCountAnswer(request);
        }
        String keyword = stringFilter(request.filters(), "keyword");
        if (keyword == null || keyword.isBlank()) {
            keyword = guessKeyword(request.question());
        }
        Map<String, Object> page = analysisService.jobDetails(1, 5, keyword, null, null, null,
                null, null, null, null, null, null, null, null, null);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> records = (List<Map<String, Object>>) page.getOrDefault("records", List.of());
        if (records.isEmpty()) {
            return unavailable("我没有找到匹配的岗位明细。你可以换一个关键词，或者加上城市、岗位类别、薪资范围再试。", "job detail table");
        }
        String sample = records.stream()
                .limit(3)
                .map(row -> value(row, "jobTitle") + "@" + value(row, "companyName") + "(" + value(row, "city") + ")")
                .toList()
                .toString();
        String answer = "我找到了 " + value(page, "total") + " 条相关岗位，先给你几个例子：" + sample
                + "。如果你想缩小范围，可以继续按城市、薪资、学历、经验或 AI/LLM 标记筛选。";
        return new AgentAnswer(answer, true, records, "job detail table");
    }

    private AgentAnswer topSalaryJobAnswer(AgentChatRequest request) {
        String city = extractCity(request.question());
        String keyword = guessTopSalaryKeyword(request.question(), city);
        List<Map<String, Object>> records = analysisService.topSalaryJobs(city, keyword, 5);
        if (records.isEmpty()) {
            String scope = city == null ? "当前数据" : city;
            return unavailable("我没有找到" + scope + "有可解析薪资的岗位明细，暂时不能判断哪个岗位薪资最高。", "job detail table");
        }
        Map<String, Object> top = records.get(0);
        String scope = city == null ? "当前数据里" : city;
        String answer = scope + "薪资最高的岗位是 " + value(top, "jobTitle")
                + "，公司是 " + value(top, "companyName")
                + "，薪资为 " + value(top, "salaryText")
                + "，平均薪资约 " + value(top, "salaryAvg")
                + " 元/月，上限约 " + value(top, "salaryMax")
                + " 元/月。建议点开岗位明细继续看经验、学历和技能要求。";
        return new AgentAnswer(answer, true, records, "top salary job detail table");
    }

    private AgentAnswer topJobCountAnswer(AgentChatRequest request) {
        String city = extractCity(request.question());
        List<Map<String, Object>> rows = analysisService.topJobTitlesByCity(city, 5);
        if (rows.isEmpty()) {
            String scope = city == null ? "当前数据" : city;
            return unavailable("我没有找到" + scope + "可统计的岗位标题数据，暂时不能判断哪个岗位最多。", "job title ranking table");
        }
        Map<String, Object> top = rows.get(0);
        String scope = city == null ? "当前数据里" : city;
        String answer = scope + "相关岗位最多的是 " + value(top, "jobTitle")
                + "，共有 " + value(top, "jobCount")
                + " 条记录；样例公司如 " + sampleCompanies(top)
                + "。建议继续点开岗位明细看这些岗位的薪资、学历和技能要求。";
        return new AgentAnswer(answer, true, rows, "job title ranking table");
    }

    private AgentAnswer compareCityAnswer() {
        List<Map<String, Object>> rows = analysisService.compare(new CompareRequest("city", List.of("北京", "深圳")));
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到北京和深圳的可比数据，暂时不能给出城市对比结论。", "city comparison bar chart");
        }
        String answer = "北京和深圳的对比结果是：" + compareSummary(rows)
                + "。粗看可以先比较岗位数，再结合平均薪资判断哪个城市更适合投递。";
        return new AgentAnswer(answer, true, rows, "city comparison bar chart");
    }

    private AgentAnswer compareCategoryAnswer() {
        List<Map<String, Object>> categories = analysisService.categories();
        if (categories.size() < 2) {
            return unavailable("现在可用的岗位类别太少，还不足以做横向对比。", "category comparison chart");
        }
        List<String> items = categories.stream()
                .limit(2)
                .map(row -> String.valueOf(row.get("jobCategory")))
                .toList();
        List<Map<String, Object>> rows = analysisService.compare(new CompareRequest("jobCategory", items));
        if (rows.isEmpty()) {
            return unavailable("我没有拿到这些岗位类别的对比指标，暂时不能下结论。", "category comparison chart");
        }
        String answer = "岗位类别对比结果是：" + compareSummary(rows)
                + "。你可以继续看平均薪资、AI 相关岗位数和应届友好岗位数。";
        return new AgentAnswer(answer, true, rows, "category comparison chart");
    }

    private AgentAnswer skillCooccurrenceAnswer() {
        List<Map<String, Object>> rows = analysisService.skillCooccurrence(10);
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到技能共现数据，暂时不能判断哪些技能经常一起出现。", "skill co-occurrence network");
        }
        List<String> pairs = rows.stream()
                .limit(5)
                .map(row -> value(row, "skillA") + "+" + value(row, "skillB") + "=" + value(row, "pairCount"))
                .toList();
        String answer = "当前比较常一起出现的技能组合有：" + String.join("、", pairs)
                + "。这些组合可以作为简历技能包或学习路线的参考。";
        return new AgentAnswer(answer, true, rows, "skill co-occurrence network");
    }

    private AgentAnswer cityAnswer() {
        List<Map<String, Object>> rows = analysisService.cities(5);
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到城市维度指标，暂时不能判断哪个城市机会更多。", "city bar chart");
        }
        Map<String, Object> top = rows.get(0);
        String answer = "从当前数据看，岗位机会最多的城市是 "
                + value(top, "city") + "，岗位数 " + value(top, "jobCount")
                + "，平均薪资约 " + value(top, "salaryAvgMean") + " 元/月。建议别只看岗位数，也一起看薪资和个人城市偏好。";
        return new AgentAnswer(answer, true, rows, "city jobCount and salaryAvgMean bar chart");
    }

    private AgentAnswer skillAnswer(AgentChatRequest request) {
        List<Map<String, Object>> rows = analysisService.skills(10);
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到技能词频数据，暂时不能判断热门技能。", "skill ranking bar chart");
        }
        List<String> topSkills = rows.stream()
                .limit(5)
                .map(row -> value(row, "skill") + "=" + value(row, "skillCount"))
                .toList();
        String normalized = request.question().toLowerCase(Locale.ROOT);
        String answer;
        if (containsAny(normalized, "大模型", "llm", "aigc", "rag", "学什么", "学习", "准备", "补什么", "简历")) {
            answer = "如果目标是大模型方向，我会先把技能优先级排清楚："
                    + String.join("、", topSkills)
                    + "。这意味着别平均用力，先把 Python 做成可展示项目，再按方向补 C++/Java 的工程能力，"
                    + "同时保留 MySQL/SQL 这类数据处理基础。";
        } else {
            answer = "技能热度前几位是：" + String.join("、", topSkills)
                    + "。Python 处在最前面，可以作为简历和项目的主线技能；后面的工程语言和数据库技能，适合按目标岗位再补强。";
        }
        return new AgentAnswer(answer, true, rows, "skill frequency horizontal bar chart");
    }

    private AgentAnswer salaryDistributionAnswer() {
        List<Map<String, Object>> rows = analysisService.salaryDistribution();
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到薪资分布指标，暂时不能判断各薪资段占比。", "salary distribution bar chart");
        }
        List<String> buckets = rows.stream()
                .limit(6)
                .map(row -> value(row, "salaryBucket") + "岗位数" + value(row, "jobCount")
                        + "、应届友好" + value(row, "freshGraduateFriendlyCount"))
                .toList();
        String answer = "薪资分布大致是：" + String.join("；", buckets)
                + "。你可以重点看岗位数集中的薪资段，同时注意应届友好岗位主要分布在哪些区间。";
        return new AgentAnswer(answer, true, rows, "salary distribution stacked bar chart");
    }

    private AgentAnswer educationAnswer() {
        List<Map<String, Object>> rows = analysisService.education();
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到学历维度指标，暂时不能判断学历要求和薪资差异。", "education salary bar chart");
        }
        Map<String, Object> top = rows.get(0);
        String answer = "当前岗位数最多的学历要求是 "
                + value(top, "educationLevel") + "，岗位数 " + value(top, "jobCount")
                + "，平均薪资约 " + value(top, "salaryAvgMean") + " 元/月。可以继续对比本科、硕士和不限学历岗位的薪资差别。";
        return new AgentAnswer(answer, true, rows, "education distribution and salary combo chart");
    }

    private AgentAnswer experienceAnswer() {
        List<Map<String, Object>> rows = analysisService.experience();
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到经验维度指标，暂时不能判断不同经验段的岗位数量和薪资。", "experience salary bar chart");
        }
        Map<String, Object> top = rows.get(0);
        String answer = "当前岗位数最多的经验段是 "
                + value(top, "experienceBucket") + "，岗位数 " + value(top, "jobCount")
                + "，平均薪资约 " + value(top, "salaryAvgMean") + " 元/月。应届生可以重点看低经验和实习相关岗位。";
        return new AgentAnswer(answer, true, rows, "experience bucket bar and salary line chart");
    }

    private AgentAnswer categoryAnswer() {
        List<Map<String, Object>> rows = analysisService.categories();
        if (rows.isEmpty()) {
            return unavailable("我现在没有拿到岗位类别指标，暂时不能判断哪个方向机会更多。", "category comparison chart");
        }
        Map<String, Object> top = rows.get(0);
        String answer = "当前样本最多的岗位类别是 "
                + value(top, "jobCategory") + "，岗位数 " + value(top, "jobCount")
                + "。如果要选方向，建议再一起比较平均薪资、AI 相关数量和应届友好数量。";
        return new AgentAnswer(answer, true, rows, "category jobCount and salaryAvgMean comparison chart");
    }

    private AgentAnswer llmAnswer() {
        Map<String, Object> overview = analysisService.overview();
        boolean available = !overview.isEmpty();
        String answer = available
                ? "当前 LLM/AIGC 相关岗位有 " + value(overview, "llmRelatedCount")
                + " 条，AI 相关岗位 " + value(overview, "aiRelatedCount")
                + " 条。现在可以先看规模概览；如果要更细地分析大模型岗位薪资和城市分布，还需要后续扩展专项指标。"
                : "我现在没有拿到 LLM/AIGC 概览指标，暂时不能判断大模型岗位规模。";
        return new AgentAnswer(answer, available, List.of(overview), "LLM overview KPI card");
    }

    private String detectIntent(String question) {
        String normalized = question.toLowerCase(Locale.ROOT);
        if (isClearlyGeneralQuestion(question)) {
            return "general_chat";
        }
        if (containsAny(normalized, "你好", "您好", "hello", "hi", "哈喽", "嗨", "在吗", "早上好", "下午好", "晚上好")) {
            return "small_talk";
        }
        if (isAgentIdentityQuestion(normalized)
                || containsAny(normalized, "你能做什么", "能做什么", "怎么用", "怎么玩", "帮助", "help", "使用说明")) {
            return "agent_help";
        }
        if (containsAny(normalized, "当前数据", "关键结论", "总结", "总览", "概览", "整体", "样本")) {
            return "overview";
        }
        if (containsAny(normalized, "数据质量", "质量", "缺失", "重复", "解析成功率")) {
            return "data_quality";
        }
        if (containsAny(normalized, "岗位明细", "明细", "岗位列表", "搜索岗位", "查岗位")) {
            return "job_detail_search";
        }
        if (isTopJobCountQuestion(question)) {
            return "job_detail_search";
        }
        if (isTopSalaryJobQuestion(question)) {
            return "job_detail_search";
        }
        if (containsAny(normalized, "技能共现", "共现", "技能组合", "组合技能")) {
            return "skill_cooccurrence";
        }
        if (containsAny(normalized, "城市对比", "北京和深圳", "北京 vs 深圳", "北京vs深圳")) {
            return "compare_city";
        }
        if (containsAny(normalized, "类别对比", "岗位类别对比", "方向对比")) {
            return "compare_category";
        }
        if (containsAny(normalized, "城市", "地区", "哪里", "地域")) {
            return "city_opportunity";
        }
        if (containsAny(normalized, "技能", "关键词", "技术栈", "学什么", "学习路线", "简历", "准备什么",
                "补什么", "能力", "python", "java", "sql", "spark", "hadoop")) {
            return "skill_ranking";
        }
        if (containsAny(normalized, "薪资分布", "薪资区间", "薪资段", "工资分布", "工资区间", "薪资图", "薪资")) {
            return "salary_distribution";
        }
        if (containsAny(normalized, "学历", "本科", "硕士", "博士")) {
            return "education_salary";
        }
        if (containsAny(normalized, "经验", "应届", "实习", "几年")) {
            return "experience_salary";
        }
        if (containsAny(normalized, "岗位类别", "类别", "对比", "方向")) {
            return "category_comparison";
        }
        if (containsAny(normalized, "大模型", "llm", "aigc", "rag")) {
            return "llm_overview";
        }
        return "general_chat";
    }

    private ChartTarget chartTargetForIntent(String intent, AgentChatRequest request, AgentAnswer answer) {
        return switch (intent) {
            case "small_talk", "agent_help" -> target("/dashboard", null, "查看岗位总览");
            case "data_quality" -> target("/quality", null, "查看数据质量");
            case "job_detail_search" -> target("/jobs", null, "查看岗位明细", jobDetailFilters(request, answer));
            case "compare_city" -> target("/compare", null, "查看城市对比",
                    Map.of("dimension", "city", "items", List.of("北京", "深圳")));
            case "compare_category" -> target("/compare", null, "查看岗位类别对比",
                    compareFilters(answer, "jobCategory"));
            case "skill_cooccurrence" -> target("/analysis", "skills", "查看技能共现",
                    Map.of("mode", "cooccurrence"));
            case "city_opportunity" -> target("/analysis", "city", "查看城市分析");
            case "skill_ranking" -> target("/analysis", "skills", "查看技能画像", skillFilters(answer));
            case "salary_distribution" -> target("/analysis", "salary", "查看薪资分布");
            case "education_salary", "experience_salary" -> target("/analysis", "education", "查看学历经验分析");
            case "category_comparison" -> target("/compare", null, "查看岗位类别对比",
                    compareFilters(answer, "jobCategory"));
            case "llm_overview" -> target("/dashboard", null, "查看大模型概览",
                    Map.of("llmRelated", true));
            default -> target("/dashboard", null, "查看总览");
        };
    }

    private boolean showRecommendation(String intent) {
        return !containsAny(intent, "small_talk", "agent_help", "general_chat", "overview");
    }

    private boolean shouldTryLlm(String intent) {
        return !containsAny(intent, "small_talk", "agent_help", "general_chat");
    }

    private boolean hasUsefulText(String value) {
        return value != null && !value.isBlank() && !"null".equalsIgnoreCase(value.trim());
    }

    private ChartTarget target(String route, String tab, String label) {
        return target(route, tab, label, null);
    }

    private ChartTarget target(String route, String tab, String label, Map<String, Object> filters) {
        return new ChartTarget(route, tab, label, filters == null || filters.isEmpty() ? null : filters);
    }

    private Map<String, Object> jobDetailFilters(AgentChatRequest request, AgentAnswer answer) {
        Map<String, Object> filters = new LinkedHashMap<>();
        if (request.filters() != null) {
            filters.putAll(request.filters());
        }
        String keyword = stringFilter(request.filters(), "keyword");
        if (keyword == null || keyword.isBlank()) {
            keyword = metricKeywordForJobQuestion(request.question(), answer);
        }
        if (keyword == null || keyword.isBlank()) {
            keyword = guessKeyword(request.question());
        }
        if (keyword != null && !keyword.isBlank()) {
            filters.putIfAbsent("keyword", keyword);
        }
        String city = extractCity(request.question());
        if (city != null && !city.isBlank()) {
            filters.putIfAbsent("city", city);
        }
        return filters;
    }

    private String metricKeywordForJobQuestion(String question, AgentAnswer answer) {
        if (!isTopSalaryJobQuestion(question) && !isTopJobCountQuestion(question)) {
            return null;
        }
        Object title = firstMetricValue(answer, "jobTitle");
        return title == null || title.toString().isBlank() ? null : title.toString();
    }

    private Map<String, Object> skillFilters(AgentAnswer answer) {
        Object skill = firstMetricValue(answer, "skill");
        if (skill == null) {
            return null;
        }
        return Map.of("skill", skill);
    }

    private Map<String, Object> compareFilters(AgentAnswer answer, String dimension) {
        List<String> items = answer.citedMetrics().stream()
                .map(row -> row.get("item"))
                .filter(value -> value != null && !value.toString().isBlank())
                .map(Object::toString)
                .toList();
        if (items.isEmpty()) {
            return Map.of("dimension", dimension);
        }
        return Map.of("dimension", dimension, "items", items);
    }

    private Object firstMetricValue(AgentAnswer answer, String key) {
        if (answer.citedMetrics().isEmpty()) {
            return null;
        }
        return answer.citedMetrics().get(0).get(key);
    }

    private boolean containsAny(String text, String... keywords) {
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private Long createSession(Long userId, String title, String intent) {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.createAgentSession(userId, title, intent);
        }
        AgentSessionRecord session = new AgentSessionRecord();
        session.setUserId(userId);
        session.setTitle(title);
        session.setIntentSummary(intent);
        agentMapper.insertSession(session);
        return session.getSessionId();
    }

    private void ensureSessionBelongsToUser(Long sessionId, Long userId) {
        if (mockDataStore.mockEnabled()) {
            if (!mockDataStore.agentSessionBelongsToUser(sessionId, userId)) {
                throw new BusinessException(403, "agent session not found", HttpStatus.FORBIDDEN);
            }
            return;
        }
        try {
            if (agentMapper.countSessionByUser(sessionId, userId) > 0) {
                return;
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            if (mockDataStore.agentSessionBelongsToUser(sessionId, userId)) {
                return;
            }
        }
        throw new BusinessException(403, "agent session not found", HttpStatus.FORBIDDEN);
    }

    private void touchSession(Long sessionId, Long userId, String intent) {
        if (mockDataStore.mockEnabled()) {
            mockDataStore.touchAgentSession(sessionId, intent);
            return;
        }
        agentMapper.touchSession(sessionId, userId, intent);
    }

    private void saveMessage(Long sessionId, Long userId, String role, String content,
                             String intent, Boolean dataAvailable, List<Map<String, Object>> metrics) {
        AgentMessageRecord message = new AgentMessageRecord();
        message.setSessionId(sessionId);
        message.setUserId(userId);
        message.setRole(role);
        message.setContent(content);
        message.setIntent(intent);
        message.setDataAvailable(dataAvailable);
        message.setMetricsJson(toJson(metrics));
        if (mockDataStore.mockEnabled()) {
            mockDataStore.addAgentMessage(message);
            return;
        }
        agentMapper.insertMessage(message);
    }

    private AgentAnswer unavailable(String answer, String chartSuggestion) {
        return new AgentAnswer(answer, false, List.of(), chartSuggestion);
    }

    private String value(Map<String, Object> row, String key) {
        Object value = row.get(key);
        return value == null ? "-" : value.toString();
    }

    private String sampleCompanies(Map<String, Object> row) {
        String companies = value(row, "sampleCompanies");
        if (companies.isBlank() || "-".equals(companies)) {
            return "若干公司";
        }
        List<String> samples = new ArrayList<>();
        for (String company : companies.split("、")) {
            String trimmed = company.trim();
            if (!trimmed.isBlank() && !samples.contains(trimmed)) {
                samples.add(trimmed);
            }
            if (samples.size() >= 3) {
                break;
            }
        }
        return samples.isEmpty() ? "若干公司" : String.join("、", samples);
    }

    private String stringFilter(Map<String, Object> filters, String key) {
        if (filters == null || filters.get(key) == null) {
            return null;
        }
        return String.valueOf(filters.get(key));
    }

    private String guessKeyword(String question) {
        String normalized = question
                .replace("岗位明细", "")
                .replace("岗位列表", "")
                .replace("搜索岗位", "")
                .replace("查岗位", "")
                .replace("有哪些", "")
                .replace("？", "")
                .replace("?", "")
                .trim();
        return normalized.length() > 20 ? null : normalized;
    }

    private boolean isTopSalaryJobQuestion(String question) {
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        boolean asksHighest = containsAny(normalized, "薪资最高", "工资最高", "最高薪资", "最高工资", "薪水最高")
                || (containsAny(normalized, "最高", "最多", "最高的") && containsAny(normalized, "薪资", "工资", "薪水"));
        boolean asksJob = containsAny(normalized, "岗位", "职位", "工作", "岗");
        return asksHighest && asksJob;
    }

    private boolean isTopJobCountQuestion(String question) {
        String normalized = question == null ? "" : question.toLowerCase(Locale.ROOT);
        boolean asksMost = containsAny(normalized, "岗位最多", "职位最多", "哪个岗位最多", "哪个职位最多",
                "最多的岗位", "最多的职位")
                || (containsAny(normalized, "最多", "最多的", "数量最多", "出现最多")
                && containsAny(normalized, "岗位", "职位", "工作", "岗"));
        boolean asksSalary = containsAny(normalized, "薪资", "工资", "薪水");
        return asksMost && !asksSalary;
    }

    private boolean isAgentIdentityQuestion(String normalized) {
        return containsAny(normalized, "你是谁", "你是什么", "你的身份", "你身份", "身份是什么", "你叫什么",
                "你是哪个模型", "你是什么模型", "你的模型", "用的什么模型", "底层模型", "model are you");
    }

    private String extractCity(String question) {
        String normalized = question == null ? "" : question;
        String[] cities = {"北京", "上海", "深圳", "广州", "杭州", "成都", "南京", "武汉", "西安", "苏州",
                "天津", "重庆", "长沙", "郑州", "合肥", "厦门", "青岛", "大连", "宁波", "无锡", "东莞"};
        for (String city : cities) {
            if (normalized.contains(city)) {
                return city;
            }
        }
        return null;
    }

    private String guessTopSalaryKeyword(String question, String city) {
        String normalized = question == null ? "" : question;
        if (city != null) {
            normalized = normalized.replace(city, "");
        }
        normalized = normalized
                .replace("哪个岗位的薪资最高", "")
                .replace("哪个职位的薪资最高", "")
                .replace("哪个岗位工资最高", "")
                .replace("薪资最高", "")
                .replace("工资最高", "")
                .replace("最高", "")
                .replace("岗位", "")
                .replace("职位", "")
                .replace("？", "")
                .replace("?", "")
                .trim();
        return normalized.isBlank() || normalized.length() > 12 ? null : normalized;
    }

    private String compareSummary(List<Map<String, Object>> rows) {
        return rows.stream()
                .map(row -> value(row, "item") + "岗位数" + value(row, "jobCount")
                        + "、平均薪资" + value(row, "salaryAvgMean"))
                .toList()
                .toString();
    }

    private String title(String question) {
        if (question.length() <= 30) {
            return question;
        }
        return question.substring(0, 30);
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return null;
        }
    }

    private record AgentAnswer(String answer, boolean dataAvailable,
                               List<Map<String, Object>> citedMetrics, String chartSuggestion) {
        private AgentAnswer {
            citedMetrics = citedMetrics == null ? new ArrayList<>() : citedMetrics;
        }
    }
}
