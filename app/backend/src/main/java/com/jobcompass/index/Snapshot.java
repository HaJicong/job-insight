package com.jobcompass.index;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 内存索引的一次不可变快照（整体替换，读方无锁）。 */
public final class Snapshot {
    /** ads_job_skill_index 一行：lv = 技能 → 1（必备）/ 0.5（加分）。 */
    public record Job(String jobId, String title, String company, String category, String city, String province,
                      String tier, int eduRank, String educationLevel, Integer expMin, boolean fresh,
                      Long salaryMin, Long salaryMax, Long salaryAvg, String postedDate,
                      Map<String, Double> lv, double lvTotal) {
    }

    /** ads_category_skill_profile 一行。 */
    public record GroupSkill(String skillId, String skillName, String l1, long nGroup, double pen, double reqRatio,
                             Double prem, double weight, int rankNo) {
    }

    /** ads_skill_market_profile 一行（S1 技能卡用）。 */
    public record Market(String skillId, double pen, double reqRatio, Double prem, Double salaryMedianWith, long jobCnt,
                         List<Map<String, Object>> topCooccur) {
    }

    public record Batch(long maxRowId, String batchId, String dt, LocalDateTime syncedAt, String exportMode) {
    }

    /** dim_city 一行（供 S5 实体槽位抽取与地域识别）。 */
    public record CityMeta(String city, String province, String region, String cityTier) {
    }

    /** ads_skill_community 一行（Louvain 社区聚类节点，供黄金技术栈推荐）。 */
    public record CommunityNode(String scopeCategory, String skillId, String skillName, int communityId,
                                String communityLabel, int degree, double weightedDegree, double betweenness) {
    }

    /**
     * ads_skill_cooccur 有向视图边：
     * 对于 source -> peer，conf = P(peer | source)（如 a->b 取 conf_ab），
     * reverseConf = P(source | peer)（如 a->b 取 conf_ba）。
     */
    public record CooccurEdge(String peerId, String peerName, long pairCnt, double support,
                              double conf, double reverseConf, double lift) {
        public CooccurEdge(String peerId, String peerName, long pairCnt, double support, double conf, double lift) {
            this(peerId, peerName, pairCnt, support, conf, conf, lift);
        }
    }

    public final boolean ok;
    public final LocalDateTime loadedAt;
    public final Batch batch;
    public final SkillDict dict;
    /** 规则抽取词表：norm_key → skill_id，按键长降序。 */
    public final List<Map.Entry<String, String>> terms;
    /** skill_b → 前置技能 skill_a 列表（prerequisite）。 */
    public final Map<String, List<String>> prereqs;
    public final Map<String, Market> market;
    /** "类别|地区档" → 按 weight 降序的群体技能画像。 */
    public final Map<String, List<GroupSkill>> groups;
    public final List<Job> jobs;
    public final Map<String, Job> jobById;
    public final Map<String, List<Job>> jobsBySkill;
    /** "城市|类别" → 升序的有效月薪（岗位详情与匹配的薪资分位）。 */
    public final Map<String, long[]> salaries;
    public final Map<String, String> categoryCn;
    public final Map<String, Integer> eduRank;
    /** dim_city 按城市名长度降序，便于自然语言最长匹配。 */
    public final List<CityMeta> cities;
    public final Map<String, CityMeta> cityByName;
    public final Map<String, Boolean> categoryIsTech;
    /** scope_category -> Louvain 社区节点列表。 */
    public final Map<String, List<CommunityNode>> communitiesByScope;
    /** scope_category -> (skillId -> 按 lift 降序的对称共现边列表)。 */
    public final Map<String, Map<String, List<CooccurEdge>>> cooccurByScope;

    public Snapshot(boolean ok, LocalDateTime loadedAt, Batch batch, SkillDict dict, List<Map.Entry<String, String>> terms,
                    Map<String, List<String>> prereqs, Map<String, Market> market, Map<String, List<GroupSkill>> groups,
                    List<Job> jobs, Map<String, Job> jobById, Map<String, List<Job>> jobsBySkill,
                    Map<String, long[]> salaries, Map<String, String> categoryCn, Map<String, Integer> eduRank) {
        this(ok, loadedAt, batch, dict, terms, prereqs, market, groups, jobs, jobById, jobsBySkill, salaries, categoryCn,
                eduRank, List.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    public Snapshot(boolean ok, LocalDateTime loadedAt, Batch batch, SkillDict dict, List<Map.Entry<String, String>> terms,
                    Map<String, List<String>> prereqs, Map<String, Market> market, Map<String, List<GroupSkill>> groups,
                    List<Job> jobs, Map<String, Job> jobById, Map<String, List<Job>> jobsBySkill,
                    Map<String, long[]> salaries, Map<String, String> categoryCn, Map<String, Integer> eduRank,
                    List<CityMeta> cities, Map<String, CityMeta> cityByName, Map<String, Boolean> categoryIsTech,
                    Map<String, List<CommunityNode>> communitiesByScope,
                    Map<String, Map<String, List<CooccurEdge>>> cooccurByScope) {
        this.ok = ok;
        this.loadedAt = loadedAt;
        this.batch = batch;
        this.dict = dict;
        this.terms = freezeList(terms);
        this.prereqs = freezeMapOfLists(prereqs);
        this.market = freezeMap(market);
        this.groups = freezeMapOfLists(groups);
        this.jobs = freezeList(jobs);
        this.jobById = freezeMap(jobById);
        this.jobsBySkill = freezeMapOfLists(jobsBySkill);
        this.salaries = freezeMap(salaries);
        this.categoryCn = freezeMap(categoryCn);
        this.eduRank = freezeMap(eduRank);
        this.cities = freezeList(cities);
        this.cityByName = freezeMap(cityByName);
        this.categoryIsTech = freezeMap(categoryIsTech);
        this.communitiesByScope = freezeMapOfLists(communitiesByScope);
        this.cooccurByScope = freezeCooccur(cooccurByScope);
    }

    private static <T> List<T> freezeList(List<T> src) {
        if (src == null || src.isEmpty()) {
            return List.of();
        }
        return Collections.unmodifiableList(new ArrayList<>(src));
    }

    private static <K, V> Map<K, V> freezeMap(Map<K, V> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        return Collections.unmodifiableMap(new LinkedHashMap<>(src));
    }

    private static <K, T> Map<K, List<T>> freezeMapOfLists(Map<K, List<T>> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<K, List<T>> copy = new LinkedHashMap<>(src.size());
        src.forEach((k, v) -> copy.put(k, freezeList(v)));
        return Collections.unmodifiableMap(copy);
    }

    private static Map<String, Map<String, List<CooccurEdge>>> freezeCooccur(
            Map<String, Map<String, List<CooccurEdge>>> src) {
        if (src == null || src.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Map<String, List<CooccurEdge>>> copy = new LinkedHashMap<>(src.size());
        src.forEach((scope, adj) -> copy.put(scope, freezeMapOfLists(adj)));
        return Collections.unmodifiableMap(copy);
    }

    public static Snapshot empty() {
        return new Snapshot(false, null, null, new SkillDict(List.of(), List.of(), Set.of()), List.of(), Map.of(), Map.of(),
                Map.of(), List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    /** demo / json / datax / empty。 */
    public String dataMode() {
        return batch == null || batch.exportMode() == null ? "empty" : batch.exportMode();
    }

    public boolean demo() {
        return "demo".equals(dataMode());
    }

    public String batchKey() {
        if (batch == null) {
            return "";
        }
        String id = batch.batchId() == null ? "" : batch.batchId();
        String synced = batch.syncedAt() == null ? "" : batch.syncedAt().toString();
        return id + "|" + batch.maxRowId() + "|" + synced;
    }

    public boolean isTechCategory(String code) {
        return Boolean.TRUE.equals(categoryIsTech.get(code));
    }

    public List<CommunityNode> communities(String scope) {
        return communitiesByScope.getOrDefault(scope, Collections.emptyList());
    }

    public Map<String, List<CooccurEdge>> cooccurs(String scope) {
        return cooccurByScope.getOrDefault(scope, Collections.emptyMap());
    }

    public List<GroupSkill> group(String category, String scope) {
        return groups.getOrDefault(category + "|" + scope, Collections.emptyList());
    }

    /** value 在同城同类有效月薪中的分位（0–1，相等的按一半计）；样本不足 5 个返回 null。 */
    public double[] salaryPct(String city, String category, Long value) {
        long[] arr = salaries.get(city + "|" + category);
        if (value == null || arr == null || arr.length < 5) {
            return null;
        }
        int lo = lower(arr, value);
        int hi = lower(arr, value + 1);
        return new double[]{(lo + (hi - lo) / 2.0) / arr.length, arr.length};
    }

    private static int lower(long[] arr, long v) {
        int i = Arrays.binarySearch(arr, v);
        if (i < 0) {
            return -i - 1;
        }
        while (i > 0 && arr[i - 1] == v) {
            i--;
        }
        return i;
    }
}
