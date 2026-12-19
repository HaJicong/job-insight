package com.jobcompass.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.service.JobService.ProfileSkill;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CareerAnalyticsTest {
    @Mock
    private IndexService index;
    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private LlmGateway llm;

    private RateLimiter rateLimiter;
    private CareerService careerService;

    @BeforeEach
    void setUp() {
        rateLimiter = new RateLimiter();
        careerService = new CareerService(index, jdbc, llm, rateLimiter);
    }

    private static Snapshot buildSnapshot(String batchId) {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "SQL", "language", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK03", "Spark", "tool", "bigdata", "大数据与数仓", "none", 3, "active"),
                new SkillDict.Skill("SK04", "Flink", "tool", "bigdata", "大数据与数仓", "none", 4, "active"),
                new SkillDict.Skill("SK05", "Java", "language", "lang", "编程语言", "none", 3, "active"),
                new SkillDict.Skill("SK06", "Spring Boot", "framework", "backend", "后端框架与中间件", "none", 3, "active"),
                new SkillDict.Skill("SK07", "PyTorch", "framework", "ai_ml", "人工智能与机器学习", "none", 4, "active"),
                new SkillDict.Skill("SK08", "LangChain", "framework", "llm", "大模型应用", "llm_app", 2, "active"),
                new SkillDict.Skill("SK09", "Docker", "tool", "devops", "云原生与运维", "none", 2, "active")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());

        Map<String, String> categoryCn = new LinkedHashMap<>();
        categoryCn.put("data_bigdata", "数据/大数据");
        categoryCn.put("backend", "后端开发");
        categoryCn.put("niche_ops", "运营/小众");
        categoryCn.put("other", "其他");

        Map<String, Boolean> categoryIsTech = new LinkedHashMap<>();
        categoryIsTech.put("data_bigdata", true);
        categoryIsTech.put("backend", true);
        categoryIsTech.put("niche_ops", false);
        categoryIsTech.put("other", false);

        Map<String, Integer> eduRank = new LinkedHashMap<>();
        eduRank.put("大专", 1);
        eduRank.put("本科", 2);
        eduRank.put("硕士", 3);

        List<Snapshot.CityMeta> cities = List.of(
                new Snapshot.CityMeta("北京", "北京", "华北", "一线"),
                new Snapshot.CityMeta("上海", "上海", "华东", "一线"),
                new Snapshot.CityMeta("杭州", "浙江", "华东", "新一线")
        );
        Map<String, Snapshot.CityMeta> cityByName = new LinkedHashMap<>();
        cities.forEach(c -> cityByName.put(c.city(), c));

        List<Snapshot.GroupSkill> bigdataAll = List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 40, 0.85, 0.8, 0.1, 0.8, 1),
                new Snapshot.GroupSkill("SK02", "SQL", "database", 40, 0.75, 0.7, 0.05, 0.6, 2),
                new Snapshot.GroupSkill("SK03", "Spark", "bigdata", 40, 0.60, 0.7, 0.2, 0.4, 3),
                new Snapshot.GroupSkill("SK04", "Flink", "bigdata", 40, 0.40, 0.6, 0.25, 0.2, 4)
        );
        List<Snapshot.GroupSkill> bigdataTier1 = List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 35, 0.85, 0.8, 0.1, 0.8, 1),
                new Snapshot.GroupSkill("SK02", "SQL", "database", 35, 0.75, 0.7, 0.05, 0.6, 2),
                new Snapshot.GroupSkill("SK03", "Spark", "bigdata", 35, 0.60, 0.7, 0.2, 0.4, 3),
                new Snapshot.GroupSkill("SK04", "Flink", "bigdata", 35, 0.40, 0.6, 0.25, 0.2, 4)
        );
        List<Snapshot.GroupSkill> backendAll = List.of(
                new Snapshot.GroupSkill("SK05", "Java", "lang", 40, 0.90, 0.9, 0.1, 0.9, 1),
                new Snapshot.GroupSkill("SK06", "Spring Boot", "backend", 40, 0.80, 0.8, 0.15, 0.7, 2),
                new Snapshot.GroupSkill("SK02", "SQL", "database", 40, 0.70, 0.7, 0.05, 0.4, 3)
        );
        List<Snapshot.GroupSkill> nicheAll = List.of(
                new Snapshot.GroupSkill("SK02", "SQL", "database", 10, 0.60, 0.5, 0.0, 0.5, 1),
                new Snapshot.GroupSkill("SK01", "Python", "lang", 10, 0.50, 0.5, 0.0, 0.5, 2)
        );

        Map<String, List<Snapshot.GroupSkill>> groups = new LinkedHashMap<>();
        groups.put("data_bigdata|ALL", bigdataAll);
        groups.put("data_bigdata|一线", bigdataTier1);
        groups.put("backend|ALL", backendAll);
        groups.put("niche_ops|ALL", nicheAll);

        List<Snapshot.Job> jobs = List.of(
                job("J1", "数据分析师", "云数科技", "data_bigdata", "北京", "一线", 2, "本科", 14000L,
                        Map.of("SK01", 1.0, "SK02", 1.0)),
                job("J2", "数仓开发工程师", "星云数据", "data_bigdata", "杭州", "新一线", 2, "本科", 18000L,
                        Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0)),
                job("J3", "实时大数据工程师", "极光智能", "data_bigdata", "北京", "一线", 2, "本科", 26000L,
                        Map.of("SK01", 1.0, "SK03", 1.0, "SK04", 1.0)),
                job("J4", "高级数据架构师", "瀚海研究院", "data_bigdata", "上海", "一线", 3, "硕士", 32000L,
                        Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0)),
                job("J5", "大数据实习生", "启航数科", "data_bigdata", "杭州", "新一线", 2, "本科", null,
                        Map.of("SK01", 1.0, "SK03", 1.0)),
                job("J6", "Java 后端工程师", "蓝鲸互联", "backend", "北京", "一线", 2, "本科", 20000L,
                        Map.of("SK05", 1.0, "SK06", 1.0, "SK02", 1.0)),
                job("J7", "服务端开发", "飞鸟科技", "backend", "杭州", "新一线", 2, "本科", 16000L,
                        Map.of("SK05", 1.0, "SK02", 1.0)),
                job("J8", "AI 运营专员", "微光运营", "niche_ops", "北京", "一线", 2, "本科", 10000L,
                        Map.of("SK02", 1.0, "SK08", 1.0)),
                job("J9", "综合技术岗", "通用公司", "other", "北京", "一线", 2, "本科", 9000L,
                        Map.of("SK01", 1.0))
        );

        Map<String, Snapshot.Job> jobById = new LinkedHashMap<>();
        Map<String, List<Snapshot.Job>> jobsBySkill = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            jobById.put(j.jobId(), j);
            j.lv().keySet().forEach(sid -> jobsBySkill.computeIfAbsent(sid, k -> new ArrayList<>()).add(j));
        }

        // Louvain 社区数据：data_bigdata 有 6 个节点（不回退），niche_ops 仅 2 个节点（回退到 ALL）
        Map<String, List<Snapshot.CommunityNode>> communitiesByScope = new LinkedHashMap<>();
        communitiesByScope.put("data_bigdata", List.of(
                new Snapshot.CommunityNode("data_bigdata", "SK01", "Python", 1, "大数据计算引擎", 3, 10.0, 0.4),
                new Snapshot.CommunityNode("data_bigdata", "SK03", "Spark", 1, "大数据计算引擎", 3, 9.0, 0.3),
                new Snapshot.CommunityNode("data_bigdata", "SK04", "Flink", 1, "大数据计算引擎", 2, 8.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK07", "PyTorch", 2, "AI 大模型应用", 2, 7.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK08", "LangChain", 2, "AI 大模型应用", 2, 6.0, 0.15),
                new Snapshot.CommunityNode("data_bigdata", "SK09", "Docker", 2, "AI 大模型应用", 1, 5.0, 0.1)
        ));
        communitiesByScope.put("niche_ops", List.of(
                new Snapshot.CommunityNode("niche_ops", "SK02", "SQL", 1, "数据运营", 1, 3.0, 0.1),
                new Snapshot.CommunityNode("niche_ops", "SK08", "LangChain", 1, "数据运营", 1, 2.0, 0.1)
        ));
        communitiesByScope.put("ALL", List.of(
                new Snapshot.CommunityNode("ALL", "SK01", "Python", 10, "数据底座核心栈", 4, 12.0, 0.5),
                new Snapshot.CommunityNode("ALL", "SK02", "SQL", 10, "数据底座核心栈", 4, 11.0, 0.4),
                new Snapshot.CommunityNode("ALL", "SK03", "Spark", 10, "数据底座核心栈", 3, 9.5, 0.3),
                new Snapshot.CommunityNode("ALL", "SK05", "Java", 20, "后端微服务栈", 3, 10.0, 0.35),
                new Snapshot.CommunityNode("ALL", "SK06", "Spring Boot", 20, "后端微服务栈", 3, 9.0, 0.25),
                new Snapshot.CommunityNode("ALL", "SK09", "Docker", 20, "后端微服务栈", 2, 6.0, 0.1)
        ));

        // 对称共现边（ads_skill_cooccur 有向视图）
        Map<String, List<Snapshot.CooccurEdge>> bigdataCo = new LinkedHashMap<>();
        addSymmetricEdge(bigdataCo, "SK01", "Python", "SK03", "Spark", 120, 0.30, 0.60, 0.80, 2.4);
        addSymmetricEdge(bigdataCo, "SK03", "Spark", "SK04", "Flink", 80, 0.20, 0.50, 0.90, 3.2);
        addSymmetricEdge(bigdataCo, "SK01", "Python", "SK04", "Flink", 60, 0.15, 0.30, 0.70, 1.8);
        addSymmetricEdge(bigdataCo, "SK07", "PyTorch", "SK08", "LangChain", 50, 0.12, 0.60, 0.65, 2.9);
        addSymmetricEdge(bigdataCo, "SK08", "LangChain", "SK09", "Docker", 30, 0.08, 0.40, 0.50, 1.5);

        Map<String, List<Snapshot.CooccurEdge>> allCo = new LinkedHashMap<>();
        addSymmetricEdge(allCo, "SK01", "Python", "SK02", "SQL", 200, 0.40, 0.70, 0.75, 2.1);
        addSymmetricEdge(allCo, "SK01", "Python", "SK03", "Spark", 150, 0.28, 0.55, 0.80, 2.5);
        addSymmetricEdge(allCo, "SK05", "Java", "SK06", "Spring Boot", 180, 0.35, 0.80, 0.85, 3.0);

        Map<String, Map<String, List<Snapshot.CooccurEdge>>> cooccurByScope = new LinkedHashMap<>();
        cooccurByScope.put("data_bigdata", bigdataCo);
        cooccurByScope.put("ALL", allCo);

        Snapshot.Batch batch = new Snapshot.Batch(1L, batchId, "2026-05-01", LocalDateTime.of(2026, 5, 1, 12, 0), "demo");
        return new Snapshot(true, LocalDateTime.now(), batch, dict, List.of(), Map.of(), Map.of(),
                groups, jobs, jobById, jobsBySkill, Map.of(), categoryCn, eduRank,
                cities, cityByName, categoryIsTech, communitiesByScope, cooccurByScope);
    }

    private static Snapshot.Job job(String id, String title, String company, String cat, String city, String tier,
                                    int eduRank, String eduLevel, Long salaryAvg, Map<String, Double> lv) {
        double total = lv.values().stream().mapToDouble(Double::doubleValue).sum();
        return new Snapshot.Job(id, title, company, cat, city, city, tier, eduRank, eduLevel, 1, true,
                salaryAvg == null ? null : salaryAvg - 2000, salaryAvg == null ? null : salaryAvg + 2000, salaryAvg,
                "2026-05-01", lv, total);
    }

    private static void addSymmetricEdge(Map<String, List<Snapshot.CooccurEdge>> adj,
                                         String a, String aName, String b, String bName,
                                         long pairCnt, double sup, double confAb, double confBa, double lift) {
        adj.computeIfAbsent(a, k -> new ArrayList<>()).add(new Snapshot.CooccurEdge(b, bName, pairCnt, sup, confAb, confBa, lift));
        adj.computeIfAbsent(b, k -> new ArrayList<>()).add(new Snapshot.CooccurEdge(a, aName, pairCnt, sup, confBa, confAb, lift));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareTracksRanksTracksAndComputesSalariesAndSprintImpact() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(jdbc.queryForList(eq("SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?"), eq(1L)))
                .thenReturn(List.of());

        Map<String, Object> res = careerService.compareTracks(1L, new CareerService.CompareTracksReq(
                null, null, 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "familiar"))));

        assertEquals("ALL", res.get("regionScope"));
        assertEquals("本科", res.get("educationLevel"));
        assertEquals(0.6, res.get("theta"));
        assertEquals("data_bigdata", res.get("currentTargetCategory"));

        List<Map<String, Object>> tracks = (List<Map<String, Object>>) res.get("tracks");
        assertEquals(3, tracks.size(), "should exclude 'other' when non-other categories exist");

        Map<String, Object> top = tracks.get(0);
        assertEquals("data_bigdata", top.get("category"));
        assertEquals("数据/大数据", top.get("categoryCn"));
        assertEquals(true, top.get("isTech"));
        assertEquals("ALL", top.get("scopeUsed"));
        assertEquals(false, top.get("fallback"));
        assertEquals(true, top.get("recommended"));
        assertEquals(0.55, (Double) top.get("match"), 1e-6);
        assertEquals(2, top.get("eligible"));
        assertEquals(5, top.get("totalInGroup"));
        assertEquals(0.4, (Double) top.get("eligibleRatio"), 1e-6);
        assertEquals(16000L, top.get("eligibleMedianSalary"));
        assertEquals(22000L, top.get("trackMedianSalary"));
        assertEquals(105, top.get("sprintHours"));
        assertEquals(4, top.get("eligibleAfterSprint"));

        List<Map<String, Object>> topStrengths = (List<Map<String, Object>>) top.get("topStrengths");
        assertEquals(2, topStrengths.size());
        assertEquals("SK01", topStrengths.get(0).get("skillId"));

        List<Map<String, Object>> topGaps = (List<Map<String, Object>>) top.get("topGaps");
        assertEquals(2, topGaps.size());
        assertEquals("SK03", topGaps.get(0).get("skillId"));
        assertEquals(2, topGaps.get(0).get("unlock"));
        assertEquals(45, topGaps.get(0).get("hours"));

        // Second & third tracks are not marked recommended
        assertEquals("niche_ops", tracks.get(1).get("category"));
        assertEquals(false, tracks.get(1).get("recommended"));
        assertEquals(false, tracks.get(1).get("isTech"));
        assertNull(tracks.get(1).get("eligibleMedianSalary"));
        assertEquals(10000L, tracks.get(1).get("trackMedianSalary"));

        assertEquals("backend", tracks.get(2).get("category"));
        assertEquals(false, tracks.get(2).get("recommended"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareTracksFallsBackToAllWhenTierGroupSampleBelowThreshold() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(jdbc.queryForList(eq("SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?"), eq(1L)))
                .thenReturn(List.of());

        Map<String, Object> res = careerService.compareTracks(1L, new CareerService.CompareTracksReq(
                "一线", "本科", 0.6, List.of(new ProfileSkill("SK01", "proficient"))));

        assertEquals("一线", res.get("regionScope"));
        List<Map<String, Object>> tracks = (List<Map<String, Object>>) res.get("tracks");
        Map<String, Object> bigdata = tracks.stream().filter(t -> "data_bigdata".equals(t.get("category"))).findFirst().orElseThrow();
        Map<String, Object> backend = tracks.stream().filter(t -> "backend".equals(t.get("category"))).findFirst().orElseThrow();

        // data_bigdata|一线 has nGroup=35 >= 30 -> no fallback; backend|一线 missing -> fallback to ALL
        assertEquals("一线", bigdata.get("scopeUsed"));
        assertEquals(false, bigdata.get("fallback"));
        assertEquals(3, bigdata.get("totalInGroup"));

        assertEquals("ALL", backend.get("scopeUsed"));
        assertEquals(true, backend.get("fallback"));
        assertEquals(2, backend.get("totalInGroup"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void simulateComputesCounterfactualDeltaSalaryDistributionAndNewlyUnlockedSamples() {
        when(index.get()).thenReturn(buildSnapshot("B001"));

        Map<String, Object> res = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "familiar")),
                List.of(new ProfileSkill("SK03", "proficient"), new ProfileSkill("SK02", "proficient"),
                        new ProfileSkill("UNKNOWN_SK", "proficient")),
                null, null, null));

        Map<String, Object> before = (Map<String, Object>) res.get("before");
        Map<String, Object> after = (Map<String, Object>) res.get("after");
        Map<String, Object> delta = (Map<String, Object>) res.get("delta");
        List<Map<String, Object>> samples = (List<Map<String, Object>>) res.get("newlyUnlockedSamples");

        assertEquals(0.55, (Double) before.get("match"), 1e-6);
        assertEquals(2, before.get("eligible"));
        assertEquals(2, before.get("salarySampleN"));
        assertEquals(15000L, before.get("salaryP25"));
        assertEquals(16000L, before.get("salaryMedian"));
        assertEquals(17000L, before.get("salaryP75"));

        assertEquals(0.9, (Double) after.get("match"), 1e-6);
        assertEquals(4, after.get("eligible"));
        assertEquals(3, after.get("salarySampleN"));
        assertEquals(16000L, after.get("salaryP25"));
        assertEquals(18000L, after.get("salaryMedian"));
        assertEquals(22000L, after.get("salaryP75"));

        assertEquals(0.35, (Double) delta.get("matchDelta"), 1e-6);
        assertEquals(2, delta.get("eligibleDelta"));
        assertEquals(1.0, (Double) delta.get("eligibleDeltaPct"), 1e-6);
        assertEquals(2000L, delta.get("salaryMedianDelta"));
        assertEquals(0.125, (Double) delta.get("salaryMedianDeltaPct"), 1e-6);
        assertEquals(60, delta.get("addedHours"));
        assertEquals(0.67, (Double) delta.get("unlockPer15h"), 1e-6);

        List<Map<String, Object>> addedSkills = (List<Map<String, Object>>) delta.get("addedSkills");
        assertEquals(2, addedSkills.size());
        assertEquals("SK03", addedSkills.get(0).get("skillId"));
        assertEquals("add", addedSkills.get(0).get("action"));
        assertEquals("proficient", addedSkills.get(0).get("targetLevel"));
        assertEquals(45, addedSkills.get(0).get("hours"));
        assertEquals("SK02", addedSkills.get(1).get("skillId"));
        assertEquals("upgrade", addedSkills.get(1).get("action"));
        assertEquals("proficient", addedSkills.get(1).get("targetLevel"));
        assertEquals(15, addedSkills.get(1).get("hours"));

        // J3 (salary 26000) ranked before J5 (null salary)
        assertEquals(2, samples.size());
        assertEquals("J3", samples.get(0).get("jobId"));
        assertEquals(26000L, samples.get(0).get("salaryAvg"));
        assertEquals(0.3333, (Double) samples.get(0).get("beforeScore"), 1e-4);
        assertEquals(0.6667, (Double) samples.get(0).get("afterScore"), 1e-4);
        assertEquals("J5", samples.get(1).get("jobId"));
        assertNull(samples.get(1).get("salaryAvg"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void simulateSupportsRegionAndEducationOverridesAndRejectsTooManyAddSkills() {
        when(index.get()).thenReturn(buildSnapshot("B001"));

        Map<String, Object> res = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "proficient")),
                null, null, "一线", "硕士"));

        Map<String, Object> before = (Map<String, Object>) res.get("before");
        Map<String, Object> after = (Map<String, Object>) res.get("after");
        Map<String, Object> delta = (Map<String, Object>) res.get("delta");
        List<Map<String, Object>> samples = (List<Map<String, Object>>) res.get("newlyUnlockedSamples");

        assertEquals("ALL", before.get("scopeUsed"));
        assertEquals("本科", before.get("educationLevel"));
        assertEquals(16000L, before.get("salaryMedian"));

        assertEquals("一线", after.get("scopeUsed"));
        assertEquals(false, after.get("fallback"));
        assertEquals("硕士", after.get("educationLevel"));
        assertEquals(3, after.get("totalInGroup"));
        assertEquals(2, after.get("eligible"));
        assertEquals(23000L, after.get("salaryMedian"));
        assertEquals(7000L, delta.get("salaryMedianDelta"));
        assertNull(delta.get("unlockPer15h"));

        assertEquals(1, samples.size());
        assertEquals("J4", samples.get(0).get("jobId"));
        assertEquals("硕士", samples.get(0).get("educationLevel"));

        List<ProfileSkill> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            tooMany.add(new ProfileSkill("SK01", "proficient"));
        }
        ApiException ex = assertThrows(ApiException.class, () -> careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6, List.of(), tooMany, null, null, null)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
    }

    @Test
    @SuppressWarnings("unchecked")
    void goldenStacksConsumesLouvainCommunitiesAndSymmetricCooccurLift() {
        when(index.get()).thenReturn(buildSnapshot("B001"));

        Map<String, Object> res = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"))));

        assertEquals("data_bigdata", res.get("category"));
        assertEquals("data_bigdata", res.get("scopeUsed"));
        assertEquals(false, res.get("fallback"));
        assertEquals("ALL", res.get("regionScopeUsed"));
        assertEquals(false, res.get("regionFallback"));

        List<Map<String, Object>> stacks = (List<Map<String, Object>>) res.get("stacks");
        assertEquals(2, stacks.size());

        // Community 1 (大数据计算引擎) ranks first because user owns SK01 and completing SK03+SK04 unlocks 3 jobs
        // evalJobs aligns to 本科 c.eduOkJobs (J1, J2, J3, J5; excluding 硕士 J4):
        //   hits==1: J1 (14000) -> singleMedianSalary=14000
        //   hits>=2: J2 (18000), J3 (26000), J5 (null) -> stackJobCnt=3, stackMedianSalary=22000, bundlePremium=0.5714
        Map<String, Object> top = stacks.get(0);
        assertEquals(1, top.get("communityId"));
        assertEquals("大数据计算引擎", top.get("communityLabel"));
        assertEquals(3, top.get("stackJobCnt"));
        assertEquals(22000L, top.get("stackMedianSalary"));
        assertEquals(14000L, top.get("singleMedianSalary"));
        assertEquals(0.5714, (Double) top.get("bundlePremium"), 1e-4);
        assertEquals(3, top.get("unlockJobs"));
        assertEquals(105, top.get("missingHours"));
        assertEquals(0.3333, (Double) top.get("completion"), 1e-4);
        assertEquals(2.4667, (Double) top.get("avgLift"), 1e-4);

        List<Map<String, Object>> owned = (List<Map<String, Object>>) top.get("ownedSkills");
        assertEquals(1, owned.size());
        assertEquals("SK01", owned.get(0).get("skillId"));
        assertEquals("proficient", owned.get(0).get("userLevel"));

        List<Map<String, Object>> missing = (List<Map<String, Object>>) top.get("missingSkills");
        assertEquals(2, missing.size());
        Map<String, Object> spark = missing.stream().filter(m -> "SK03".equals(m.get("skillId"))).findFirst().orElseThrow();
        assertEquals("Python", spark.get("topAnchor"));
        assertEquals(2.4, (Double) spark.get("lift"), 1e-4);
        assertEquals(0.6, (Double) spark.get("conf"), 1e-4);
        assertEquals(120L, spark.get("pairCnt"));

        // Community 2 has no bridge to SK01, so missing skills fall back to internal community Lift anchors
        Map<String, Object> second = stacks.get(1);
        assertEquals(2, second.get("communityId"));
        List<Map<String, Object>> secondMissing = (List<Map<String, Object>>) second.get("missingSkills");
        Map<String, Object> pytorch = secondMissing.stream().filter(m -> "SK07".equals(m.get("skillId"))).findFirst().orElseThrow();
        assertEquals("LangChain", pytorch.get("topAnchor"));
        assertEquals(2.9, (Double) pytorch.get("lift"), 1e-4);
        assertEquals(0.65, (Double) pytorch.get("conf"), 1e-4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void goldenStacksFallsBackToAllWhenCategoryHasFewCommunityNodesAndWorksWithZeroSkills() {
        when(index.get()).thenReturn(buildSnapshot("B001"));

        Map<String, Object> res = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "niche_ops", "ALL", "本科", 0.6, List.of()));

        assertEquals("niche_ops", res.get("category"));
        assertEquals("ALL", res.get("scopeUsed"));
        assertEquals(true, res.get("fallback"));
        assertEquals("ALL", res.get("regionScopeUsed"));
        assertEquals(false, res.get("regionFallback"));

        List<Map<String, Object>> stacks = (List<Map<String, Object>>) res.get("stacks");
        assertEquals(2, stacks.size());
        assertTrue(stacks.stream().anyMatch(s -> Integer.valueOf(10).equals(s.get("communityId"))));
        assertTrue(stacks.stream().anyMatch(s -> Integer.valueOf(20).equals(s.get("communityId"))));

        // Zero-skill user still gets intra-community Lift anchor populated
        Map<String, Object> dataStack = stacks.stream()
                .filter(s -> Integer.valueOf(10).equals(s.get("communityId")))
                .findFirst()
                .orElseThrow();
        List<Map<String, Object>> missing = (List<Map<String, Object>>) dataStack.get("missingSkills");
        assertEquals(3, missing.size());
        assertNotNull(missing.get(0).get("topAnchor"));
        assertNotNull(missing.get(0).get("lift"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void diagnoseSummaryCacheInvalidatesWhenSnapshotBatchKeyChanges() throws Exception {
        ObjectMapper om = new ObjectMapper();
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        when(llm.callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), any(), eq(1L)))
                .thenReturn(om.readTree("{\"text\":\"批次1诊断解读\"}"))
                .thenReturn(om.readTree("{\"text\":\"批次2诊断解读\"}"));

        Snapshot snap1 = buildSnapshot("BATCH_001");
        Snapshot snap2 = buildSnapshot("BATCH_002");
        when(index.get()).thenReturn(snap1, snap1, snap2);

        CareerService.DiagnoseReq req = new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科",
                List.of(new ProfileSkill("SK01", "proficient")), 0.6, null, null);

        Map<String, Object> d1 = careerService.diagnose(1L, req);
        Map<String, Object> d2 = careerService.diagnose(1L, req);
        Map<String, Object> d3 = careerService.diagnose(1L, req);

        assertEquals("批次1诊断解读", ((Map<String, Object>) d1.get("summary")).get("text"));
        assertEquals("批次1诊断解读", ((Map<String, Object>) d2.get("summary")).get("text"));
        assertEquals("批次2诊断解读", ((Map<String, Object>) d3.get("summary")).get("text"));
        verify(llm, times(2)).callJson(anyString(), anyString(), any(), eq(1L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void rejectsTinyPositiveNaNAndInfinityThetaAcrossCareerEndpoints() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(jdbc.queryForList(eq("SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?"), eq(1L)))
                .thenReturn(List.of());

        for (double badTheta : new double[]{1e-10, 0.0, -0.5, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.01}) {
            ApiException diagEx = assertThrows(ApiException.class, () -> careerService.diagnose(1L,
                    new CareerService.DiagnoseReq("data_bigdata", "ALL", "本科", List.of(), badTheta, null, null)));
            assertEquals(HttpStatus.BAD_REQUEST, diagEx.status());
            assertTrue(diagEx.getMessage().contains("[0.01, 1]"));

            ApiException cmpEx = assertThrows(ApiException.class, () -> careerService.compareTracks(1L,
                    new CareerService.CompareTracksReq("ALL", "本科", badTheta, List.of())));
            assertEquals(HttpStatus.BAD_REQUEST, cmpEx.status());

            ApiException simEx = assertThrows(ApiException.class, () -> careerService.simulate(1L,
                    new CareerService.SimulateReq("data_bigdata", "ALL", "本科", badTheta, List.of(), null, null, null, null)));
            assertEquals(HttpStatus.BAD_REQUEST, simEx.status());

            ApiException gsEx = assertThrows(ApiException.class, () -> careerService.goldenStacks(1L,
                    new CareerService.GoldenStacksReq("data_bigdata", "ALL", "本科", badTheta, List.of())));
            assertEquals(HttpStatus.BAD_REQUEST, gsEx.status());
        }

        // Minimum valid theta = 0.01 with zero skills still produces 0 eligible jobs (score > 0 guard)
        Map<String, Object> minThetaDiag = careerService.diagnose(1L,
                new CareerService.DiagnoseReq("data_bigdata", "ALL", "本科", List.of(), 0.01, null, null));
        assertEquals(0, minThetaDiag.get("eligible"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareTracksSetsNoRecommendedTrackWhenUserHasEmptySkills() {
        when(index.get()).thenReturn(buildSnapshot("B001"));
        when(jdbc.queryForList(eq("SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?"), eq(1L)))
                .thenReturn(List.of());

        Map<String, Object> res = careerService.compareTracks(1L,
                new CareerService.CompareTracksReq("ALL", "本科", 0.6, List.of()));

        List<Map<String, Object>> tracks = (List<Map<String, Object>>) res.get("tracks");
        assertEquals(3, tracks.size());
        for (Map<String, Object> track : tracks) {
            assertEquals(0.0, (Double) track.get("match"), 1e-6);
            assertEquals(0, track.get("eligible"));
            assertEquals(false, track.get("recommended"));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void simulateHandlesRemoveSkillsOverlapUpgradeOnlyFamiliarHalfHoursAndRegionOverride() {
        when(index.get()).thenReturn(buildSnapshot("B001"));

        // 1) Overlap between addSkills and removeSkillIds (even with whitespace) -> 400
        ApiException overlapEx = assertThrows(ApiException.class, () -> careerService.simulate(1L,
                new CareerService.SimulateReq("data_bigdata", "ALL", "本科", 0.6,
                        List.of(new ProfileSkill("SK01", "proficient")),
                        List.of(new ProfileSkill("SK01", "proficient")),
                        List.of(" SK01 "), null, null)));
        assertEquals(HttpStatus.BAD_REQUEST, overlapEx.status());
        assertTrue(overlapEx.getMessage().contains("不能同时新增和移除"));

        // 2) Removing an actually-owned skill invalidates unlockPer15h even when adding a new skill
        Map<String, Object> removedRes = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill(" SK01 ", "proficient"), new ProfileSkill("SK02", "proficient")),
                List.of(new ProfileSkill(" SK03 ", "proficient")),
                List.of(" SK02 "), null, null));
        Map<String, Object> removedBefore = (Map<String, Object>) removedRes.get("before");
        Map<String, Object> removedAfter = (Map<String, Object>) removedRes.get("after");
        Map<String, Object> removedDelta = (Map<String, Object>) removedRes.get("delta");
        assertEquals(2, removedBefore.get("eligible"));
        assertEquals(3, removedAfter.get("eligible"));
        assertEquals(1, removedDelta.get("eligibleDelta"));
        assertEquals(45, removedDelta.get("addedHours"));
        assertNull(removedDelta.get("unlockPer15h"));

        // 3) Upgrade-only (familiar -> proficient): hours = half cost, action="upgrade", unlockPer15h == null
        Map<String, Object> upgradeRes = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "familiar")),
                List.of(new ProfileSkill("SK02", "proficient")),
                null, null, null));
        Map<String, Object> upgradeDelta = (Map<String, Object>) upgradeRes.get("delta");
        assertEquals(0.15, (Double) upgradeDelta.get("matchDelta"), 1e-6);
        assertEquals(0, upgradeDelta.get("eligibleDelta"));
        assertEquals(15, upgradeDelta.get("addedHours"));
        assertNull(upgradeDelta.get("unlockPer15h"));
        List<Map<String, Object>> upgradeAdded = (List<Map<String, Object>>) upgradeDelta.get("addedSkills");
        assertEquals(1, upgradeAdded.size());
        assertEquals("upgrade", upgradeAdded.get(0).get("action"));
        assertEquals("proficient", upgradeAdded.get(0).get("targetLevel"));

        // 4) New familiar skill (none -> familiar): half hours (3*15/2 = 22), action="add", targetLevel="familiar"
        Map<String, Object> famRes = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "familiar")),
                List.of(new ProfileSkill("SK03", "familiar")),
                null, null, null));
        Map<String, Object> famDelta = (Map<String, Object>) famRes.get("delta");
        assertEquals(2, famDelta.get("eligibleDelta"));
        assertEquals(22, famDelta.get("addedHours"));
        assertEquals(1.36, (Double) famDelta.get("unlockPer15h"), 1e-6);
        List<Map<String, Object>> famAdded = (List<Map<String, Object>>) famDelta.get("addedSkills");
        assertEquals(1, famAdded.size());
        assertEquals("SK03", famAdded.get(0).get("skillId"));
        assertEquals(22, famAdded.get(0).get("hours"));
        assertEquals("add", famAdded.get(0).get("action"));
        assertEquals("familiar", famAdded.get(0).get("targetLevel"));

        // 5) Adding skill + overrideRegionScope -> unlockPer15h == null because region changed
        Map<String, Object> overrideRes = careerService.simulate(1L, new CareerService.SimulateReq(
                "data_bigdata", "ALL", "本科", 0.6,
                List.of(new ProfileSkill("SK01", "proficient"), new ProfileSkill("SK02", "proficient")),
                List.of(new ProfileSkill("SK03", "proficient")),
                null, "一线", null));
        Map<String, Object> overrideDelta = (Map<String, Object>) overrideRes.get("delta");
        assertEquals(45, overrideDelta.get("addedHours"));
        assertNull(overrideDelta.get("unlockPer15h"));

        // 6) baseSkills and removeSkillIds cap at 200
        List<ProfileSkill> tooManyBase = new ArrayList<>();
        List<String> tooManyRem = new ArrayList<>();
        for (int i = 0; i < 201; i++) {
            tooManyBase.add(new ProfileSkill("SK01", "proficient"));
            tooManyRem.add("SK01");
        }
        ApiException baseCapEx = assertThrows(ApiException.class, () -> careerService.simulate(1L,
                new CareerService.SimulateReq("data_bigdata", "ALL", "本科", 0.6, tooManyBase, null, null, null, null)));
        assertEquals(HttpStatus.BAD_REQUEST, baseCapEx.status());

        ApiException remCapEx = assertThrows(ApiException.class, () -> careerService.simulate(1L,
                new CareerService.SimulateReq("data_bigdata", "ALL", "本科", 0.6, List.of(), null, tooManyRem, null, null)));
        assertEquals(HttpStatus.BAD_REQUEST, remCapEx.status());
    }

    @Test
    @SuppressWarnings("unchecked")
    void goldenStacksFallsBackOnInactiveOrSingletonNodesExposesRegionFallbackAndUsesReverseConf() {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "SQL", "language", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK03", "Spark", "tool", "bigdata", "大数据与数仓", "none", 3, "active"),
                new SkillDict.Skill("SK04", "Flink", "tool", "bigdata", "大数据与数仓", "none", 4, "active"),
                new SkillDict.Skill("SK05", "Java", "language", "lang", "编程语言", "none", 3, "active"),
                new SkillDict.Skill("SK06", "Spring Boot", "framework", "backend", "后端框架与中间件", "none", 3, "active"),
                new SkillDict.Skill("SK10", "LegacyA", "tool", "other", "其他", "none", 2, "inactive"),
                new SkillDict.Skill("SK11", "LegacyB", "tool", "other", "其他", "none", 2, "inactive")
        );
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());

        Map<String, String> categoryCn = new LinkedHashMap<>();
        categoryCn.put("inactive_cat", "含停用技能方向");
        categoryCn.put("singleton_cat", "全孤立节点方向");
        categoryCn.put("data_bigdata", "数据/大数据");

        Map<String, Integer> eduRank = Map.of("大专", 1, "本科", 2, "硕士", 3);

        List<Snapshot.GroupSkill> bigdataAll = List.of(
                new Snapshot.GroupSkill("SK01", "Python", "lang", 40, 0.85, 0.8, 0.1, 0.8, 1),
                new Snapshot.GroupSkill("SK03", "Spark", "bigdata", 40, 0.60, 0.7, 0.2, 0.5, 2),
                new Snapshot.GroupSkill("SK04", "Flink", "bigdata", 40, 0.40, 0.6, 0.25, 0.3, 3)
        );
        Map<String, List<Snapshot.GroupSkill>> groups = Map.of(
                "inactive_cat|ALL", bigdataAll,
                "singleton_cat|ALL", bigdataAll,
                "singleton_cat|一线", List.of(
                        new Snapshot.GroupSkill("SK01", "Python", "lang", 35, 0.85, 0.8, 0.1, 0.8, 1)),
                "data_bigdata|ALL", bigdataAll
        );

        List<Snapshot.Job> jobs = List.of(
                job("J1", "大数据岗一线本科", "甲", "data_bigdata", "北京", "一线", 2, "本科", 20000L,
                        Map.of("SK01", 1.0, "SK03", 1.0)),
                job("J2", "大数据岗新一线本科", "乙", "data_bigdata", "杭州", "新一线", 2, "本科", 15000L,
                        Map.of("SK01", 1.0, "SK03", 1.0)),
                job("J3", "大数据岗一线硕士", "丙", "data_bigdata", "上海", "一线", 3, "硕士", 35000L,
                        Map.of("SK01", 1.0, "SK03", 1.0)),
                job("J4", "单技能一线本科", "丁", "data_bigdata", "北京", "一线", 2, "本科", 12000L,
                        Map.of("SK01", 1.0))
        );
        Map<String, Snapshot.Job> jobById = new LinkedHashMap<>();
        Map<String, List<Snapshot.Job>> jobsBySkill = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            jobById.put(j.jobId(), j);
            j.lv().keySet().forEach(sid -> jobsBySkill.computeIfAbsent(sid, k -> new ArrayList<>()).add(j));
        }

        Map<String, List<Snapshot.CommunityNode>> communitiesByScope = new LinkedHashMap<>();
        // 6 raw nodes, but 2 are inactive -> only 4 active nodes (< 6) -> must fall back to ALL
        communitiesByScope.put("inactive_cat", List.of(
                new Snapshot.CommunityNode("inactive_cat", "SK01", "Python", 1, "栈1", 2, 5.0, 0.2),
                new Snapshot.CommunityNode("inactive_cat", "SK02", "SQL", 1, "栈1", 2, 4.0, 0.1),
                new Snapshot.CommunityNode("inactive_cat", "SK03", "Spark", 2, "栈2", 2, 5.0, 0.2),
                new Snapshot.CommunityNode("inactive_cat", "SK04", "Flink", 2, "栈2", 2, 4.0, 0.1),
                new Snapshot.CommunityNode("inactive_cat", "SK10", "LegacyA", 3, "停用栈", 1, 2.0, 0.0),
                new Snapshot.CommunityNode("inactive_cat", "SK11", "LegacyB", 3, "停用栈", 1, 2.0, 0.0)
        ));
        // 6 active nodes, all in singleton communities (size == 1) -> valid byComm is empty -> must fall back to ALL
        communitiesByScope.put("singleton_cat", List.of(
                new Snapshot.CommunityNode("singleton_cat", "SK01", "Python", 1, "孤1", 1, 5.0, 0.1),
                new Snapshot.CommunityNode("singleton_cat", "SK02", "SQL", 2, "孤2", 1, 4.0, 0.1),
                new Snapshot.CommunityNode("singleton_cat", "SK03", "Spark", 3, "孤3", 1, 4.0, 0.1),
                new Snapshot.CommunityNode("singleton_cat", "SK04", "Flink", 4, "孤4", 1, 3.0, 0.1),
                new Snapshot.CommunityNode("singleton_cat", "SK05", "Java", 5, "孤5", 1, 3.0, 0.1),
                new Snapshot.CommunityNode("singleton_cat", "SK06", "Spring Boot", 6, "孤6", 1, 3.0, 0.1)
        ));
        // Valid 6 active nodes in 2 communities of 3
        communitiesByScope.put("data_bigdata", List.of(
                new Snapshot.CommunityNode("data_bigdata", "SK01", "Python", 1, "计算核心", 3, 10.0, 0.4),
                new Snapshot.CommunityNode("data_bigdata", "SK03", "Spark", 1, "计算核心", 3, 9.0, 0.3),
                new Snapshot.CommunityNode("data_bigdata", "SK04", "Flink", 1, "计算核心", 2, 8.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK02", "SQL", 2, "后端数据", 2, 7.0, 0.2),
                new Snapshot.CommunityNode("data_bigdata", "SK05", "Java", 2, "后端数据", 2, 6.0, 0.15),
                new Snapshot.CommunityNode("data_bigdata", "SK06", "Spring Boot", 2, "后端数据", 2, 5.0, 0.1)
        ));
        communitiesByScope.put("ALL", List.of(
                new Snapshot.CommunityNode("ALL", "SK01", "Python", 10, "全局数据栈", 3, 12.0, 0.5),
                new Snapshot.CommunityNode("ALL", "SK03", "Spark", 10, "全局数据栈", 3, 10.0, 0.4),
                new Snapshot.CommunityNode("ALL", "SK04", "Flink", 10, "全局数据栈", 2, 8.0, 0.2),
                new Snapshot.CommunityNode("ALL", "SK02", "SQL", 20, "全局后端栈", 2, 7.0, 0.2),
                new Snapshot.CommunityNode("ALL", "SK05", "Java", 20, "全局后端栈", 2, 6.0, 0.2),
                new Snapshot.CommunityNode("ALL", "SK06", "Spring Boot", 20, "全局后端栈", 2, 5.0, 0.1)
        ));

        // Asymmetric confidence: P(Spark | Python) = 0.25, P(Python | Spark) = 0.88
        Map<String, List<Snapshot.CooccurEdge>> co = new LinkedHashMap<>();
        addSymmetricEdge(co, "SK01", "Python", "SK03", "Spark", 100, 0.20, 0.25, 0.88, 2.6);
        addSymmetricEdge(co, "SK03", "Spark", "SK04", "Flink", 70, 0.14, 0.45, 0.80, 3.0);

        Map<String, Map<String, List<Snapshot.CooccurEdge>>> cooccurByScope = Map.of(
                "data_bigdata", co,
                "ALL", co
        );
        Snapshot snap = new Snapshot(true, LocalDateTime.now(),
                new Snapshot.Batch(1L, "B_EDGE", "2026-05-01", LocalDateTime.of(2026, 5, 1, 12, 0), "demo"),
                dict, List.of(), Map.of(), Map.of(), groups, jobs, jobById, jobsBySkill, Map.of(),
                categoryCn, eduRank, List.of(), Map.of(), Map.of(), communitiesByScope, cooccurByScope);
        when(index.get()).thenReturn(snap);

        // 1) Inactive nodes drop active count below 6 -> triggers ALL fallback
        Map<String, Object> inactiveRes = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "inactive_cat", "ALL", "本科", 0.6, List.of(new ProfileSkill("SK01", "proficient"))));
        assertEquals("ALL", inactiveRes.get("scopeUsed"));
        assertEquals(true, inactiveRes.get("fallback"));
        assertEquals("ALL", inactiveRes.get("regionScopeUsed"));
        assertEquals(false, inactiveRes.get("regionFallback"));

        // 2) Singleton communities leave empty valid byComm -> triggers ALL fallback, and evalJobs filters by 一线 & 本科
        Map<String, Object> singletonRes = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "singleton_cat", "一线", "本科", 0.6, List.of(new ProfileSkill("SK01", "proficient"))));
        assertEquals("ALL", singletonRes.get("scopeUsed"));
        assertEquals(true, singletonRes.get("fallback"));
        assertEquals("一线", singletonRes.get("regionScopeUsed"));
        assertEquals(false, singletonRes.get("regionFallback"));
        List<Map<String, Object>> singletonStacks = (List<Map<String, Object>>) singletonRes.get("stacks");
        Map<String, Object> globalDataStack = singletonStacks.stream()
                .filter(s -> Integer.valueOf(10).equals(s.get("communityId"))).findFirst().orElseThrow();
        // Only J1 (一线, 本科, 20k) hits >=2 and J4 (一线, 本科, 12k) hits ==1 (J2 新一线 and J3 硕士 excluded)
        assertEquals(1, globalDataStack.get("stackJobCnt"));
        assertEquals(20000L, globalDataStack.get("stackMedianSalary"));
        assertEquals(12000L, globalDataStack.get("singleMedianSalary"));

        // 3) Region fallback visibility + directional conf = P(missing | anchor) in both directions
        Map<String, Object> ownPython = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "data_bigdata", "新一线", "本科", 0.6, List.of(new ProfileSkill("SK01", "proficient"))));
        assertEquals("data_bigdata", ownPython.get("scopeUsed"));
        assertEquals(false, ownPython.get("fallback"));
        assertEquals("ALL", ownPython.get("regionScopeUsed"));
        assertEquals(true, ownPython.get("regionFallback"));
        Map<String, Object> comm1Python = ((List<Map<String, Object>>) ownPython.get("stacks")).stream()
                .filter(s -> Integer.valueOf(1).equals(s.get("communityId"))).findFirst().orElseThrow();
        Map<String, Object> missingSpark = ((List<Map<String, Object>>) comm1Python.get("missingSkills")).stream()
                .filter(m -> "SK03".equals(m.get("skillId"))).findFirst().orElseThrow();
        assertEquals("Python", missingSpark.get("topAnchor"));
        assertEquals(0.25, (Double) missingSpark.get("conf"), 1e-4);

        Map<String, Object> ownSpark = careerService.goldenStacks(1L, new CareerService.GoldenStacksReq(
                "data_bigdata", "ALL", "本科", 0.6, List.of(new ProfileSkill("SK03", "proficient"))));
        Map<String, Object> comm1Spark = ((List<Map<String, Object>>) ownSpark.get("stacks")).stream()
                .filter(s -> Integer.valueOf(1).equals(s.get("communityId"))).findFirst().orElseThrow();
        Map<String, Object> missingPython = ((List<Map<String, Object>>) comm1Spark.get("missingSkills")).stream()
                .filter(m -> "SK01".equals(m.get("skillId"))).findFirst().orElseThrow();
        assertEquals("Spark", missingPython.get("topAnchor"));
        assertEquals(0.88, (Double) missingPython.get("conf"), 1e-4);
    }

    @Test
    @SuppressWarnings("unchecked")
    void indexReloadListenerClearsSummaryCacheImmediately() throws Exception {
        ArgumentCaptor<Consumer<Snapshot>> listenerCaptor = ArgumentCaptor.forClass(Consumer.class);
        verify(index).onReload(listenerCaptor.capture());

        ObjectMapper om = new ObjectMapper();
        when(llm.enabled()).thenReturn(true);
        when(llm.model()).thenReturn("qwen-test");
        when(llm.callJson(eq("diagnose_summary"), eq("diagnosis_summary.v1"), any(), eq(1L)))
                .thenReturn(om.readTree("{\"text\":\"重载前解读\"}"))
                .thenReturn(om.readTree("{\"text\":\"重载后解读\"}"));

        Snapshot snap = buildSnapshot("SAME_BATCH");
        when(index.get()).thenReturn(snap);

        CareerService.DiagnoseReq req = new CareerService.DiagnoseReq(
                "data_bigdata", "ALL", "本科",
                List.of(new ProfileSkill("SK01", "proficient")), 0.6, null, null);

        Map<String, Object> d1 = careerService.diagnose(1L, req);
        Map<String, Object> d2 = careerService.diagnose(1L, req);
        assertEquals("重载前解读", ((Map<String, Object>) d1.get("summary")).get("text"));
        assertEquals("重载前解读", ((Map<String, Object>) d2.get("summary")).get("text"));

        listenerCaptor.getValue().accept(snap);
        Map<String, Object> d3 = careerService.diagnose(1L, req);
        assertEquals("重载后解读", ((Map<String, Object>) d3.get("summary")).get("text"));
        assertFalse(((Map<String, Object>) d3.get("summary")).get("text").equals("重载前解读"));
        verify(llm, times(2)).callJson(anyString(), anyString(), any(), eq(1L));
    }
}
