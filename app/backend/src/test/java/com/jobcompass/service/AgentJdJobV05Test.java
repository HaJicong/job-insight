package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.PageResult;
import com.jobcompass.common.Rows;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.AuthUser;
import com.jobcompass.security.RateLimiter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AgentJdJobV05Test {

    @Mock
    private IndexService index;
    @Mock
    private LlmGateway llm;
    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private JdbcTemplate reader;
    @Mock
    private NamedParameterJdbcTemplate named;

    private static AppProps testProps() {
        return new AppProps("0.5.0", "127.0.0.1", 3306, "", "", "secret", "internal", "admin",
                false, 30, "prompts", "nonexistent.jsonl", "", "", "", 20, 20000);
    }

    private static Snapshot buildSnapshot(List<Snapshot.Job> jobs, Map<String, long[]> salaries) {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK0001", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK0002", "MySQL", "tool", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK0003", "Java", "language", "lang", "编程语言", "none", 3, "active"),
                new SkillDict.Skill("SK0004", "Redis", "tool", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK0005", "Docker", "tool", "devops", "云原生与运维", "none", 2, "active"),
                new SkillDict.Skill("SK0006", "Spring Boot", "framework", "backend", "后端框架与中间件", "none", 3, "active")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());
        List<Map.Entry<String, String>> terms = new ArrayList<>(dict.terms().entrySet());
        terms.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> -e.getKey().length()).thenComparing(Map.Entry::getKey));

        Map<String, Snapshot.Market> market = Map.of(
                "SK0001", new Snapshot.Market("SK0001", 0.55, 0.80, 0.12, 22000.0, 500, List.of()),
                "SK0002", new Snapshot.Market("SK0002", 0.48, 0.75, 0.05, 19000.0, 420, List.of()),
                "SK0003", new Snapshot.Market("SK0003", 0.52, 0.85, 0.10, 21000.0, 480, List.of()),
                "SK0004", new Snapshot.Market("SK0004", 0.35, 0.65, 0.15, 24000.0, 310, List.of()),
                "SK0005", new Snapshot.Market("SK0005", 0.30, 0.50, 0.14, 23000.0, 260, List.of()),
                "SK0006", new Snapshot.Market("SK0006", 0.40, 0.78, 0.08, 20000.0, 350, List.of())
        );

        Map<String, Snapshot.Job> byId = new LinkedHashMap<>();
        Map<String, List<Snapshot.Job>> bySkill = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            byId.put(j.jobId(), j);
            for (String sid : j.lv().keySet()) {
                bySkill.computeIfAbsent(sid, k -> new ArrayList<>()).add(j);
            }
        }

        Map<String, String> categoryCn = new LinkedHashMap<>();
        categoryCn.put("backend_dev", "后端/服务端");
        categoryCn.put("data_bigdata", "数据/大数据");
        categoryCn.put("ai_algorithm", "AI 算法/机器学习");

        Map<String, Integer> eduRank = new LinkedHashMap<>();
        eduRank.put("不限", 0);
        eduRank.put("大专", 1);
        eduRank.put("本科", 2);
        eduRank.put("硕士", 3);
        eduRank.put("博士", 4);

        Snapshot.Batch batch = new Snapshot.Batch(1L, "b-v05", "2026-05-01", LocalDateTime.now(), "demo");
        return new Snapshot(true, LocalDateTime.now(), batch, dict, terms, Map.of(), market, Map.of(),
                jobs, byId, bySkill, salaries, categoryCn, eduRank);
    }

    private static Map<String, Object> jdRecord(long id, String hash, String method, String category,
                                                String resultJson, int cached, int elapsedMs) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", id);
        r.put("text_hash", hash);
        r.put("method", method);
        r.put("category", category);
        r.put("result_json", resultJson);
        r.put("cached", cached);
        r.put("elapsed_ms", elapsedMs);
        r.put("created_at", LocalDateTime.of(2026, 5, 1, 10, (int) (id % 60)));
        return r;
    }

    private static String extractionJson(String category, List<Map<String, Object>> skills) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("category", category);
        m.put("skills", skills);
        return Rows.toJson(m);
    }

    private static Map<String, Object> rawSkill(String skillId, String name, String level) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("skillId", skillId);
        m.put("name", name);
        m.put("raw", name);
        m.put("level", level);
        m.put("known", skillId != null);
        return m;
    }

    // ================================================================ 1. S5 AgentService personalInsight

    @Test
    @SuppressWarnings("unchecked")
    void agentPersonalInsightComputesCityEligibleJobsAndTopGapUnlock() {
        List<Snapshot.Job> jobs = List.of(
                // Beijing (fresh=true): BJ1 eligible, BJ2 & BJ3 unlock by Docker, BJ4 blocked by eduRank=3
                new Snapshot.Job("BJ1", "Java 后端", "A", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", Map.of("SK0003", 1.0, "SK0002", 1.0), 2.0),
                new Snapshot.Job("BJ2", "云原生后端", "B", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-02", Map.of("SK0003", 1.0, "SK0005", 1.0), 2.0),
                new Snapshot.Job("BJ3", "数据库运维", "C", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-03", Map.of("SK0002", 1.0, "SK0005", 1.0), 2.0),
                new Snapshot.Job("BJ4", "硕士架构岗", "D", "backend_dev", "北京", "北京", "一线",
                        3, "硕士", 0, true, 25000L, 35000L, 30000L, "2026-05-04", Map.of("SK0003", 1.0, "SK0002", 1.0), 2.0),
                // Beijing (fresh=false): must be excluded by baseFilter fresh=true
                new Snapshot.Job("BJ5", "资深后端", "E", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 5, false, 30000L, 40000L, 35000L, "2026-05-05", Map.of("SK0003", 1.0), 1.0),
                // Shanghai (fresh=true): SH1 & SH3 eligible, SH2 unlocks by Redis
                new Snapshot.Job("SH1", "后端开发", "F", "backend_dev", "上海", "上海", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("SH2", "缓存开发", "G", "backend_dev", "上海", "上海", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-02", Map.of("SK0003", 1.0, "SK0004", 1.0), 2.0),
                new Snapshot.Job("SH3", "Java 研发", "H", "backend_dev", "上海", "上海", "一线",
                        2, "本科", 0, true, 20000L, 26000L, 23000L, "2026-05-03", Map.of("SK0003", 1.0, "SK0002", 1.0), 2.0)
        );
        Snapshot snap = buildSnapshot(jobs, Map.of());

        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 11L))
                .thenReturn(List.of(
                        Map.of("skill_id", "SK0003", "level", "proficient"),
                        Map.of("skill_id", "SK0002", "level", "familiar")
                ));
        when(jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, 11L))
                .thenReturn(List.of("本科"));

        AgentService svc = new AgentService(jdbc, reader, llm, testProps(), new RateLimiter(), index);
        Map<String, Object> dd = Map.of(
                "dim", "city",
                "column", "城市",
                "columnIndex", 0,
                "baseFilter", Map.of("fresh", true)
        );
        List<List<Object>> rows = List.of(List.of("北京", 4L), List.of("上海", 3L));

        Map<String, Object> insight = svc.personalInsight(11L, dd, rows, snap);
        assertNotNull(insight);
        assertEquals(true, insight.get("hasProfile"));
        assertEquals(2, insight.get("ownedCount"));
        assertEquals("本科", insight.get("educationLevel"));
        assertEquals(0.6, (Double) insight.get("theta"), 1e-6);
        assertEquals("city", insight.get("dim"));

        List<Map<String, Object>> items = (List<Map<String, Object>>) insight.get("items");
        assertEquals(2, items.size());

        Map<String, Object> bj = items.get(0);
        assertEquals("北京", bj.get("label"));
        assertEquals(4, bj.get("totalJobs"));
        assertEquals(1, bj.get("eligibleJobs"));
        assertEquals(0.25, (Double) bj.get("eligibleRatio"), 1e-6);
        assertEquals("Docker", bj.get("topGapSkill"));
        assertEquals(2, bj.get("topGapUnlock"));

        Map<String, Object> sh = items.get(1);
        assertEquals("上海", sh.get("label"));
        assertEquals(3, sh.get("totalJobs"));
        assertEquals(2, sh.get("eligibleJobs"));
        assertEquals(0.6667, (Double) sh.get("eligibleRatio"), 1e-4);
        assertEquals("Redis", sh.get("topGapSkill"));
        assertEquals(1, sh.get("topGapUnlock"));

        // Top-1 group is Shanghai (2 eligible > 1), so summary highlights Shanghai + Redis +1
        String summary = String.valueOf(insight.get("summary"));
        assertTrue(summary.contains("上海"), summary);
        assertTrue(summary.contains("Redis"), summary);
        assertTrue(summary.contains("+1"), summary);
    }

    @Test
    @SuppressWarnings("unchecked")
    void agentPersonalInsightResolvesCategoryChineseNameAndTier() {
        List<Snapshot.Job> jobs = List.of(
                new Snapshot.Job("J1", "后端1", "A", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 20000L, 24000L, 22000L, "2026-05-01", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("J2", "后端2", "B", "backend_dev", "杭州", "浙江", "新一线",
                        2, "本科", 0, true, 20000L, 24000L, 22000L, "2026-05-01", Map.of("SK0003", 1.0, "SK0006", 1.0), 2.0),
                new Snapshot.Job("J3", "数据1", "C", "data_bigdata", "北京", "北京", "一线",
                        2, "本科", 0, true, 20000L, 24000L, 22000L, "2026-05-01", Map.of("SK0001", 1.0, "SK0002", 1.0), 2.0)
        );
        Snapshot snap = buildSnapshot(jobs, Map.of());

        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 12L))
                .thenReturn(List.of(Map.of("skill_id", "SK0003", "level", "proficient")));
        when(jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, 12L))
                .thenReturn(List.of("本科"));

        AgentService svc = new AgentService(jdbc, reader, llm, testProps(), new RateLimiter(), index);

        // Category dim with Chinese category_cn values
        Map<String, Object> catDd = Map.of("dim", "category", "column", "岗位类别", "columnIndex", 0, "baseFilter", Map.of());
        Map<String, Object> catInsight = svc.personalInsight(12L, catDd,
                List.of(List.of("后端/服务端", 2L), List.of("数据/大数据", 1L)), snap);
        assertNotNull(catInsight);
        List<Map<String, Object>> catItems = (List<Map<String, Object>>) catInsight.get("items");
        assertEquals(2, catItems.size());
        assertEquals("后端/服务端", catItems.get(0).get("label"));
        assertEquals(2, catItems.get(0).get("totalJobs"));
        assertEquals(1, catItems.get(0).get("eligibleJobs"));
        assertEquals("Spring Boot", catItems.get(0).get("topGapSkill"));
        assertEquals(1, catItems.get(0).get("topGapUnlock"));
        assertEquals("数据/大数据", catItems.get(1).get("label"));
        assertEquals(1, catItems.get(1).get("totalJobs"));
        assertEquals(0, catItems.get(1).get("eligibleJobs"));

        // Tier dim
        Map<String, Object> tierDd = Map.of("dim", "tier", "column", "城市档", "columnIndex", 0, "baseFilter", Map.of());
        Map<String, Object> tierInsight = svc.personalInsight(12L, tierDd,
                List.of(List.of("一线", 2L), List.of("新一线", 1L)), snap);
        assertNotNull(tierInsight);
        List<Map<String, Object>> tierItems = (List<Map<String, Object>>) tierInsight.get("items");
        assertEquals(2, tierItems.get(0).get("totalJobs"));
        assertEquals(1, tierItems.get(0).get("eligibleJobs"));
        assertEquals(1, tierItems.get(1).get("totalJobs"));
        assertEquals(0, tierItems.get(1).get("eligibleJobs"));
        assertEquals("Spring Boot", tierItems.get(1).get("topGapSkill"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void agentPersonalInsightSkillDimMarksOwnedAndMissing() {
        List<Snapshot.Job> jobs = List.of(
                new Snapshot.Job("J1", "后端", "A", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 20000L, 24000L, 22000L, "2026-05-01", Map.of("SK0003", 1.0), 1.0)
        );
        Snapshot snap = buildSnapshot(jobs, Map.of());

        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 13L))
                .thenReturn(List.of(
                        Map.of("skill_id", "SK0003", "level", "proficient"),
                        Map.of("skill_id", "SK0002", "level", "familiar")
                ));
        when(jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, 13L))
                .thenReturn(List.of("本科"));

        AgentService svc = new AgentService(jdbc, reader, llm, testProps(), new RateLimiter(), index);
        Map<String, Object> dd = Map.of("dim", "skill", "column", "技能", "columnIndex", 0, "baseFilter", Map.of());
        List<List<Object>> rows = List.of(
                List.of("Java", 120L),
                List.of("Docker", 95L),
                List.of("MySQL", 80L),
                List.of("Redis", 60L)
        );

        Map<String, Object> insight = svc.personalInsight(13L, dd, rows, snap);
        assertNotNull(insight);
        assertEquals(true, insight.get("hasProfile"));
        assertEquals("skill", insight.get("dim"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) insight.get("items");
        assertEquals(4, items.size());

        assertEquals("Java", items.get(0).get("label"));
        assertEquals("SK0003", items.get(0).get("skillId"));
        assertEquals(true, items.get(0).get("owned"));
        assertEquals("proficient", items.get(0).get("userLevel"));

        assertEquals("Docker", items.get(1).get("label"));
        assertEquals("SK0005", items.get(1).get("skillId"));
        assertEquals(false, items.get(1).get("owned"));
        assertNull(items.get(1).get("userLevel"));

        assertEquals("MySQL", items.get(2).get("label"));
        assertEquals(true, items.get(2).get("owned"));
        assertEquals("familiar", items.get(2).get("userLevel"));

        assertEquals("Redis", items.get(3).get("label"));
        assertEquals(false, items.get(3).get("owned"));

        String summary = String.valueOf(insight.get("summary"));
        assertTrue(summary.contains("已掌握 2 项"), summary);
        assertTrue(summary.contains("Java"), summary);
        assertTrue(summary.contains("Docker"), summary);
    }

    @Test
    @SuppressWarnings("unchecked")
    void agentPersonalInsightHandlesEmptyProfileUnsupportedDimAndMessagesLatestOnly() {
        List<Snapshot.Job> jobs = List.of(
                new Snapshot.Job("J1", "后端", "A", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 20000L, 24000L, 22000L, "2026-05-01", Map.of("SK0003", 1.0), 1.0)
        );
        Snapshot snap = buildSnapshot(jobs, Map.of());
        AgentService svc = new AgentService(jdbc, reader, llm, testProps(), new RateLimiter(), index);

        // 1. Unsupported dim returns null without hitting DB
        Map<String, Object> unsupported = Map.of("dim", "industry", "column", "行业", "columnIndex", 0, "baseFilter", Map.of());
        assertNull(svc.personalInsight(14L, unsupported, List.of(List.of("互联网", 10L)), snap));
        // 1b. Industry baseFilter returns null cleanly without hitting DB (Snapshot.Job lacks industry_l1)
        Map<String, Object> industryFiltered = Map.of(
                "dim", "city",
                "column", "城市",
                "columnIndex", 0,
                "baseFilter", Map.of("industry", "互联网"));
        assertNull(svc.personalInsight(14L, industryFiltered, List.of(List.of("北京", 10L)), snap));
        verifyNoInteractions(jdbc);

        // 2. Empty profile returns hasProfile=false prompt
        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 14L))
                .thenReturn(List.of());
        Map<String, Object> cityDd = Map.of("dim", "city", "column", "城市", "columnIndex", 0, "baseFilter", Map.of());
        Map<String, Object> emptyRes = svc.personalInsight(14L, cityDd, List.of(List.of("北京", 1L)), snap);
        assertNotNull(emptyRes);
        assertEquals(false, emptyRes.get("hasProfile"));
        assertTrue(String.valueOf(emptyRes.get("summary")).contains("建立个人技能档案"));

        // 3. messages() computes personalInsight ONLY for the latest non-reject assistant message
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM agent_chat_session WHERE id = ? AND user_id = ?", Integer.class, 99L, 14L))
                .thenReturn(1);
        Map<String, Object> oldAsst = new LinkedHashMap<>();
        oldAsst.put("id", 1L);
        oldAsst.put("role", "assistant");
        oldAsst.put("content", "旧回答");
        oldAsst.put("sql_text", "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job GROUP BY city LIMIT 5");
        oldAsst.put("chart_spec", "{\"type\":\"bar\"}");
        oldAsst.put("columns_json", "[\"城市\",\"岗位数\"]");
        oldAsst.put("rows_json", "[[\"北京\",1]]");
        oldAsst.put("route_level", "slot");
        oldAsst.put("reject_reason", null);
        oldAsst.put("elapsed_ms", 10);
        oldAsst.put("created_at", LocalDateTime.now());

        Map<String, Object> latestOkAsst = new LinkedHashMap<>(oldAsst);
        latestOkAsst.put("id", 2L);
        latestOkAsst.put("content", "最新有效回答");

        Map<String, Object> trailingReject = new LinkedHashMap<>(oldAsst);
        trailingReject.put("id", 3L);
        trailingReject.put("content", "拒答");
        trailingReject.put("sql_text", null);
        trailingReject.put("columns_json", null);
        trailingReject.put("rows_json", null);
        trailingReject.put("route_level", "reject");
        trailingReject.put("reject_reason", "无法理解");

        when(jdbc.queryForList("SELECT * FROM agent_chat_message WHERE session_id = ? ORDER BY id", 99L))
                .thenReturn(List.of(oldAsst, latestOkAsst, trailingReject));

        List<Map<String, Object>> msgs = svc.messages(14L, 99L);
        assertEquals(3, msgs.size());
        assertNull(msgs.get(0).get("personalInsight"), "older assistant message must stay null");
        assertNotNull(msgs.get(1).get("personalInsight"), "latest non-reject assistant message gets personalInsight");
        assertEquals(false, ((Map<String, Object>) msgs.get(1).get("personalInsight")).get("hasProfile"));
        assertNull(msgs.get(2).get("personalInsight"), "trailing reject message must stay null");
    }

    // ================================================================ 2. S1 JdService.history

    @Test
    @SuppressWarnings("unchecked")
    void jdHistoryDeduplicatesByHashResolvesCachedBatchAndComputesLiveFit() {
        Snapshot snap = buildSnapshot(List.of(), Map.of());
        when(index.get()).thenReturn(snap);

        String jsonALatest = extractionJson("backend_dev", List.of(
                rawSkill("SK0003", "Java", "required"),
                rawSkill("SK0002", "MySQL", "required"),
                rawSkill("SK0005", "Docker", "preferred")
        ));
        String jsonAStale = extractionJson("backend_dev", List.of(
                rawSkill("SK0001", "Python", "required")
        ));
        String jsonB = extractionJson("data_bigdata", List.of(
                rawSkill("SK0001", "Python", "required"),
                rawSkill("SK0002", "MySQL", "required")
        ));
        String jsonC = extractionJson("backend_dev", List.of(
                rawSkill("SK0003", "Java", "required")
        ));

        when(jdbc.queryForList(
                "SELECT id, text_hash, method, category, result_json, cached, elapsed_ms, created_at "
                        + "FROM jd_parse_record WHERE user_id = ? ORDER BY id DESC LIMIT ?", 7L, 60))
                .thenReturn(List.of(
                        jdRecord(104L, "hashA", "llm", "backend_dev", null, 1, 12),
                        jdRecord(103L, "hashB", "rule", "data_bigdata", jsonB, 0, 35),
                        jdRecord(102L, "hashA", "llm", "backend_dev", jsonAStale, 0, 510), // duplicate hash -> must drop
                        jdRecord(101L, "hashC", "rule", "backend_dev", null, 1, 9)
                ));

        // Batch resolution returns two rows for hashA (latest first) + one for hashC
        when(named.queryForList(
                eq("SELECT text_hash, result_json FROM jd_parse_record WHERE text_hash IN (:hashes) AND result_json IS NOT NULL ORDER BY id DESC"),
                anyMap()))
                .thenReturn(List.of(
                        Map.of("text_hash", "hashA", "result_json", jsonALatest),
                        Map.of("text_hash", "hashA", "result_json", jsonAStale),
                        Map.of("text_hash", "hashC", "result_json", jsonC)
                ));

        // User's CURRENT skill profile: Java proficient + MySQL familiar
        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 7L))
                .thenReturn(List.of(
                        Map.of("skill_id", "SK0003", "level", "proficient"),
                        Map.of("skill_id", "SK0002", "level", "familiar")
                ));

        JdService svc = new JdService(index, llm, jdbc, named, testProps(), new RateLimiter());
        List<Map<String, Object>> hist = svc.history(new AuthUser(7L, "stu", "student"), null);

        // Verify batched query called exactly once with [hashA, hashC]
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Map> paramsCap = ArgumentCaptor.forClass(Map.class);
        verify(named, times(1)).queryForList(
                eq("SELECT text_hash, result_json FROM jd_parse_record WHERE text_hash IN (:hashes) AND result_json IS NOT NULL ORDER BY id DESC"),
                paramsCap.capture());
        Collection<String> queriedHashes = (Collection<String>) paramsCap.getValue().get("hashes");
        assertEquals(List.of("hashA", "hashC"), new ArrayList<>(queriedHashes));

        assertEquals(3, hist.size());
        assertEquals(List.of(104L, 103L, 101L), hist.stream().map(m -> (Long) m.get("id")).toList());

        // First item (id=104, cached=true, resolved from latest hashA JSON):
        // Fit: Java(1.0*1.0) + MySQL(1.0*0.7) + Docker(0.5*0.0) = 1.7 / 2.5 = 0.68 -> reach
        Map<String, Object> first = hist.get(0);
        assertEquals("backend_dev", first.get("category"));
        assertEquals("后端/服务端", first.get("categoryCn"));
        assertEquals("llm", first.get("method"));
        assertEquals(true, first.get("cached"));
        assertEquals(12, first.get("elapsedMs"));
        assertEquals(3, first.get("skillCount"));
        assertEquals(List.of("Java", "MySQL", "Docker"), first.get("topSkills"));
        assertFalse(first.containsKey("text"), "raw JD text must never be stored or returned");

        Map<String, Object> firstFit = (Map<String, Object>) first.get("fit");
        assertEquals(true, firstFit.get("hasProfile"));
        assertEquals(0.68, (Double) firstFit.get("matchScore"), 1e-6);
        assertEquals("reach", firstFit.get("verdict"));
        List<Map<String, Object>> firstSkills = (List<Map<String, Object>>) first.get("skills");
        assertEquals("proficient", firstSkills.get(0).get("userLevel"));
        assertEquals("familiar", firstSkills.get(1).get("userLevel"));
        assertNull(firstSkills.get(2).get("userLevel"));

        // Second item (id=103, cached=false)
        Map<String, Object> second = hist.get(1);
        assertEquals("data_bigdata", second.get("category"));
        assertEquals("数据/大数据", second.get("categoryCn"));
        assertEquals(false, second.get("cached"));
        assertEquals(2, second.get("skillCount"));

        // Third item (id=101, cached=true, only Java -> matchScore 1.0 -> strong)
        Map<String, Object> third = hist.get(2);
        Map<String, Object> thirdFit = (Map<String, Object>) third.get("fit");
        assertEquals(1.0, (Double) thirdFit.get("matchScore"), 1e-6);
        assertEquals("strong", thirdFit.get("verdict"));
    }

    @Test
    void jdHistoryEnforcesLimitClampAndSkipsBatchWhenUncached() {
        Snapshot snap = buildSnapshot(List.of(), Map.of());
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 8L))
                .thenReturn(List.of());

        String json = extractionJson("backend_dev", List.of(rawSkill("SK0003", "Java", "required")));
        List<Map<String, Object>> twentyFive = new ArrayList<>();
        for (int i = 25; i >= 1; i--) {
            twentyFive.add(jdRecord(i, "h_" + i, "rule", "backend_dev", json, 0, 15));
        }
        String histSql = "SELECT id, text_hash, method, category, result_json, cached, elapsed_ms, created_at "
                + "FROM jd_parse_record WHERE user_id = ? ORDER BY id DESC LIMIT ?";
        when(jdbc.queryForList(histSql, 8L, 60)).thenReturn(twentyFive);
        when(jdbc.queryForList(histSql, 8L, 100)).thenReturn(twentyFive);

        JdService svc = new JdService(index, llm, jdbc, named, testProps(), new RateLimiter());
        AuthUser u = new AuthUser(8L, "u8", "student");

        assertEquals(1, svc.history(u, 0).size(), "limit < 1 must clamp to 1");
        assertEquals(1, svc.history(u, -5).size(), "negative limit must clamp to 1");
        assertEquals(20, svc.history(u, 50).size(), "limit > 20 must clamp to 20");
        verifyNoInteractions(named);
    }

    @Test
    void jdHistorySkipsOrphanedAndMalformedRowsWithoutUnderReturning() {
        Snapshot snap = buildSnapshot(List.of(), Map.of());
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", 9L))
                .thenReturn(List.of(Map.of("skill_id", "SK0003", "level", "proficient")));

        String json1 = extractionJson("backend_dev", List.of(rawSkill("SK0003", "Java", "required")));
        String json2 = extractionJson("data_bigdata", List.of(rawSkill("SK0001", "Python", "required")));
        String json3 = extractionJson("backend_dev", List.of(rawSkill("SK0002", "MySQL", "required")));

        when(jdbc.queryForList(
                "SELECT id, text_hash, method, category, result_json, cached, elapsed_ms, created_at "
                        + "FROM jd_parse_record WHERE user_id = ? ORDER BY id DESC LIMIT ?", 9L, 60))
                .thenReturn(List.of(
                        jdRecord(205L, "hashOrphan", "llm", "backend_dev", null, 1, 8),
                        jdRecord(204L, "hashMalformed", "llm", "backend_dev", "{not-valid-json", 0, 12),
                        jdRecord(203L, "hashValid1", "rule", "backend_dev", json1, 0, 20),
                        jdRecord(202L, "hashValid2", "llm", "data_bigdata", null, 1, 10),
                        jdRecord(201L, "hashValid3", "rule", "backend_dev", json3, 0, 18)
                ));
        when(named.queryForList(
                eq("SELECT text_hash, result_json FROM jd_parse_record WHERE text_hash IN (:hashes) AND result_json IS NOT NULL ORDER BY id DESC"),
                anyMap()))
                .thenReturn(List.of(
                        // hashOrphan absent from DB, only hashValid2 resolves
                        Map.of("text_hash", "hashValid2", "result_json", json2)
                ));

        JdService svc = new JdService(index, llm, jdbc, named, testProps(), new RateLimiter());
        List<Map<String, Object>> hist = svc.history(new AuthUser(9L, "u9", "student"), 2);

        assertEquals(2, hist.size(), "must still return full requested limit after skipping orphan/malformed rows");
        assertEquals(List.of(203L, 202L), hist.stream().map(m -> (Long) m.get("id")).toList());
    }

    // ================================================================ 3. S4 JobService.match filters & multi-sort

    @Test
    void jobMatchFiltersEligibleEduOkExpWarnMinSalaryAndKeyword() {
        List<Snapshot.Job> jobs = List.of(
                new Snapshot.Job("J_OK", "Java 后端工程师", "星河科技", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", Map.of("SK0003", 1.0, "SK0002", 1.0), 2.0),
                new Snapshot.Job("J_LOW_SCORE", "Java 架构师", "星河科技", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 25000L, 31000L, 28000L, "2026-05-02", Map.of("SK0003", 1.0, "SK0004", 1.0, "SK0005", 1.0), 3.0),
                new Snapshot.Job("J_HIGH_EDU", "算法研究员", "星河科技", "backend_dev", "北京", "北京", "一线",
                        3, "硕士", 0, true, 28000L, 36000L, 32000L, "2026-05-03", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("J_EXP_WARN", "高级 Java 工程师", "云舟数据", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 3, false, 24000L, 28000L, 26000L, "2026-05-04", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("J_NO_SAL", "Python 实习生", "ByteCloud Tech", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, null, null, null, "2026-05-05", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("J_LOW_SAL", "后端开发", "云舟数据", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 1, true, 10000L, 14000L, 12000L, "2026-05-06", Map.of("SK0003", 1.0), 1.0)
        );
        Snapshot snap = buildSnapshot(jobs, Map.of());
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(21L))).thenReturn(List.of("本科"));

        JobService svc = new JobService(index, jdbc, named);
        List<JobService.ProfileSkill> skills = List.of(
                new JobService.ProfileSkill("SK0003", "proficient"),
                new JobService.ProfileSkill("SK0002", "proficient")
        );

        // eligibleOnly: excludes J_LOW_SCORE (score 0.3333 < 0.6) and J_HIGH_EDU (eduRank 3 > 2)
        PageResult<Map<String, Object>> eligRes = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, true, null, null, null, null, null));
        assertEquals(Set.of("J_OK", "J_EXP_WARN", "J_NO_SAL", "J_LOW_SAL"),
                Set.copyOf(eligRes.items().stream().map(m -> (String) m.get("jobId")).toList()));
        assertTrue(eligRes.items().stream().allMatch(m -> Boolean.TRUE.equals(m.get("eligible"))));

        // eduOkOnly: excludes only J_HIGH_EDU
        PageResult<Map<String, Object>> eduRes = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, true, null, null, null, null));
        assertEquals(5L, eduRes.total());
        assertFalse(eduRes.items().stream().anyMatch(m -> "J_HIGH_EDU".equals(m.get("jobId"))));

        // hideExpWarn: excludes J_EXP_WARN (expMin=3 > 1), keeps J_LOW_SAL (expMin=1)
        PageResult<Map<String, Object>> expRes = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, true, null, null, null));
        assertEquals(5L, expRes.total());
        assertFalse(expRes.items().stream().anyMatch(m -> "J_EXP_WARN".equals(m.get("jobId"))));
        assertTrue(expRes.items().stream().anyMatch(m -> "J_LOW_SAL".equals(m.get("jobId"))));

        // minSalary=15000: excludes J_NO_SAL (null) and J_LOW_SAL (12000)
        PageResult<Map<String, Object>> salRes = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, 15000L, null, null));
        assertEquals(Set.of("J_OK", "J_LOW_SCORE", "J_HIGH_EDU", "J_EXP_WARN"),
                Set.copyOf(salRes.items().stream().map(m -> (String) m.get("jobId")).toList()));

        // keyword (case-insensitive title match)
        PageResult<Map<String, Object>> kwTitle = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, "  jAvA  ", null));
        assertEquals(Set.of("J_OK", "J_LOW_SCORE", "J_EXP_WARN"),
                Set.copyOf(kwTitle.items().stream().map(m -> (String) m.get("jobId")).toList()));

        // keyword (case-insensitive company match)
        PageResult<Map<String, Object>> kwComp = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, "bytecloud", null));
        assertEquals(List.of("J_NO_SAL"), kwComp.items().stream().map(m -> (String) m.get("jobId")).toList());

        // Combined filters: eligibleOnly + hideExpWarn + minSalary=15000 + keyword="星河" -> only J_OK
        PageResult<Map<String, Object>> combined = svc.match(21L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, true, true, true, 15000L, "星河", "match"));
        assertEquals(List.of("J_OK"), combined.items().stream().map(m -> (String) m.get("jobId")).toList());
    }

    @Test
    void jobMatchSupportsAllFourSortModesWithNullLast() {
        Map<String, long[]> salaries = Map.of(
                "北京|backend_dev", new long[]{10000L, 15000L, 20000L, 25000L, 30000L},
                "上海|backend_dev", new long[]{10000L, 12000L, 14000L, 16000L, 18000L}
        );
        // J1: score 1.0, salary 15000, Beijing pct 0.30, date 2026-05-01
        // J2: score 0.5, salary 18000, Shanghai pct 0.90, date 2026-05-10
        // J3: score 0.5, salary 25000, Beijing pct 0.70, date "" (blank -> last in recent)
        // J4: score 0.75, salary null, Hangzhou pct null, date 2026-05-05
        List<Snapshot.Job> jobs = List.of(
                new Snapshot.Job("J1", "岗1", "A", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 13000L, 17000L, 15000L, "2026-05-01", Map.of("SK0003", 1.0), 1.0),
                new Snapshot.Job("J2", "岗2", "B", "backend_dev", "上海", "上海", "一线",
                        2, "本科", 0, true, 16000L, 20000L, 18000L, "2026-05-10", Map.of("SK0003", 1.0, "SK0004", 1.0), 2.0),
                new Snapshot.Job("J3", "岗3", "C", "backend_dev", "北京", "北京", "一线",
                        2, "本科", 0, true, 22000L, 28000L, 25000L, "   ", Map.of("SK0003", 1.0, "SK0005", 1.0), 2.0),
                new Snapshot.Job("J4", "岗4", "D", "backend_dev", "杭州", "浙江", "新一线",
                        2, "本科", 0, true, null, null, null, "2026-05-05", Map.of("SK0003", 1.0, "SK0002", 0.5, "SK0005", 0.5), 2.0)
        );
        Snapshot snap = buildSnapshot(jobs, salaries);
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(22L))).thenReturn(List.of("本科"));

        JobService svc = new JobService(index, jdbc, named);
        List<JobService.ProfileSkill> skills = List.of(
                new JobService.ProfileSkill("SK0003", "proficient"),
                new JobService.ProfileSkill("SK0002", "proficient")
        );

        // 1. match (default): J1 (1.0) > J4 (0.75) > J3 (0.5, 25k) > J2 (0.5, 18k)
        PageResult<Map<String, Object>> byMatch = svc.match(22L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, null, "match"));
        assertEquals(List.of("J1", "J4", "J3", "J2"),
                byMatch.items().stream().map(m -> (String) m.get("jobId")).toList());

        // 2. salary: J3 (25k) > J2 (18k) > J1 (15k) > J4 (null last)
        PageResult<Map<String, Object>> bySalary = svc.match(22L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, null, "salary"));
        assertEquals(List.of("J3", "J2", "J1", "J4"),
                bySalary.items().stream().map(m -> (String) m.get("jobId")).toList());

        // 3. salaryPct: J2 (0.9) > J3 (0.7) > J1 (0.3) > J4 (null last)
        PageResult<Map<String, Object>> byPct = svc.match(22L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, null, "salaryPct"));
        assertEquals(List.of("J2", "J3", "J1", "J4"),
                byPct.items().stream().map(m -> (String) m.get("jobId")).toList());
        assertEquals(0.9, (Double) byPct.items().get(0).get("salaryPct"), 1e-6);
        assertEquals(0.7, (Double) byPct.items().get(1).get("salaryPct"), 1e-6);
        assertEquals(0.3, (Double) byPct.items().get(2).get("salaryPct"), 1e-6);
        assertNull(byPct.items().get(3).get("salaryPct"));

        // 4. recent: J2 (05-10) > J4 (05-05) > J1 (05-01) > J3 (blank last)
        PageResult<Map<String, Object>> byRecent = svc.match(22L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, null, "recent"));
        assertEquals(List.of("J2", "J4", "J1", "J3"),
                byRecent.items().stream().map(m -> (String) m.get("jobId")).toList());
    }

    @Test
    void jobMatchRejectsInvalidSortOverlongKeywordAndNegativeMinSalary() {
        JobService svc = new JobService(index, jdbc, named);
        List<JobService.ProfileSkill> skills = List.of(new JobService.ProfileSkill("SK0003", "proficient"));

        ApiException badSort = assertThrows(ApiException.class, () -> svc.match(23L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, null, "popularity")));
        assertEquals(HttpStatus.BAD_REQUEST, badSort.status());

        ApiException badKw = assertThrows(ApiException.class, () -> svc.match(23L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, null, "a".repeat(101), null)));
        assertEquals(HttpStatus.BAD_REQUEST, badKw.status());

        ApiException badSal = assertThrows(ApiException.class, () -> svc.match(23L, new JobService.MatchQuery(
                skills, null, null, null, null, 0.6, 1, 20, null, null, null, -1L, null, null)));
        assertEquals(HttpStatus.BAD_REQUEST, badSal.status());

        verifyNoInteractions(index, jdbc, named);
    }
}
