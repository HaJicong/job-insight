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
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 岗位检索、详情（证据区间）与 S4 岗位匹配。 */
@Service
public class JobService {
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
        int page = Math.max(1, q.page() == null ? 1 : q.page());
        int size = Math.min(50, Math.max(1, q.size() == null ? 20 : q.size()));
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
            p.put("skillId", q.skillId());
        }
        if (Boolean.TRUE.equals(q.fresh())) {
            where.append(" AND d.is_fresh_friendly = 1");
        }
        Long total = named.queryForObject("SELECT COUNT(*) FROM ji_ads.srv_job_detail d" + where, p, Long.class);
        p.put("lim", size);
        p.put("off", (page - 1) * size);
        List<Map<String, Object>> rows = named.queryForList("SELECT " + BRIEF_COLS + " FROM ji_ads.srv_job_detail d" + where
                + " ORDER BY d.posted_date IS NULL, d.posted_date DESC, d.job_id LIMIT :lim OFFSET :off", p);
        return new PageResult<>(briefs(rows), total == null ? 0 : total, page, size);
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
                             Double theta, Integer page, Integer size) {
    }

    public record ProfileSkill(String skillId, String level) {
    }

    /** S4：岗位匹配度 = Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5），在内存索引上计算后分页。 */
    public PageResult<Map<String, Object>> match(long userId, MatchQuery q) {
        int page = Math.max(1, q.page() == null ? 1 : q.page());
        int size = Math.min(50, Math.max(1, q.size() == null ? 20 : q.size()));
        double theta = q.theta() == null ? 0.6 : q.theta();
        if (theta <= 0 || theta > 1) {
            throw ApiException.bad("theta 须在 (0, 1]");
        }
        Snapshot snap = index.get();
        java.util.Set<String> mine = new java.util.HashSet<>();
        if (q.skills() != null) {
            q.skills().forEach(s -> mine.add(s.skillId()));
        } else {
            mine.addAll(jdbc.queryForList("SELECT skill_id FROM student_skill_profile WHERE user_id = ?", String.class, userId));
        }
        List<String> edu = jdbc.queryForList("SELECT education_level FROM student_target WHERE user_id = ?", String.class, userId);
        int myRank = edu.isEmpty() ? 99 : snap.eduRank.getOrDefault(edu.get(0), 99);

        record Scored(Snapshot.Job job, double score) {
        }
        List<Scored> scored = new ArrayList<>();
        for (Snapshot.Job j : snap.jobs) {
            if ((notBlank(q.category()) && !q.category().equals(j.category())) || (notBlank(q.city()) && !q.city().equals(j.city()))
                    || (notBlank(q.tier()) && !q.tier().equals(j.tier())) || (Boolean.TRUE.equals(q.freshOnly()) && !j.fresh())
                    || j.lvTotal() <= 0) {
                continue;
            }
            double s = score(j, mine);
            if (s > 0) {
                scored.add(new Scored(j, s));
            }
        }
        scored.sort(Comparator.comparingDouble((Scored s) -> -s.score())
                .thenComparing(s -> s.job().salaryAvg() == null ? 0L : -s.job().salaryAvg())
                .thenComparing(s -> s.job().jobId()));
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
            boolean eduOk = j.eduRank() <= myRank;
            m.put("matchScore", Rows.round(s.score(), 4));
            m.put("have", have);
            m.put("missing", missing);
            double[] pct = snap.salaryPct(j.city(), j.category(), j.salaryAvg());
            m.put("salaryPct", pct == null ? null : Rows.round(pct[0], 4));
            m.put("eduOk", eduOk);
            m.put("expWarn", j.expMin() != null && j.expMin() > 1);
            m.put("eligible", eduOk && s.score() >= theta);
            items.add(m);
        }
        return new PageResult<>(items, scored.size(), page, size);
    }

    static double score(Snapshot.Job j, java.util.Set<String> mine) {
        if (j.lvTotal() <= 0) {
            return 0;
        }
        double have = 0;
        for (Map.Entry<String, Double> e : j.lv().entrySet()) {
            if (mine.contains(e.getKey())) {
                have += e.getValue();
            }
        }
        return have / j.lvTotal();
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
