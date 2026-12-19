package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.PageResult;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 岗位检索、详情（证据区间）、S4 岗位匹配与多岗位横向对比。 */
@Service
public class JobService {
    private static final int MAX_PAGE = 2000;
    private static final int HOURS_PER_COST = 15;
    private static final int MAX_PROJECTED_SKILLS = 3;
    private static final Set<String> MATCH_SORTS = Set.of("match", "salary", "salaryPct", "recent");
    private static final String BRIEF_COLS = "d.job_id, d.job_title, d.company_name, d.city, d.city_tier, d.job_category, d.category_cn, "
            + "d.education_level, d.exp_bucket, d.salary_text, d.salary_min, d.salary_max, d.salary_avg, d.has_salary, "
            + "d.is_fresh_friendly, d.is_ai_related, d.posted_date";

    private final IndexService index;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public JobService(IndexService index, JdbcTemplate jdbc, NamedParameterJdbcTemplate named) {
        this.index = index;
        this.jdbc = jdbc;
        this.named = named;
    }

    public record SearchQuery(String keyword, String category, String city, String tier, String education, String skillId,
                              String industry, String exp, String companySize, Boolean fresh, Integer page, Integer size) {
    }

    public PageResult<Map<String, Object>> search(SearchQuery q) {
        if (q == null) {
            q = new SearchQuery(null, null, null, null, null, null, null, null, null, null, null, null);
        }
        if (notBlank(q.keyword()) && q.keyword().strip().length() > 100) {
            throw ApiException.bad("搜索关键词不超过 100 字");
        }
        int page = Math.min(MAX_PAGE, Math.max(1, q.page() == null ? 1 : q.page()));
        int size = Math.min(50, Math.max(1, q.size() == null ? 20 : q.size()));
        if (notBlank(q.skillId()) && !notBlank(q.keyword()) && !notBlank(q.industry())
                && !notBlank(q.exp()) && !notBlank(q.companySize())) {
            Snapshot snap = index == null ? null : index.get();
            if (snap != null && snap.ok && !snap.jobs.isEmpty() && !snap.jobsBySkill.isEmpty()) {
                List<Snapshot.Job> pool = snap.jobsBySkill.getOrDefault(q.skillId().strip(), List.of());
                String cat = notBlank(q.category()) ? q.category().strip() : null;
                String city = notBlank(q.city()) ? q.city().strip() : null;
                String tier = notBlank(q.tier()) ? q.tier().strip() : null;
                String edu = notBlank(q.education()) ? q.education().strip() : null;
                boolean freshOnly = Boolean.TRUE.equals(q.fresh());
                List<Snapshot.Job> filtered = new ArrayList<>();
                for (Snapshot.Job j : pool) {
                    if ((cat != null && !cat.equals(j.category()))
                            || (city != null && !city.equals(j.city()))
                            || (tier != null && !tier.equals(j.tier()))
                            || (edu != null && !edu.equals(j.educationLevel()))
                            || (freshOnly && !j.fresh())) {
                        continue;
                    }
                    filtered.add(j);
                }
                filtered.sort(Comparator.comparingInt((Snapshot.Job j) -> j.postedDate() == null ? 1 : 0)
                        .thenComparing(Snapshot.Job::postedDate, Comparator.nullsLast(Comparator.<String>reverseOrder()))
                        .thenComparing(Snapshot.Job::jobId, Comparator.nullsLast(Comparator.<String>naturalOrder())));
                int total = filtered.size();
                int from = Math.min(total, (page - 1) * size);
                int to = Math.min(total, from + size);
                if (from >= to) {
                    return new PageResult<>(List.of(), total, page, size);
                }
                List<String> pageIds = filtered.subList(from, to).stream().map(Snapshot.Job::jobId).toList();
                List<Map<String, Object>> pageBriefs = briefsByIds(pageIds);
                if (pageBriefs.size() == pageIds.size()) {
                    return new PageResult<>(pageBriefs, total, page, size);
                }
            }
        }
        StringBuilder where = new StringBuilder(" WHERE d.is_overseas = 0");   // 与分析口径一致：只含境内岗位
        Map<String, Object> p = new HashMap<>();
        if (notBlank(q.keyword())) {
            where.append(" AND (d.job_title LIKE :kw ESCAPE '!' OR d.company_name LIKE :kw ESCAPE '!')");
            p.put("kw", "%" + q.keyword().strip().replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%");
        }
        eq(where, p, "d.job_category", "category", q.category());
        eq(where, p, "d.city", "city", q.city());
        eq(where, p, "d.city_tier", "tier", q.tier());
        eq(where, p, "d.education_level", "education", q.education());
        eq(where, p, "d.industry_l1", "industry", q.industry());
        eq(where, p, "d.exp_bucket", "exp", q.exp());
        eq(where, p, "d.size_bucket", "companySize", q.companySize());
        if (notBlank(q.skillId())) {
            where.append(" AND EXISTS (SELECT 1 FROM ji_ads.srv_job_skill s WHERE s.job_id = d.job_id AND s.skill_id = :skillId AND s.is_effective = 1)");
            p.put("skillId", q.skillId().strip());
        }
        if (Boolean.TRUE.equals(q.fresh())) {
            where.append(" AND d.is_fresh_friendly = 1");
        }
        Long total = named.queryForObject("SELECT COUNT(*) FROM ji_ads.srv_job_detail d" + where, p, Long.class);
        long totalCnt = total == null ? 0L : total;
        int offset = (page - 1) * size;
        if (totalCnt <= 0 || offset >= totalCnt) {
            return new PageResult<>(List.of(), totalCnt, page, size);
        }
        p.put("lim", size);
        p.put("off", offset);
        List<Map<String, Object>> rows = named.queryForList("SELECT " + BRIEF_COLS + " FROM ji_ads.srv_job_detail d" + where
                + " ORDER BY d.posted_date IS NULL, d.posted_date DESC, d.job_id LIMIT :lim OFFSET :off", p);
        return new PageResult<>(briefs(rows), totalCnt, page, size);
    }

    /** 按 id 取 JobBrief，保持入参顺序。 */
    public List<Map<String, Object>> briefsByIds(List<String> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        Map<String, Map<String, Object>> byId = new HashMap<>();
        for (Map<String, Object> b : briefs(named.queryForList("SELECT " + BRIEF_COLS + " FROM ji_ads.srv_job_detail d WHERE d.job_id IN (:ids)",
                Map.of("ids", ids)))) {
            byId.put((String) b.get("jobId"), b);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        ids.forEach(id -> {
            if (byId.containsKey(id)) {
                out.add(byId.get(id));
            }
        });
        return out;
    }

    private List<Map<String, Object>> briefs(List<Map<String, Object>> rows) {
        Map<String, List<String>> names = new HashMap<>();
        if (!rows.isEmpty()) {
            named.queryForList("SELECT job_id, skill_name FROM ji_ads.srv_job_skill WHERE job_id IN (:ids) AND is_effective = 1 "
                                    + "ORDER BY job_id, level = 'required' DESC, skill_id",
                            Map.of("ids", rows.stream().map(r -> r.get("job_id")).toList()))
                    .forEach(r -> {
                        List<String> l = names.computeIfAbsent((String) r.get("job_id"), k -> new ArrayList<>());
                        if (l.size() < 6) {
                            l.add((String) r.get("skill_name"));
                        }
                    });
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            out.add(brief(r, names.getOrDefault((String) r.get("job_id"), List.of())));
        }
        return out;
    }

    private static Map<String, Object> brief(Map<String, Object> r, List<String> skillNames) {
        boolean sal = Rows.truthy(r.get("has_salary"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jobId", r.get("job_id"));
        m.put("jobTitle", r.get("job_title"));
        m.put("companyName", r.get("company_name"));
        m.put("city", r.get("city"));
        m.put("cityTier", r.get("city_tier"));
        m.put("jobCategory", r.get("job_category"));
        m.put("categoryCn", r.get("category_cn"));
        m.put("educationLevel", r.get("education_level"));
        m.put("expBucket", r.get("exp_bucket"));
        m.put("salaryText", r.get("salary_text"));
        m.put("salaryMin", sal ? r.get("salary_min") : null);
        m.put("salaryMax", sal ? r.get("salary_max") : null);
        m.put("salaryAvg", sal ? r.get("salary_avg") : null);
        m.put("isFreshFriendly", Rows.truthy(r.get("is_fresh_friendly")));
        m.put("isAiRelated", Rows.truthy(r.get("is_ai_related")));
        m.put("postedDate", r.get("posted_date"));
        m.put("skillNames", skillNames);
        return m;
    }

    public Map<String, Object> detail(String jobId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT " + BRIEF_COLS + ", d.job_url, d.company_size, d.industry_l1, d.district, "
                + "d.province, d.experience_text, d.responsibility_text, d.requirement_text, d.desc_cleaned, d.category_source "
                + "FROM ji_ads.srv_job_detail d WHERE d.job_id = ?", jobId);
        if (rows.isEmpty()) {
            throw ApiException.notFound("岗位不存在");
        }
        Map<String, Object> r = rows.get(0);
        Snapshot snap = index.get();
        List<Map<String, Object>> skillRows = jdbc.queryForList("SELECT skill_id, skill_name, skill_raw, skill_type, category_l1, level, "
                + "evidence, grounded, extract_method, model, prompt_version, alias_rule_id, review_status FROM ji_ads.srv_job_skill "
                + "WHERE job_id = ? ORDER BY level = 'required' DESC, is_effective DESC, skill_id", jobId);
        String desc = (String) r.get("desc_cleaned");
        NormKey.Mapped mapped = desc == null ? null : new NormKey.Mapped(desc);
        List<Map<String, Object>> skills = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Map<String, Object> s : skillRows) {
            SkillDict.Skill k = snap.dict.skill((String) s.get("skill_id"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skillId", s.get("skill_id"));
            m.put("skillName", s.get("skill_name"));
            m.put("skillRaw", s.get("skill_raw"));
            m.put("skillType", s.get("skill_type"));
            m.put("categoryL1", s.get("category_l1"));
            m.put("categoryL1Cn", k == null ? null : k.l1Cn());
            m.put("level", "preferred".equals(s.get("level")) ? "preferred" : "required");
            m.put("evidence", s.get("evidence"));
            m.put("grounded", Rows.truthy(s.get("grounded")));
            m.put("extractMethod", s.get("extract_method"));
            m.put("model", s.get("model"));
            m.put("promptVersion", s.get("prompt_version"));
            m.put("aliasRuleId", s.get("alias_rule_id"));
            m.put("reviewStatus", s.get("review_status"));
            int[] span = mapped == null ? null : mapped.find((String) s.get("evidence"), 0);
            m.put("spans", span == null ? List.of() : List.of(List.of(span[0], span[1])));
            skills.add(m);
            if (names.size() < 6 && Rows.truthy(s.get("grounded")) && !"rejected".equals(s.get("review_status"))) {
                names.add((String) s.get("skill_name"));
            }
        }
        Map<String, Object> m = brief(r, names);
        m.put("jobUrl", r.get("job_url"));
        m.put("companySize", r.get("company_size"));
        m.put("industryL1", r.get("industry_l1"));
        m.put("district", r.get("district"));
        m.put("province", r.get("province"));
        m.put("experienceText", r.get("experience_text"));
        m.put("responsibilityText", r.get("responsibility_text"));
        m.put("requirementText", r.get("requirement_text"));
        m.put("descCleaned", desc);
        m.put("categorySource", r.get("category_source"));
        m.put("skills", skills);
        double[] pct = snap.salaryPct((String) r.get("city"), (String) r.get("job_category"), (Long) m.get("salaryAvg"));
        if (pct != null) {
            String cn = snap.categoryCn.getOrDefault((String) r.get("job_category"), (String) r.get("category_cn"));
            m.put("salaryPosition", Map.of("pct", Rows.round(pct[0], 4), "groupLabel", r.get("city") + "·" + cn, "n", (int) pct[1]));
        } else {
            m.put("salaryPosition", null);
        }
        return m;
    }

    public record MatchQuery(List<ProfileSkill> skills, String category, String city, String tier, Boolean freshOnly,
                             Double theta, Integer page, Integer size,
                             Boolean eligibleOnly, Boolean eduOkOnly, Boolean hideExpWarn,
                             Long minSalary, String keyword, String sort) {
        public MatchQuery(List<ProfileSkill> skills, String category, String city, String tier, Boolean freshOnly,
                          Double theta, Integer page, Integer size) {
            this(skills, category, city, tier, freshOnly, theta, page, size, null, null, null, null, null, null);
        }
    }

    public record ProfileSkill(String skillId, String level) {
    }

    /** S4：岗位匹配度 = Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5），在内存索引上计算后分页。 */
    public PageResult<Map<String, Object>> match(long userId, MatchQuery q) {
        if (q == null) {
            throw ApiException.bad("参数错误");
        }
        int page = Math.min(MAX_PAGE, Math.max(1, q.page() == null ? 1 : q.page()));
        int size = Math.min(50, Math.max(1, q.size() == null ? 20 : q.size()));
        double theta = q.theta() == null ? 0.6 : q.theta();
        if (Double.isNaN(theta) || Double.isInfinite(theta) || theta < 0.01 || theta > 1.0) {
            throw ApiException.bad("theta 须在 [0.01, 1]");
        }
        String kwLow = null;
        if (notBlank(q.keyword())) {
            String kw = q.keyword().strip();
            if (kw.length() > 100) {
                throw ApiException.bad("搜索关键词不超过 100 字");
            }
            kwLow = kw.toLowerCase(Locale.ROOT);
        }
        Long minSal = q.minSalary();
        if (minSal != null && minSal < 0) {
            throw ApiException.bad("期望月薪不能为负数");
        }
        String sortMode = notBlank(q.sort()) ? q.sort().strip() : "match";
        if (!MATCH_SORTS.contains(sortMode)) {
            throw ApiException.bad("sort 只能是 match / salary / salaryPct / recent");
        }
        Set<String> mine = new HashSet<>();
        if (q.skills() != null) {
            for (ProfileSkill s : q.skills()) {
                if (s != null && notBlank(s.skillId())) {
                    mine.add(s.skillId().strip());
                }
            }
        } else {
            mine.addAll(jdbc.queryForList("SELECT skill_id FROM student_skill_profile WHERE user_id = ?", String.class, userId));
        }
        if (mine.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, size);
        }
        Snapshot snap = index.get();
        List<String> edu = jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, userId);
        int defaultRank = snap.eduRank.getOrDefault("本科", 2);
        int myRank = edu.isEmpty() || !notBlank(edu.get(0)) ? defaultRank : snap.eduRank.getOrDefault(edu.get(0), defaultRank);

        Iterable<Snapshot.Job> candidates;
        if (!snap.jobsBySkill.isEmpty()) {
            Set<Snapshot.Job> union = Collections.newSetFromMap(new IdentityHashMap<>());
            for (String sid : mine) {
                union.addAll(snap.jobsBySkill.getOrDefault(sid, List.of()));
            }
            candidates = union;
        } else {
            candidates = snap.jobs;
        }

        String cat = notBlank(q.category()) ? q.category().strip() : null;
        String city = notBlank(q.city()) ? q.city().strip() : null;
        String tier = notBlank(q.tier()) ? q.tier().strip() : null;
        boolean freshOnly = Boolean.TRUE.equals(q.freshOnly());
        boolean eligibleOnly = Boolean.TRUE.equals(q.eligibleOnly());
        boolean eduOkOnly = Boolean.TRUE.equals(q.eduOkOnly());
        boolean hideExpWarn = Boolean.TRUE.equals(q.hideExpWarn());

        record Scored(Snapshot.Job job, double score, boolean eduOk, boolean expWarn, boolean eligible, Double salPct) {
        }
        List<Scored> scored = new ArrayList<>();
        for (Snapshot.Job j : candidates) {
            if ((cat != null && !cat.equals(j.category()))
                    || (city != null && !city.equals(j.city()))
                    || (tier != null && !tier.equals(j.tier()))
                    || (freshOnly && !j.fresh())
                    || j.lvTotal() <= 0) {
                continue;
            }
            boolean eduOk = j.eduRank() <= myRank;
            if (eduOkOnly && !eduOk) {
                continue;
            }
            boolean expWarn = j.expMin() != null && j.expMin() > 1;
            if (hideExpWarn && expWarn) {
                continue;
            }
            if (minSal != null && (j.salaryAvg() == null || j.salaryAvg() < minSal)) {
                continue;
            }
            if (kwLow != null && !containsIgnoreCase(j.title(), kwLow) && !containsIgnoreCase(j.company(), kwLow)) {
                continue;
            }
            double s = score(j, mine);
            if (s <= 0) {
                continue;
            }
            boolean eligible = eduOk && s >= theta - 1e-9;
            if (eligibleOnly && !eligible) {
                continue;
            }
            double[] pct = snap.salaryPct(j.city(), j.category(), j.salaryAvg());
            Double salPct = pct == null ? null : Rows.round(pct[0], 4);
            scored.add(new Scored(j, s, eduOk, expWarn, eligible, salPct));
        }
        Comparator<Scored> order = switch (sortMode) {
            case "salary" -> Comparator.comparingInt((Scored s) -> s.job().salaryAvg() == null ? 1 : 0)
                    .thenComparingLong(s -> s.job().salaryAvg() == null ? 0L : -s.job().salaryAvg())
                    .thenComparingDouble(s -> -s.score())
                    .thenComparing(s -> s.job().jobId(), Comparator.nullsLast(Comparator.<String>naturalOrder()));
            case "salaryPct" -> Comparator.comparingInt((Scored s) -> s.salPct() == null ? 1 : 0)
                    .thenComparingDouble(s -> s.salPct() == null ? 0.0 : -s.salPct())
                    .thenComparingDouble(s -> -s.score())
                    .thenComparing(s -> s.job().jobId(), Comparator.nullsLast(Comparator.<String>naturalOrder()));
            case "recent" -> Comparator.comparingInt((Scored s) -> !notBlank(s.job().postedDate()) ? 1 : 0)
                    .thenComparing(s -> notBlank(s.job().postedDate()) ? s.job().postedDate() : "", Comparator.<String>reverseOrder())
                    .thenComparingDouble(s -> -s.score())
                    .thenComparing(s -> s.job().jobId(), Comparator.nullsLast(Comparator.<String>naturalOrder()));
            default -> Comparator.comparingDouble((Scored s) -> -s.score())
                    .thenComparingLong(s -> s.job().salaryAvg() == null ? 0L : -s.job().salaryAvg())
                    .thenComparing(s -> s.job().jobId(), Comparator.nullsLast(Comparator.<String>naturalOrder()));
        };
        scored.sort(order);
        int from = Math.min(scored.size(), (page - 1) * size);
        List<Scored> slice = scored.subList(from, Math.min(scored.size(), from + size));
        List<Map<String, Object>> briefs = briefsByIds(slice.stream().map(s -> s.job().jobId()).toList());
        Map<String, Map<String, Object>> byId = new HashMap<>();
        briefs.forEach(b -> byId.put((String) b.get("jobId"), b));
        List<Map<String, Object>> items = new ArrayList<>();
        for (Scored s : slice) {
            Snapshot.Job j = s.job();
            Map<String, Object> m = new LinkedHashMap<>(byId.getOrDefault(j.jobId(), Map.of("jobId", j.jobId(), "jobTitle", j.title())));
            List<String> have = new ArrayList<>();
            List<Map<String, Object>> missing = new ArrayList<>();
            j.lv().forEach((sid, lv) -> {
                SkillDict.Skill k = snap.dict.skill(sid);
                String name = k == null ? sid : k.name();
                if (mine.contains(sid)) {
                    have.add(name);
                } else {
                    missing.add(new LinkedHashMap<>(Map.of("skillId", sid, "skillName", name, "required", lv >= 1.0)));
                }
            });
            missing.sort(Comparator.comparing((Map<String, Object> x) -> !(Boolean) x.get("required")));
            m.put("matchScore", Rows.round(s.score(), 4));
            m.put("have", have);
            m.put("missing", missing);
            m.put("salaryPct", s.salPct());
            m.put("eduOk", s.eduOk());
            m.put("expWarn", s.expWarn());
            m.put("eligible", s.eligible());
            items.add(m);
        }
        return new PageResult<>(items, scored.size(), page, size);
    }

    private static boolean containsIgnoreCase(String text, String kwLow) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(kwLow);
    }

    /** 多岗位横向对比（2–4 个不同岗位）：技能矩阵、共同缺失技能交集与补齐后匹配度预测。 */
    public Map<String, Object> compare(long userId, List<String> jobIds, Double thetaReq) {
        if (jobIds != null && jobIds.size() > 20) {
            throw ApiException.bad("单次最多传入 20 个岗位 ID");
        }
        List<String> ids = new ArrayList<>();
        if (jobIds != null) {
            Set<String> seen = new LinkedHashSet<>();
            for (String raw : jobIds) {
                if (notBlank(raw)) {
                    String id = raw.strip();
                    if (id.length() > 191) {
                        throw ApiException.bad("岗位 ID 长度超限");
                    }
                    if (seen.add(id)) {
                        ids.add(id);
                    }
                }
            }
        }
        if (ids.size() < 2 || ids.size() > 4) {
            throw ApiException.bad("请选择 2–4 个不同岗位进行对比");
        }
        double theta = thetaReq == null ? 0.6 : thetaReq;
        if (Double.isNaN(theta) || Double.isInfinite(theta) || theta < 0.01 || theta > 1.0) {
            throw ApiException.bad("theta 须在 [0.01, 1]");
        }

        Snapshot snap = index.get();
        Map<String, String> userLevels = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", userId)) {
            String sid = Rows.str(r.get("skill_id"));
            if (notBlank(sid)) {
                String lv = Rows.str(r.get("level"));
                userLevels.put(sid, notBlank(lv) ? lv : "proficient");
            }
        }
        Set<String> mine = userLevels.keySet();

        List<String> edu = jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, userId);
        int defaultRank = snap.eduRank.getOrDefault("本科", 2);
        int myRank = edu.isEmpty() || !notBlank(edu.get(0)) ? defaultRank : snap.eduRank.getOrDefault(edu.get(0), defaultRank);

        List<Map<String, Object>> detailRows = named.queryForList(
                "SELECT d.job_id, d.job_title, d.company_name, d.company_size, d.industry_l1, d.city, d.city_tier, d.district, "
                        + "d.job_category, d.category_cn, d.education_level, d.edu_rank, d.experience_text, d.experience_min, "
                        + "d.salary_text, d.salary_min, d.salary_max, d.salary_avg, d.has_salary, d.is_fresh_friendly, "
                        + "d.is_ai_related, d.job_url FROM ji_ads.srv_job_detail d WHERE d.job_id IN (:ids)",
                Map.of("ids", ids));
        Map<String, Map<String, Object>> detailById = new HashMap<>();
        for (Map<String, Object> r : detailRows) {
            detailById.put(Rows.str(r.get("job_id")), r);
        }
        List<String> missingIds = ids.stream().filter(id -> !detailById.containsKey(id)).toList();
        if (!missingIds.isEmpty()) {
            throw ApiException.notFound("岗位不存在：" + String.join("、", missingIds));
        }

        List<String> fallbackIds = ids.stream().filter(id -> !snap.jobById.containsKey(id)).toList();
        Map<String, Map<String, Double>> fallbackLv = new HashMap<>();
        Map<String, String> fallbackSkillNames = new HashMap<>();
        Map<String, String> fallbackSkillL1 = new HashMap<>();
        if (!fallbackIds.isEmpty()) {
            for (Map<String, Object> s : named.queryForList(
                    "SELECT job_id, skill_id, skill_name, category_l1, level FROM ji_ads.srv_job_skill "
                            + "WHERE job_id IN (:ids) AND is_effective = 1 ORDER BY job_id, level = 'required' DESC, skill_id",
                    Map.of("ids", fallbackIds))) {
                String jid = Rows.str(s.get("job_id"));
                String sid = Rows.str(s.get("skill_id"));
                if (!notBlank(jid) || !notBlank(sid)) {
                    continue;
                }
                double w = "preferred".equals(Rows.str(s.get("level"))) ? 0.5 : 1.0;
                fallbackLv.computeIfAbsent(jid, k -> new LinkedHashMap<>()).merge(sid, w, Math::max);
                String sn = Rows.str(s.get("skill_name"));
                if (notBlank(sn)) {
                    fallbackSkillNames.putIfAbsent(sid, sn);
                }
                String sl1 = Rows.str(s.get("category_l1"));
                if (notBlank(sl1)) {
                    fallbackSkillL1.putIfAbsent(sid, sl1);
                }
            }
        }

        List<Map<String, Double>> jobLvs = new ArrayList<>(ids.size());
        double[] jobLvTotals = new double[ids.size()];
        double[] beforeScores = new double[ids.size()];
        boolean[] eduOks = new boolean[ids.size()];
        List<Map<String, Object>> jobItems = new ArrayList<>(ids.size());
        Set<String> allSkillIds = new LinkedHashSet<>();

        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            Map<String, Object> r = detailById.get(id);
            Snapshot.Job sj = snap.jobById.get(id);
            Map<String, Double> lv = sj != null ? sj.lv() : fallbackLv.getOrDefault(id, Map.of());
            double lvTotal = sj != null ? sj.lvTotal() : lv.values().stream().mapToDouble(Double::doubleValue).sum();
            jobLvs.add(lv);
            jobLvTotals[i] = lvTotal;
            allSkillIds.addAll(lv.keySet());

            double sc = score(lv, lvTotal, mine);
            beforeScores[i] = sc;

            int jobEduRank;
            if (sj != null) {
                jobEduRank = sj.eduRank();
            } else if (r.get("edu_rank") instanceof Number n) {
                jobEduRank = n.intValue();
            } else {
                String eduLv = Rows.str(r.get("education_level"));
                jobEduRank = eduLv == null ? 0 : snap.eduRank.getOrDefault(eduLv, 0);
            }
            boolean eduOk = jobEduRank <= myRank;
            eduOks[i] = eduOk;
            boolean eligible = eduOk && sc > 0 && sc >= theta - 1e-9;

            Integer expMin = sj != null ? sj.expMin() : (r.get("experience_min") instanceof Number n ? n.intValue() : null);
            boolean expWarn = expMin != null && expMin > 1;

            boolean hasSal = Rows.truthy(r.get("has_salary"));
            Long salMin = hasSal ? Rows.lng(r.get("salary_min")) : null;
            Long salMax = hasSal ? Rows.lng(r.get("salary_max")) : null;
            Long salAvg = hasSal ? Rows.lng(r.get("salary_avg")) : null;
            String city = Rows.str(r.get("city"));
            String jobCat = Rows.str(r.get("job_category"));
            String catCn = Rows.str(r.get("category_cn"));
            if (!notBlank(catCn) && jobCat != null) {
                catCn = snap.categoryCn.get(jobCat);
            }
            double[] pct = snap.salaryPct(city, jobCat, salAvg);
            Double salaryPct = pct == null ? null : Rows.round(pct[0], 4);

            List<String> have = new ArrayList<>();
            List<Map<String, Object>> missing = new ArrayList<>();
            int missingReqCnt = 0;
            int missingPrefCnt = 0;
            List<Map.Entry<String, Double>> entries = new ArrayList<>(lv.entrySet());
            entries.sort(Comparator.comparing((Map.Entry<String, Double> e) -> e.getValue() < 1.0)
                    .thenComparing(Map.Entry::getKey));
            for (Map.Entry<String, Double> e : entries) {
                String sid = e.getKey();
                boolean required = e.getValue() >= 1.0;
                SkillDict.Skill k = snap.dict.skill(sid);
                String sName = k != null ? k.name() : fallbackSkillNames.getOrDefault(sid, sid);
                String sL1 = k != null ? k.l1() : fallbackSkillL1.get(sid);
                if (mine.contains(sid)) {
                    have.add(sName);
                } else {
                    if (required) {
                        missingReqCnt++;
                    } else {
                        missingPrefCnt++;
                    }
                    Map<String, Object> ms = new LinkedHashMap<>();
                    ms.put("skillId", sid);
                    ms.put("skillName", sName);
                    ms.put("categoryL1", sL1);
                    ms.put("required", required);
                    missing.add(ms);
                }
            }

            Map<String, Object> jm = new LinkedHashMap<>();
            jm.put("jobId", id);
            jm.put("jobTitle", r.get("job_title"));
            jm.put("companyName", r.get("company_name"));
            jm.put("companySize", r.get("company_size"));
            jm.put("industryL1", r.get("industry_l1"));
            jm.put("city", city);
            jm.put("cityTier", r.get("city_tier"));
            jm.put("district", r.get("district"));
            jm.put("jobCategory", jobCat);
            jm.put("categoryCn", catCn);
            jm.put("educationLevel", r.get("education_level"));
            jm.put("experienceText", r.get("experience_text"));
            jm.put("expWarn", expWarn);
            jm.put("salaryText", r.get("salary_text"));
            jm.put("salaryMin", salMin);
            jm.put("salaryMax", salMax);
            jm.put("salaryAvg", salAvg);
            jm.put("salaryPct", salaryPct);
            jm.put("isFreshFriendly", Rows.truthy(r.get("is_fresh_friendly")));
            jm.put("isAiRelated", Rows.truthy(r.get("is_ai_related")));
            jm.put("jobUrl", r.get("job_url"));
            jm.put("matchScore", Rows.round(sc, 4));
            jm.put("eduOk", eduOk);
            jm.put("eligible", eligible);
            jm.put("haveCount", have.size());
            jm.put("missingRequiredCount", missingReqCnt);
            jm.put("missingPreferredCount", missingPrefCnt);
            jm.put("have", have);
            jm.put("missing", missing);
            jobItems.add(jm);
        }

        List<Map<String, Object>> skillMatrix = new ArrayList<>(allSkillIds.size());
        List<Map<String, Object>> sharedMissing = new ArrayList<>();
        for (String sid : allSkillIds) {
            SkillDict.Skill k = snap.dict.skill(sid);
            String sName = k != null ? k.name() : fallbackSkillNames.getOrDefault(sid, sid);
            String sL1 = k != null ? k.l1() : fallbackSkillL1.get(sid);
            String sL1Cn = l1Cn(snap, sL1, k);
            String userLevel = userLevels.get(sid);

            List<String> levels = new ArrayList<>(ids.size());
            List<Integer> jobIndices = new ArrayList<>();
            int jobCount = 0;
            int requiredCount = 0;
            for (int i = 0; i < ids.size(); i++) {
                Double w = jobLvs.get(i).get(sid);
                if (w == null) {
                    levels.add(null);
                } else {
                    jobCount++;
                    jobIndices.add(i);
                    if (w >= 1.0) {
                        requiredCount++;
                        levels.add("required");
                    } else {
                        levels.add("preferred");
                    }
                }
            }

            Map<String, Object> row = new LinkedHashMap<>();
            row.put("skillId", sid);
            row.put("skillName", sName);
            row.put("categoryL1", sL1);
            row.put("categoryL1Cn", sL1Cn);
            row.put("userLevel", userLevel);
            row.put("jobCount", jobCount);
            row.put("requiredCount", requiredCount);
            row.put("levels", levels);
            skillMatrix.add(row);

            if (userLevel == null && jobCount >= 2) {
                int learnCost = k == null ? 3 : Math.max(1, Math.min(5, k.learnCost()));
                int hours = learnCost * HOURS_PER_COST;
                Snapshot.Market mkt = snap.market.get(sid);
                double pen = mkt == null ? 0.0 : Rows.round(mkt.pen(), 4);
                Double prem = (mkt == null || mkt.prem() == null) ? null : Rows.round(mkt.prem(), 4);

                Map<String, Object> sm = new LinkedHashMap<>();
                sm.put("skillId", sid);
                sm.put("skillName", sName);
                sm.put("categoryL1", sL1);
                sm.put("categoryL1Cn", sL1Cn);
                sm.put("coveredJobs", jobCount);
                sm.put("requiredJobs", requiredCount);
                sm.put("jobIndices", jobIndices);
                sm.put("learnCost", learnCost);
                sm.put("hours", hours);
                sm.put("pen", pen);
                sm.put("prem", prem);
                sharedMissing.add(sm);
            }
        }

        skillMatrix.sort(Comparator
                .comparingInt((Map<String, Object> m) -> -(Integer) m.get("jobCount"))
                .thenComparingInt(m -> -(Integer) m.get("requiredCount"))
                .thenComparing(m -> (String) m.get("skillId")));

        sharedMissing.sort(Comparator
                .comparingInt((Map<String, Object> m) -> -(Integer) m.get("coveredJobs"))
                .thenComparingInt(m -> -(Integer) m.get("requiredJobs"))
                .thenComparingDouble(m -> -((Number) m.get("pen")).doubleValue())
                .thenComparing(m -> (String) m.get("skillId")));

        List<String> projectedSkillIds = sharedMissing.stream()
                .limit(MAX_PROJECTED_SKILLS)
                .map(m -> (String) m.get("skillId"))
                .toList();
        Set<String> projectedMine = new HashSet<>(mine);
        projectedMine.addAll(projectedSkillIds);

        List<Map<String, Object>> projectedScores = new ArrayList<>(ids.size());
        for (int i = 0; i < ids.size(); i++) {
            double before = beforeScores[i];
            double after = score(jobLvs.get(i), jobLvTotals[i], projectedMine);
            boolean eduOk = eduOks[i];
            Map<String, Object> ps = new LinkedHashMap<>();
            ps.put("jobId", ids.get(i));
            ps.put("beforeScore", Rows.round(before, 4));
            ps.put("afterScore", Rows.round(after, 4));
            ps.put("beforeEligible", eduOk && before > 0 && before >= theta - 1e-9);
            ps.put("afterEligible", eduOk && after > 0 && after >= theta - 1e-9);
            projectedScores.add(ps);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("theta", theta);
        out.put("hasProfile", !userLevels.isEmpty());
        out.put("jobs", jobItems);
        out.put("skillMatrix", skillMatrix);
        out.put("sharedMissing", sharedMissing);
        out.put("projectedSkillIds", projectedSkillIds);
        out.put("projectedScores", projectedScores);
        return out;
    }

    static double score(Snapshot.Job j, Set<String> mine) {
        return score(j.lv(), j.lvTotal(), mine);
    }

    static double score(Map<String, Double> lv, double lvTotal, Set<String> mine) {
        if (lvTotal <= 0 || lv == null || lv.isEmpty() || mine == null || mine.isEmpty()) {
            return 0;
        }
        double have = 0;
        for (Map.Entry<String, Double> e : lv.entrySet()) {
            if (mine.contains(e.getKey())) {
                have += e.getValue();
            }
        }
        return have / lvTotal;
    }

    private static String l1Cn(Snapshot snap, String l1, SkillDict.Skill k) {
        if (k != null && notBlank(k.l1Cn())) {
            return k.l1Cn();
        }
        if (l1 == null) {
            return null;
        }
        for (SkillDict.Skill s : snap.dict.skills.values()) {
            if (l1.equals(s.l1()) && notBlank(s.l1Cn())) {
                return s.l1Cn();
            }
        }
        return MarketService.L1_CN.getOrDefault(l1, l1);
    }

    private static void eq(StringBuilder where, Map<String, Object> p, String col, String name, String v) {
        if (notBlank(v)) {
            where.append(" AND ").append(col).append(" = :").append(name);
            p.put(name, v.strip());
        }
    }

    static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
