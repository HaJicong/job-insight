package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

/** S6 市场洞察（全部公开）与技能字典查询：直接读 ji_ads 回流表，列名转 camelCase。 */
@Service
public class MarketService {
    /** 技能大类（dims/skill_l1.csv 的 23 个）中文名与固定颜色（契约 §3 色板，前后端共用）。 */
    static final String[][] L1 = {
            {"lang", "编程语言", "#2DD4E6"}, {"backend", "后端框架与中间件", "#38BDF8"}, {"frontend", "前端与移动端", "#34D399"},
            {"database", "数据库", "#60A5FA"}, {"bigdata", "大数据与数仓", "#7C8CFF"}, {"analysis", "数据分析与可视化", "#22D3EE"},
            {"crawler", "数据采集与爬虫", "#A78BFA"}, {"ai_ml", "人工智能与机器学习", "#C084FC"}, {"llm", "大模型应用", "#F472B6"},
            {"devops", "云原生与运维", "#FBBF24"}, {"security", "信息安全", "#EF4444"}, {"testing", "软件测试", "#94A3B8"},
            {"network", "网络与通信", "#818CF8"}, {"embedded", "嵌入式与工控", "#FB923C"}, {"chip", "芯片与电路设计", "#F87171"},
            {"robotics", "机器人与无人机", "#A3E635"}, {"design_tool", "设计与仿真工具", "#E879F9"}, {"desktop", "桌面与图形引擎", "#5EEAD4"},
            {"enterprise", "企业软件与行业系统", "#FCD34D"}, {"office", "办公与协作工具", "#CBD5E1"}, {"product_design", "产品与设计", "#FDA4AF"},
            {"marketing_ops", "市场与运营", "#FDBA74"}, {"domain", "行业与业务知识", "#86EFAC"}};
    static final Map<String, String> L1_CN = new HashMap<>();

    static {
        for (String[] r : L1) {
            L1_CN.put(r[0], r[1]);
        }
    }

    private static final Set<String> GROUP_TYPES = Set.of("edu", "exp", "city_tier", "category", "size", "industry", "city", "city_category");
    private static final Set<String> DIM_TYPES = Set.of("category", "city_tier", "salary_bucket", "edu");
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final long TICKER_TTL_MS = 15_000L;
    private static final LongSupplier MONOTONIC_MS = () -> System.nanoTime() / 1_000_000L;
    private static final ThreadLocal<boolean[]> GRAMMAR_FAILED = new ThreadLocal<>();

    private record TickerCache(String batchKey, long expiresAtMs, Map<String, Object> data) {
    }

    private final JdbcTemplate jdbc;
    private final IndexService index;
    private final LongSupplier clock;
    private final AtomicLong cacheGen = new AtomicLong();
    private final Map<String, Object> adsCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Object>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Object> e) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            });
    private volatile TickerCache tickerCache;

    @Autowired
    public MarketService(JdbcTemplate jdbc, IndexService index) {
        this(jdbc, index, MONOTONIC_MS);
    }

    MarketService(JdbcTemplate jdbc, IndexService index, LongSupplier clock) {
        this.jdbc = jdbc;
        this.index = index;
        this.clock = clock == null ? MONOTONIC_MS : clock;
        if (index != null) {
            index.onReload(s -> clearCache());
        }
    }

    void clearCache() {
        synchronized (adsCache) {
            cacheGen.incrementAndGet();
            adsCache.clear();
            tickerCache = null;
        }
    }

    private Snapshot currentSnapshot() {
        return index == null ? null : index.get();
    }

    private static boolean isCacheableScope(Snapshot snap, String sc) {
        return "ALL".equals(sc) || (snap != null && snap.categoryCn.containsKey(sc));
    }

    private <T> T cached(String key, Function<Snapshot, T> loader) {
        return cached(currentSnapshot(), key, loader);
    }

    @SuppressWarnings("unchecked")
    private <T> T cached(Snapshot snap, String key, Function<Snapshot, T> loader) {
        String bk = snap == null ? "" : snap.batchKey();
        if (snap == null || !snap.ok || bk.isEmpty()) {
            return loader.apply(snap);
        }
        String fullKey = bk + "|" + key;
        Object hit = adsCache.get(fullKey);
        if (hit != null) {
            return (T) hit;
        }
        long gen = cacheGen.get();
        boolean[] prev = GRAMMAR_FAILED.get();
        boolean[] failed = new boolean[1];
        GRAMMAR_FAILED.set(failed);
        final T value;
        try {
            value = loader.apply(snap);
        } finally {
            if (prev == null) {
                GRAMMAR_FAILED.remove();
            } else {
                if (failed[0]) {
                    prev[0] = true;
                }
                GRAMMAR_FAILED.set(prev);
            }
        }
        if (value == null) {
            return null;
        }
        T frozen = (T) freezeValue(value);
        if (!failed[0]) {
            synchronized (adsCache) {
                if (cacheGen.get() == gen) {
                    adsCache.put(fullKey, frozen);
                }
            }
        }
        return frozen;
    }

    private static Object freezeValue(Object v) {
        if (v instanceof List<?> list) {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object el : list) {
                copy.add(freezeValue(el));
            }
            return Collections.unmodifiableList(copy);
        }
        if (v instanceof Map<?, ?> map) {
            Map<Object, Object> copy = new LinkedHashMap<>(map.size());
            for (Map.Entry<?, ?> e : map.entrySet()) {
                copy.put(e.getKey(), freezeValue(e.getValue()));
            }
            return Collections.unmodifiableMap(copy);
        }
        return v;
    }

    /** 回流表还不存在时按空表返回，不报 503。 */
    List<Map<String, Object>> rows(String sql, Object... args) {
        try {
            return args == null || args.length == 0 ? jdbc.queryForList(sql) : jdbc.queryForList(sql, args);
        } catch (BadSqlGrammarException e) {
            boolean[] flag = GRAMMAR_FAILED.get();
            if (flag != null) {
                flag[0] = true;
            }
            return new ArrayList<>();
        }
    }

    public Map<String, Object> batch() {
        return batch(index.get());
    }

    private static Map<String, Object> batch(Snapshot s) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("batchId", s == null || s.batch == null ? null : s.batch.batchId());
        b.put("dt", s == null || s.batch == null ? null : s.batch.dt());
        b.put("syncedAt", s == null || s.batch == null ? null : Rows.iso(s.batch.syncedAt()));
        b.put("dataMode", s == null ? "empty" : s.dataMode());
        return b;
    }

    public Map<String, Object> overview() {
        return cached("overview", snap -> {
            List<Map<String, Object>> kpis = new ArrayList<>();
            for (Map<String, Object> r : rows("SELECT metric_key, metric_value, metric_text, sort_no FROM ji_ads.ads_overview_kpi ORDER BY sort_no")) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("key", r.get("metric_key"));
                m.put("value", r.get("metric_value"));
                m.put("text", r.get("metric_text"));
                m.put("sortNo", r.get("sort_no"));
                kpis.add(m);
            }
            return Map.<String, Object>of("kpis", kpis, "batch", batch(snap));
        });
    }

    public Map<String, Object> dims() {
        return cached("dims", snap -> {
            List<Map<String, Object>> cats = new ArrayList<>();
            rows("SELECT category_code, category_cn, is_tech, sort_no FROM ji_ads.dim_category ORDER BY sort_no").forEach(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("code", r.get("category_code"));
                m.put("cn", r.get("category_cn"));
                m.put("isTech", Rows.truthy(r.get("is_tech")));
                m.put("sortNo", r.get("sort_no"));
                cats.add(m);
            });
            List<Map<String, Object>> edus = new ArrayList<>();
            rows("SELECT education_level, edu_rank, sort_no FROM ji_ads.dim_education ORDER BY sort_no").forEach(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("level", r.get("education_level"));
                m.put("rank", r.get("edu_rank"));
                m.put("sortNo", r.get("sort_no"));
                edus.add(m);
            });
            List<Map<String, Object>> buckets = new ArrayList<>();
            rows("SELECT bucket_type, bucket_code, bucket_label, sort_no FROM ji_ads.dim_bucket ORDER BY bucket_type, sort_no").forEach(r -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("type", r.get("bucket_type"));
                m.put("code", r.get("bucket_code"));
                m.put("label", r.get("bucket_label"));
                m.put("sortNo", r.get("sort_no"));
                buckets.add(m);
            });
            List<Map<String, Object>> l1 = new ArrayList<>();
            for (String[] r : L1) {
                l1.add(Map.of("code", r[0], "cn", r[1], "color", r[2]));
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("categories", cats);
            out.put("educations", edus);
            out.put("buckets", buckets);
            out.put("tiers", List.of("一线", "新一线", "其他"));
            out.put("skillL1", l1);
            return out;
        });
    }

    public List<Map<String, Object>> category() {
        return cached("category", snap -> Rows.camel(rows("SELECT * FROM ji_ads.ads_category_dist ORDER BY sort_no")));
    }

    public Map<String, Object> salaryBox(String groupType, boolean withSamples) {
        String gt = groupType == null || groupType.isBlank() ? "edu" : groupType.strip();
        if (!GROUP_TYPES.contains(gt)) {
            throw ApiException.bad("groupType 无效");
        }
        return cached("salaryBox|" + gt + "|" + withSamples, snap -> {
            List<Map<String, Object>> groups = Rows.camel(rows("SELECT * FROM ji_ads.ads_salary_box WHERE group_type = ? ORDER BY sort_no, group_value", gt));
            List<Map<String, Object>> samples = new ArrayList<>();
            if (withSamples) {
                Map<String, Integer> per = new HashMap<>();
                for (Map<String, Object> r : rows("SELECT group_value, salary_avg FROM ji_ads.ads_salary_sample WHERE group_type = ? ORDER BY group_value, job_id", gt)) {
                    if (per.merge((String) r.get("group_value"), 1, Integer::sum) <= 200) {
                        samples.add(Map.of("groupValue", r.get("group_value"), "salaryAvg", r.get("salary_avg") == null ? 0 : r.get("salary_avg")));
                    }
                }
            }
            return Map.<String, Object>of("groups", groups, "samples", samples);
        });
    }

    public List<Map<String, Object>> salaryCross() {
        return cached("salaryCross", snap -> Rows.camel(rows("SELECT * FROM ji_ads.ads_salary_cross ORDER BY edu_sort, exp_sort")));
    }

    public List<Map<String, Object>> skillRank(String scope, Integer limit) {
        String sc = scopeOf(scope);
        int lim = Math.max(1, Math.min(300, limit == null ? 50 : limit));
        Snapshot snap = currentSnapshot();
        Function<Snapshot, List<Map<String, Object>>> loader = s ->
                Rows.camel(rows("SELECT * FROM ji_ads.ads_skill_rank WHERE scope_category = ? ORDER BY rank_no LIMIT ?", sc, lim));
        if (!isCacheableScope(snap, sc)) {
            return loader.apply(snap);
        }
        return cached(snap, "skillRank|" + sc + "|" + lim, loader);
    }

    public Map<String, Object> cooccur(String scope) {
        String sc = scopeOf(scope);
        Snapshot snap = currentSnapshot();
        Function<Snapshot, Map<String, Object>> loader = s -> {
            Map<String, Object> pen = new HashMap<>();
            rows("SELECT skill_id, pen FROM ji_ads.ads_skill_rank WHERE scope_category = ?", sc).forEach(r -> pen.put((String) r.get("skill_id"), r.get("pen")));
            List<Map<String, Object>> nodes = Rows.camel(rows("SELECT * FROM ji_ads.ads_skill_community WHERE scope_category = ? ORDER BY weighted_degree DESC", sc));
            for (Map<String, Object> n : nodes) {
                SkillDict.Skill k = (s == null || s.dict == null) ? null : s.dict.skill((String) n.get("skillId"));
                n.put("pen", pen.get(n.get("skillId")));
                n.put("categoryL1", k == null ? null : k.l1());
                n.put("categoryL1Cn", k == null ? null : k.l1Cn());
            }
            List<Map<String, Object>> links = Rows.camel(rows("SELECT * FROM ji_ads.ads_skill_cooccur WHERE scope_category = ? ORDER BY lift DESC", sc));
            return Map.<String, Object>of("nodes", nodes, "links", links);
        };
        if (!isCacheableScope(snap, sc)) {
            return loader.apply(snap);
        }
        return cached(snap, "cooccur|" + sc, loader);
    }

    public Map<String, Object> skillProfile(String skillId) {
        String sid = skillId == null ? "" : skillId.strip();
        if (sid.isEmpty()) {
            throw ApiException.notFound("技能不存在或没有市场画像");
        }
        return cached("skillProfile|" + sid, snap -> {
            List<Map<String, Object>> r = rows("SELECT * FROM ji_ads.ads_skill_market_profile WHERE skill_id = ?", sid);
            if (r.isEmpty() || !sid.equals(Rows.str(r.get(0).get("skill_id")))) {
                throw ApiException.notFound("技能不存在或没有市场画像");
            }
            return Rows.camel(r.get(0));
        });
    }

    public List<Map<String, Object>> city() {
        return cached("city", snap -> Rows.camel(rows("SELECT * FROM ji_ads.ads_city_opportunity ORDER BY rank_no IS NULL, rank_no, job_cnt DESC")));
    }

    public List<Map<String, Object>> industry() {
        return cached("industry", snap -> Rows.camel(rows("SELECT * FROM ji_ads.ads_industry_dist ORDER BY job_cnt DESC")));
    }

    public List<Map<String, Object>> emergingTrend() {
        return cached("emergingTrend", snap -> Rows.camel(rows("SELECT * FROM ji_ads.ads_emerging_trend ORDER BY sort_no, emerging_group, skill_id")));
    }

    public List<Map<String, Object>> emergingCross(String dimType) {
        boolean all = dimType == null || dimType.isBlank();
        String dt = all ? null : dimType.strip();
        if (!all && !DIM_TYPES.contains(dt)) {
            throw ApiException.bad("dimType 无效");
        }
        String key = "emergingCross|" + (all ? "ALL" : dt);
        return cached(key, snap -> all
                ? Rows.camel(rows("SELECT * FROM ji_ads.ads_emerging_cross ORDER BY dim_type, sort_no, emerging_group"))
                : Rows.camel(rows("SELECT * FROM ji_ads.ads_emerging_cross WHERE dim_type = ? ORDER BY sort_no, emerging_group", dt)));
    }

    /** 大屏底部滚动条：新技能候选、校验精度、最近调度、评测最好成绩（最多 20 条，不含个人信息）。 */
    @SuppressWarnings("unchecked")
    public Map<String, Object> ticker() {
        Snapshot snap = currentSnapshot();
        String bk = snap == null ? "" : snap.batchKey();
        boolean cacheable = snap != null && snap.ok && !bk.isEmpty();
        long now = cacheable ? clock.getAsLong() : 0L;
        if (cacheable) {
            TickerCache tc = tickerCache;
            if (tc != null && bk.equals(tc.batchKey()) && now < tc.expiresAtMs()) {
                return tc.data();
            }
        }
        long gen = cacheGen.get();
        boolean[] prev = GRAMMAR_FAILED.get();
        boolean[] failed = new boolean[1];
        GRAMMAR_FAILED.set(failed);
        final Map<String, Object> out;
        try {
            out = queryTicker();
        } finally {
            if (prev == null) {
                GRAMMAR_FAILED.remove();
            } else {
                if (failed[0]) {
                    prev[0] = true;
                }
                GRAMMAR_FAILED.set(prev);
            }
        }
        Map<String, Object> frozen = (Map<String, Object>) freezeValue(out);
        if (cacheable && !failed[0]) {
            synchronized (adsCache) {
                if (cacheGen.get() == gen) {
                    tickerCache = new TickerCache(bk, now + TICKER_TTL_MS, frozen);
                }
            }
        }
        return frozen;
    }

    private Map<String, Object> queryTicker() {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Map<String, Object> r : rows("SELECT skill_name, mention_cnt, created_at FROM ji_app.skill_candidate_online "
                + "WHERE source = 'online' AND status = 'pending' ORDER BY mention_cnt DESC, id DESC LIMIT 3")) {
            items.add(item("candidate", "线上新技能候选：" + r.get("skill_name") + "（" + r.get("mention_cnt") + " 次提及）", r.get("created_at")));
        }
        for (Map<String, Object> r : rows("SELECT raw_examples, norm_key, freq FROM ji_ads.skill_candidate ORDER BY freq DESC LIMIT 3")) {
            Object ex = Rows.parseJson(r.get("raw_examples"));
            String name = ex instanceof List<?> l && !l.isEmpty() ? String.valueOf(l.get(0)) : (String) r.get("norm_key");
            items.add(item("candidate", "批处理新技能候选：" + name + "（" + r.get("freq") + " 个岗位）", null));
        }
        for (Map<String, Object> r : rows("SELECT round_id, name, sample_size, precision_est, created_at FROM ji_app.llm_review_round "
                + "WHERE precision_est IS NOT NULL ORDER BY created_at DESC LIMIT 3")) {
            items.add(item("review", r.get("name") + "：抽样 " + r.get("sample_size") + " 个岗位，当前精度 "
                    + String.format(Locale.ROOT, "%.1f%%", ((Number) r.get("precision_est")).doubleValue() * 100), r.get("created_at")));
        }
        for (Map<String, Object> r : rows("SELECT dt, node, event, logged_at FROM ji_ads.pipeline_run_log ORDER BY logged_at DESC, id DESC LIMIT 6")) {
            items.add(item("pipeline", "调度 " + (r.get("dt") == null ? "" : r.get("dt") + " ") + r.get("node") + " " + r.get("event"), r.get("logged_at")));
        }
        for (Map<String, Object> r : rows("SELECT `system`, model, split, f1 FROM ji_ads.ads_llm_eval WHERE f1 IS NOT NULL ORDER BY f1 DESC LIMIT 3")) {
            items.add(item("eval", "抽取评测最好成绩：" + r.get("system") + (r.get("model") == null ? "" : "（" + r.get("model") + "）")
                    + " F1 " + String.format(Locale.ROOT, "%.3f", ((Number) r.get("f1")).doubleValue()) + "（" + r.get("split") + "）", null));
        }
        return Map.of("items", items.size() > 20 ? items.subList(0, 20) : items);
    }

    private static Map<String, Object> item(String kind, String text, Object at) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("kind", kind);
        m.put("text", text);
        m.put("at", Rows.value(at));
        return m;
    }

    private static String scopeOf(String scope) {
        return scope == null || scope.isBlank() ? "ALL" : scope.strip();
    }

    // ---------------------------------------------------------------- 技能字典（内存）

    public List<Map<String, Object>> allSkills() {
        Snapshot snap = index.get();
        return snap.dict.skills.values().stream().filter(SkillDict.Skill::active)
                .sorted(Comparator.comparing(SkillDict.Skill::id)).map(MarketService::lite).toList();
    }

    /** 按标准名与别名的前缀 / 包含匹配；同分按全市场岗位数降序。 */
    public List<Map<String, Object>> suggest(String q, Integer limit) {
        String nq = NormKey.of(q);
        if (nq.isEmpty()) {
            throw ApiException.bad("q 至少 1 个字");
        }
        int lim = Math.max(1, Math.min(50, limit == null ? 10 : limit));
        Snapshot snap = index.get();
        Map<String, Integer> score = new HashMap<>();
        for (SkillDict.Skill s : snap.dict.skills.values()) {
            if (!s.active()) {
                continue;
            }
            String k = NormKey.of(s.name());
            int sc = k.equals(nq) ? 5 : k.startsWith(nq) ? 4 : k.contains(nq) ? 2 : 0;
            if (sc > 0) {
                score.merge(s.id(), sc, Math::max);
            }
        }
        for (Map.Entry<String, String> t : snap.terms) {
            String k = t.getKey();
            int sc = k.equals(nq) ? 5 : k.startsWith(nq) ? 3 : k.contains(nq) ? 1 : 0;
            if (sc > 0) {
                score.merge(t.getValue(), sc, Math::max);
            }
        }
        return score.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, Integer> e) -> -e.getValue())
                        .thenComparingLong(e -> snap.market.containsKey(e.getKey()) ? -snap.market.get(e.getKey()).jobCnt() : 0)
                        .thenComparing(Map.Entry::getKey))
                .limit(lim).map(e -> lite(snap.dict.skill(e.getKey()))).toList();
    }

    static Map<String, Object> lite(SkillDict.Skill s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("skillId", s.id());
        m.put("skillName", s.name());
        m.put("skillType", s.type());
        m.put("categoryL1", s.l1());
        m.put("categoryL1Cn", s.l1Cn() != null ? s.l1Cn() : L1_CN.get(s.l1()));
        m.put("emergingGroup", s.emergingGroup());
        m.put("learnCost", s.learnCost());
        return m;
    }
}
