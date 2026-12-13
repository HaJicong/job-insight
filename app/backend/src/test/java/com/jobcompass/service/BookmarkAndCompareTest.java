package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.PageResult;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class BookmarkAndCompareTest {
    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private NamedParameterJdbcTemplate named;
    @Mock
    private IndexService index;
    @Mock
    private JobService mockJobService;

    private BookmarkService bookmarkService;
    private JobService jobService;

    @BeforeEach
    void setUp() {
        bookmarkService = new BookmarkService(jdbc, index, mockJobService);
        jobService = new JobService(index, jdbc, named);
    }

    private static BadSqlGrammarException missingBookmarkTable() {
        return new BadSqlGrammarException("query", "SELECT * FROM student_job_bookmark",
                new SQLException("Table 'ji_app.student_job_bookmark' doesn't exist"));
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

    private static Snapshot buildSnapshot(List<SkillDict.Skill> skills,
                                          Map<String, Snapshot.Market> market,
                                          List<Snapshot.Job> jobs,
                                          Map<String, long[]> salaries) {
        SkillDict dict = new SkillDict(skills, List.of(), Set.of());
        Map<String, Snapshot.Job> byId = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            byId.put(j.jobId(), j);
        }
        Map<String, String> catCn = Map.of("data_bigdata", "大数据开发", "backend", "后端开发");
        return new Snapshot(true, LocalDateTime.now(), null, dict, List.of(), Map.of(), market,
                Map.of(), jobs, byId, Map.of(), salaries, catCn, stdEduRank());
    }

    private static Map<String, Object> detailRow(String jobId, String title, String company, String city,
                                                 String category, String categoryCn, String eduLevel,
                                                 int eduRank, Integer expMin, long salaryAvg) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("job_id", jobId);
        r.put("job_title", title);
        r.put("company_name", company);
        r.put("company_size", "1000-9999人");
        r.put("industry_l1", "互联网");
        r.put("city", city);
        r.put("city_tier", "一线");
        r.put("district", "海淀区");
        r.put("job_category", category);
        r.put("category_cn", categoryCn);
        r.put("education_level", eduLevel);
        r.put("edu_rank", eduRank);
        r.put("experience_text", expMin == null ? "经验不限" : expMin + "-3年");
        r.put("experience_min", expMin);
        r.put("salary_text", (salaryAvg / 1000) + "K");
        r.put("salary_min", salaryAvg - 2000);
        r.put("salary_max", salaryAvg + 2000);
        r.put("salary_avg", salaryAvg);
        r.put("has_salary", 1);
        r.put("is_fresh_friendly", 1);
        r.put("is_ai_related", 0);
        r.put("job_url", "https://example.com/" + jobId);
        return r;
    }

    // ---------------------------------------------------------------- BookmarkService tests

    @Test
    @SuppressWarnings("unchecked")
    void bookmarkListReturnsTableNotReadyGracefullyOnBadSqlGrammar() {
        when(jdbc.queryForList(contains("FROM student_job_bookmark"), eq(7L)))
                .thenThrow(missingBookmarkTable());

        Map<String, Object> res = bookmarkService.list(7L, null);

        assertEquals(false, res.get("tableReady"));
        assertTrue(((List<?>) res.get("items")).isEmpty());
        Map<String, Integer> counts = (Map<String, Integer>) res.get("counts");
        assertEquals(0, counts.get("all"));
        assertEquals(0, counts.get("saved"));
        assertEquals(0, counts.get("applied"));
        assertEquals(0, counts.get("interview"));
        assertEquals(0, counts.get("offer"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bookmarkListEnrichesAvailableAndKeepsUnavailableJobs() {
        Map<String, Double> lv = Map.of("SK01", 1.0, "SK02", 1.0);
        Snapshot.Job j1 = new Snapshot.Job("zhilian:1", "大数据开发", "星河科技", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", lv, 2.0);
        Map<String, long[]> salaries = Map.of("北京|data_bigdata", new long[]{12000, 15000, 18000, 20000, 25000});
        Snapshot snap = buildSnapshot(
                List.of(new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active")),
                Map.of(), List.of(j1), salaries);
        when(index.get()).thenReturn(snap);

        Map<String, Object> b1 = new LinkedHashMap<>();
        b1.put("job_id", "zhilian:1");
        b1.put("status", "applied");
        b1.put("note", "已内推");
        b1.put("created_at", Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 10, 0)));
        b1.put("updated_at", Timestamp.valueOf(LocalDateTime.of(2026, 5, 2, 11, 0)));

        Map<String, Object> b2 = new LinkedHashMap<>();
        b2.put("job_id", "zhilian:gone");
        b2.put("status", "saved");
        b2.put("note", null);
        b2.put("created_at", Timestamp.valueOf(LocalDateTime.of(2026, 4, 20, 9, 0)));
        b2.put("updated_at", Timestamp.valueOf(LocalDateTime.of(2026, 4, 20, 9, 0)));

        when(jdbc.queryForList(contains("FROM student_job_bookmark"), eq(7L))).thenReturn(List.of(b1, b2));
        Map<String, Object> brief1 = new LinkedHashMap<>();
        brief1.put("jobId", "zhilian:1");
        brief1.put("jobTitle", "大数据开发");
        brief1.put("companyName", "星河科技");
        when(mockJobService.briefsByIds(List.of("zhilian:1", "zhilian:gone"))).thenReturn(List.of(brief1));
        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(String.class), eq(7L))).thenReturn(List.of("SK01"));
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(7L))).thenReturn(List.of());

        Map<String, Object> res = bookmarkService.list(7L, null);

        assertEquals(true, res.get("tableReady"));
        Map<String, Integer> counts = (Map<String, Integer>) res.get("counts");
        assertEquals(2, counts.get("all"));
        assertEquals(1, counts.get("applied"));
        assertEquals(1, counts.get("saved"));

        List<Map<String, Object>> items = (List<Map<String, Object>>) res.get("items");
        assertEquals(2, items.size());

        Map<String, Object> item0 = items.get(0);
        assertEquals("zhilian:1", item0.get("jobId"));
        assertEquals(true, item0.get("available"));
        assertEquals(0.5, item0.get("matchScore"));
        assertEquals(0.7, item0.get("salaryPct"));
        assertEquals(true, item0.get("eduOk"));
        assertEquals("applied", item0.get("status"));
        assertEquals("已内推", item0.get("note"));

        Map<String, Object> item1 = items.get(1);
        assertEquals("zhilian:gone", item1.get("jobId"));
        assertEquals(false, item1.get("available"));
        assertNull(item1.get("matchScore"));
        assertNull(item1.get("eduOk"));
        verify(jdbc).queryForList(contains("ORDER BY updated_at DESC, created_at DESC, job_id ASC"), eq(7L));
    }

    @Test
    void bookmarkSaveRejectsInvalidStatus400() {
        ApiException ex = assertThrows(ApiException.class,
                () -> bookmarkService.save(1L, new BookmarkService.BookmarkReq("J1", "rejected", "备注")));
        assertEquals(HttpStatus.BAD_REQUEST, ex.status());
    }

    @Test
    void bookmarkSaveRejectsWhenCap100Exceeded409() {
        Snapshot.Job jNew = new Snapshot.Job("J101", "开发", "公司", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 17500L, "2026-05-01", Map.of(), 0.0);
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(jNew), Map.of()));
        when(jdbc.queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(1L)))
                .thenReturn(List.of(Map.of("id", 1L)));
        when(jdbc.queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(1L), eq("J101")))
                .thenReturn(0);
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?"), eq(Integer.class), eq(1L)))
                .thenReturn(100);

        ApiException ex = assertThrows(ApiException.class,
                () -> bookmarkService.save(1L, new BookmarkService.BookmarkReq("J101", "saved", null)));
        assertEquals(HttpStatus.CONFLICT, ex.status());

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(1L));
        order.verify(jdbc).queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(1L), eq("J101"));
        order.verify(jdbc).queryForObject(eq("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?"), eq(Integer.class), eq(1L));
        verify(jdbc, never()).update(contains("INSERT INTO student_job_bookmark"), eq(1L), eq("J101"), eq("saved"), isNull());
    }

    @Test
    void bookmarkSaveAllowsUpdatingExistingBookmarkAtCap100() {
        Snapshot.Job j1 = new Snapshot.Job("J1", "后端开发", "公司", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 17500L, "2026-05-01", Map.of(), 0.0);
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(j1), Map.of()));
        when(jdbc.queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(1L)))
                .thenReturn(List.of(Map.of("id", 1L)));
        when(jdbc.queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(1L), eq("J1")))
                .thenReturn(1);
        when(jdbc.update(contains("INSERT INTO student_job_bookmark"), eq(1L), eq("J1"), eq("interview"), eq("更新备注")))
                .thenReturn(1);

        Map<String, Object> res = bookmarkService.save(1L, new BookmarkService.BookmarkReq("J1", "interview", "更新备注"));

        assertEquals("J1", res.get("jobId"));
        assertEquals("interview", res.get("status"));
        assertEquals("更新备注", res.get("note"));
        assertEquals(true, res.get("bookmarked"));

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(1L));
        order.verify(jdbc).queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(1L), eq("J1"));
        order.verify(jdbc).update(contains("ON DUPLICATE KEY UPDATE"), eq(1L), eq("J1"), eq("interview"), eq("更新备注"));
        verify(jdbc, never()).queryForObject(eq("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?"), eq(Integer.class), eq(1L));
    }

    @Test
    void bookmarkSaveSucceedsForValidBookmark() {
        Snapshot.Job j1 = new Snapshot.Job("zhilian:99", "后端开发", "云帆", "backend", "上海", "上海", "一线",
                2, "本科", 0, true, 18000L, 24000L, 21000L, "2026-05-01", Map.of(), 0.0);
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(j1), Map.of()));
        when(jdbc.queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(5L)))
                .thenReturn(List.of(Map.of("id", 5L)));
        when(jdbc.queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(5L), eq("zhilian:99")))
                .thenReturn(0);
        when(jdbc.queryForObject(eq("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?"), eq(Integer.class), eq(5L)))
                .thenReturn(12);
        when(jdbc.update(contains("INSERT INTO student_job_bookmark"), eq(5L), eq("zhilian:99"), eq("saved"), eq("优先投递")))
                .thenReturn(1);

        Map<String, Object> res = bookmarkService.save(5L, new BookmarkService.BookmarkReq(" zhilian:99 ", null, " 优先投递 "));

        assertEquals("zhilian:99", res.get("jobId"));
        assertEquals("saved", res.get("status"));
        assertEquals("优先投递", res.get("note"));
        assertEquals(true, res.get("bookmarked"));

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(5L));
        order.verify(jdbc).queryForObject(contains("WHERE user_id = ? AND job_id = ?"), eq(Integer.class), eq(5L), eq("zhilian:99"));
        order.verify(jdbc).queryForObject(eq("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?"), eq(Integer.class), eq(5L));
        order.verify(jdbc).update(contains("ON DUPLICATE KEY UPDATE"), eq(5L), eq("zhilian:99"), eq("saved"), eq("优先投递"));
    }

    @Test
    void bookmarkSaveThrows503WhenTableNotMigrated() {
        Snapshot.Job j1 = new Snapshot.Job("J1", "开发", "公司", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 17500L, "2026-05-01", Map.of(), 0.0);
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(j1), Map.of()));
        when(jdbc.queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(5L)))
                .thenReturn(List.of(Map.of("id", 5L)));
        when(jdbc.queryForObject(contains("FROM student_job_bookmark"), eq(Integer.class), eq(5L), eq("J1")))
                .thenThrow(missingBookmarkTable());

        ApiException ex = assertThrows(ApiException.class,
                () -> bookmarkService.save(5L, new BookmarkService.BookmarkReq("J1", "saved", null)));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
        assertTrue(ex.getMessage().contains("migrate_v04_bookmarks.sql"));
        verify(jdbc).queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(5L));
    }

    @Test
    void bookmarkEnsureJobExistsThrows503WhenJobDetailTableMissing() {
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(), Map.of()));
        when(jdbc.queryForObject(contains("FROM ji_ads.srv_job_detail"), eq(Integer.class), eq("J_NO_TABLE")))
                .thenThrow(new BadSqlGrammarException("query",
                        "SELECT COUNT(*) FROM ji_ads.srv_job_detail WHERE job_id = ?",
                        new SQLException("Table 'ji_ads.srv_job_detail' doesn't exist")));

        ApiException ex = assertThrows(ApiException.class,
                () -> bookmarkService.save(1L, new BookmarkService.BookmarkReq("J_NO_TABLE", "saved", null)));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.status());
        assertEquals("岗位数据表尚未初始化", ex.getMessage());
        verify(jdbc, never()).queryForList(eq("SELECT id FROM sys_user WHERE id = ? FOR UPDATE"), eq(1L));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bookmarkListMarksUnavailableWhenBriefsByIdsThrowsBadSqlGrammar() {
        Map<String, Double> lv = Map.of("SK01", 1.0);
        Snapshot.Job j1 = new Snapshot.Job("zhilian:1", "后端开发", "星河", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", lv, 1.0);
        when(index.get()).thenReturn(buildSnapshot(List.of(), Map.of(), List.of(j1), Map.of()));

        Map<String, Object> b1 = new LinkedHashMap<>();
        b1.put("job_id", "zhilian:1");
        b1.put("status", "saved");
        b1.put("note", "待投递");
        b1.put("created_at", Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 10, 0)));
        b1.put("updated_at", Timestamp.valueOf(LocalDateTime.of(2026, 5, 2, 11, 0)));

        when(jdbc.queryForList(contains("FROM student_job_bookmark"), eq(7L))).thenReturn(List.of(b1));
        when(mockJobService.briefsByIds(List.of("zhilian:1")))
                .thenThrow(new BadSqlGrammarException("query",
                        "SELECT ... FROM ji_ads.srv_job_detail",
                        new SQLException("Table 'ji_ads.srv_job_detail' doesn't exist")));
        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(String.class), eq(7L))).thenReturn(List.of("SK01"));
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(7L))).thenReturn(List.of());

        Map<String, Object> res = bookmarkService.list(7L, null);

        assertEquals(true, res.get("tableReady"));
        Map<String, Integer> counts = (Map<String, Integer>) res.get("counts");
        assertEquals(1, counts.get("all"));
        assertEquals(1, counts.get("saved"));
        List<Map<String, Object>> items = (List<Map<String, Object>>) res.get("items");
        assertEquals(1, items.size());
        Map<String, Object> item = items.get(0);
        assertEquals("zhilian:1", item.get("jobId"));
        assertEquals(false, item.get("available"));
        assertEquals("saved", item.get("status"));
        assertEquals("待投递", item.get("note"));
        assertNull(item.get("matchScore"));
        assertNull(item.get("salaryPct"));
        assertNull(item.get("eduOk"));
    }

    @Test
    void bookmarkUpdateAndDeleteEnforceUserOwnership() {
        // User 2 cannot update User 1's bookmark (FOR UPDATE query scoped to user_id = 2 returns empty -> 404)
        when(jdbc.queryForList(
                eq("SELECT status, note FROM student_job_bookmark WHERE user_id = ? AND job_id = ? FOR UPDATE"),
                eq(2L), eq("J1")))
                .thenReturn(List.of());
        ApiException notOwnerEx = assertThrows(ApiException.class,
                () -> bookmarkService.update(2L, new BookmarkService.BookmarkReq("J1", "interview", null)));
        assertEquals(HttpStatus.NOT_FOUND, notOwnerEx.status());
        verify(jdbc).queryForList(
                eq("SELECT status, note FROM student_job_bookmark WHERE user_id = ? AND job_id = ? FOR UPDATE"),
                eq(2L), eq("J1"));

        // Owner (User 1) partial update: acquires FOR UPDATE lock, updates status while preserving existing note
        Map<String, Object> existingRow = new LinkedHashMap<>();
        existingRow.put("status", "saved");
        existingRow.put("note", "已有备注");
        when(jdbc.queryForList(
                eq("SELECT status, note FROM student_job_bookmark WHERE user_id = ? AND job_id = ? FOR UPDATE"),
                eq(1L), eq("J1")))
                .thenReturn(List.of(existingRow));
        when(jdbc.update(contains("UPDATE student_job_bookmark"), eq("interview"), eq("已有备注"), eq(1L), eq("J1")))
                .thenReturn(1);

        Map<String, Object> updated = bookmarkService.update(1L, new BookmarkService.BookmarkReq("J1", "interview", null));
        assertEquals("J1", updated.get("jobId"));
        assertEquals("interview", updated.get("status"));
        assertEquals("已有备注", updated.get("note"));

        InOrder order = inOrder(jdbc);
        order.verify(jdbc).queryForList(
                eq("SELECT status, note FROM student_job_bookmark WHERE user_id = ? AND job_id = ? FOR UPDATE"),
                eq(1L), eq("J1"));
        order.verify(jdbc).update(contains("UPDATE student_job_bookmark"), eq("interview"), eq("已有备注"), eq(1L), eq("J1"));

        // Delete enforces user_id scope
        when(jdbc.update(contains("DELETE FROM student_job_bookmark WHERE user_id = ? AND job_id = ?"), eq(2L), eq("J1")))
                .thenReturn(0);
        when(jdbc.update(contains("DELETE FROM student_job_bookmark WHERE user_id = ? AND job_id = ?"), eq(1L), eq("J1")))
                .thenReturn(1);

        Map<String, Object> delOther = bookmarkService.delete(2L, "J1");
        assertEquals(false, delOther.get("deleted"));
        Map<String, Object> delOwner = bookmarkService.delete(1L, "J1");
        assertEquals(true, delOwner.get("deleted"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void bookmarkListFiltersByStatusWhileKeepingAllStatusCounts() {
        when(jdbc.queryForList(contains("GROUP BY status"), eq(8L))).thenReturn(List.of(
                Map.of("status", "saved", "cnt", 3),
                Map.of("status", "applied", "cnt", 2),
                Map.of("status", "offer", "cnt", 1)
        ));
        when(jdbc.queryForList(contains("WHERE user_id = ? AND status = ?"), eq(8L), eq("interview")))
                .thenReturn(List.of());

        Map<String, Object> res = bookmarkService.list(8L, "interview");
        assertEquals(true, res.get("tableReady"));
        assertTrue(((List<?>) res.get("items")).isEmpty());
        Map<String, Integer> counts = (Map<String, Integer>) res.get("counts");
        assertEquals(6, counts.get("all"));
        assertEquals(3, counts.get("saved"));
        assertEquals(2, counts.get("applied"));
        assertEquals(0, counts.get("interview"));
        assertEquals(1, counts.get("offer"));
        verify(jdbc).queryForList(contains("ORDER BY updated_at DESC, created_at DESC, job_id ASC"), eq(8L), eq("interview"));
    }

    // ---------------------------------------------------------------- JobService.compare tests

    @Test
    void compareValidatesTwoToFourUniqueJobs() {
        ApiException tooFew = assertThrows(ApiException.class, () -> jobService.compare(1L, List.of("J1"), 0.6));
        assertEquals(HttpStatus.BAD_REQUEST, tooFew.status());

        ApiException dupOnlyOne = assertThrows(ApiException.class,
                () -> jobService.compare(1L, Arrays.asList("J1", " J1 ", null, "  "), 0.6));
        assertEquals(HttpStatus.BAD_REQUEST, dupOnlyOne.status());

        ApiException tooMany = assertThrows(ApiException.class,
                () -> jobService.compare(1L, List.of("J1", "J2", "J3", "J4", "J5"), 0.6));
        assertEquals(HttpStatus.BAD_REQUEST, tooMany.status());

        ApiException badTheta = assertThrows(ApiException.class,
                () -> jobService.compare(1L, List.of("J1", "J2"), 1.5));
        assertEquals(HttpStatus.BAD_REQUEST, badTheta.status());
    }

    @Test
    void compareAndMatchRejectInvalidThetaAndOversizedCompareInputs() {
        for (double badTheta : new double[]{1e-10, 0.0, -0.1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 1.01}) {
            ApiException cmpEx = assertThrows(ApiException.class,
                    () -> jobService.compare(1L, List.of("J1", "J2"), badTheta));
            assertEquals(HttpStatus.BAD_REQUEST, cmpEx.status());
            assertEquals("theta 须在 [0.01, 1]", cmpEx.getMessage());

            ApiException matchEx = assertThrows(ApiException.class,
                    () -> jobService.match(1L, new JobService.MatchQuery(List.of(), null, null, null, null, badTheta, 1, 20)));
            assertEquals(HttpStatus.BAD_REQUEST, matchEx.status());
            assertEquals("theta 须在 [0.01, 1]", matchEx.getMessage());
        }

        // Raw jobIds.size() > 20 rejected before deduplication or DB queries
        ApiException rawTooMany = assertThrows(ApiException.class,
                () -> jobService.compare(1L, Collections.nCopies(21, "J1"), 0.6));
        assertEquals(HttpStatus.BAD_REQUEST, rawTooMany.status());
        assertEquals("单次最多传入 20 个岗位 ID", rawTooMany.getMessage());

        // Stripped jobId length > 191 rejected before DB queries
        ApiException tooLongId = assertThrows(ApiException.class,
                () -> jobService.compare(1L, List.of("J1", "x".repeat(192)), 0.6));
        assertEquals(HttpStatus.BAD_REQUEST, tooLongId.status());
        assertEquals("岗位 ID 长度超限", tooLongId.getMessage());

        verifyNoInteractions(index, jdbc, named);
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareHandlesZeroLvTotalNoSalaryNullEduAndFallbackMaxWeight() {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "Spark", "framework", "bigdata", "大数据与数仓", "bigdata_base", 3, "active")
        );
        Map<String, long[]> salaries = Map.of("北京|backend", new long[]{10000, 12000, 15000, 18000, 22000});
        Snapshot.Job jZero = new Snapshot.Job("J_ZERO", "无技能岗", "甲公司", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 12000L, 18000L, 15000L, "2026-05-01", Map.of(), 0.0);
        Snapshot snap = buildSnapshot(skills, Map.of(), List.of(jZero), salaries);
        when(index.get()).thenReturn(snap);

        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(12L)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "level", "proficient")));
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(12L)))
                .thenReturn(List.of());

        Map<String, Object> rZero = detailRow("J_ZERO", "无技能岗", "甲公司", "北京", "backend", "后端开发", "本科", 2, 0, 15000);
        rZero.put("has_salary", 0);

        Map<String, Object> rFallback = detailRow("J_FALLBACK", "回退岗", "乙公司", "北京", "backend", "后端开发", null, 0, null, 18000);
        rFallback.put("edu_rank", null);
        rFallback.put("education_level", null);
        rFallback.put("has_salary", 0);

        when(named.queryForList(contains("FROM ji_ads.srv_job_detail"), anyMap()))
                .thenReturn(List.of(rZero, rFallback));
        // Duplicate (J_FALLBACK, SK01) with preferred after required: Math::max must keep required (1.0)
        when(named.queryForList(contains("FROM ji_ads.srv_job_skill"), anyMap())).thenReturn(List.of(
                Map.of("job_id", "J_FALLBACK", "skill_id", "SK01", "skill_name", "Python", "category_l1", "lang", "level", "required"),
                Map.of("job_id", "J_FALLBACK", "skill_id", "SK01", "skill_name", "Python", "category_l1", "lang", "level", "preferred"),
                Map.of("job_id", "J_FALLBACK", "skill_id", "SK02", "skill_name", "Spark", "category_l1", "bigdata", "level", "required")
        ));

        Map<String, Object> res = jobService.compare(12L, List.of("J_ZERO", "J_FALLBACK"), 0.01);

        assertEquals(0.01, res.get("theta"));
        List<Map<String, Object>> jobs = (List<Map<String, Object>>) res.get("jobs");
        assertEquals(2, jobs.size());

        Map<String, Object> job0 = jobs.get(0);
        assertEquals("J_ZERO", job0.get("jobId"));
        assertEquals(0.0, job0.get("matchScore"));
        assertEquals(true, job0.get("eduOk"));
        assertEquals(false, job0.get("eligible"));
        assertNull(job0.get("salaryMin"));
        assertNull(job0.get("salaryMax"));
        assertNull(job0.get("salaryAvg"));
        assertNull(job0.get("salaryPct"));

        Map<String, Object> job1 = jobs.get(1);
        assertEquals("J_FALLBACK", job1.get("jobId"));
        assertNull(job1.get("educationLevel"));
        assertEquals(true, job1.get("eduOk"));
        assertEquals(false, job1.get("expWarn"));
        assertNull(job1.get("salaryMin"));
        assertNull(job1.get("salaryMax"));
        assertNull(job1.get("salaryAvg"));
        assertNull(job1.get("salaryPct"));
        assertEquals(0.5, job1.get("matchScore"));
        assertEquals(true, job1.get("eligible"));

        List<Map<String, Object>> matrix = (List<Map<String, Object>>) res.get("skillMatrix");
        assertEquals(2, matrix.size());
        assertEquals("SK01", matrix.get(0).get("skillId"));
        assertEquals(Arrays.asList(null, "required"), matrix.get(0).get("levels"));
        assertEquals("SK02", matrix.get(1).get("skillId"));
        assertEquals(Arrays.asList(null, "required"), matrix.get(1).get("levels"));

        List<Map<String, Object>> projected = (List<Map<String, Object>>) res.get("projectedScores");
        assertEquals(0.0, projected.get(0).get("beforeScore"));
        assertEquals(0.0, projected.get(0).get("afterScore"));
        assertEquals(false, projected.get(0).get("beforeEligible"));
        assertEquals(false, projected.get(0).get("afterEligible"));
        assertEquals(0.5, projected.get(1).get("beforeScore"));
        assertEquals(0.5, projected.get(1).get("afterScore"));
        assertEquals(true, projected.get(1).get("beforeEligible"));
        assertEquals(true, projected.get(1).get("afterEligible"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareBuildsSkillMatrixSharedMissingAndProjectedScoresAccurately() {
        List<SkillDict.Skill> skills = List.of(
                new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK02", "Spark", "framework", "bigdata", "大数据与数仓", "bigdata_base", 3, "active"),
                new SkillDict.Skill("SK03", "Flink", "framework", "bigdata", "大数据与数仓", "bigdata_base", 4, "active"),
                new SkillDict.Skill("SK04", "Kafka", "tool", "backend", "后端框架与中间件", "none", 2, "active"),
                new SkillDict.Skill("SK05", "Docker", "tool", "devops", "云原生与运维", "none", 2, "active"),
                new SkillDict.Skill("SK06", "ClickHouse", "tool", "database", "数据库", "none", 3, "active")
        );
        Map<String, Snapshot.Market> market = Map.of(
                "SK01", new Snapshot.Market("SK01", 0.80, 0.70, 0.12, 20000.0, 800, List.of()),
                "SK02", new Snapshot.Market("SK02", 0.55, 0.65, 0.20, 22000.0, 550, List.of()),
                "SK03", new Snapshot.Market("SK03", 0.40, 0.60, 0.25, 24000.0, 400, List.of()),
                "SK04", new Snapshot.Market("SK04", 0.50, 0.55, 0.15, 21000.0, 500, List.of()),
                "SK05", new Snapshot.Market("SK05", 0.45, 0.40, 0.10, 19000.0, 450, List.of()),
                "SK06", new Snapshot.Market("SK06", 0.25, 0.35, 0.18, 23000.0, 250, List.of())
        );

        Map<String, Double> lv1 = new LinkedHashMap<>(Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0, "SK04", 0.5, "SK05", 0.5));
        Map<String, Double> lv2 = new LinkedHashMap<>(Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0, "SK04", 1.0, "SK05", 0.5, "SK06", 0.5));
        Map<String, Double> lv3 = new LinkedHashMap<>(Map.of("SK02", 1.0, "SK04", 1.0, "SK05", 0.5));

        Snapshot.Job j1 = new Snapshot.Job("J1", "大数据工程师", "星河", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 0, true, 18000L, 22000L, 20000L, "2026-05-01", lv1, 4.0);
        Snapshot.Job j2 = new Snapshot.Job("J2", "数仓开发", "云帆", "data_bigdata", "北京", "北京", "一线",
                2, "本科", 3, false, 20000L, 26000L, 23000L, "2026-05-02", lv2, 5.0);
        Snapshot.Job j3 = new Snapshot.Job("J3", "实时计算专家", "深蓝", "data_bigdata", "北京", "北京", "一线",
                3, "硕士", 2, false, 25000L, 35000L, 30000L, "2026-05-03", lv3, 2.5);

        Snapshot snap = buildSnapshot(skills, market, List.of(j1, j2, j3), Map.of());
        when(index.get()).thenReturn(snap);

        Map<String, Object> pRow = Map.of("skill_id", "SK01", "level", "proficient");
        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(9L))).thenReturn(List.of(pRow));
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(9L))).thenReturn(List.of());
        when(named.queryForList(contains("FROM ji_ads.srv_job_detail"), anyMap())).thenReturn(List.of(
                detailRow("J1", "大数据工程师", "星河", "北京", "data_bigdata", "大数据开发", "本科", 2, 0, 20000),
                detailRow("J2", "数仓开发", "云帆", "北京", "data_bigdata", "大数据开发", "本科", 2, 3, 23000),
                detailRow("J3", "实时计算专家", "深蓝", "北京", "data_bigdata", "大数据开发", "硕士", 3, 2, 30000)
        ));

        Map<String, Object> res = jobService.compare(9L, List.of("J1", "J2", "J3", "J1"), 0.6);

        assertEquals(0.6, res.get("theta"));
        assertEquals(true, res.get("hasProfile"));

        List<Map<String, Object>> jobs = (List<Map<String, Object>>) res.get("jobs");
        assertEquals(3, jobs.size());
        assertEquals("J1", jobs.get(0).get("jobId"));
        assertEquals(0.25, jobs.get(0).get("matchScore"));
        assertEquals(true, jobs.get(0).get("eduOk"));
        assertEquals(false, jobs.get(0).get("expWarn"));
        assertEquals(1, jobs.get(0).get("haveCount"));
        assertEquals(2, jobs.get(0).get("missingRequiredCount"));
        assertEquals(2, jobs.get(0).get("missingPreferredCount"));

        assertEquals("J2", jobs.get(1).get("jobId"));
        assertEquals(0.2, jobs.get(1).get("matchScore"));
        assertEquals(true, jobs.get(1).get("expWarn"));

        assertEquals("J3", jobs.get(2).get("jobId"));
        assertEquals(0.0, jobs.get(2).get("matchScore"));
        assertEquals(false, jobs.get(2).get("eduOk"));

        // skillMatrix sorted by jobCount desc, requiredCount desc, skillId
        List<Map<String, Object>> matrix = (List<Map<String, Object>>) res.get("skillMatrix");
        assertEquals(6, matrix.size());
        assertEquals("SK02", matrix.get(0).get("skillId"));
        assertEquals(List.of("required", "required", "required"), matrix.get(0).get("levels"));
        assertEquals("SK04", matrix.get(1).get("skillId"));
        assertEquals(List.of("preferred", "required", "required"), matrix.get(1).get("levels"));
        assertEquals("SK05", matrix.get(2).get("skillId"));
        assertEquals(List.of("preferred", "preferred", "preferred"), matrix.get(2).get("levels"));
        assertEquals("SK06", matrix.get(5).get("skillId"));
        assertEquals(Arrays.asList(null, "preferred", null), matrix.get(5).get("levels"));

        // sharedMissing: SK01 owned (excluded), SK06 only 1 job (excluded) => [SK02, SK04, SK05, SK03]
        List<Map<String, Object>> shared = (List<Map<String, Object>>) res.get("sharedMissing");
        assertEquals(List.of("SK02", "SK04", "SK05", "SK03"),
                shared.stream().map(m -> (String) m.get("skillId")).toList());
        assertEquals(3, shared.get(0).get("coveredJobs"));
        assertEquals(3, shared.get(0).get("requiredJobs"));
        assertEquals(List.of(0, 1, 2), shared.get(0).get("jobIndices"));
        assertEquals(3, shared.get(0).get("learnCost"));
        assertEquals(45, shared.get(0).get("hours"));
        assertEquals(0.55, shared.get(0).get("pen"));
        assertEquals(0.2, shared.get(0).get("prem"));

        // projectedSkillIds capped at top 3 sharedMissing: [SK02, SK04, SK05]
        assertEquals(List.of("SK02", "SK04", "SK05"), res.get("projectedSkillIds"));

        List<Map<String, Object>> projected = (List<Map<String, Object>>) res.get("projectedScores");
        assertEquals(3, projected.size());
        // J1: 0.25 -> (1 + 1 + 0.5 + 0.5)/4 = 0.75, becomes eligible
        assertEquals(0.25, projected.get(0).get("beforeScore"));
        assertEquals(0.75, projected.get(0).get("afterScore"));
        assertEquals(false, projected.get(0).get("beforeEligible"));
        assertEquals(true, projected.get(0).get("afterEligible"));
        // J2: 0.20 -> (1 + 1 + 1 + 0.5)/5 = 0.70, becomes eligible
        assertEquals(0.2, projected.get(1).get("beforeScore"));
        assertEquals(0.7, projected.get(1).get("afterScore"));
        assertEquals(false, projected.get(1).get("beforeEligible"));
        assertEquals(true, projected.get(1).get("afterEligible"));
        // J3: 0.0 -> 1.0, still ineligible because eduOk = false (硕士 > 本科)
        assertEquals(0.0, projected.get(2).get("beforeScore"));
        assertEquals(1.0, projected.get(2).get("afterScore"));
        assertEquals(false, projected.get(2).get("beforeEligible"));
        assertEquals(false, projected.get(2).get("afterEligible"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void compareFallsBackToSrvJobSkillAndThrows404ForMissingJob() {
        Snapshot emptyJobsSnap = buildSnapshot(
                List.of(new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active")),
                Map.of(), List.of(), Map.of());
        when(index.get()).thenReturn(emptyJobsSnap);
        when(jdbc.queryForList(contains("FROM student_skill_profile"), eq(11L))).thenReturn(List.of());
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(11L))).thenReturn(List.of("本科"));

        // Missing J_MISSING -> 404
        when(named.queryForList(contains("FROM ji_ads.srv_job_detail"), anyMap())).thenReturn(List.of(
                detailRow("J_A", "岗位A", "甲", "北京", "data_bigdata", "大数据开发", "本科", 2, 0, 18000)
        ));
        ApiException notFound = assertThrows(ApiException.class,
                () -> jobService.compare(11L, List.of("J_A", "J_MISSING"), null));
        assertEquals(HttpStatus.NOT_FOUND, notFound.status());
        assertTrue(notFound.getMessage().contains("J_MISSING"));

        // Both exist in detail, neither in Snapshot -> falls back to ji_ads.srv_job_skill
        when(named.queryForList(contains("FROM ji_ads.srv_job_detail"), anyMap())).thenReturn(List.of(
                detailRow("J_A", "岗位A", "甲", "北京", "data_bigdata", "大数据开发", "本科", 2, 0, 18000),
                detailRow("J_B", "岗位B", "乙", "上海", "data_bigdata", "大数据开发", "本科", 2, 1, 20000)
        ));
        when(named.queryForList(contains("FROM ji_ads.srv_job_skill"), anyMap())).thenReturn(List.of(
                Map.of("job_id", "J_A", "skill_id", "SK01", "skill_name", "Python", "category_l1", "lang", "level", "required"),
                Map.of("job_id", "J_B", "skill_id", "SK01", "skill_name", "Python", "category_l1", "lang", "level", "required")
        ));

        Map<String, Object> res = jobService.compare(11L, List.of("J_A", "J_B"), null);
        assertEquals(false, res.get("hasProfile"));
        assertEquals(List.of("SK01"), res.get("projectedSkillIds"));
        List<Map<String, Object>> projected = (List<Map<String, Object>>) res.get("projectedScores");
        assertEquals(0.0, projected.get(0).get("beforeScore"));
        assertEquals(1.0, projected.get(0).get("afterScore"));
        assertEquals(true, projected.get(0).get("afterEligible"));
    }

    // ---------------------------------------------------------------- JobService P2 stability fix tests

    @Test
    @SuppressWarnings("unchecked")
    void matchClampsHugePageHandlesNullSkillElementsAndDefaultsEduToBachelor() {
        Map<String, Double> lv = Map.of("SK01", 1.0, "SK02", 1.0, "SK03", 1.0, "SK04", 1.0, "SK05", 1.0);
        // 3 of 5 skills => score = 0.6 exactly (tests theta - 1e-9 boundary too)
        Snapshot.Job bachelorJob = new Snapshot.Job("J_BACH", "后端开发", "A公司", "backend", "北京", "北京", "一线",
                2, "本科", 0, true, 15000L, 20000L, 18000L, "2026-05-01", lv, 5.0);
        Snapshot.Job masterJob = new Snapshot.Job("J_MAST", "算法开发", "B公司", "backend", "北京", "北京", "一线",
                3, "硕士", 0, true, 22000L, 28000L, 25000L, "2026-05-01", lv, 5.0);
        Snapshot snap = buildSnapshot(
                List.of(
                        new SkillDict.Skill("SK01", "Java", "language", "lang", "编程语言", "none", 2, "active"),
                        new SkillDict.Skill("SK02", "SQL", "language", "database", "数据库", "none", 2, "active"),
                        new SkillDict.Skill("SK03", "Spring", "framework", "backend", "后端框架与中间件", "none", 3, "active")
                ),
                Map.of(), List.of(bachelorJob, masterJob), Map.of());
        when(index.get()).thenReturn(snap);
        when(jdbc.queryForList(contains("FROM student_target"), eq(String.class), eq(3L))).thenReturn(List.of());

        // 1) Huge page = 100_000_000 & skills containing null element -> no overflow, no NPE
        List<JobService.ProfileSkill> skillsWithNull = Arrays.asList(
                null,
                new JobService.ProfileSkill(null, "proficient"),
                new JobService.ProfileSkill("SK01", "proficient"),
                new JobService.ProfileSkill("SK02", "proficient"),
                new JobService.ProfileSkill("SK03", "proficient")
        );
        PageResult<Map<String, Object>> overflowRes = jobService.match(3L,
                new JobService.MatchQuery(skillsWithNull, null, null, null, null, 0.6, 100_000_000, 50));
        assertEquals(2000, overflowRes.page());
        assertEquals(2, overflowRes.total());
        assertTrue(overflowRes.items().isEmpty());

        // 2) skills = [null] alone -> no NPE, 0 matched jobs
        PageResult<Map<String, Object>> onlyNullRes = jobService.match(3L,
                new JobService.MatchQuery(Collections.singletonList(null), null, null, null, null, 0.6, 1, 20));
        assertEquals(0, onlyNullRes.total());
        assertTrue(onlyNullRes.items().isEmpty());

        // 3) Empty student_target defaults education rank to 本科 (2):
        //    masterJob (eduRank 3) -> eduOk=false, eligible=false; bachelorJob (eduRank 2) -> eduOk=true, eligible=true
        when(named.queryForList(contains("FROM ji_ads.srv_job_detail"), anyMap())).thenReturn(List.of());
        PageResult<Map<String, Object>> page1 = jobService.match(3L,
                new JobService.MatchQuery(skillsWithNull, null, null, null, null, 0.6, 1, 20));
        assertEquals(2, page1.items().size());
        // Sorted by score desc (both 0.6), salaryAvg desc (J_MAST 25000 > J_BACH 18000)
        Map<String, Object> first = page1.items().get(0);
        Map<String, Object> second = page1.items().get(1);
        assertEquals("J_MAST", first.get("jobId"));
        assertEquals(false, first.get("eduOk"));
        assertEquals(false, first.get("eligible"));

        assertEquals("J_BACH", second.get("jobId"));
        assertEquals(true, second.get("eduOk"));
        assertEquals(true, second.get("eligible"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void searchClampsHugePageToPreventOffsetIntOverflow() {
        when(named.queryForObject(contains("SELECT COUNT(*) FROM ji_ads.srv_job_detail"), anyMap(), eq(Long.class)))
                .thenReturn(200_000L);
        when(named.queryForList(contains("FROM ji_ads.srv_job_detail d"), anyMap())).thenReturn(List.of());

        PageResult<Map<String, Object>> res = jobService.search(
                new JobService.SearchQuery(null, null, null, null, null, null, null, null, null, null, 100_000_000, 50));

        assertEquals(2000, res.page());
        assertEquals(50, res.size());
        ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(named).queryForList(contains("LIMIT :lim OFFSET :off"), paramsCaptor.capture());
        assertEquals(1999 * 50, paramsCaptor.getValue().get("off"));
    }
}
