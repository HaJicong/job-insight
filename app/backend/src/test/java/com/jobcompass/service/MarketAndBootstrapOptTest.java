package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MarketAndBootstrapOptTest {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private IndexService index;
    @Mock
    private AdminService admin;

    private AtomicReference<Consumer<Snapshot>> captureReloadListener() {
        AtomicReference<Consumer<Snapshot>> ref = new AtomicReference<>();
        doAnswer(inv -> {
            ref.set(inv.getArgument(0));
            return null;
        }).when(index).onReload(any());
        return ref;
    }

    private static Snapshot readySnapshot(long rowId, String batchId, String exportMode,
                                          SkillDict dict, List<Snapshot.Job> jobs) {
        return readySnapshot(rowId, batchId, exportMode, dict, jobs, Map.of());
    }

    private static Snapshot readySnapshot(long rowId, String batchId, String exportMode,
                                          SkillDict dict, List<Snapshot.Job> jobs, Map<String, String> categoryCn) {
        Snapshot.Batch batch = new Snapshot.Batch(rowId, batchId, "2026-05-01",
                LocalDateTime.of(2026, 5, 1, 12, 0), exportMode);
        Map<String, Snapshot.Job> byId = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            byId.put(j.jobId(), j);
        }
        return new Snapshot(true, LocalDateTime.of(2026, 5, 1, 12, 0), batch, dict,
                List.of(), Map.of(), Map.of(), Map.of(), jobs, byId, Map.of(), Map.of(), categoryCn, Map.of());
    }

    private static Snapshot.Job job(String id, String company, String category, Long salaryAvg, double lvTotal) {
        Map<String, Double> lv = lvTotal > 0 ? Map.of("SK01", 1.0) : Map.of();
        return job(id, company, category, 2, salaryAvg, lv, lvTotal);
    }

    private static Snapshot.Job job(String id, String company, String category, int eduRank,
                                    Long salaryAvg, Map<String, Double> lv, double lvTotal) {
        String eduLevel = eduRank <= 1 ? "大专" : eduRank == 2 ? "本科" : eduRank == 3 ? "硕士" : "博士";
        return new Snapshot.Job(id, "岗位-" + id, company, category, "北京", "北京", "一线",
                eduRank, eduLevel, 0, true, salaryAvg == null ? null : salaryAvg - 2000,
                salaryAvg == null ? null : salaryAvg + 2000, salaryAvg, "2026-05-01", lv, lvTotal);
    }

    private static AppProps appProps(boolean demoLogin) {
        return new AppProps("0.4.0", "127.0.0.1", 3306, "", "", "secret", "tok", "",
                demoLogin, 20, "", "", "", "", "", 30, 30000);
    }

    private void assertNoJdbcInvocationContaining(String methodName, String sqlFragment) {
        assertTrue(mockingDetails(jdbc).getInvocations().stream()
                        .noneMatch(inv -> inv.getMethod().getName().equals(methodName)
                                && inv.getArguments().length > 0
                                && inv.getArguments()[0] instanceof String sql
                                && sql.contains(sqlFragment)),
                "unexpected jdbc." + methodName + " matching: " + sqlFragment);
    }

    // ---------------------------------------------------------------- MarketService cache tests

    @Test
    @SuppressWarnings("unchecked")
    void marketAdsMethodsCacheOnSameBatchKeyAndInvalidateOnReload() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        MarketService market = new MarketService(jdbc, index);
        assertNotNull(listenerRef.get());

        SkillDict dict = new SkillDict(
                List.of(new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active")),
                List.of(), Set.of());
        Snapshot snap = readySnapshot(1L, "B001", "demo", dict, List.of());
        when(index.get()).thenReturn(snap);

        // overview
        when(jdbc.queryForList(contains("FROM ji_ads.ads_overview_kpi"))).thenReturn(List.of(
                Map.of("metric_key", "total_jobs", "metric_value", 5000, "metric_text", "5,000", "sort_no", 1)));
        // cooccur
        when(jdbc.queryForList(contains("SELECT skill_id, pen FROM ji_ads.ads_skill_rank"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "pen", 0.65)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_community"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "weighted_degree", 12.5)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_cooccur"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_a", "SK01", "skill_b", "SK02", "lift", 2.1)));
        // salaryBox
        when(jdbc.queryForList(contains("FROM ji_ads.ads_salary_box"), eq("edu")))
                .thenReturn(List.of(Map.of("group_value", "本科", "p50", 18000)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_salary_sample"), eq("edu")))
                .thenReturn(List.of(Map.of("group_value", "本科", "salary_avg", 18000)));
        // skillRank
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_rank WHERE scope_category = ? ORDER BY rank_no LIMIT ?"),
                eq("ALL"), eq(50)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "rank_no", 1)));
        // skillProfile
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "pen_all", 0.65)));

        // Repeated calls with same batchKey (including normalized default params) hit DB only once
        Map<String, Object> ov1 = market.overview();
        Map<String, Object> ov2 = market.overview();
        assertEquals(ov1, ov2);

        Map<String, Object> co1 = market.cooccur(null);
        Map<String, Object> co2 = market.cooccur("ALL");
        assertEquals(co1, co2);
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) co1.get("nodes");
        assertEquals("lang", nodes.get(0).get("categoryL1"));
        assertEquals(0.65, nodes.get(0).get("pen"));

        Map<String, Object> sb1 = market.salaryBox(null, true);
        Map<String, Object> sb2 = market.salaryBox("edu", true);
        assertEquals(sb1, sb2);

        List<Map<String, Object>> rk1 = market.skillRank(null, null);
        List<Map<String, Object>> rk2 = market.skillRank("ALL", 50);
        assertEquals(rk1, rk2);

        Map<String, Object> sp1 = market.skillProfile("SK01");
        Map<String, Object> sp2 = market.skillProfile("SK01");
        assertEquals(sp1, sp2);

        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_overview_kpi"));
        verify(jdbc, times(1)).queryForList(contains("SELECT skill_id, pen FROM ji_ads.ads_skill_rank"), eq("ALL"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_skill_community"), eq("ALL"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_skill_cooccur"), eq("ALL"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_salary_box"), eq("edu"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_salary_sample"), eq("edu"));
        verify(jdbc, times(1)).queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("ALL"), eq(50));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01"));

        // Invalid input rejected before cache/DB lookup
        ApiException badGroup = assertThrows(ApiException.class, () -> market.salaryBox("invalid_group", true));
        assertEquals(HttpStatus.BAD_REQUEST, badGroup.status());

        // Reload callback invalidates cache immediately
        listenerRef.get().accept(snap);

        market.overview();
        market.cooccur("ALL");
        market.salaryBox("edu", true);
        market.skillRank("ALL", 50);
        market.skillProfile("SK01");

        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_overview_kpi"));
        verify(jdbc, times(2)).queryForList(contains("SELECT skill_id, pen FROM ji_ads.ads_skill_rank"), eq("ALL"));
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_skill_community"), eq("ALL"));
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_skill_cooccur"), eq("ALL"));
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_salary_box"), eq("edu"));
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_salary_sample"), eq("edu"));
        verify(jdbc, times(2)).queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("ALL"), eq(50));
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01"));
    }

    @Test
    void marketAdsCacheBypassesWhenSnapshotNotOk() {
        MarketService market = new MarketService(jdbc, index);
        when(index.get()).thenReturn(Snapshot.empty());
        when(jdbc.queryForList(contains("FROM ji_ads.ads_overview_kpi"))).thenReturn(List.of());

        market.overview();
        market.overview();

        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_overview_kpi"));
    }

    @Test
    void marketSkillProfileDoesNotCache404AndRejectsBlankSkillId() {
        MarketService market = new MarketService(jdbc, index);
        Snapshot snap = readySnapshot(2L, "B002", "demo", new SkillDict(List.of(), List.of(), Set.of()), List.of());
        when(index.get()).thenReturn(snap);

        ApiException blankEx = assertThrows(ApiException.class, () -> market.skillProfile("   "));
        assertEquals(HttpStatus.NOT_FOUND, blankEx.status());
        assertNoJdbcInvocationContaining("queryForList", "ads_skill_market_profile");

        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK_MISS")))
                .thenReturn(List.of())
                .thenReturn(List.of(Map.of("skill_id", "SK_MISS", "pen_all", 0.2)));

        ApiException missingEx = assertThrows(ApiException.class, () -> market.skillProfile("SK_MISS"));
        assertEquals(HttpStatus.NOT_FOUND, missingEx.status());

        // Not cached on 404: 2nd call queries DB again and caches the now-present result for 3rd call
        Map<String, Object> found1 = market.skillProfile("SK_MISS");
        Map<String, Object> found2 = market.skillProfile("SK_MISS");
        assertEquals("SK_MISS", found1.get("skillId"));
        assertEquals(found1, found2);

        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK_MISS"));
    }

    @Test
    void marketTickerCachesWithin15sTtlRefreshesAfterExpiryAndInvalidatesOnReload() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        AtomicLong clock = new AtomicLong(1_000_000L);
        MarketService market = new MarketService(jdbc, index, clock::get);
        assertNotNull(listenerRef.get());

        Snapshot snap = readySnapshot(3L, "B003", "demo", new SkillDict(List.of(), List.of(), Set.of()), List.of());
        when(index.get()).thenReturn(snap);

        when(jdbc.queryForList(contains("ji_app.skill_candidate_online"))).thenReturn(List.of(
                Map.of("skill_name", "FlowMind", "mention_cnt", 7, "created_at", LocalDateTime.of(2026, 5, 1, 9, 0))));
        when(jdbc.queryForList(contains("ji_ads.skill_candidate"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_app.llm_review_round"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.pipeline_run_log"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.ads_llm_eval"))).thenReturn(List.of());

        Map<String, Object> t1 = market.ticker();
        assertEquals(1, ((List<?>) t1.get("items")).size());

        // Within 15s TTL (+14,999 ms) -> cache hit
        clock.addAndGet(14_999L);
        Map<String, Object> t2 = market.ticker();
        assertEquals(t1, t2);
        verify(jdbc, times(1)).queryForList(contains("ji_app.skill_candidate_online"));

        // At 15s TTL boundary (+1 ms => +15,000 ms total) -> refreshes from DB
        clock.addAndGet(1L);
        market.ticker();
        verify(jdbc, times(2)).queryForList(contains("ji_app.skill_candidate_online"));

        // Still within new 15s window, but reload callback invalidates immediately
        clock.addAndGet(1_000L);
        listenerRef.get().accept(snap);
        market.ticker();
        verify(jdbc, times(3)).queryForList(contains("ji_app.skill_candidate_online"));
    }

    @Test
    void marketDoesNotCacheWhenRowsCatchesBadSqlGrammar() {
        AtomicLong clock = new AtomicLong(2_000_000L);
        MarketService market = new MarketService(jdbc, index, clock::get);
        Snapshot snap = readySnapshot(4L, "B004", "demo", new SkillDict(List.of(), List.of(), Set.of()), List.of());
        when(index.get()).thenReturn(snap);

        BadSqlGrammarException missingTable = new BadSqlGrammarException("query", "SELECT",
                new SQLException("Table doesn't exist"));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_overview_kpi")))
                .thenThrow(missingTable)
                .thenReturn(List.of(Map.of("metric_key", "total_jobs", "metric_value", 5000, "metric_text", "5,000", "sort_no", 1)));

        // 1st call catches BadSqlGrammarException -> returns empty kpis without caching
        Map<String, Object> ov1 = market.overview();
        assertTrue(((List<?>) ov1.get("kpis")).isEmpty());

        // 2nd call queries DB again (now populated) and caches; 3rd call hits cache
        Map<String, Object> ov2 = market.overview();
        Map<String, Object> ov3 = market.overview();
        assertEquals(1, ((List<?>) ov2.get("kpis")).size());
        assertEquals(ov2, ov3);
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_overview_kpi"));

        // Ticker also skips caching when any underlying query catches BadSqlGrammarException
        when(jdbc.queryForList(contains("ji_app.skill_candidate_online"))).thenReturn(List.of(
                Map.of("skill_name", "FlowMind", "mention_cnt", 7, "created_at", LocalDateTime.of(2026, 5, 1, 9, 0))));
        when(jdbc.queryForList(contains("ji_ads.skill_candidate"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_app.llm_review_round"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.pipeline_run_log"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.ads_llm_eval")))
                .thenThrow(missingTable)
                .thenReturn(List.of(Map.of("system", "llm", "model", "m1", "split", "test", "f1", 0.91)));

        Map<String, Object> tk1 = market.ticker();
        assertEquals(1, ((List<?>) tk1.get("items")).size());

        // Same clock timestamp (0ms elapsed): 2nd call still queries DB because 1st call hit BadSqlGrammarException
        Map<String, Object> tk2 = market.ticker();
        assertEquals(2, ((List<?>) tk2.get("items")).size());

        // 3rd call hits ticker cache
        Map<String, Object> tk3 = market.ticker();
        assertEquals(tk2, tk3);
        verify(jdbc, times(2)).queryForList(contains("ji_ads.ads_llm_eval"));
    }

    @Test
    void marketUnknownScopeFloodDoesNotEvictHotOverviewCache() {
        MarketService market = new MarketService(jdbc, index);
        Snapshot snap = readySnapshot(5L, "B005", "demo",
                new SkillDict(List.of(), List.of(), Set.of()), List.of(),
                Map.of("data_bigdata", "大数据开发"));
        when(index.get()).thenReturn(snap);

        when(jdbc.queryForList(contains("FROM ji_ads.ads_overview_kpi"))).thenReturn(List.of(
                Map.of("metric_key", "total_jobs", "metric_value", 5000, "metric_text", "5,000", "sort_no", 1)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_rank WHERE scope_category = ? ORDER BY rank_no LIMIT ?"),
                anyString(), eq(50))).thenReturn(List.of(Map.of("skill_id", "SK01", "rank_no", 1)));

        // Warm hot overview & valid category cache entries
        Map<String, Object> ov1 = market.overview();
        List<Map<String, Object>> validRank1 = market.skillRank("data_bigdata", 50);

        // Flood > 256 distinct unknown scopes across skillRank and cooccur
        for (int i = 1; i <= 300; i++) {
            market.skillRank("bogus" + i, 50);
        }
        market.cooccur("bogus_cooccur");

        // Hot overview & known category remain cached (zero eviction)
        assertEquals(ov1, market.overview());
        assertEquals(validRank1, market.skillRank("data_bigdata", 50));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_overview_kpi"));
        verify(jdbc, times(1)).queryForList(
                contains("FROM ji_ads.ads_skill_rank WHERE scope_category = ? ORDER BY rank_no LIMIT ?"),
                eq("data_bigdata"), eq(50));

        // Unknown scope itself is not cached
        market.skillRank("bogus1", 50);
        verify(jdbc, times(2)).queryForList(
                contains("FROM ji_ads.ads_skill_rank WHERE scope_category = ? ORDER BY rank_no LIMIT ?"),
                eq("bogus1"), eq(50));
    }

    @Test
    void marketTrimsParamsAndRejectsSkillProfileCaseOrPaddingMismatch() {
        MarketService market = new MarketService(jdbc, index);
        Snapshot snap = readySnapshot(6L, "B006", "demo",
                new SkillDict(List.of(), List.of(), Set.of()), List.of(),
                Map.of("data_bigdata", "大数据开发"));
        when(index.get()).thenReturn(snap);

        when(jdbc.queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("data_bigdata"), eq(50)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "rank_no", 1)));
        when(jdbc.queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("ALL"), eq(50)))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "rank_no", 1)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_salary_box"), eq("edu")))
                .thenReturn(List.of(Map.of("group_value", "本科", "p50", 18000)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_emerging_cross WHERE dim_type = ?"), eq("edu")))
                .thenReturn(List.of(Map.of("dim_type", "edu", "emerging_group", "llm")));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "pen_all", 0.65)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("sk01")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "pen_all", 0.65)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK02")))
                .thenReturn(List.of(Map.of("skill_id", "SK02 ", "pen_all", 0.30)));

        // Trimmed scope, groupType, dimType, and skillId share canonical cache keys
        assertEquals(market.skillRank("  data_bigdata  ", 50), market.skillRank("data_bigdata", 50));
        assertEquals(market.skillRank("  ALL  ", 50), market.skillRank(null, null));
        assertEquals(market.salaryBox("  edu  ", false), market.salaryBox("edu", false));
        assertEquals(market.emergingCross("  edu  "), market.emergingCross("edu"));
        assertEquals(market.skillProfile("  SK01  "), market.skillProfile("SK01"));

        verify(jdbc, times(1)).queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("data_bigdata"), eq(50));
        verify(jdbc, times(1)).queryForList(contains("ORDER BY rank_no LIMIT ?"), eq("ALL"), eq(50));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_salary_box"), eq("edu"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_emerging_cross WHERE dim_type = ?"), eq("edu"));
        verify(jdbc, times(1)).queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01"));

        // Case mismatch (e.g. MariaDB CI collation returning SK01 for sk01) rejected as 404 and not cached
        ApiException caseMismatch = assertThrows(ApiException.class, () -> market.skillProfile("sk01"));
        assertEquals(HttpStatus.NOT_FOUND, caseMismatch.status());
        ApiException caseMismatch2 = assertThrows(ApiException.class, () -> market.skillProfile("sk01"));
        assertEquals(HttpStatus.NOT_FOUND, caseMismatch2.status());
        verify(jdbc, times(2)).queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("sk01"));

        // Trailing padding mismatch rejected as 404
        ApiException padMismatch = assertThrows(ApiException.class, () -> market.skillProfile("SK02"));
        assertEquals(HttpStatus.NOT_FOUND, padMismatch.status());
    }

    @Test
    @SuppressWarnings("unchecked")
    void marketCachedCollectionsAreDeeplyUnmodifiable() {
        MarketService market = new MarketService(jdbc, index);
        SkillDict dict = new SkillDict(
                List.of(new SkillDict.Skill("SK01", "Python", "language", "lang", "编程语言", "none", 2, "active")),
                List.of(), Set.of());
        Snapshot snap = readySnapshot(7L, "B007", "demo", dict, List.of());
        when(index.get()).thenReturn(snap);

        when(jdbc.queryForList(contains("FROM ji_ads.ads_overview_kpi"))).thenReturn(List.of(
                Map.of("metric_key", "total_jobs", "metric_value", 5000, "metric_text", "5,000", "sort_no", 1)));
        when(jdbc.queryForList(contains("SELECT skill_id, pen FROM ji_ads.ads_skill_rank"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "pen", 0.65)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_community"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "weighted_degree", 12.5)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_cooccur"), eq("ALL")))
                .thenReturn(List.of(Map.of("skill_a", "SK01", "skill_b", "SK02", "lift", 2.1)));
        when(jdbc.queryForList(contains("FROM ji_ads.ads_skill_market_profile"), eq("SK01")))
                .thenReturn(List.of(Map.of("skill_id", "SK01", "top_cooccur", "[{\"skillId\":\"SK02\",\"lift\":2.0}]")));
        when(jdbc.queryForList(contains("ji_app.skill_candidate_online"))).thenReturn(List.of(
                Map.of("skill_name", "FlowMind", "mention_cnt", 7, "created_at", LocalDateTime.of(2026, 5, 1, 9, 0))));
        when(jdbc.queryForList(contains("ji_ads.skill_candidate"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_app.llm_review_round"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.pipeline_run_log"))).thenReturn(List.of());
        when(jdbc.queryForList(contains("ji_ads.ads_llm_eval"))).thenReturn(List.of());

        Map<String, Object> ov = market.overview();
        assertThrows(UnsupportedOperationException.class, () -> ov.put("x", 1));
        List<Map<String, Object>> kpis = (List<Map<String, Object>>) ov.get("kpis");
        assertThrows(UnsupportedOperationException.class, () -> kpis.add(Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> kpis.get(0).put("key", "mutated"));
        Map<String, Object> batch = (Map<String, Object>) ov.get("batch");
        assertThrows(UnsupportedOperationException.class, () -> batch.put("batchId", "mutated"));

        Map<String, Object> co = market.cooccur("ALL");
        assertThrows(UnsupportedOperationException.class, () -> co.put("x", 1));
        List<Map<String, Object>> nodes = (List<Map<String, Object>>) co.get("nodes");
        assertThrows(UnsupportedOperationException.class, () -> nodes.add(Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> nodes.get(0).put("pen", 0.0));

        Map<String, Object> sp = market.skillProfile("SK01");
        assertThrows(UnsupportedOperationException.class, () -> sp.put("skillId", "mutated"));
        List<Map<String, Object>> topCooccur = (List<Map<String, Object>>) sp.get("topCooccur");
        assertThrows(UnsupportedOperationException.class, () -> topCooccur.add(Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> topCooccur.get(0).put("lift", 99.0));

        Map<String, Object> tk = market.ticker();
        assertThrows(UnsupportedOperationException.class, () -> tk.put("x", 1));
        List<Map<String, Object>> items = (List<Map<String, Object>>) tk.get("items");
        assertThrows(UnsupportedOperationException.class, () -> items.add(Map.of()));
        assertThrows(UnsupportedOperationException.class, () -> items.get(0).put("text", "mutated"));
    }

    // ---------------------------------------------------------------- BootstrapService demo bookmark tests

    @Test
    void bootstrapSeedsFourDemoBookmarksEvenWhenDemoUserAlreadyHasSkillsAndTarget() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));
        assertNotNull(listenerRef.get());

        List<Snapshot.Job> jobs = List.of(
                job("J_BD_A1", "星河科技", "data_bigdata", 30000L, 3.0),
                job("J_BD_A2", "星河科技", "data_bigdata", 28000L, 3.0),
                job("J_BD_B1", "云帆数据", "data_bigdata", 26000L, 2.5),
                job("J_BD_C1", "深蓝智能", "data_bigdata", 24000L, 2.0),
                job("J_BD_NOSKILL", "零技能公司", "data_bigdata", 50000L, 0.0),
                job("J_BD_NOSAL", "无薪资公司", "data_bigdata", null, 2.0),
                job("J_BE_1", "后端厂", "backend", 35000L, 2.0)
        );
        Snapshot snap = readySnapshot(10L, "B_DEMO", "demo", new SkillDict(List.of(), List.of(), Set.of()), jobs);

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        listenerRef.get().accept(snap);

        // Existing skills/target were NOT re-seeded
        assertNoJdbcInvocationContaining("update", "student_skill_profile");
        assertNoJdbcInvocationContaining("update", "student_target");

        // 4 bookmarks seeded: distinct companies first (A1, B1, C1), then remaining primary (A2)
        String insertSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_A1"), eq("interview"),
                eq("一面已约，重点复习数仓分层建模与 SQL 窗口函数"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_B1"), eq("applied"),
                eq("已投递，岗位与当前 Python/SQL 栈高度匹配"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_C1"), eq("saved"),
                eq("高薪冲刺岗，计划补齐 Spark/Flink 后投递"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_A2"), eq("saved"),
                eq("备选对比岗，用于横向对比核心技能门槛"));
    }

    @Test
    void bootstrapTopsUpDemoBookmarksFromOtherCategoriesWhenPrimaryPoolUnderFour() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));

        List<Snapshot.Job> jobs = List.of(
                job("J_BD_1", "星河科技", "data_bigdata", 28000L, 2.0),
                job("J_BD_2", "云帆数据", "data_bigdata", 24000L, 2.0),
                job("J_BE_1", "后端一厂", "backend", 26000L, 2.0),
                job("J_BE_2", "后端二厂", "backend", 22000L, 1.5),
                job("J_ZERO", "零技能厂", "backend", 40000L, 0.0)
        );
        Snapshot snap = readySnapshot(11L, "B_DEMO2", "demo", new SkillDict(List.of(), List.of(), Set.of()), jobs);

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(5);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        listenerRef.get().accept(snap);

        String insertSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_1"), eq("interview"),
                eq("一面已约，重点复习数仓分层建模与 SQL 窗口函数"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BD_2"), eq("applied"),
                eq("已投递，岗位与当前 Python/SQL 栈高度匹配"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BE_1"), eq("saved"),
                eq("高薪冲刺岗，计划补齐 Spark/Flink 后投递"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_BE_2"), eq("saved"),
                eq("备选对比岗，用于横向对比核心技能门槛"));
    }

    @Test
    void bootstrapSkipsSeedingWhenDemoBookmarksAlreadyExist() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));

        Snapshot snap = readySnapshot(12L, "B_DEMO3", "demo", new SkillDict(List.of(), List.of(), Set.of()),
                List.of(job("J1", "星河科技", "data_bigdata", 25000L, 2.0)));

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(2);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        listenerRef.get().accept(snap);
        listenerRef.get().accept(snap);

        assertNoJdbcInvocationContaining("update", "student_job_bookmark");
        verify(jdbc, times(1)).queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?",
                Integer.class, 42L);
    }

    @Test
    void bootstrapSwallowsBadSqlGrammarWhenBookmarkTableNotMigrated() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));

        Snapshot snap = readySnapshot(13L, "B_DEMO4", "demo", new SkillDict(List.of(), List.of(), Set.of()),
                List.of(
                        job("J1", "星河科技", "data_bigdata", 30000L, 2.0),
                        job("J2", "云帆数据", "data_bigdata", 28000L, 2.0),
                        job("J3", "深蓝智能", "data_bigdata", 26000L, 2.0),
                        job("J4", "极光科技", "data_bigdata", 24000L, 2.0)
                ));

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenThrow(new BadSqlGrammarException("query",
                        "SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?",
                        new SQLException("Table 'ji_app.student_job_bookmark' doesn't exist")))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        // Reload #1: table not yet migrated -> swallows BadSqlGrammarException cleanly and continues to seedGovernance
        listenerRef.get().accept(snap);
        assertNoJdbcInvocationContaining("update", "student_job_bookmark");
        verify(jdbc, times(1)).queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class);

        // Reload #2: DBA has run migrate_v04_bookmarks.sql -> retries and seeds the 4 demo bookmarks
        listenerRef.get().accept(snap);
        String insertSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J1"), eq("interview"),
                eq("一面已约，重点复习数仓分层建模与 SQL 窗口函数"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J2"), eq("applied"),
                eq("已投递，岗位与当前 Python/SQL 栈高度匹配"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J3"), eq("saved"),
                eq("高薪冲刺岗，计划补齐 Spark/Flink 后投递"));
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J4"), eq("saved"),
                eq("备选对比岗，用于横向对比核心技能门槛"));

        // Reload #3: now marked checked so subsequent reload skips student_job_bookmark count check
        listenerRef.get().accept(snap);
        verify(jdbc, times(2)).queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?",
                Integer.class, 42L);
        verify(jdbc, times(3)).queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class);
    }

    @Test
    void bootstrapPrefersUndergradPresetSkillOverlapAndFallbackCompanyDiversity() {
        AtomicReference<Consumer<Snapshot>> listenerRef1 = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));

        SkillDict dict = new SkillDict(List.of(
                new SkillDict.Skill("SK_PY", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK_SQL", "SQL", "language", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK_RUST", "Rust", "language", "lang", "编程语言", "none", 4, "active")
        ), List.of(), Set.of());

        List<Snapshot.Job> jobs = List.of(
                job("J_PHD", "博士厂", "data_bigdata", 4, 60000L, Map.of("SK_PY", 1.0, "SK_SQL", 1.0), 2.0),
                job("J_NO_OVERLAP", "高薪无交集厂", "data_bigdata", 2, 45000L, Map.of("SK_RUST", 1.0), 1.0),
                job("J_MATCH_1", "匹配一厂", "data_bigdata", 2, 25000L, Map.of("SK_PY", 1.0, "SK_SQL", 1.0), 2.0),
                job("J_MATCH_2", "匹配二厂", "data_bigdata", 1, 20000L, Map.of("SK_PY", 1.0, "SK_SQL", 1.0), 2.0),
                job("J_MATCH_3", "匹配三厂", "data_bigdata", 2, 28000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_MATCH_4", "匹配四厂", "data_bigdata", 2, 22000L, Map.of("SK_SQL", 1.0), 1.0)
        );
        Snapshot snap = readySnapshot(15L, "B_DEMO5", "demo", dict, jobs);

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        listenerRef1.get().accept(snap);

        String insertSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_MATCH_1"), eq("interview"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_MATCH_2"), eq("applied"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_MATCH_3"), eq("saved"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_MATCH_4"), eq("saved"), anyString());

        // Fallback pool also enforces company diversity across primary + fallback
        AtomicReference<Consumer<Snapshot>> listenerRef2 = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));
        List<Snapshot.Job> fbJobs = List.of(
                job("J_P1", "星河科技", "data_bigdata", 2, 28000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_FB_DUP_P", "星河科技", "backend", 2, 35000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_FB_1", "云帆数据", "backend", 2, 30000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_FB_1_DUP", "云帆数据", "backend", 2, 29000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_FB_2", "深蓝智能", "backend", 2, 25000L, Map.of("SK_PY", 1.0), 1.0),
                job("J_FB_3", "极光科技", "backend", 2, 22000L, Map.of("SK_PY", 1.0), 1.0)
        );
        Snapshot fbSnap = readySnapshot(16L, "B_DEMO6", "demo", dict, fbJobs);
        listenerRef2.get().accept(fbSnap);

        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_P1"), eq("interview"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_FB_1"), eq("applied"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_FB_2"), eq("saved"), anyString());
        verify(jdbc).update(eq(insertSql), eq(42L), eq("J_FB_3"), eq("saved"), anyString());
    }

    @Test
    void bootstrapDoesNotSeedDemoBookmarksWhenNotDemoMode() {
        Snapshot prodSnap = readySnapshot(14L, "B_PROD", "datax", new SkillDict(List.of(), List.of(), Set.of()),
                List.of(job("J1", "星河科技", "data_bigdata", 25000L, 2.0)));
        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);

        // 1. demoLogin=false in datax mode: neither demo user/bookmarks nor governance tables are seeded
        AtomicReference<Consumer<Snapshot>> listenerOff = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(false));
        listenerOff.get().accept(prodSnap);

        assertNoJdbcInvocationContaining("queryForObject", "student_job_bookmark");
        assertNoJdbcInvocationContaining("update", "student_job_bookmark");
        assertNoJdbcInvocationContaining("update", "sys_user");
        assertNoJdbcInvocationContaining("queryForObject", "llm_review_round");

        // 2. demoLogin=true in datax mode: demo user & bookmarks ARE seeded, while governance tables are NOT seeded
        AtomicReference<Consumer<Snapshot>> listenerOn = captureReloadListener();
        new BootstrapService(jdbc, index, admin, appProps(true));
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);

        listenerOn.get().accept(prodSnap);

        verify(jdbc).update(contains("INSERT IGNORE INTO sys_user"), eq(AuthService.DEMO_USER), anyString());
        verify(jdbc).update(
                eq("INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)"),
                eq(42L), eq("J1"), eq("interview"), anyString());
        assertNoJdbcInvocationContaining("queryForObject", "llm_review_round");
        assertNoJdbcInvocationContaining("queryForObject", "skill_candidate_online");
        assertNoJdbcInvocationContaining("queryForObject", "skill_alias_pending");
    }
}
