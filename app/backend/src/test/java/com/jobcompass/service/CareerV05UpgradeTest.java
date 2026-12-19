package com.jobcompass.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.llm.PromptStore;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.service.JobService.ProfileSkill;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.KeyHolder;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CareerV05UpgradeTest {

    @Mock
    private IndexService index;
    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private LlmGateway llm;
    @Mock
    private BookmarkService bookmarks;

    private static final String PREV_DONE_SQL = "SELECT i.skill_id, i.done_at FROM learning_plan_item i "
            + "JOIN learning_plan p ON p.id = i.plan_id "
            + "JOIN student_skill_profile sp ON sp.user_id = p.user_id AND sp.skill_id = i.skill_id "
            + "WHERE p.user_id = ? AND i.done = 1";
    private static final String INSERT_ITEM_SQL = "INSERT INTO learning_plan_item "
            + "(plan_id, stage_index, seq, skill_id, skill_name, category_l1, learn_cost, hours, prereqs_json, done, done_at) "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    private static final String PROFILE_ORDER_SQL = "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ? "
            + "ORDER BY level = 'proficient' DESC, skill_id";
    private static final String PROFILE_RAW_SQL = "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?";
    private static final String TARGET_SQL = "SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?";
    private static final String PROMOTE_SQL = "INSERT INTO student_skill_profile (user_id, skill_id, level, source) "
            + "VALUES (?, ?, 'proficient', 'plan') ON DUPLICATE KEY UPDATE level = 'proficient'";
    private static final String EVIDENCE_CAT_SQL = "SELECT s.evidence FROM ji_ads.srv_job_skill s "
            + "JOIN ji_ads.srv_job_detail d ON d.job_id = s.job_id "
            + "WHERE s.skill_id = ? AND s.is_effective = 1 AND d.job_category = ? "
            + "AND s.evidence IS NOT NULL AND CHAR_LENGTH(s.evidence) >= 6 LIMIT 40";
    private static final String EVIDENCE_ALL_SQL = "SELECT evidence FROM ji_ads.srv_job_skill "
            + "WHERE skill_id = ? AND is_effective = 1 "
            + "AND evidence IS NOT NULL AND CHAR_LENGTH(evidence) >= 6 LIMIT 40";

    private static Snapshot buildSnapshot(String batchId) {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "SQL", "language", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK03", "Spark", "tool", "bigdata", "大数据与数仓", "none", 3, "active"),
                new SkillDict.Skill("SK04", "Flink", "tool", "bigdata", "大数据与数仓", "none", 3, "active"),
                new SkillDict.Skill("SK05", "Java", "language", "lang", "编程语言", "none", 3, "active"),
                new SkillDict.Skill("SK06", "Spring Boot", "framework", "backend", "后端框架与中间件", "none", 3, "active"),
                new SkillDict.Skill("SK07", "PyTorch", "framework", "ai_ml", "人工智能与机器学习", "none", 2, "active"),
                new SkillDict.Skill("SK08", "LangChain", "framework", "llm", "大模型应用", "llm_app", 2, "active"),
                new SkillDict.Skill("SK09", "Docker", "tool", "devops", "云原生与运维", "none", 2, "active"),
                new SkillDict.Skill("SK99", "LegacyTool", "tool", "other", "其他", "none", 2, "inactive")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());

        Map<String, List<String>> prereqs = new LinkedHashMap<>();
        prereqs.put("SK03", List.of("SK01", "SK02"));
        prereqs.put("SK08", List.of("SK07"));
        prereqs.put("SK07", List.of("SK09"));

        Map<String, Snapshot.Market> market = new LinkedHashMap<>();
        market.put("SK01", new Snapshot.Market("SK01", 0.72, 0.85, 0.12, 22000.0, 500, List.of()));
        market.put("SK02", new Snapshot.Market("SK02", 0.65, 0.80, 0.06, 19000.0, 460, List.of()));
        market.put("SK03", new Snapshot.Market("SK03", 0.42, 0.75, 0.22, 26000.0, 320, List.of()));
        market.put("SK07", new Snapshot.Market("SK07", 0.28, 0.70, 0.26, 28000.0, 210, List.of()));
        market.put("SK08", new Snapshot.Market("SK08", 0.18, 0.55, 0.30, 30000.0, 140, List.of()));
        market.put("SK09", new Snapshot.Market("SK09", 0.31, 0.50, 0.14, 23000.0, 260, List.of()));

        Map<String, String> categoryCn = new LinkedHashMap<>();
        categoryCn.put("data_bigdata", "数据/大数据");
        categoryCn.put("backend", "后端开发");
        categoryCn.put("ai_algorithm", "AI 算法");
        categoryCn.put("frontend", "前端开发");

        Map<String, Boolean> categoryIsTech = Map.of(
                "data_bigdata", true,
                "backend", true,
                "ai_algorithm", true,
                "frontend", true);

        Map<String, Integer> eduRank = Map.of("大专", 1, "本科", 2, "硕士", 3);

        List<Snapshot.GroupSkill> bigdataAll = List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 50, 0.85, 0.8, 0.10, 0.85, 1),
                new Snapshot.GroupSkill("SK02", "SQL", "database", 50, 0.78, 0.8, 0.06, 0.70, 2),
                new Snapshot.GroupSkill("SK03", "Spark", "bigdata", 50, 0.60, 0.7, 0.22, 0.55, 3),
                new Snapshot.GroupSkill("SK04", "Flink", "bigdata", 50, 0.40, 0.6, 0.25, 0.35, 4)
        );
        List<Snapshot.GroupSkill> backendAll = List.of(
                new Snapshot.GroupSkill("SK05", "Java", "lang", 40, 0.90, 0.9, 0.10, 0.90, 1),
                new Snapshot.GroupSkill("SK06", "Spring Boot", "backend", 40, 0.80, 0.8, 0.15, 0.70, 2),
                new Snapshot.GroupSkill("SK02", "SQL", "database", 40, 0.70, 0.7, 0.05, 0.45, 3)
        );
        List<Snapshot.GroupSkill> aiAll = List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 40, 0.90, 0.9, 0.12, 0.85, 1),
                new Snapshot.GroupSkill("SK07", "PyTorch", "ai_ml", 40, 0.75, 0.8, 0.26, 0.75, 2),
                new Snapshot.GroupSkill("SK08", "LangChain", "llm", 40, 0.50, 0.6, 0.30, 0.50, 3)
        );
        List<Snapshot.GroupSkill> frontAll = List.of(
                new Snapshot.GroupSkill("SK09", "Docker", "devops", 40, 0.40, 0.5, 0.14, 0.40, 1)
        );

        Map<String, List<Snapshot.GroupSkill>> groups = new LinkedHashMap<>();
        groups.put("data_bigdata|ALL", bigdataAll);
        groups.put("backend|ALL", backendAll);
        groups.put("ai_algorithm|ALL", aiAll);
        groups.put("frontend|ALL", frontAll);

        List<Snapshot.Job> jobs = List.of(
                job("J1", "数据分析师", "云数科技", "data_bigdata", "北京", "一线", 2, "本科", 16000L,
                        Map.of("SK01", 1.0, "SK02", 1.0)),
                job("J2", "数仓开发工程师", "星云数据", "data_bigdata", "杭州", "新一线", 2, "本科", 21000L,
                        Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0)),
                job("J3", "实时大数据工程师", "极光智能", "data_bigdata", "北京", "一线", 2, "本科", 27000L,
                        Map.of("SK01", 1.0, "SK03", 1.0, "SK04", 1.0)),
                job("J4", "Java 后端工程师", "蓝鲸互联", "backend", "上海", "一线", 2, "本科", 22000L,
                        Map.of("SK05", 1.0, "SK06", 1.0, "SK02", 1.0)),
                job("J5", "AI 算法工程师", "灵犀智算", "ai_algorithm", "北京", "一线", 2, "本科", 29000L,
                        Map.of("SK01", 1.0, "SK07", 1.0, "SK08", 1.0)),
                job("J6", "前端开发工程师", "海豚互动", "frontend", "杭州", "新一线", 2, "本科", 18000L,
                        Map.of("SK09", 1.0))
        );
        Map<String, Snapshot.Job> jobById = new LinkedHashMap<>();
        Map<String, List<Snapshot.Job>> jobsBySkill = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            jobById.put(j.jobId(), j);
            j.lv().keySet().forEach(sid -> jobsBySkill.computeIfAbsent(sid, k -> new ArrayList<>()).add(j));
        }

        Map<String, List<Snapshot.CommunityNode>> communitiesByScope = new LinkedHashMap<>();
        communitiesByScope.put("data_bigdata", List.of(
                new Snapshot.CommunityNode("data_bigdata", "SK01", "Python", 1, "大数据计算引擎", 3, 10.0, 0.4),
                new Snapshot.CommunityNode("data_bigdata", "SK02", "SQL", 1, "大数据计算引擎", 3, 9.0, 0.3),
                new Snapshot.CommunityNode("data_bigdata", "SK03", "Spark", 1, "大数据计算引擎", 3, 8.5, 0.3),
                new Snapshot.CommunityNode("data_bigdata", "SK07", "PyTorch", 2, "AI 大模型栈", 2, 7.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK08", "LangChain", 2, "AI 大模型栈", 2, 6.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK09", "Docker", 2, "AI 大模型栈", 1, 5.0, 0.1),
                new Snapshot.CommunityNode("data_bigdata", "SK05", "Java", 3, "服务端开发栈", 2, 6.5, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK06", "Spring Boot", 3, "服务端开发栈", 2, 6.0, 0.2)
        ));

        Map<String, List<Snapshot.CooccurEdge>> bigdataCo = new LinkedHashMap<>();
        addSymmetricEdge(bigdataCo, "SK03", "Spark", "SK04", "Flink", 95, 0.22, 0.65, 0.82, 3.1);
        addSymmetricEdge(bigdataCo, "SK03", "Spark", "SK01", "Python", 140, 0.35, 0.80, 0.62, 2.4);
        addSymmetricEdge(bigdataCo, "SK03", "Spark", "SK02", "SQL", 120, 0.30, 0.72, 0.58, 2.1);
        addSymmetricEdge(bigdataCo, "SK07", "PyTorch", "SK08", "LangChain", 60, 0.14, 0.60, 0.75, 2.9);

        Map<String, Map<String, List<Snapshot.CooccurEdge>>> cooccurByScope = Map.of("data_bigdata", bigdataCo);

        Snapshot.Batch batch = new Snapshot.Batch(10L, batchId, "2026-05-01", LocalDateTime.of(2026, 5, 1, 12, 0), "demo");
        return new Snapshot(true, LocalDateTime.now(), batch, dict, List.of(), prereqs, market, groups,
                jobs, jobById, jobsBySkill, Map.of(), categoryCn, eduRank,
                List.of(), Map.of(), categoryIsTech, communitiesByScope, cooccurByScope);
    }

    private static Snapshot.Job job(String id, String title, String company, String cat, String city, String tier,
                                    int eduRank, String eduLevel, Long salaryAvg, Map<String, Double> lv) {
        double total = lv.values().stream().mapToDouble(Double::doubleValue).sum();
        return new Snapshot.Job(id, title, company, cat, city, city, tier, eduRank, eduLevel, 1, true,
                salaryAvg - 2000, salaryAvg + 2000, salaryAvg, "2026-05-01", lv, total);
    }

    private static void addSymmetricEdge(Map<String, List<Snapshot.CooccurEdge>> adj,
                                         String a, String aName, String b, String bName,
                                         long pairCnt, double sup, double confAb, double confBa, double lift) {
        adj.computeIfAbsent(a, k -> new ArrayList<>()).add(new Snapshot.CooccurEdge(b, bName, pairCnt, sup, confAb, confBa, lift));
        adj.computeIfAbsent(b, k -> new ArrayList<>()).add(new Snapshot.CooccurEdge(a, aName, pairCnt, sup, confBa, confAb, lift));
    }

    private static AppProps testProps(String promptsDir) {
        return new AppProps("0.5.0", "127.0.0.1", 3306, "", "", "secret", "internal", "admin",
                false, 30, promptsDir, "", "", "", "", 20, 20000);
    }

    // ---------------------------------------------------------------- 1. 定向冲刺路线 + 进度保留 + profileLevel

    @Test
    @SuppressWarnings("unchecked")
    void createPlanPrioritizesFocusSkillsAndPrereqsAndPreservesDoneProgress() throws Exception {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());

        Timestamp prevDoneAt = Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 9, 30));
        when(jdbc.queryForList(eq(PREV_DONE_SQL), eq(1L)))
                .thenReturn(List.of(Map.of("skill_id", "SK02", "done_at", prevDoneAt)));

        AtomicReference<String> savedStagesJson = new AtomicReference<>("[]");
        AtomicReference<String> savedCurveJson = new AtomicReference<>("[]");
        AtomicReference<String> savedFocusJson = new AtomicReference<>(null);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            KeyHolder kh = inv.getArgument(1);
            Connection con = mock(Connection.class);
            PreparedStatement ps = mock(PreparedStatement.class);
            when(con.prepareStatement(anyString(), anyInt())).thenReturn(ps);
            doAnswer(a -> {
                int idx = a.getArgument(0);
                String val = a.getArgument(1);
                if (idx == 10) {
                    savedStagesJson.set(val);
                } else if (idx == 11) {
                    savedCurveJson.set(val);
                } else if (idx == 12) {
                    savedFocusJson.set(val);
                }
                return null;
            }).when(ps).setString(anyInt(), anyString());
            psc.createPreparedStatement(con);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 42L));
            return 1;
        });

        when(jdbc.update(eq("DELETE i FROM learning_plan_item i JOIN learning_plan p ON p.id = i.plan_id WHERE p.user_id = ?"), eq(1L)))
                .thenReturn(1);
        when(jdbc.update(eq("DELETE FROM learning_plan WHERE user_id = ?"), eq(1L))).thenReturn(1);
        List<Map<String, Object>> insertedItems = new ArrayList<>();
        when(jdbc.update(eq(INSERT_ITEM_SQL), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", (long) (insertedItems.size() + 100));
                    row.put("plan_id", inv.getArgument(1));
                    row.put("stage_index", inv.getArgument(2));
                    row.put("seq", inv.getArgument(3));
                    row.put("skill_id", inv.getArgument(4));
                    row.put("skill_name", inv.getArgument(5));
                    row.put("category_l1", inv.getArgument(6));
                    row.put("learn_cost", inv.getArgument(7));
                    row.put("hours", inv.getArgument(8));
                    row.put("prereqs_json", inv.getArgument(9));
                    row.put("done", inv.getArgument(10));
                    row.put("done_at", inv.getArgument(11));
                    insertedItems.add(row);
                    return 1;
                });

        when(jdbc.queryForList(eq("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1"), eq(1L)))
                .thenAnswer(inv -> {
                    Map<String, Object> planRow = new LinkedHashMap<>();
                    planRow.put("id", 42L);
                    planRow.put("category", "data_bigdata");
                    planRow.put("region_scope", "ALL");
                    planRow.put("education_level", "本科");
                    planRow.put("theta", 0.6);
                    planRow.put("weeks", 12);
                    planRow.put("hours_per_week", 15);
                    planRow.put("baseline", 0);
                    planRow.put("total", 3);
                    planRow.put("stages_json", savedStagesJson.get());
                    planRow.put("curve_json", savedCurveJson.get());
                    planRow.put("focus_skills_json", savedFocusJson.get());
                    planRow.put("created_at", LocalDateTime.of(2026, 5, 1, 12, 0));
                    return List.of(planRow);
                });
        when(jdbc.queryForList(eq(PROFILE_RAW_SQL), eq(1L)))
                .thenReturn(List.of(
                        Map.of("skill_id", "SK01", "level", "proficient"),
                        Map.of("skill_id", "SK02", "level", "familiar")));
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan_item WHERE plan_id = ? ORDER BY stage_index, seq"), eq(42L)))
                .thenAnswer(inv -> insertedItems);

        // User owns SK01; focus on SK08 (LangChain, outside data_bigdata Top-40) whose prereq chain is SK09 -> SK07 -> SK08
        CareerService.DiagnoseReq req = new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科",
                List.of(new ProfileSkill("SK01", "proficient")),
                0.6, 12, 15,
                List.of(" SK08 ", "SK01", "SK99", "NO_SUCH", "SK08"));

        Map<String, Object> plan = svc.createPlan(1L, req);
        assertNotNull(plan);
        assertEquals(List.of("SK08"), plan.get("focusSkillIds"));

        // Verify order: depth-2 prereq SK09 -> depth-1 prereq SK07 -> focus SK08 BEFORE Top-40 SK02 / SK03
        List<String> pickedIds = insertedItems.stream().map(r -> (String) r.get("skill_id")).toList();
        assertTrue(pickedIds.size() >= 5, "should schedule focus+prereqs plus regular Top-40 skills: " + pickedIds);
        assertEquals(List.of("SK09", "SK07", "SK08"), pickedIds.subList(0, 3),
                "focus skill and its unowned prereqs must be scheduled ahead of Top-40: " + pickedIds);
        assertEquals("SK02", pickedIds.get(3), "regular Top-40 skill should fill remaining capacity");

        // Verify progress preservation on regeneration: SK02 keeps done=1 & prevDoneAt; SK08 starts done=0 & null
        Map<String, Object> sk02Row = insertedItems.stream().filter(r -> "SK02".equals(r.get("skill_id"))).findFirst().orElseThrow();
        assertEquals(1, sk02Row.get("done"));
        assertEquals(prevDoneAt, sk02Row.get("done_at"));
        Map<String, Object> sk08Row = insertedItems.stream().filter(r -> "SK08".equals(r.get("skill_id"))).findFirst().orElseThrow();
        assertEquals(0, sk08Row.get("done"));
        assertNull(sk08Row.get("done_at"));

        // Verify stage reason tags 定向冲刺, uses market penetration wording for synthesized focus skills,
        // and currentPlan returns persisted focusSkillIds & profileLevel
        List<Map<String, Object>> stages = (List<Map<String, Object>>) plan.get("stages");
        assertTrue(stages.stream().anyMatch(st -> String.valueOf(st.get("reason")).contains("定向冲刺")));
        assertTrue(String.valueOf(stages.get(0).get("reason")).contains("全市场渗透率为"),
                "synthesized focus/prereq skill outside target Top-40 must cite market penetration: " + stages.get(0).get("reason"));
        Map<String, Object> reloaded = svc.currentPlan(1L);
        assertNotNull(reloaded);
        assertEquals(List.of("SK08"), reloaded.get("focusSkillIds"), "currentPlan must read persisted focus_skills_json");
        List<Map<String, Object>> allPlanItems = stages.stream()
                .flatMap(st -> ((List<Map<String, Object>>) st.get("items")).stream()).toList();
        Map<String, Object> sk02Item = allPlanItems.stream().filter(it -> "SK02".equals(it.get("skillId"))).findFirst().orElseThrow();
        assertEquals(true, sk02Item.get("done"));
        assertEquals("familiar", sk02Item.get("profileLevel"));
        Map<String, Object> sk08Item = allPlanItems.stream().filter(it -> "SK08".equals(it.get("skillId"))).findFirst().orElseThrow();
        assertNull(sk08Item.get("profileLevel"));

        // > 20 raw focusSkillIds rejected with 400
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            tooMany.add("SK08");
        }
        ApiException ex = assertThrows(ApiException.class, () -> svc.createPlan(1L, new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科", List.of(), 0.6, 8, 12, tooMany)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
    }

    // ---------------------------------------------------------------- 2. 技能掌握度提升 promoteSkill

    @Test
    @SuppressWarnings("unchecked")
    void promoteSkillUpgradesToProficientAndRejectsInvalidOrInactiveSkill() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(jdbc.queryForList(eq(PROFILE_ORDER_SQL), eq(5L)))
                .thenReturn(List.of(Map.of("skill_id", "SK03", "level", "proficient")));
        when(jdbc.queryForList(eq(TARGET_SQL), eq(5L))).thenReturn(List.of());

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());
        Map<String, Object> res = svc.promoteSkill(5L, " SK03 ");

        verify(jdbc).update(eq(PROMOTE_SQL), eq(5L), eq("SK03"));
        assertEquals("SK03", res.get("skillId"));
        assertEquals("Spark", res.get("skillName"));
        assertEquals("proficient", res.get("level"));
        Map<String, Object> prof = (Map<String, Object>) res.get("profile");
        assertNotNull(prof);
        List<Map<String, Object>> skills = (List<Map<String, Object>>) prof.get("skills");
        assertEquals(1, skills.size());
        assertEquals("proficient", skills.get(0).get("level"));

        ApiException blankEx = assertThrows(ApiException.class, () -> svc.promoteSkill(5L, "   "));
        assertEquals(HttpStatus.BAD_REQUEST, blankEx.status());

        ApiException unknownEx = assertThrows(ApiException.class, () -> svc.promoteSkill(5L, "NO_SUCH"));
        assertEquals(HttpStatus.NOT_FOUND, unknownEx.status());

        ApiException inactiveEx = assertThrows(ApiException.class, () -> svc.promoteSkill(5L, "SK99"));
        assertEquals(HttpStatus.NOT_FOUND, inactiveEx.status());
    }

    // ---------------------------------------------------------------- 3. 技能速通指南（LLM + 证据 + 缓存 + 重载失效）

    @Test
    @SuppressWarnings("unchecked")
    void skillGuideFetchesEvidencesCachesLlmResultPreservesDailyQuotaAndInvalidatesOnReload() throws Exception {
        AtomicReference<Snapshot> snapRef = new AtomicReference<>(buildSnapshot("B001"));
        when(index.get()).thenAnswer(inv -> snapRef.get());
        RateLimiter rl = spy(new RateLimiter());

        CareerService svc = new CareerService(index, jdbc, llm, rl);
        ArgumentCaptor<Consumer<Snapshot>> reloadCap = ArgumentCaptor.forClass(Consumer.class);
        verify(index).onReload(reloadCap.capture());

        when(jdbc.queryForList(eq(EVIDENCE_CAT_SQL), eq(String.class), eq("SK03"), eq("data_bigdata")))
                .thenReturn(List.of(
                        "熟悉 Spark SQL 与 Shuffle 调优\r\n具备 PB 级数据处理经验",
                        "熟悉 Spark SQL 与 Shuffle 调优 具备 PB 级数据处理经验",
                        "太短",
                        "掌握 Spark Streaming 实时数仓开发与数据倾斜排查"
                ));
        when(jdbc.queryForList(eq(EVIDENCE_ALL_SQL), eq(String.class), eq("SK03")))
                .thenReturn(List.of(
                        "具备 Spark on YARN 集群资源调度与内存参数优化经验",
                        "熟悉 Spark Core RDD/DataFrame 底层原理"
                ));

        ObjectMapper om = new ObjectMapper();
        String llmJson = """
                {
                  "keyTopics": ["Spark SQL 执行计划与 Catalyst 优化", "Shuffle 原理与数据倾斜治理", "Spark on YARN 内存与并发调优"],
                  "miniProject": {
                    "title": "电商日志离线数仓与 Spark 性能调优实战",
                    "goal": "基于 Spark + SQL 构建千万级日志清洗与宽表聚合流水线",
                    "deliverables": ["分层数仓脚本与架构说明", "调优前后执行耗时与 GC 对比报告", "数据倾斜复现与加盐治理笔记"],
                    "resumeBullet": "基于 Spark SQL 搭建用户行为数仓聚合链路，通过广播 Join 与动态分区优化将任务耗时降低 42%。"
                  },
                  "selfCheck": [
                    {"question": "Spark 中宽依赖和窄依赖的区别是什么？", "hint": "结合 Stage 划分、Shuffle 落盘与容错重算机制说明"},
                    {"question": "线上出现 Spark 数据倾斜如何定位与解决？", "hint": "通过 Spark UI 观察 Task 长尾分布，采用过滤热点/加盐/广播 Join"},
                    {"question": "Executor 内存各区域如何分配？", "hint": "说明 Execution 与 Storage 统一内存管理及溢写机制"}
                  ]
                }
                """;
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        when(llm.callJson(eq("skill_sprint"), eq("skill_sprint.v1"), anyMap(), eq(7L)))
                .thenReturn(om.readTree(llmJson));

        // 1st call: cache miss -> queries evidences, burns daily quota once, invokes LLM
        Map<String, Object> first = svc.skillGuide(7L, "SK03", "data_bigdata");
        assertEquals("llm", first.get("method"));
        assertEquals("SK03", first.get("skillId"));
        assertEquals("Spark", first.get("skillName"));
        assertEquals("data_bigdata", first.get("category"));
        assertEquals("数据/大数据", first.get("categoryCn"));
        assertEquals(3, first.get("learnCost"));
        assertEquals(45, first.get("hours"));
        List<String> evidences = (List<String>) first.get("evidences");
        assertEquals(4, evidences.size(), "should deduplicate, drop <6 char, and top up from global table");
        assertTrue(evidences.stream().noneMatch(e -> e.contains("\n") || e.contains("\r")));
        assertEquals(List.of("Python", "SQL"), first.get("prereqs"));
        assertFalse(((List<String>) first.get("cooccurs")).isEmpty());
        assertNotNull(first.get("market"));
        assertEquals(3, ((List<String>) first.get("keyTopics")).size());
        Map<String, Object> proj = (Map<String, Object>) first.get("miniProject");
        assertEquals(3, ((List<String>) proj.get("deliverables")).size());
        assertEquals(3, ((List<Map<String, String>>) first.get("selfCheck")).size());

        // 2nd call: cache hit -> does NOT query DB again, does NOT call LLM, does NOT burn daily quota
        first.put("method", "mutated-by-caller");
        Map<String, Object> second = svc.skillGuide(7L, "SK03", "data_bigdata");
        assertEquals("llm", second.get("method"), "cached entry must return defensive copy");
        verify(llm, times(1)).callJson(eq("skill_sprint"), eq("skill_sprint.v1"), anyMap(), eq(7L));
        verify(rl, times(2)).tryAcquire(eq("skill_guide:min:7"), eq(15), anyLong());
        verify(rl, times(1)).tryAcquire(eq("skill_guide:day:7"), eq(60), anyLong());

        // Trigger index reload -> invalidates guideCache, so 3rd call hits LLM again
        Snapshot snap2 = buildSnapshot("B002");
        snapRef.set(snap2);
        reloadCap.getValue().accept(snap2);

        Map<String, Object> third = svc.skillGuide(7L, "SK03", "data_bigdata");
        assertEquals("llm", third.get("method"));
        verify(llm, times(2)).callJson(eq("skill_sprint"), eq("skill_sprint.v1"), anyMap(), eq(7L));
        verify(rl, times(2)).tryAcquire(eq("skill_guide:day:7"), eq(60), anyLong());
    }

    @Test
    @SuppressWarnings("unchecked")
    void skillGuideFallsBackCleanlyToTemplateWhenLlmDisabledOrEvidenceTableMissing() throws Exception {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(llm.enabled()).thenReturn(false);
        when(jdbc.queryForList(eq(EVIDENCE_ALL_SQL), eq(String.class), eq("SK03")))
                .thenThrow(new BadSqlGrammarException("query", EVIDENCE_ALL_SQL, new SQLException("Table not found")));

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());
        Map<String, Object> res = svc.skillGuide(9L, "SK03", "FORGED_CAT\nINJECT");

        assertEquals("template", res.get("method"));
        assertEquals("ALL", res.get("category"));
        assertEquals("全部方向", res.get("categoryCn"));
        assertEquals(List.of(), res.get("evidences"));
        List<String> topics = (List<String>) res.get("keyTopics");
        assertTrue(topics.size() >= 3 && topics.size() <= 4);
        Map<String, Object> proj = (Map<String, Object>) res.get("miniProject");
        assertFalse(String.valueOf(proj.get("title")).isBlank());
        assertFalse(String.valueOf(proj.get("goal")).isBlank());
        assertEquals(3, ((List<String>) proj.get("deliverables")).size());
        assertFalse(String.valueOf(proj.get("resumeBullet")).isBlank());
        List<Map<String, String>> selfCheck = (List<Map<String, String>>) res.get("selfCheck");
        assertEquals(3, selfCheck.size());
        assertTrue(selfCheck.stream().allMatch(it -> !it.get("question").isBlank() && !it.get("hint").isBlank()));
        verify(llm, never()).callJson(anyString(), anyString(), anyMap(), anyLong());

        // LLM unavailable falls back to template grounded in evidence and does NOT cache template output
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        when(llm.callJson(eq("skill_sprint"), eq("skill_sprint.v1"), anyMap(), eq(10L)))
                .thenThrow(new LlmGateway.Unavailable("timeout"));
        when(jdbc.queryForList(eq(EVIDENCE_ALL_SQL), eq(String.class), eq("SK07")))
                .thenReturn(List.of("熟练使用 PyTorch 完成深度学习模型训练与量化部署"));

        Map<String, Object> fallback1 = svc.skillGuide(10L, "SK07", null);
        Map<String, Object> fallback2 = svc.skillGuide(10L, "SK07", null);
        assertEquals("template", fallback1.get("method"));
        assertEquals("template", fallback2.get("method"));
        assertTrue(((List<String>) fallback1.get("keyTopics")).get(0).contains("PyTorch"));
        verify(llm, times(2)).callJson(eq("skill_sprint"), eq("skill_sprint.v1"), anyMap(), eq(10L));

        ApiException notFound = assertThrows(ApiException.class, () -> svc.skillGuide(9L, "SK99", null));
        assertEquals(HttpStatus.NOT_FOUND, notFound.status());
    }

    // ---------------------------------------------------------------- 4. 个人职业诊断报告 report

    @Test
    @SuppressWarnings("unchecked")
    void reportAggregatesAllModulesAndGeneratesStructuredMarkdown() {
        when(index.get()).thenReturn(buildSnapshot("B005"));
        when(llm.enabled()).thenReturn(false);

        when(jdbc.queryForList(eq(PROFILE_ORDER_SQL), eq(11L)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "level", "proficient")));
        when(jdbc.queryForList(eq(PROFILE_RAW_SQL), eq(11L)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "level", "proficient")));
        when(jdbc.queryForList(eq(TARGET_SQL), eq(11L)))
                .thenReturn(List.of(Map.of("category", "data_bigdata", "region_scope", "ALL", "education_level", "本科")));

        Map<String, Object> planRow = new LinkedHashMap<>();
        planRow.put("id", 77L);
        planRow.put("category", "data_bigdata");
        planRow.put("region_scope", "ALL");
        planRow.put("education_level", "本科");
        planRow.put("theta", 0.6);
        planRow.put("weeks", 6);
        planRow.put("hours_per_week", 12);
        planRow.put("baseline", 0);
        planRow.put("total", 3);
        planRow.put("stages_json", "[{\"index\":1,\"weekFrom\":1,\"weekTo\":2,\"hours\":30,\"eligibleAfter\":1,\"reason\":\"学完 SQL\"}]");
        planRow.put("curve_json", "[{\"week\":0,\"eligible\":0},{\"week\":2,\"eligible\":1}]");
        planRow.put("created_at", LocalDateTime.of(2026, 5, 1, 10, 0));
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1"), eq(11L)))
                .thenReturn(List.of(planRow));

        Map<String, Object> planItemRow = new LinkedHashMap<>();
        planItemRow.put("id", 101L);
        planItemRow.put("stage_index", 1);
        planItemRow.put("skill_id", "SK02");
        planItemRow.put("skill_name", "SQL");
        planItemRow.put("category_l1", "database");
        planItemRow.put("learn_cost", 2);
        planItemRow.put("hours", 30);
        planItemRow.put("prereqs_json", "[]");
        planItemRow.put("done", 1);
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan_item WHERE plan_id = ? ORDER BY stage_index, seq"), eq(77L)))
                .thenReturn(List.of(planItemRow));

        Map<String, Object> bmItem = new LinkedHashMap<>();
        bmItem.put("jobId", "J2");
        bmItem.put("jobTitle", "数仓开发工程师");
        bmItem.put("companyName", "星云数据");
        bmItem.put("city", "杭州");
        bmItem.put("salaryText", "19-23K");
        bmItem.put("salaryAvg", 21000L);
        bmItem.put("matchScore", 0.6667);
        bmItem.put("status", "applied");
        Map<String, Object> bmRes = new LinkedHashMap<>();
        bmRes.put("tableReady", true);
        bmRes.put("items", List.of(bmItem));
        bmRes.put("counts", Map.of("all", 1, "saved", 0, "applied", 1, "interview", 0, "offer", 0));
        when(bookmarks.list(11L, null)).thenReturn(bmRes);

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter(), bookmarks);
        Map<String, Object> rep = svc.report(11L, 0.6);

        assertNotNull(rep.get("generatedAt"));
        assertEquals("B005", rep.get("batchId"));
        assertEquals("2026-05-01", rep.get("dt"));
        assertEquals(0.6, rep.get("theta"));
        assertNotNull(rep.get("profile"));
        assertNotNull(rep.get("diagnosis"));
        List<Map<String, Object>> topTracks = (List<Map<String, Object>>) rep.get("topTracks");
        assertEquals(3, topTracks.size(), "report should cap topTracks at 3");
        List<Map<String, Object>> goldenStacks = (List<Map<String, Object>>) rep.get("goldenStacks");
        assertEquals(2, goldenStacks.size(), "report should cap goldenStacks at 2");
        assertNotNull(rep.get("plan"));
        assertEquals(bmRes, rep.get("bookmarks"));

        String md = String.valueOf(rep.get("markdown"));
        assertFalse(md.isBlank());
        assertTrue(md.contains("B005"));
        assertTrue(md.contains("## 1. 核心匹配度与诊断摘要"));
        assertTrue(md.contains("## 2. 优势技能与 Top 5 高优先级缺口"));
        assertTrue(md.contains("## 3. 全赛道适配 Top 3 建议"));
        assertTrue(md.contains("## 4. 黄金技术栈组合推荐"));
        assertTrue(md.contains("## 5. 当前冲刺学习路线与进度"));
        assertTrue(md.contains("## 6. 意向岗位备选池与投递统计"));
        assertTrue(md.contains("数仓开发工程师"));
        assertTrue(md.contains("[已完成] SQL"));

        // Zero-skill user + no plan + null BookmarkService works cleanly
        when(jdbc.queryForList(eq(PROFILE_ORDER_SQL), eq(12L))).thenReturn(List.of());
        when(jdbc.queryForList(eq(PROFILE_RAW_SQL), eq(12L))).thenReturn(List.of());
        when(jdbc.queryForList(eq(TARGET_SQL), eq(12L))).thenReturn(List.of());
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1"), eq(12L)))
                .thenReturn(List.of());
        CareerService noBmSvc = new CareerService(index, jdbc, llm, new RateLimiter());
        Map<String, Object> emptyRep = noBmSvc.report(12L, null);
        assertNull(emptyRep.get("plan"));
        assertEquals(false, ((Map<String, Object>) emptyRep.get("bookmarks")).get("tableReady"));
        assertTrue(String.valueOf(emptyRep.get("markdown")).contains("## 6. 意向岗位备选池与投递统计"));

        ApiException badTheta = assertThrows(ApiException.class, () -> svc.report(11L, 0.0));
        assertEquals(HttpStatus.BAD_REQUEST, badTheta.status());
    }

    // ---------------------------------------------------------------- 6. P1/P2 审计回归测试

    @Test
    @SuppressWarnings("unchecked")
    void createPlanFallsBackToLegacyInsertOnUnmigratedDbAndFormatsZeroPenStageReason() throws Exception {
        // Snapshot with a zero-pen focus skill (not in snap.market) and a zero-pen target skill
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK08", "LangChain", "framework", "llm", "大模型应用", "llm_app", 2, "active"),
                new SkillDict.Skill("SK10", "NicheLib", "tool", "other", "其他", "none", 2, "active")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());
        Map<String, List<Snapshot.GroupSkill>> groups = Map.of("data_bigdata|ALL", List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 40, 0.0, 0.5, null, 0.5, 1)
        ));
        Snapshot snap = new Snapshot(true, LocalDateTime.now(),
                new Snapshot.Batch(11L, "B_FB", "2026-05-01", LocalDateTime.of(2026, 5, 1, 12, 0), "demo"),
                dict, List.of(), Map.of(), Map.of(), groups, List.of(), Map.of(), Map.of(), Map.of(),
                Map.of("data_bigdata", "数据/大数据"), Map.of("本科", 2));
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(eq(PREV_DONE_SQL), eq(21L))).thenReturn(List.of());

        AtomicReference<String> savedStagesJson = new AtomicReference<>("[]");
        AtomicReference<String> savedCurveJson = new AtomicReference<>("[]");
        List<String> executedInsertSqls = new ArrayList<>();
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            PreparedStatementCreator psc = inv.getArgument(0);
            KeyHolder kh = inv.getArgument(1);
            Connection con = mock(Connection.class);
            PreparedStatement ps = mock(PreparedStatement.class);
            AtomicReference<String> sqlRef = new AtomicReference<>("");
            when(con.prepareStatement(anyString(), anyInt())).thenAnswer(ci -> {
                sqlRef.set(ci.getArgument(0));
                return ps;
            });
            doAnswer(a -> {
                int idx = a.getArgument(0);
                String val = a.getArgument(1);
                if (idx == 10) {
                    savedStagesJson.set(val);
                } else if (idx == 11) {
                    savedCurveJson.set(val);
                }
                return null;
            }).when(ps).setString(anyInt(), anyString());
            psc.createPreparedStatement(con);
            executedInsertSqls.add(sqlRef.get());
            if (sqlRef.get().contains("focus_skills_json")) {
                throw new BadSqlGrammarException("insert", sqlRef.get(),
                        new SQLException("Unknown column 'focus_skills_json' in 'field list'"));
            }
            kh.getKeyList().add(Map.of("GENERATED_KEY", 88L));
            return 1;
        });

        when(jdbc.update(eq("DELETE i FROM learning_plan_item i JOIN learning_plan p ON p.id = i.plan_id WHERE p.user_id = ?"), eq(21L)))
                .thenReturn(1);
        when(jdbc.update(eq("DELETE FROM learning_plan WHERE user_id = ?"), eq(21L))).thenReturn(1);
        List<Map<String, Object>> insertedItems = new ArrayList<>();
        when(jdbc.update(eq(INSERT_ITEM_SQL), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenAnswer(inv -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("id", (long) (insertedItems.size() + 200));
                    row.put("stage_index", inv.getArgument(2));
                    row.put("skill_id", inv.getArgument(4));
                    row.put("skill_name", inv.getArgument(5));
                    row.put("category_l1", inv.getArgument(6));
                    row.put("learn_cost", inv.getArgument(7));
                    row.put("hours", inv.getArgument(8));
                    row.put("prereqs_json", inv.getArgument(9));
                    row.put("done", inv.getArgument(10));
                    insertedItems.add(row);
                    return 1;
                });
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1"), eq(21L)))
                .thenAnswer(inv -> {
                    Map<String, Object> planRow = new LinkedHashMap<>();
                    planRow.put("id", 88L);
                    planRow.put("category", "data_bigdata");
                    planRow.put("region_scope", "ALL");
                    planRow.put("education_level", "本科");
                    planRow.put("theta", 0.6);
                    planRow.put("weeks", 8);
                    planRow.put("hours_per_week", 15);
                    planRow.put("baseline", 0);
                    planRow.put("total", 0);
                    planRow.put("stages_json", savedStagesJson.get());
                    planRow.put("curve_json", savedCurveJson.get());
                    planRow.put("created_at", LocalDateTime.of(2026, 5, 1, 12, 0));
                    return List.of(planRow);
                });
        when(jdbc.queryForList(eq(PROFILE_RAW_SQL), eq(21L))).thenReturn(List.of());
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan_item WHERE plan_id = ? ORDER BY stage_index, seq"), eq(88L)))
                .thenAnswer(inv -> insertedItems);

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());
        Map<String, Object> plan = svc.createPlan(21L, new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科", List.of(), 0.6, 8, 15, List.of("SK08")));

        assertEquals(2, executedInsertSqls.size(), "should try 12-col insert then fall back to 11-col insert");
        assertTrue(executedInsertSqls.get(0).contains("focus_skills_json"));
        assertFalse(executedInsertSqls.get(1).contains("focus_skills_json"));
        assertEquals(List.of("SK08"), plan.get("focusSkillIds"), "createPlan fallback must still return focusSkillIds");

        List<Map<String, Object>> stages = (List<Map<String, Object>>) plan.get("stages");
        assertEquals(2, stages.size());
        assertTrue(String.valueOf(stages.get(0).get("reason")).contains("为本次定向冲刺技能。"),
                "zero-pen focus skill reason: " + stages.get(0).get("reason"));
        assertTrue(String.valueOf(stages.get(1).get("reason")).contains("为当前阶段推荐补齐技能。"),
                "zero-pen non-focus skill reason: " + stages.get(1).get("reason"));
    }

    @Test
    void promoteSkillEnforces200SkillCapForNewSkillButAllowsUpgradeAtCap() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());

        // New skill when user already has 200 skills -> 400
        when(jdbc.queryForObject(
                "SELECT COUNT(*) FROM student_skill_profile WHERE user_id = ? AND skill_id = ?",
                Integer.class, 31L, "SK03")).thenReturn(0);
        when(jdbc.queryForObject(
                "SELECT COUNT(*) FROM student_skill_profile WHERE user_id = ?",
                Integer.class, 31L)).thenReturn(200);

        ApiException capEx = assertThrows(ApiException.class, () -> svc.promoteSkill(31L, "SK03"));
        assertEquals(HttpStatus.BAD_REQUEST, capEx.status());
        assertEquals("技能不超过 200 项", capEx.getMessage());
        verify(jdbc, never()).update(eq(PROMOTE_SQL), eq(31L), eq("SK03"));

        // Existing skill when user already has 200 skills -> upgrade succeeds without rejecting
        when(jdbc.queryForObject(
                "SELECT COUNT(*) FROM student_skill_profile WHERE user_id = ? AND skill_id = ?",
                Integer.class, 31L, "SK02")).thenReturn(1);
        when(jdbc.queryForList(eq(PROFILE_ORDER_SQL), eq(31L)))
                .thenReturn(List.of(Map.of("skill_id", "SK02", "level", "proficient")));
        when(jdbc.queryForList(eq(TARGET_SQL), eq(31L))).thenReturn(List.of());

        Map<String, Object> upgraded = svc.promoteSkill(31L, "SK02");
        assertEquals("SK02", upgraded.get("skillId"));
        assertEquals("proficient", upgraded.get("level"));
        verify(jdbc).update(eq(PROMOTE_SQL), eq(31L), eq("SK02"));
    }

    @Test
    void skillGuideRejectsDailyQuotaExhaustionBeforeQueryingEvidenceDb() throws Exception {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        RateLimiter rl = mock(RateLimiter.class);
        when(rl.tryAcquire("skill_guide:min:41", 15, 60_000L)).thenReturn(true);
        when(rl.tryAcquire("skill_guide:day:41", 60, 24L * 60 * 60_000L)).thenReturn(false);

        CareerService svc = new CareerService(index, jdbc, llm, rl);
        ApiException ex = assertThrows(ApiException.class, () -> svc.skillGuide(41L, "SK03", "data_bigdata"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, ex.status());
        verify(jdbc, never()).queryForList(anyString(), eq(String.class), any(), any());
        verify(jdbc, never()).queryForList(anyString(), eq(String.class), any());
        verify(llm, never()).callJson(anyString(), anyString(), anyMap(), anyLong());
    }

    @Test
    @SuppressWarnings("unchecked")
    void diagnoseRoundsThetaForSummaryCacheAndDegradesGracefullyWhenSummaryThrottled() throws Exception {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        ObjectMapper om = new ObjectMapper();
        when(llm.callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), anyMap(), eq(51L)))
                .thenReturn(om.readTree("{\"text\":\"大模型诊断总结\"}"));

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());

        // 1) Infinitesimal theta differences round to 0.60 and share summaryCache
        Map<String, Object> d1 = svc.diagnose(51L, new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科", List.of(new ProfileSkill("SK01", "proficient")), 0.6001, null, null));
        Map<String, Object> d2 = svc.diagnose(51L, new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科", List.of(new ProfileSkill("SK01", "proficient")), 0.6004, null, null));
        assertEquals(0.6, d1.get("theta"));
        assertEquals(0.6, d2.get("theta"));
        assertEquals("llm", ((Map<String, Object>) d1.get("summary")).get("method"));
        assertEquals("llm", ((Map<String, Object>) d2.get("summary")).get("method"));
        ArgumentCaptor<Map<String, String>> summaryVars = ArgumentCaptor.forClass(Map.class);
        verify(llm, times(1)).callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), summaryVars.capture(), eq(51L));
        String diagJson = summaryVars.getValue().get("diagnosis_json");
        assertNotNull(diagJson);
        assertFalse(diagJson.contains("reqRatio"), "LLM summary input must omit reqRatio to prevent penetration confusion: " + diagJson);
        assertTrue(diagJson.contains("\"jobPenetrationPct\":\"78.0%\""), "should pass formatted SQL penetration: " + diagJson);
        assertTrue(diagJson.contains("\"jobPenetrationPct\":\"60.0%\""), "should pass formatted Spark penetration: " + diagJson);

        // 2) Exhaust 10/min diagnose_summary limit across 9 more distinct thetas -> 11th gracefully falls back to template (no 429)
        for (int i = 1; i <= 9; i++) {
            double theta = 0.10 + i * 0.05;
            Map<String, Object> res = svc.diagnose(51L, new CareerService.DiagnoseReq(
                    "data_bigdata", "ALL", "本科", List.of(new ProfileSkill("SK01", "proficient")), theta, null, null));
            assertEquals("llm", ((Map<String, Object>) res.get("summary")).get("method"));
        }
        verify(llm, times(10)).callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), anyMap(), eq(51L));

        Map<String, Object> throttled = svc.diagnose(51L, new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科", List.of(new ProfileSkill("SK01", "proficient")), 0.95, null, null));
        Map<String, Object> throttledSummary = (Map<String, Object>) throttled.get("summary");
        assertEquals("template", throttledSummary.get("method"));
        assertFalse(String.valueOf(throttledSummary.get("text")).isBlank());
        verify(llm, times(10)).callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), anyMap(), eq(51L));
    }

    @Test
    void reportEnforcesPerUserRateLimit() {
        when(index.get()).thenReturn(buildSnapshot("B005"));
        when(llm.enabled()).thenReturn(false);
        when(jdbc.queryForList(eq(PROFILE_ORDER_SQL), eq(61L))).thenReturn(List.of());
        when(jdbc.queryForList(eq(PROFILE_RAW_SQL), eq(61L))).thenReturn(List.of());
        when(jdbc.queryForList(eq(TARGET_SQL), eq(61L))).thenReturn(List.of());
        when(jdbc.queryForList(eq("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1"), eq(61L)))
                .thenReturn(List.of());

        CareerService svc = new CareerService(index, jdbc, llm, new RateLimiter());
        for (int i = 0; i < 15; i++) {
            assertNotNull(svc.report(61L, 0.6));
        }
        ApiException limited = assertThrows(ApiException.class, () -> svc.report(61L, 0.6));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, limited.status());
        assertEquals("综合报告生成过于频繁，请稍后再试", limited.getMessage());
    }

    // ---------------------------------------------------------------- 5. PromptStore 提示词加载校验

    @Test
    void skillSprintPromptLoadsAndRendersAllPlaceholdersCleanly() {
        Path promptsDir = Files.isDirectory(Path.of("../../prompts"))
                ? Path.of("../../prompts")
                : Path.of("prompts");
        assertTrue(Files.isDirectory(promptsDir), "prompts directory must exist: " + promptsDir.toAbsolutePath());

        PromptStore store = new PromptStore(testProps(promptsDir.toAbsolutePath().normalize().toString()));
        PromptStore.Template tpl = store.load("skill_sprint.v1");
        assertEquals("skill_sprint.v1", tpl.name());
        assertEquals(0.2, tpl.temperature(), 1e-6);
        assertEquals(900, tpl.maxTokens());
        assertTrue(tpl.json());

        List<Map<String, String>> msgs = store.messages(tpl, Map.of(
                "skill_name", "Spark",
                "category_cn", "数据/大数据",
                "context_json", "{\"evidences\":[\"熟悉 Spark SQL 与 Shuffle 调优\"]}"
        ));
        assertEquals(2, msgs.size());
        String sys = msgs.get(0).get("content");
        String user = msgs.get(1).get("content");
        assertTrue(sys.contains("<skill_meta>"));
        assertTrue(sys.contains("<market_evidence>"));
        assertTrue(sys.contains("keyTopics"));
        assertTrue(sys.contains("miniProject"));
        assertTrue(sys.contains("selfCheck"));
        assertTrue(user.contains("<skill_meta>"));
        assertTrue(user.contains("Spark"));
        assertTrue(user.contains("数据/大数据"));
        assertTrue(user.contains("<market_evidence>"));
        assertTrue(user.contains("熟悉 Spark SQL 与 Shuffle 调优"));
        assertFalse(user.contains("{{"));
    }
}
