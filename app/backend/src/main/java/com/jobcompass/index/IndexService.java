package com.jobcompass.index;

import com.fasterxml.jackson.core.type.TypeReference;
import com.jobcompass.common.Rows;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 内存索引：启动时从 ji_ads 载入计算所需的表；每 60 秒查一次 ads_sync_batch 最大 id，变了就整体重载
 * （回流 RENAME 切换后自动生效）；POST /api/internal/cache/refresh 立即重载。ji_ads 为空时 dataMode=empty。
 */
@Service
public class IndexService {
    private static final Logger log = LoggerFactory.getLogger(IndexService.class);

    private final JdbcTemplate jdbc;
    private final List<Consumer<Snapshot>> listeners = new CopyOnWriteArrayList<>();
    private volatile Snapshot snap = Snapshot.empty();

    public IndexService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Snapshot get() {
        return snap;
    }

    /** 重载完成后的回调（演示引导等）。 */
    public void onReload(Consumer<Snapshot> listener) {
        listeners.add(listener);
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 60_000)
    public void tick() {
        try {
            // 最大 id 变了就重载；同时比对批次号（演示数据重灌会 TRUNCATE 让 id 从头计）
            List<Map<String, Object>> r = jdbc.queryForList("SELECT id, batch_id FROM ji_ads.ads_sync_batch ORDER BY id DESC LIMIT 1");
            long m = r.isEmpty() ? 0 : ((Number) r.get(0).get("id")).longValue();
            String b = r.isEmpty() ? null : (String) r.get(0).get("batch_id");
            Snapshot s = snap;
            long cur = s.batch == null ? 0 : s.batch.maxRowId();
            String curB = s.batch == null ? null : s.batch.batchId();
            if (!s.ok || cur != m || !java.util.Objects.equals(curB, b)) {
                reload();
            }
        } catch (Exception e) {
            log.warn("检查回流批次失败：{}", e.getMessage());
        }
    }

    /** 整体重载；失败时保留旧快照并抛出。 */
    public synchronized Snapshot reload() {
        long t0 = System.currentTimeMillis();
        Snapshot s = load();
        snap = s;
        log.info("内存索引已载入：dataMode={} batch={} jobs={} skills={} 用时 {} ms", s.dataMode(),
                s.batch == null ? null : s.batch.batchId(), s.jobs.size(), s.dict.skills.size(), System.currentTimeMillis() - t0);
        for (Consumer<Snapshot> l : listeners) {
            try {
                l.accept(s);
            } catch (Exception e) {
                log.warn("索引重载回调失败：{}", e.getMessage());
            }
        }
        return s;
    }

    private Snapshot load() {
        Snapshot.Batch batch = loadBatch();

        List<SkillDict.Skill> skills = new ArrayList<>();
        for (Map<String, Object> r : rows("SELECT skill_id, skill_name, skill_type, category_l1, category_l1_cn, emerging_group, "
                + "learn_cost, status FROM ji_ads.dim_skill")) {
            skills.add(new SkillDict.Skill(Rows.str(r.get("skill_id")), Rows.str(r.get("skill_name")), Rows.str(r.get("skill_type")),
                    Rows.str(r.get("category_l1")), Rows.str(r.get("category_l1_cn")), Rows.str(r.get("emerging_group")),
                    Rows.intOr(r.get("learn_cost"), 3), Rows.str(r.get("status"))));
        }
        List<SkillDict.Alias> aliases = new ArrayList<>();
        for (Map<String, Object> r : rows("SELECT rule_id, norm_key, pattern, skill_id, rule_type, priority FROM ji_ads.dim_skill_alias")) {
            aliases.add(new SkillDict.Alias(Rows.str(r.get("rule_id")), Rows.str(r.get("norm_key")), Rows.str(r.get("pattern")),
                    Rows.str(r.get("skill_id")), Rows.str(r.get("rule_type")), Rows.intOr(r.get("priority"), 100)));
        }
        Set<String> blocked = new HashSet<>();
        rows("SELECT norm_key FROM ji_ads.dim_skill_blocklist").forEach(r -> blocked.add(Rows.str(r.get("norm_key"))));
        SkillDict dict = new SkillDict(skills, aliases, blocked);
        List<Map.Entry<String, String>> terms = new ArrayList<>(dict.terms().entrySet());
        terms.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> -e.getKey().length()).thenComparing(Map.Entry::getKey));

        Map<String, List<String>> prereqs = new HashMap<>();
        rows("SELECT skill_a, skill_b FROM ji_ads.dim_skill_relation WHERE relation = 'prerequisite'").forEach(r ->
                prereqs.computeIfAbsent(Rows.str(r.get("skill_b")), k -> new ArrayList<>()).add(Rows.str(r.get("skill_a"))));

        Map<String, Snapshot.Market> market = new HashMap<>();
        for (Map<String, Object> r : rows("SELECT skill_id, pen_all, req_ratio, prem_all, salary_median_with, job_cnt, top_cooccur "
                + "FROM ji_ads.ads_skill_market_profile")) {
            String id = Rows.str(r.get("skill_id"));
            List<Map<String, Object>> co = Rows.readJson(Rows.str(r.get("top_cooccur")), new TypeReference<>() {
            }, List.of());
            market.put(id, new Snapshot.Market(id, d(r.get("pen_all")), d(r.get("req_ratio")), Rows.dbl(r.get("prem_all")),
                    Rows.dbl(r.get("salary_median_with")), lng(r.get("job_cnt")), co));
        }

        Map<String, List<Snapshot.GroupSkill>> groups = new HashMap<>();
        for (Map<String, Object> r : rows("SELECT job_category, region_scope, skill_id, skill_name, category_l1, n_group, pen, "
                + "req_ratio, prem, weight, rank_no FROM ji_ads.ads_category_skill_profile")) {
            String key = r.get("job_category") + "|" + r.get("region_scope");
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(new Snapshot.GroupSkill(Rows.str(r.get("skill_id")),
                    Rows.str(r.get("skill_name")), Rows.str(r.get("category_l1")), lng(r.get("n_group")), d(r.get("pen")),
                    d(r.get("req_ratio")), Rows.dbl(r.get("prem")), d(r.get("weight")), Rows.intOr(r.get("rank_no"), 9999)));
        }
        groups.values().forEach(l -> l.sort(Comparator.comparingDouble((Snapshot.GroupSkill g) -> -g.weight())
                .thenComparingInt(Snapshot.GroupSkill::rankNo)));

        List<Snapshot.Job> jobs = new ArrayList<>();
        Map<String, Snapshot.Job> byId = new HashMap<>();
        Map<String, List<Snapshot.Job>> bySkill = new HashMap<>();
        for (Map<String, Object> r : rows("SELECT job_id, job_title, company_name, job_category, city, province, city_tier, edu_rank, "
                + "education_level, experience_min, is_fresh_friendly, salary_min, salary_max, salary_avg, posted_date, skill_ids, "
                + "required_ids FROM ji_ads.ads_job_skill_index")) {
            Set<String> req = new HashSet<>(Rows.splitIds(Rows.str(r.get("required_ids"))));
            Map<String, Double> lv = new LinkedHashMap<>();
            for (String sid : Rows.splitIds(Rows.str(r.get("skill_ids")))) {
                lv.put(sid, req.contains(sid) ? 1.0 : 0.5);
            }
            double total = lv.values().stream().mapToDouble(Double::doubleValue).sum();
            Integer expMin = r.get("experience_min") instanceof Number n ? n.intValue() : null;
            Snapshot.Job j = new Snapshot.Job(Rows.str(r.get("job_id")), Rows.str(r.get("job_title")), Rows.str(r.get("company_name")),
                    Rows.str(r.get("job_category")), Rows.str(r.get("city")), Rows.str(r.get("province")), Rows.str(r.get("city_tier")),
                    Rows.intOr(r.get("edu_rank"), 0), Rows.str(r.get("education_level")), expMin, Rows.truthy(r.get("is_fresh_friendly")),
                    Rows.lng(r.get("salary_min")), Rows.lng(r.get("salary_max")), Rows.lng(r.get("salary_avg")),
                    Rows.str(r.get("posted_date")), lv, total);
            jobs.add(j);
            byId.put(j.jobId(), j);
            lv.keySet().forEach(sid -> bySkill.computeIfAbsent(sid, k -> new ArrayList<>()).add(j));
        }

        Map<String, List<Long>> sal = new HashMap<>();
        rows("SELECT city, job_category, salary_avg FROM ji_ads.srv_job_detail WHERE has_salary = 1 AND salary_avg IS NOT NULL")
                .forEach(r -> sal.computeIfAbsent(r.get("city") + "|" + r.get("job_category"), k -> new ArrayList<>())
                        .add(lng(r.get("salary_avg"))));
        Map<String, long[]> salaries = new HashMap<>();
        sal.forEach((k, v) -> salaries.put(k, v.stream().mapToLong(Long::longValue).sorted().toArray()));

        Map<String, String> categoryCn = new LinkedHashMap<>();
        Map<String, Boolean> categoryIsTech = new LinkedHashMap<>();
        rows("SELECT category_code, category_cn, is_tech FROM ji_ads.dim_category ORDER BY sort_no").forEach(r -> {
            String code = Rows.str(r.get("category_code"));
            categoryCn.put(code, Rows.str(r.get("category_cn")));
            categoryIsTech.put(code, Rows.truthy(r.get("is_tech")));
        });
        Map<String, Integer> eduRank = new LinkedHashMap<>();
        rows("SELECT education_level, edu_rank FROM ji_ads.dim_education ORDER BY sort_no").forEach(r ->
                eduRank.put(Rows.str(r.get("education_level")), Rows.intOr(r.get("edu_rank"), 0)));

        List<Snapshot.CityMeta> cities = new ArrayList<>();
        Map<String, Snapshot.CityMeta> cityByName = new LinkedHashMap<>();
        for (Map<String, Object> r : rows("SELECT city, province, region, city_tier FROM ji_ads.dim_city")) {
            String cname = Rows.str(r.get("city"));
            if (cname == null || cname.isBlank()) {
                continue;
            }
            Snapshot.CityMeta cm = new Snapshot.CityMeta(cname, Rows.str(r.get("province")),
                    Rows.str(r.get("region")), Rows.str(r.get("city_tier")));
            cities.add(cm);
            cityByName.put(cname, cm);
        }
        cities.sort(Comparator.comparingInt((Snapshot.CityMeta c) -> -c.city().length()).thenComparing(Snapshot.CityMeta::city));

        Map<String, List<Snapshot.CommunityNode>> communitiesByScope = new HashMap<>();
        for (Map<String, Object> r : rows("SELECT scope_category, skill_id, skill_name, community_id, community_label, "
                + "degree, weighted_degree, betweenness FROM ji_ads.ads_skill_community")) {
            String sc = Rows.str(r.get("scope_category"));
            String sid = Rows.str(r.get("skill_id"));
            if (sc == null || sc.isBlank() || sid == null || sid.isBlank() || r.get("community_id") == null) {
                continue;
            }
            communitiesByScope.computeIfAbsent(sc, k -> new ArrayList<>()).add(new Snapshot.CommunityNode(
                    sc, sid, Rows.str(r.get("skill_name")), Rows.intOr(r.get("community_id"), 0),
                    Rows.str(r.get("community_label")), Rows.intOr(r.get("degree"), 0),
                    d(r.get("weighted_degree")), d(r.get("betweenness"))));
        }
        communitiesByScope.values().forEach(l -> l.sort(Comparator
                .comparingInt(Snapshot.CommunityNode::communityId)
                .thenComparingDouble((Snapshot.CommunityNode n) -> -n.weightedDegree())
                .thenComparing(Snapshot.CommunityNode::skillId)));

        Map<String, Map<String, List<Snapshot.CooccurEdge>>> cooccurByScope = new HashMap<>();
        for (Map<String, Object> r : rows("SELECT scope_category, skill_a, skill_b, a_name, b_name, pair_cnt, support, "
                + "conf_ab, conf_ba, lift FROM ji_ads.ads_skill_cooccur")) {
            String sc = Rows.str(r.get("scope_category"));
            String a = Rows.str(r.get("skill_a"));
            String b = Rows.str(r.get("skill_b"));
            if (sc == null || sc.isBlank() || a == null || a.isBlank() || b == null || b.isBlank() || a.equals(b)) {
                continue;
            }
            long pairCnt = lng(r.get("pair_cnt"));
            double sup = d(r.get("support"));
            double confAb = d(r.get("conf_ab"));
            double confBa = d(r.get("conf_ba"));
            double lift = d(r.get("lift"));
            Map<String, List<Snapshot.CooccurEdge>> adj = cooccurByScope.computeIfAbsent(sc, k -> new HashMap<>());
            adj.computeIfAbsent(a, k -> new ArrayList<>())
                    .add(new Snapshot.CooccurEdge(b, Rows.str(r.get("b_name")), pairCnt, sup, confAb, confBa, lift));
            adj.computeIfAbsent(b, k -> new ArrayList<>())
                    .add(new Snapshot.CooccurEdge(a, Rows.str(r.get("a_name")), pairCnt, sup, confBa, confAb, lift));
        }
        cooccurByScope.values().forEach(adj -> adj.values().forEach(edges -> edges.sort(
                Comparator.comparingDouble((Snapshot.CooccurEdge e) -> -e.lift())
                        .thenComparingLong(e -> -e.pairCnt())
                        .thenComparing(Snapshot.CooccurEdge::peerId))));

        return new Snapshot(true, LocalDateTime.now(), batch, dict, terms, prereqs, market, groups, jobs, byId, bySkill,
                salaries, categoryCn, eduRank, cities, cityByName, categoryIsTech, communitiesByScope, cooccurByScope);
    }

    private Snapshot.Batch loadBatch() {
        List<Map<String, Object>> r = rows("SELECT b.id, b.batch_id, b.dt, b.export_mode, "
                + "(SELECT MAX(finished_at) FROM ji_ads.ads_sync_batch x WHERE x.batch_id = b.batch_id) AS synced_at "
                + "FROM ji_ads.ads_sync_batch b ORDER BY b.id DESC LIMIT 1");
        if (r.isEmpty()) {
            return null;
        }
        Map<String, Object> b = r.get(0);
        Object at = b.get("synced_at");
        LocalDateTime synced = at instanceof Timestamp ts ? ts.toLocalDateTime() : at instanceof LocalDateTime l ? l : null;
        return new Snapshot.Batch(lng(b.get("id")), Rows.str(b.get("batch_id")), Rows.str(b.get("dt")), synced,
                Rows.str(b.get("export_mode")));
    }

    /** 表不存在（回流前）按空表处理；连不上库等其他错误照常抛出，保留旧快照。 */
    private List<Map<String, Object>> rows(String sql) {
        try {
            return jdbc.queryForList(sql);
        } catch (BadSqlGrammarException e) {
            log.warn("载入索引时跳过：{}", e.getMostSpecificCause().getMessage());
            return List.of();
        }
    }

    private static double d(Object v) {
        return v instanceof Number n ? n.doubleValue() : 0;
    }

    private static long lng(Object v) {
        return v instanceof Number n ? n.longValue() : 0;
    }
}
