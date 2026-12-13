package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.PageResult;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.security.RequestTraceFilter;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class JobSearchAndFilterOptTest {
    @Mock
    private IndexService index;
    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private NamedParameterJdbcTemplate named;

    private JobService jobService;

    @BeforeEach
    void setUp() {
        jobService = new JobService(index, jdbc, named);
    }

    private static Map<String, Integer> stdEduRank() {
        Map<String, Integer> edu = new LinkedHashMap<>();
        edu.put("不限", 0);
        edu.put("大专", 1);
        edu.put("本科", 2);
        edu.put("硕士", 3);
        edu.put("博士", 4);
        return edu;
    }

    private static Snapshot buildSnapshot(List<Snapshot.Job> jobs, Map<String, List<Snapshot.Job>> jobsBySkill) {
        SkillDict dict = new SkillDict(List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "Spark", "framework", "bigdata", "大数据与数仓", "bigdata_base", 3, "active"),
                new SkillDict.Skill("SK03", "Flink", "framework", "bigdata", "大数据与数仓", "bigdata_base", 4, "active")
        ), List.of(), Set.of());
        Map<String, Snapshot.Job> byId = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            byId.put(j.jobId(), j);
        }
        return new Snapshot(true, LocalDateTime.now(), null, dict, List.of(), Map.of(), Map.of(),
                Map.of(), jobs, byId, jobsBySkill, Map.of(),
                Map.of("data_bigdata", "大数据开发", "backend", "后端开发"), stdEduRank());
    }

    private static Map<String, Object> briefRow(String jobId, String title, String city, String postedDate, long salaryAvg) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("job_id", jobId);
        r.put("job_title", title);
        r.put("company_name", "星河科技");
        r.put("city", city);
        r.put("city_tier", "一线");
        r.put("job_category", "data_bigdata");
        r.put("category_cn", "大数据开发");
        r.put("education_level", "本科");
        r.put("exp_bucket", "1-3年");
        r.put("salary_text", (salaryAvg / 1000) + "K");
        r.put("salary_min", salaryAvg - 2000);
        r.put("salary_max", salaryAvg + 2000);
        r.put("salary_avg", salaryAvg);
        r.put("has_salary", 1);
        r.put("is_fresh_friendly", 1);
        r.put("is_ai_related", 0);
        r.put("posted_date", postedDate);
        return r;
    }

    // ---------------------------------------------------------------- JobService.match() optimization tests

    @Test
    void matchReturnsEmptyImmediatelyOnEmptySkillsWithoutDbOrIndexScan() {
        PageResult<Map<String, Object>> emptyListRes = jobService.match(7L,
                new JobService.MatchQuery(List.of(), null, null, null, null, 0.6, 1, 20));
        assertEquals(0L, emptyListRes.total());
        assertTrue(emptyListRes.items().isEmpty());
        assertEquals(1, emptyListRes.page());
        assertEquals(20, emptyListRes.size());

        List<JobService.ProfileSkill> onlyBlank = Arrays.asList(null, new JobService.ProfileSkill("   ", "proficient"));
        PageResult<Map<String, Object>> blankSkillsRes = jobService.match(7L,
                new JobService.MatchQuery(onlyBlank, null, null, null, null, 0.6, 2, 10));
        assertEquals(0L, blankSkillsRes.total());
        assertTrue(blankSkillsRes.items().isEmpty());
        assertEquals(2, blankSkillsRes.page());
        assertEquals(10, blankSkillsRes.size());

        verifyNoInteractions(index, jdbc, named);

        // When skills is null and user's DB skill profile is empty, short-circuit before student_target or index scan.
        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(String.class), eq(7L)))
                .thenReturn(List.of());
        PageResult<Map<String, Object>> emptyProfileRes = jobService.match(7L,
                new JobService.MatchQuery(null, null, null, null, null, 0.6, 1, 20));
        assertEquals(0L, emptyProfileRes.total());
        assertTrue(emptyProfileRes.items().isEmpty());
        verify(jdbc, never()).queryForList(contains("FROM student_target"), eq(String.class), eq(7L));
        verifyNoInteractions(index, named);
    }

    @Test
    void matchUsesInvertedIndexUnionWithDeduplicationAndDeterministicSort() {
        Snapshot.Job j1 = new Snapshot.Job("J1", "全栈大数据", "A", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 16000L, 20000L, 18000L, "2026-05-01", Map.of("SK01", 1.0, "SK02", 0.5), 1.5);
        Snapshot.Job j2 = new Snapshot.Job("J2", "数仓开发", "B", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-02", Map.of("SK01", 1.0, "SK03", 1.0), 2.0);
        Snapshot.Job j3 = new Snapshot.Job("J3", "实时计算", "C", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 22000L, 28000L, 25000L, "2026-05-03", Map.of("SK02", 1.0, "SK03", 1.0), 2.0);
        Snapshot.Job jOtherCity = new Snapshot.Job("J_SH", "上海岗", "D", "data_bigdata", "上海", "上海", "一线",
                2, "本科", 0, true, 20000L, 25000L, 22000L, "2026-05-04", Map.of("SK01", 1.0), 1.0);
        // Placed ONLY in snap.jobs (not in snap.jobsBySkill) to prove match() uses the inverted index rather than full scan.
        Snapshot.Job jUnindexed = new Snapshot.Job("J_UNINDEXED", "未建倒排岗", "E", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 30000L, 40000L, 35000L, "2026-05-05", Map.of("SK01", 1.0), 1.0);

        Map<String, List<Snapshot.Job>> bySkill = new LinkedHashMap<>();
        bySkill.put("SK01", List.of(j1, j2, jOtherCity));
        bySkill.put("SK02", List.of(j1, j3)); // j1 overlaps SK01 & SK02 -> must be deduplicated
        bySkill.put("SK03", List.of(j2, j3));

        Snapshot snap = buildSnapshot(List.of(j1, j2, j3, jOtherCity, jUnindexed), bySkill);
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(7L))).thenReturn(List.of("本科"));
        when(named.queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap())).thenReturn(List.of(
                briefRow("J2", "数仓开发", "北京", "2026-05-02", 20000L),
                briefRow("J1", "全栈大数据", "北京", "2026-05-01", 18000L),
                briefRow("J3", "实时计算", "北京", "2026-05-03", 25000L)
        ));

        PageResult<Map<String, Object>> res = jobService.match(7L, new JobService.MatchQuery(
                List.of(new JobService.ProfileSkill("SK01", "proficient"),
                        new JobService.ProfileSkill("SK02", "familiar")),
                null, "北京", null, null, 0.6, 1, 20));

        assertEquals(3L, res.total());
        assertEquals(3, res.items().size());
        // Order: J1 (score 1.0) -> J3 (score 0.5, salary 25000) -> J2 (score 0.5, salary 20000); J_UNINDEXED & J_SH excluded.
        assertEquals(List.of("J1", "J3", "J2"),
                res.items().stream().map(m -> (String) m.get("jobId")).toList());
        assertEquals(1.0, res.items().get(0).get("matchScore"));
        assertEquals(true, res.items().get(0).get("eligible"));
        assertEquals(0.5, res.items().get(1).get("matchScore"));
        assertEquals(false, res.items().get(1).get("eligible"));
        assertEquals(0.5, res.items().get(2).get("matchScore"));
    }

    @Test
    void matchFallsBackToSnapJobsWhenJobsBySkillEmpty() {
        Snapshot.Job j1 = new Snapshot.Job("J1", "岗位1", "A", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-01", Map.of("SK01", 1.0), 1.0);
        Snapshot.Job j2 = new Snapshot.Job("J2", "岗位2", "B", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-02", Map.of("SK01", 1.0, "SK02", 1.0), 2.0);
        Snapshot snap = buildSnapshot(List.of(j1, j2), Map.of());
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(8L))).thenReturn(List.of());
        when(named.queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap())).thenReturn(List.of(
                briefRow("J1", "岗位1", "北京", "2026-05-01", 18000L),
                briefRow("J2", "岗位2", "北京", "2026-05-02", 20000L)
        ));

        PageResult<Map<String, Object>> res = jobService.match(8L, new JobService.MatchQuery(
                List.of(new JobService.ProfileSkill("SK01", "proficient")),
                null, null, null, null, 0.6, 1, 20));

        assertEquals(2L, res.total());
        assertEquals(List.of("J1", "J2"),
                res.items().stream().map(m -> (String) m.get("jobId")).toList());
        assertEquals(1.0, res.items().get(0).get("matchScore"));
        assertEquals(0.5, res.items().get(1).get("matchScore"));
    }

    @Test
    void matchTrimsSkillIdAndFiltersAndRejectsNullQuery() {
        ApiException nullEx = assertThrows(ApiException.class, () -> jobService.match(9L, null));
        assertEquals(HttpStatus.BAD_REQUEST, nullEx.status());
        verifyNoInteractions(index, jdbc, named);

        Snapshot.Job jHit = new Snapshot.Job("J_HIT", "大数据开发", "A", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 24000L, 21000L, "2026-05-05", Map.of("SK01", 1.0), 1.0);
        Snapshot.Job jOtherCity = new Snapshot.Job("J_SH", "上海岗", "B", "data_bigdata", "上海", "上海", "一线",
                2, "本科", 0, true, 18000L, 24000L, 21000L, "2026-05-05", Map.of("SK01", 1.0), 1.0);
        Snapshot snap = buildSnapshot(List.of(jHit, jOtherCity), Map.of("SK01", List.of(jHit, jOtherCity)));
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(9L))).thenReturn(List.of("本科"));
        when(named.queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap())).thenReturn(List.of(
                briefRow("J_HIT", "大数据开发", "北京", "2026-05-05", 21000L)
        ));

        PageResult<Map<String, Object>> res = jobService.match(9L, new JobService.MatchQuery(
                List.of(new JobService.ProfileSkill("  SK01  ", "proficient")),
                "  data_bigdata  ", "  北京  ", "  一线  ", true, 0.6, 1, 20));
        assertEquals(1L, res.total());
        assertEquals(List.of("J_HIT"), res.items().stream().map(m -> (String) m.get("jobId")).toList());
        assertEquals(1.0, res.items().get(0).get("matchScore"));
    }

    // ---------------------------------------------------------------- JobService.search() optimization & guard tests

    @Test
    void searchRejectsKeywordOver100CharsAndAcceptsBoundary100Chars() {
        String tooLong = "a".repeat(101);
        ApiException ex = assertThrows(ApiException.class, () -> jobService.search(
                new JobService.SearchQuery(tooLong, null, null, null, null, null, null, null, null, null, 1, 20)));
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
        assertEquals("搜索关键词不超过 100 字", ex.getMessage());
        verifyNoInteractions(index, jdbc, named);

        // Exactly 100 chars after strip() is valid.
        String boundary = "  " + "b".repeat(100) + "  ";
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(0L);
        PageResult<Map<String, Object>> ok = jobService.search(
                new JobService.SearchQuery(boundary, null, null, null, null, null, null, null, null, null, 1, 20));
        assertEquals(0L, ok.total());
        assertTrue(ok.items().isEmpty());
        verify(named, never()).queryForList(anyString(), anyMap());
    }

    @Test
    void searchShortCircuitsSelectWhenCountZeroOrOffsetOutOfRange() {
        // Case 1: COUNT(*) == 0
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(0L);
        PageResult<Map<String, Object>> zeroRes = jobService.search(
                new JobService.SearchQuery(null, "backend", null, null, null, null, null, null, null, null, 1, 20));
        assertEquals(0L, zeroRes.total());
        assertTrue(zeroRes.items().isEmpty());

        // Case 2: offset >= total (page=2, size=20 -> offset=20 >= 20)
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(20L);
        PageResult<Map<String, Object>> oobRes = jobService.search(
                new JobService.SearchQuery(null, "backend", null, null, null, null, null, null, null, null, 2, 20));
        assertEquals(20L, oobRes.total());
        assertTrue(oobRes.items().isEmpty());
        assertEquals(2, oobRes.page());
        assertEquals(20, oobRes.size());

        verify(named, never()).queryForList(anyString(), anyMap());
        verifyNoInteractions(index);
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchUsesInMemoryFastPathForPureSkillDrilldownWithExactFilterAndSort() {
        Map<String, Double> lv = Map.of("SK01", 1.0);
        Snapshot.Job jNull = new Snapshot.Job("J_NULL", "无日期岗", "A", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, null, lv, 1.0);
        Snapshot.Job jB = new Snapshot.Job("J_B", "同日B", "B", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-02", lv, 1.0);
        Snapshot.Job jA = new Snapshot.Job("J_A", "同日A", "C", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-02", lv, 1.0);
        Snapshot.Job jNew = new Snapshot.Job("J_NEW", "最新岗", "D", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-10", lv, 1.0);
        Snapshot.Job jWrongCity = new Snapshot.Job("J_SH", "上海", "E", "data_bigdata", "上海", "上海", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-12", lv, 1.0);
        Snapshot.Job jWrongCat = new Snapshot.Job("J_CAT", "后端", "F", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-12", lv, 1.0);
        Snapshot.Job jWrongTier = new Snapshot.Job("J_TIER", "新一线", "G", "data_bigdata", "北京", "北京", "新一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-12", lv, 1.0);
        Snapshot.Job jWrongEdu = new Snapshot.Job("J_EDU", "硕士", "H", "data_bigdata", "北京", "北京", "一线",
                3, "硕士", 0, true, 15000L, 20000L, 18000L, "2026-05-12", lv, 1.0);
        Snapshot.Job jNotFresh = new Snapshot.Job("J_OLD", "社招", "I", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 3, false, 15000L, 20000L, 18000L, "2026-05-12", lv, 1.0);

        List<Snapshot.Job> all = List.of(jNull, jB, jA, jNew, jWrongCity, jWrongCat, jWrongTier, jWrongEdu, jNotFresh);
        Snapshot snap = buildSnapshot(all, Map.of("SK01", all));
        when(index.get()).thenReturn(snap);

        // Return DB rows in reverse order to verify briefsByIds preserves exact sorted page order.
        when(named.queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap())).thenReturn(
                List.of(
                        briefRow("J_A", "同日A", "北京", "2026-05-02", 18000L),
                        briefRow("J_NEW", "最新岗", "北京", "2026-05-10", 18000L)
                ),
                List.of(
                        briefRow("J_NULL", "无日期岗", "北京", null, 18000L),
                        briefRow("J_B", "同日B", "北京", "2026-05-02", 18000L)
                )
        );

        PageResult<Map<String, Object>> page1 = jobService.search(new JobService.SearchQuery(
                null, " data_bigdata ", " 北京 ", " 一线 ", " 本科 ", " SK01 ",
                null, null, null, true, 1, 2));
        assertEquals(4L, page1.total());
        assertEquals(1, page1.page());
        assertEquals(2, page1.size());
        assertEquals(List.of("J_NEW", "J_A"),
                page1.items().stream().map(m -> (String) m.get("jobId")).toList());

        PageResult<Map<String, Object>> page2 = jobService.search(new JobService.SearchQuery(
                null, "data_bigdata", "北京", "一线", "本科", "SK01",
                null, null, null, true, 2, 2));
        assertEquals(4L, page2.total());
        assertEquals(List.of("J_B", "J_NULL"),
                page2.items().stream().map(m -> (String) m.get("jobId")).toList());

        // Out-of-range page returns empty without querying DB at all.
        PageResult<Map<String, Object>> page3 = jobService.search(new JobService.SearchQuery(
                null, "data_bigdata", "北京", "一线", "本科", "SK01",
                null, null, null, true, 3, 2));
        assertEquals(4L, page3.total());
        assertTrue(page3.items().isEmpty());

        // Zero COUNT(*) queries on the fast path; briefsByIds called exactly twice (page 1 & page 2).
        verify(named, never()).queryForObject(anyString(), anyMap(), eq(Long.class));
        ArgumentCaptor<Map<String, Object>> idsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(named, times(2)).queryForList(contains("WHERE d.job_id IN (:ids)"), idsCaptor.capture());
        assertEquals(List.of("J_NEW", "J_A"), idsCaptor.getAllValues().get(0).get("ids"));
        assertEquals(List.of("J_B", "J_NULL"), idsCaptor.getAllValues().get(1).get("ids"));
    }

    @Test
    void searchStaysOnSqlPathWhenSkillIdAbsentOrKeywordOrSqlOnlyFilterPresent() {
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(1L);
        when(named.queryForList(contains("LIMIT :lim OFFSET :off"), anyMap())).thenReturn(List.of(
                briefRow("J1", "大数据开发", "北京", "2026-05-01", 20000L)
        ));

        // 1) No skillId -> must stay on MariaDB SQL (so jobs with 0 skills remain counted in total).
        PageResult<Map<String, Object>> noSkill = jobService.search(new JobService.SearchQuery(
                null, "data_bigdata", "北京", null, null, null, null, null, null, null, 1, 20));
        assertEquals(1L, noSkill.total());
        assertEquals(1, noSkill.items().size());

        // 2) skillId + keyword -> must stay on MariaDB SQL.
        PageResult<Map<String, Object>> withKeyword = jobService.search(new JobService.SearchQuery(
                "大数据", null, null, null, null, "SK01", null, null, null, null, 1, 20));
        assertEquals(1L, withKeyword.total());

        // 3) skillId + industry -> must stay on MariaDB SQL.
        PageResult<Map<String, Object>> withIndustry = jobService.search(new JobService.SearchQuery(
                null, null, null, null, null, "SK01", "互联网", null, null, null, 1, 20));
        assertEquals(1L, withIndustry.total());

        verify(named, times(3)).queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class));
        verify(named, times(3)).queryForList(contains("LIMIT :lim OFFSET :off"), anyMap());
        verifyNoInteractions(index);
    }

    @Test
    void searchFallsThroughToSqlOnSnapshotDriftOrEmptyJobsBySkillAndHandlesNullQuery() {
        Map<String, Double> lv = Map.of("SK01", 1.0);
        Snapshot.Job j1 = new Snapshot.Job("J1", "岗位1", "A", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 16000L, 20000L, 18000L, "2026-05-02", lv, 1.0);
        Snapshot.Job j2 = new Snapshot.Job("J2", "岗位2", "B", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", lv, 1.0);

        // Case 1: Snapshot drift — fast path expects 2 pageIds [J1, J2] but briefsByIds returns only 1 row -> falls through to SQL
        Snapshot driftSnap = buildSnapshot(List.of(j1, j2), Map.of("SK01", List.of(j1, j2)));
        when(index.get()).thenReturn(driftSnap);
        when(named.queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap())).thenReturn(List.of(
                briefRow("J1", "岗位1", "北京", "2026-05-02", 18000L)
        ));
        when(named.queryForList(contains("FROM ji_ads.srv_job_skill"), anyMap())).thenReturn(List.of());
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(2L);
        when(named.queryForList(contains("LIMIT :lim OFFSET :off"), anyMap())).thenReturn(List.of(
                briefRow("J_LIVE_1", "新批次1", "北京", "2026-05-03", 22000L),
                briefRow("J_LIVE_2", "新批次2", "北京", "2026-05-02", 20000L)
        ));

        PageResult<Map<String, Object>> driftRes = jobService.search(new JobService.SearchQuery(
                null, "data_bigdata", null, null, null, "SK01", null, null, null, null, 1, 2));
        assertEquals(2L, driftRes.total());
        assertEquals(List.of("J_LIVE_1", "J_LIVE_2"),
                driftRes.items().stream().map(m -> (String) m.get("jobId")).toList());
        verify(named, times(1)).queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap());
        verify(named, times(1)).queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class));
        verify(named, times(1)).queryForList(contains("LIMIT :lim OFFSET :off"), anyMap());

        // Case 2: snap.jobsBySkill is empty -> skips fast path completely and goes straight to live SQL
        Snapshot emptySkillIndexSnap = buildSnapshot(List.of(j1, j2), Map.of());
        when(index.get()).thenReturn(emptySkillIndexSnap);
        PageResult<Map<String, Object>> emptyIdxRes = jobService.search(new JobService.SearchQuery(
                null, "data_bigdata", null, null, null, "SK01", null, null, null, null, 1, 2));
        assertEquals(2L, emptyIdxRes.total());
        assertEquals(List.of("J_LIVE_1", "J_LIVE_2"),
                emptyIdxRes.items().stream().map(m -> (String) m.get("jobId")).toList());
        verify(named, times(1)).queryForList(contains("WHERE d.job_id IN (:ids)"), anyMap());
        verify(named, times(2)).queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class));
        verify(named, times(2)).queryForList(contains("LIMIT :lim OFFSET :off"), anyMap());

        // Case 3: null SearchQuery handled safely without NPE
        PageResult<Map<String, Object>> nullQueryRes = jobService.search(null);
        assertEquals(2L, nullQueryRes.total());
        assertEquals(1, nullQueryRes.page());
        assertEquals(20, nullQueryRes.size());
        verify(named, times(3)).queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class));
    }

    // ---------------------------------------------------------------- RequestTraceFilter tests

    @Test
    void requestTraceFilterInjectsHeadersGeneratesHexIdAndAppliesNoStoreSelectively() throws Exception {
        RequestTraceFilter filter = new RequestTraceFilter();

        // Public market path: security headers + generated 8-char hex X-Request-Id, NO Cache-Control: no-store.
        MockHttpServletRequest pubReq = new MockHttpServletRequest("GET", "/api/market/overview");
        MockHttpServletResponse pubRes = new MockHttpServletResponse();
        AtomicReference<String> mdcDuringPub = new AtomicReference<>();
        filter.doFilter(pubReq, pubRes, (req, res) -> mdcDuringPub.set(MDC.get("reqId")));

        String generatedId = pubRes.getHeader("X-Request-Id");
        assertNotNull(generatedId);
        assertTrue(generatedId.matches("^[0-9a-f]{8}$"), "generated reqId must be 8-char lowercase hex, got: " + generatedId);
        assertEquals(generatedId, mdcDuringPub.get());
        assertNull(MDC.get("reqId"), "MDC must be cleared after filter completion");
        assertEquals("nosniff", pubRes.getHeader("X-Content-Type-Options"));
        assertEquals("DENY", pubRes.getHeader("X-Frame-Options"));
        assertEquals("no-referrer", pubRes.getHeader("Referrer-Policy"));
        assertNull(pubRes.getHeader("Cache-Control"));

        // Sensitive paths must receive Cache-Control: no-store.
        for (String sensitiveUri : List.of(
                "/api/career/bookmarks",
                "/api/auth/login",
                "/api/admin/review/rounds",
                "/api/agent/ask",
                "/api/jd/diagnose",
                "/api/internal/cache/refresh")) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", sensitiveUri);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, (r, s) -> {
            });
            assertEquals("no-store", res.getHeader("Cache-Control"), "expected no-store on " + sensitiveUri);
            assertEquals("nosniff", res.getHeader("X-Content-Type-Options"));
            assertEquals("DENY", res.getHeader("X-Frame-Options"));
            assertEquals("no-referrer", res.getHeader("Referrer-Policy"));
            assertNull(MDC.get("reqId"));
        }
    }

    @Test
    void requestTraceFilterSanitizesIncomingRequestIdPreservesSafeIdAndClearsMdcOnError() throws Exception {
        RequestTraceFilter filter = new RequestTraceFilter();

        // Safe incoming X-Request-Id is preserved and placed in MDC.
        MockHttpServletRequest safeReq = new MockHttpServletRequest("GET", "/api/career/profile");
        safeReq.addHeader("X-Request-Id", "req_Trace-01");
        MockHttpServletResponse safeRes = new MockHttpServletResponse();
        AtomicReference<String> mdcInside = new AtomicReference<>();
        filter.doFilter(safeReq, safeRes, (r, s) -> mdcInside.set(MDC.get("reqId")));

        assertEquals("req_Trace-01", safeRes.getHeader("X-Request-Id"));
        assertEquals("req_Trace-01", mdcInside.get());
        assertEquals("no-store", safeRes.getHeader("Cache-Control"));
        assertNull(MDC.get("reqId"));

        // Malformed incoming X-Request-Id (CRLF injection, empty, overlong, spaces) is rejected and replaced with clean 8-char hex.
        for (String badId : List.of("bad\r\nid", "abc\n", "", "x".repeat(33), "has space")) {
            MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/api/market/overview");
            badReq.addHeader("X-Request-Id", badId);
            MockHttpServletResponse badRes = new MockHttpServletResponse();
            filter.doFilter(badReq, badRes, (r, s) -> {
            });
            String actualId = badRes.getHeader("X-Request-Id");
            assertNotNull(actualId);
            assertNotEquals(badId, actualId);
            assertTrue(actualId.matches("^[0-9a-f]{8}$"), "malformed header must fallback to 8-char hex, got: " + actualId);
            assertFalse(actualId.contains("\r") || actualId.contains("\n"));
            assertNull(MDC.get("reqId"));
        }

        // MDC must still be cleared when downstream throws an exception.
        MockHttpServletRequest errReq = new MockHttpServletRequest("GET", "/api/auth/me");
        errReq.addHeader("X-Request-Id", "err-case-9");
        MockHttpServletResponse errRes = new MockHttpServletResponse();
        assertThrows(ServletException.class, () -> filter.doFilter(errReq, errRes, (r, s) -> {
            assertEquals("err-case-9", MDC.get("reqId"));
            throw new ServletException("simulated failure");
        }));
        assertNull(MDC.get("reqId"), "MDC must be cleared in finally even when filterChain throws");
    }

    @Test
    void requestTraceFilterAppliesNoStoreOnMatchCompareEncodedAndContextPaths() throws Exception {
        RequestTraceFilter filter = new RequestTraceFilter();

        // POST /api/jobs/match, POST /api/jobs/compare, percent-encoded sensitive routes, and malformed paths
        for (String[] tc : new String[][]{
                {"POST", "/api/jobs/match"},
                {"POST", "/api/jobs/compare"},
                {"GET", "/api/%63areer/profile"},
                {"GET", "/api/%61uth/me"},
                {"GET", "/api/%ZZ/bad"}
        }) {
            MockHttpServletRequest req = new MockHttpServletRequest(tc[0], tc[1]);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, (r, s) -> {
            });
            assertEquals("no-store", res.getHeader("Cache-Control"),
                    "expected no-store on " + tc[0] + " " + tc[1]);
            assertNull(MDC.get("reqId"));
        }

        // Non-empty contextPath: sensitive routes get no-store, public market route does not
        for (String[] tc : new String[][]{
                {"GET", "/jobcompass/api/career/profile"},
                {"POST", "/jobcompass/api/jobs/match"},
                {"POST", "/jobcompass/api/jobs/compare"},
                {"GET", "/jobcompass/api/%61uth/me"}
        }) {
            MockHttpServletRequest req = new MockHttpServletRequest(tc[0], tc[1]);
            req.setContextPath("/jobcompass");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, (r, s) -> {
            });
            assertEquals("no-store", res.getHeader("Cache-Control"),
                    "expected no-store under contextPath on " + tc[0] + " " + tc[1]);
        }

        MockHttpServletRequest ctxPubReq = new MockHttpServletRequest("GET", "/jobcompass/api/market/overview");
        ctxPubReq.setContextPath("/jobcompass");
        MockHttpServletResponse ctxPubRes = new MockHttpServletResponse();
        filter.doFilter(ctxPubReq, ctxPubRes, (r, s) -> {
        });
        assertNull(ctxPubRes.getHeader("Cache-Control"));

        // Public job endpoints must NOT receive Cache-Control: no-store
        for (String pubJobUri : List.of("/api/jobs/search", "/api/jobs/J001", "/api/jobs/matchup")) {
            MockHttpServletRequest req = new MockHttpServletRequest("GET", pubJobUri);
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, (r, s) -> {
            });
            assertNull(res.getHeader("Cache-Control"), "unexpected no-store on public route " + pubJobUri);
        }
    }
}
