package com.jobcompass.index;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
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

    public Snapshot(boolean ok, LocalDateTime loadedAt, Batch batch, SkillDict dict, List<Map.Entry<String, String>> terms,
                    Map<String, List<String>> prereqs, Map<String, Market> market, Map<String, List<GroupSkill>> groups,
                    List<Job> jobs, Map<String, Job> jobById, Map<String, List<Job>> jobsBySkill,
                    Map<String, long[]> salaries, Map<String, String> categoryCn, Map<String, Integer> eduRank) {
        this.ok = ok;
        this.loadedAt = loadedAt;
        this.batch = batch;
        this.dict = dict;
        this.terms = terms;
        this.prereqs = prereqs;
        this.market = market;
        this.groups = groups;
        this.jobs = jobs;
        this.jobById = jobById;
        this.jobsBySkill = jobsBySkill;
        this.salaries = salaries;
        this.categoryCn = categoryCn;
        this.eduRank = eduRank;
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
