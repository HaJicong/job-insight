package com.jobcompass.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.service.JobService.ProfileSkill;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * S2 技能体检 / S3 学习路线 / 档案。计算口径见契约 §2.5（与 plan §2.4 一致）：
 * w = pen × (0.5 + 0.5·req) × (1 + clip(prem, 0, 0.5))（直接取 ads_category_skill_profile.weight）；目标技能集 T = 该群权重前 40；
 * 群匹配度 = Σ_{我有∩T} w·lv ÷ Σ_T w（familiar 按 0.5）；岗位匹配度 = Σ_{我有∩S_j} lv_j ÷ Σ_{S_j} lv_j（必备 1、加分 0.5）；
 * 可投 = 匹配度 ≥ θ 且学历达标的群内岗位数；unlock(s) = 加上 s 后的可投数 − 当前可投数；priority = unlock × w ÷ learnCost。
 */
@Service
public class CareerService {
    static final Set<String> SCOPES = Set.of("ALL", "一线", "新一线", "其他");
    private static final int TOP_T = 40;
    private static final int MIN_GROUP = 30;
    private static final int HOURS_PER_COST = 15;
    private static final Pattern FAMILIAR_CUE = Pattern.compile("了解|接触|学过|课程|入门|初步|听说");
    private static final Pattern PROFICIENT_CUE = Pattern.compile("熟练|精通|掌握|项目|实习|竞赛|负责|实现|搭建|开发|设计|完成|使用|运用");

    private final IndexService index;
    private final JdbcTemplate jdbc;
    private final LlmGateway llm;
    private final RateLimiter rateLimiter;
    private final Map<String, String> summaryCache = Collections.synchronizedMap(new LinkedHashMap<>(64, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> e) {
            return size() > 500;
        }
    });

    public CareerService(IndexService index, JdbcTemplate jdbc, LlmGateway llm, RateLimiter rateLimiter) {
        this.index = index;
        this.jdbc = jdbc;
        this.llm = llm;
        this.rateLimiter = rateLimiter;
    }

    // ---------------------------------------------------------------- 档案

    public record Target(String category, String regionScope, String educationLevel) {
    }

    public record ProfileReq(List<ProfileSkill> skills, Target target) {
    }

    public Map<String, Object> profile(long userId) {
        Snapshot snap = index.get();
        List<Map<String, Object>> skills = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ? "
                + "ORDER BY level = 'proficient' DESC, skill_id", userId)) {
            SkillDict.Skill k = snap.dict.skill((String) r.get("skill_id"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skillId", r.get("skill_id"));
            m.put("level", r.get("level"));
            m.put("skillName", k == null ? r.get("skill_id") : k.name());
            m.put("categoryL1", k == null ? null : k.l1());
            m.put("categoryL1Cn", k == null ? null : k.l1Cn());
            skills.add(m);
        }
        return Map.of("skills", skills, "target", target(userId));
    }

    Target target(long userId) {
        List<Map<String, Object>> t = jdbc.queryForList("SELECT category, region_scope, education_level FROM student_target WHERE user_id = ?", userId);
        if (t.isEmpty()) {
            return new Target("data_bigdata", "ALL", "本科");
        }
        return new Target((String) t.get(0).get("category"), (String) t.get(0).get("region_scope"), (String) t.get(0).get("education_level"));
    }

    @Transactional
    public Map<String, Object> saveProfile(long userId, ProfileReq req) {
        Snapshot snap = index.get();
        Map<String, String> skills = new LinkedHashMap<>();
        for (ProfileSkill s : req.skills() == null ? List.<ProfileSkill>of() : req.skills()) {
            SkillDict.Skill k = s == null ? null : snap.dict.skill(s.skillId());
            if (k == null) {
                throw ApiException.bad("技能不存在：" + (s == null ? null : s.skillId()));
            }
            skills.put(k.id(), level(s.level()));
        }
        if (skills.size() > 200) {
            throw ApiException.bad("技能不超过 200 项");
        }
        Target t = req.target() == null ? target(userId) : validTarget(snap, req.target().category(), req.target().regionScope(),
                req.target().educationLevel());
        jdbc.update("DELETE FROM student_skill_profile WHERE user_id = ?", userId);
        skills.forEach((id, lv) -> jdbc.update("INSERT INTO student_skill_profile (user_id, skill_id, level, source) VALUES (?, ?, ?, 'manual')",
                userId, id, lv));
        jdbc.update("INSERT INTO student_target (user_id, category, region_scope, education_level) VALUES (?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE category = VALUES(category), region_scope = VALUES(region_scope), education_level = VALUES(education_level)",
                userId, t.category(), t.regionScope(), t.educationLevel());
        return profile(userId);
    }

    private static String level(String lv) {
        if (lv == null || "proficient".equals(lv)) {
            return "proficient";
        }
        if ("familiar".equals(lv)) {
            return "familiar";
        }
        throw ApiException.bad("level 只能是 proficient / familiar");
    }

    private static Target validTarget(Snapshot snap, String category, String scope, String edu) {
        String sc = scope == null || scope.isBlank() ? "ALL" : scope;
        String ed = edu == null || edu.isBlank() ? "本科" : edu;
        if (category == null || (!snap.categoryCn.isEmpty() && !snap.categoryCn.containsKey(category))) {
            throw ApiException.bad("岗位类别无效：" + category);
        }
        if (!SCOPES.contains(sc)) {
            throw ApiException.bad("regionScope 只能是 ALL / 一线 / 新一线 / 其他");
        }
        if (!snap.eduRank.isEmpty() && !snap.eduRank.containsKey(ed)) {
            throw ApiException.bad("学历无效：" + ed);
        }
        return new Target(category, sc, ed);
    }

    // ---------------------------------------------------------------- 简历抽取（原文只在内存处理）

    public Map<String, Object> extractSkills(long userId, String text) {
        if (rateLimiter.isBlocked("extract:day:" + userId, 60, 24L * 60 * 60_000L)
                || !rateLimiter.tryAcquire("extract:min:" + userId, 15, 60_000L)
                || !rateLimiter.tryAcquire("extract:day:" + userId, 60, 24L * 60 * 60_000L)) {
            throw ApiException.tooMany("技能识别请求过于频繁，请稍后再试");
        }
        String t = text == null ? "" : text.strip();
        if (t.isEmpty() || t.length() > 4000) {
            throw ApiException.bad("文本须为 1–4000 字");
        }
        Snapshot snap = index.get();
        List<Map<String, Object>> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String method = "llm";
        try {
            JsonNode obj = llm.callJson("extract_skills", "skill_extract_candidate.v1", Map.of("text", t), userId);
            NormKey.Mapped m = new NormKey.Mapped(t);
            for (JsonNode it : obj.path("skills")) {
                String name = it.path("name").asText("").strip();
                String raw = it.path("raw").asText(name).strip();
                SkillDict.Hit h = snap.dict.lookup(name.isEmpty() ? raw : name, raw);
                int[] span = JdService.locate(m, t, it.path("evidence").asText(""), raw);
                if (!h.matched() || span == null || !seen.add(h.skillId())) {
                    continue;
                }
                out.add(extracted(snap.dict.skill(h.skillId()), "proficient".equals(it.path("level").asText()) ? "proficient" : "familiar",
                        t.substring(span[0], span[1])));
            }
        } catch (LlmGateway.Unavailable e) {
            method = "rule";
            for (RuleExtractor.Found f : RuleExtractor.extract(snap, t)) {
                if (!f.known() || !seen.add(f.skillId())) {
                    continue;
                }
                String lv = FAMILIAR_CUE.matcher(f.evidence()).find() ? "familiar"
                        : PROFICIENT_CUE.matcher(f.evidence()).find() ? "proficient" : "familiar";
                out.add(extracted(snap.dict.skill(f.skillId()), lv, f.evidence()));
            }
        }
        return Map.of("method", method, "skills", out);
    }

    private static Map<String, Object> extracted(SkillDict.Skill k, String level, String evidence) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("skillId", k.id());
        m.put("skillName", k.name());
        m.put("level", level);
        m.put("evidence", evidence);
        return m;
    }

    // ---------------------------------------------------------------- 诊断

    public record DiagnoseReq(String category, String regionScope, String educationLevel, List<ProfileSkill> skills, Double theta,
                              Integer weeks, Integer hoursPerWeek) {
    }

    /** 一次诊断的中间结果（路线规划复用）。 */
    private static final class Ctx {
        Snapshot snap;
        Target target;
        String scopeUsed;
        boolean fallback;
        long nGroup;
        double theta;
        Map<String, Double> mine = new LinkedHashMap<>();
        List<Snapshot.GroupSkill> t = List.of();
        double sumW;
        List<Snapshot.Job> groupJobs = List.of();
        List<Snapshot.Job> eduOkJobs = List.of();

        int eligible(Set<String> have) {
            int n = 0;
            for (Snapshot.Job j : eduOkJobs) {
                if (JobService.score(j, have) >= theta - 1e-9) {
                    n++;
                }
            }
            return n;
        }
    }

    private Ctx context(long userId, DiagnoseReq req) {
        Snapshot snap = index.get();
        Ctx c = new Ctx();
        c.snap = snap;
        c.target = validTarget(snap, req.category(), req.regionScope(), req.educationLevel());
        c.theta = req.theta() == null ? 0.6 : req.theta();
        if (c.theta <= 0 || c.theta > 1) {
            throw ApiException.bad("theta 须在 (0, 1]");
        }
        if (req.skills() != null) {
            for (ProfileSkill s : req.skills()) {
                if (s != null && snap.dict.skill(s.skillId()) != null) {
                    c.mine.put(s.skillId(), "familiar".equals(level(s.level())) ? 0.5 : 1.0);
                }
            }
        } else {
            jdbc.queryForList("SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", userId)
                    .forEach(r -> c.mine.put((String) r.get("skill_id"), "familiar".equals(r.get("level")) ? 0.5 : 1.0));
        }
        String cat = c.target.category();
        c.scopeUsed = c.target.regionScope();
        List<Snapshot.GroupSkill> g = snap.group(cat, c.scopeUsed);
        if (!"ALL".equals(c.scopeUsed) && (g.isEmpty() || g.get(0).nGroup() < MIN_GROUP)) {
            c.scopeUsed = "ALL";
            c.fallback = true;
            g = snap.group(cat, "ALL");
        }
        c.nGroup = g.isEmpty() ? 0 : g.get(0).nGroup();
        c.t = g.subList(0, Math.min(TOP_T, g.size()));
        c.sumW = c.t.stream().mapToDouble(Snapshot.GroupSkill::weight).sum();
        int myRank = snap.eduRank.getOrDefault(c.target.educationLevel(), 2);
        String scope = c.scopeUsed;
        c.groupJobs = snap.jobs.stream().filter(j -> cat.equals(j.category()) && ("ALL".equals(scope) || scope.equals(j.tier()))
                && j.lvTotal() > 0).toList();
        c.eduOkJobs = c.groupJobs.stream().filter(j -> j.eduRank() <= myRank).toList();
        return c;
    }

    public Map<String, Object> diagnose(long userId, DiagnoseReq req) {
        Ctx c = context(userId, req);
        Snapshot snap = c.snap;
        Set<String> have = c.mine.keySet();
        int eligible = c.eligible(have);

        double got = 0;
        Map<String, double[]> l1 = new LinkedHashMap<>();
        for (Snapshot.GroupSkill s : c.t) {
            double lv = c.mine.getOrDefault(s.skillId(), 0.0);
            got += s.weight() * lv;
            String key = s.l1() == null ? "other" : s.l1();
            double[] a = l1.computeIfAbsent(key, k -> new double[2]);
            a[0] += s.weight() * lv;
            a[1] += s.weight();
        }
        double match = c.sumW > 0 ? got / c.sumW : 0;
        double maxL1 = l1.values().stream().mapToDouble(a -> a[1]).max().orElse(0);
        List<Map<String, Object>> radar = new ArrayList<>();
        l1.entrySet().stream().sorted(Comparator.comparingDouble((Map.Entry<String, double[]> e) -> -e.getValue()[1])).limit(8)
                .forEach(e -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("l1", e.getKey());
                    m.put("l1Cn", l1Cn(snap, e.getKey()));
                    // ACT: market = 该大类在目标技能集中的权重 ÷ 权重最大的大类（0–1）；me = 我已覆盖的权重 ÷ 同一分母，故 me ≤ market。
                    m.put("me", maxL1 > 0 ? Rows.round(e.getValue()[0] / maxL1, 4) : 0);
                    m.put("market", maxL1 > 0 ? Rows.round(e.getValue()[1] / maxL1, 4) : 0);
                    radar.add(m);
                });

        List<Map<String, Object>> strengths = new ArrayList<>();
        for (Snapshot.GroupSkill s : c.t) {
            if (c.mine.containsKey(s.skillId()) && strengths.size() < 10) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("skillId", s.skillId());
                m.put("skillName", s.skillName());
                m.put("categoryL1", s.l1());
                m.put("weight", Rows.round(s.weight(), 4));
                m.put("pen", Rows.round(s.pen(), 4));
                strengths.add(m);
            }
        }

        double[] scores = scores(c, have);
        List<Map<String, Object>> gaps = new ArrayList<>();
        for (Snapshot.GroupSkill s : c.t) {
            if (c.mine.containsKey(s.skillId())) {
                continue;
            }
            int unlock = unlock(c, scores, s.skillId());
            int cost = learnCost(snap, s.skillId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skillId", s.skillId());
            m.put("skillName", s.skillName());
            m.put("categoryL1", s.l1());
            m.put("categoryL1Cn", l1Cn(snap, s.l1()));
            m.put("pen", Rows.round(s.pen(), 4));
            m.put("reqRatio", Rows.round(s.reqRatio(), 4));
            m.put("prem", s.prem() == null ? null : Rows.round(s.prem(), 4));
            m.put("weight", Rows.round(s.weight(), 4));
            m.put("unlock", unlock);
            m.put("unlockPct", c.groupJobs.isEmpty() ? 0 : Rows.round(unlock / (double) c.groupJobs.size(), 4));
            m.put("learnCost", cost);
            m.put("priority", Rows.round(unlock * s.weight() / cost, 4));
            gaps.add(m);
        }
        gaps.sort(Comparator.comparingDouble((Map<String, Object> m) -> -(Double) m.get("priority"))
                .thenComparingDouble(m -> -(Double) m.get("weight")));
        if (gaps.size() > 10) {
            gaps = new ArrayList<>(gaps.subList(0, 10));
        }

        Map<String, Object> group = new LinkedHashMap<>();
        group.put("category", c.target.category());
        group.put("categoryCn", snap.categoryCn.get(c.target.category()));
        group.put("regionScope", c.scopeUsed);
        group.put("nGroup", c.nGroup);
        group.put("fallback", c.fallback);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("group", group);
        d.put("match", Rows.round(match, 4));
        d.put("eligible", eligible);
        d.put("totalInGroup", c.groupJobs.size());
        d.put("theta", c.theta);
        d.put("radar", radar);
        d.put("strengths", strengths);
        d.put("gaps", gaps);
        d.put("summary", summary(userId, c, d));
        return d;
    }

    /** 解读：有大模型时按 diagnosis_summary.v1 生成（只许引用结果里的数字），否则用模板句子。 */
    private Map<String, Object> summary(long userId, Ctx c, Map<String, Object> d) {
        Map<String, Object> facts = new LinkedHashMap<>(d);
        facts.remove("radar");
        facts.put("requestedRegionScope", c.target.regionScope());
        facts.put("educationLevel", c.target.educationLevel());
        if (llm.enabled() && c.nGroup > 0) {
            String json = Rows.toJson(facts);
            String key = Rows.sha256(llm.model() + json);
            String cached = summaryCache.get(key);
            if (cached != null) {
                return Map.of("text", cached, "method", "llm");
            }
            try {
                String text = llm.callJson("diagnose_summary", "diagnosis_summary.v1", Map.of("diagnosis_json", json), userId)
                        .path("text").asText("").strip();
                if (!text.isEmpty()) {
                    summaryCache.put(key, text);
                    return Map.of("text", text, "method", "llm");
                }
            } catch (LlmGateway.Unavailable ignored) {
                // 降级到模板
            }
        }
        return Map.of("text", template(c, d), "method", "template");
    }

    @SuppressWarnings("unchecked")
    private static String template(Ctx c, Map<String, Object> d) {
        Map<String, Object> g = (Map<String, Object>) d.get("group");
        if (c.nGroup == 0) {
            return "当前数据中没有「" + (g.get("categoryCn") == null ? c.target.category() : g.get("categoryCn"))
                    + "」方向的岗位画像，暂时无法诊断，可以换一个目标方向再试。";
        }
        String scope = "ALL".equals(c.scopeUsed) ? "全国" : c.scopeUsed + "城市";
        StringBuilder sb = new StringBuilder();
        sb.append("在「").append(g.get("categoryCn")).append(" · ").append(scope).append("」的 ").append(c.nGroup)
                .append(" 个样本岗位中，你的群体匹配度为 ").append(pct((Double) d.get("match"))).append("；按匹配度阈值 ")
                .append(pct(c.theta)).append(" 计，当前可投 ").append(d.get("eligible")).append(" / ").append(d.get("totalInGroup")).append(" 个岗位。");
        if (c.fallback) {
            sb.append("（所选地区样本不足，已按全国口径计算。）");
        }
        List<Map<String, Object>> st = (List<Map<String, Object>>) d.get("strengths");
        if (!st.isEmpty()) {
            sb.append("优势技能：").append(String.join("、", st.stream().limit(3).map(m -> (String) m.get("skillName")).toList())).append("。");
        }
        List<Map<String, Object>> gaps = (List<Map<String, Object>>) d.get("gaps");
        if (!gaps.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Map<String, Object> m : gaps.subList(0, Math.min(3, gaps.size()))) {
                parts.add(m.get("skillName") + "（" + pct((Double) m.get("pen")) + " 的目标岗位要求，可再解锁 " + m.get("unlock") + " 个岗位）");
            }
            sb.append("建议优先补齐：").append(String.join("、", parts)).append("。");
        }
        return sb.toString();
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100);
    }

    private static double[] scores(Ctx c, Set<String> have) {
        double[] s = new double[c.eduOkJobs.size()];
        for (int i = 0; i < s.length; i++) {
            s[i] = JobService.score(c.eduOkJobs.get(i), have);
        }
        return s;
    }

    private static int unlock(Ctx c, double[] scores, String skillId) {
        int n = 0;
        for (int i = 0; i < scores.length; i++) {
            Snapshot.Job j = c.eduOkJobs.get(i);
            Double lv = j.lv().get(skillId);
            if (lv != null && scores[i] < c.theta - 1e-9 && scores[i] + lv / j.lvTotal() >= c.theta - 1e-9) {
                n++;
            }
        }
        return n;
    }

    private static void learn(Ctx c, double[] scores, String skillId) {
        for (int i = 0; i < scores.length; i++) {
            Snapshot.Job j = c.eduOkJobs.get(i);
            Double lv = j.lv().get(skillId);
            if (lv != null) {
                scores[i] += lv / j.lvTotal();
            }
        }
    }

    private static int learnCost(Snapshot snap, String skillId) {
        SkillDict.Skill k = snap.dict.skill(skillId);
        return k == null ? 3 : Math.max(1, Math.min(5, k.learnCost()));
    }

    private static String l1Cn(Snapshot snap, String l1) {
        for (SkillDict.Skill k : snap.dict.skills.values()) {
            if (l1 != null && l1.equals(k.l1()) && k.l1Cn() != null) {
                return k.l1Cn();
            }
        }
        return MarketService.L1_CN.getOrDefault(l1, l1);
    }

    // ---------------------------------------------------------------- 学习路线

    private record Pick(Snapshot.GroupSkill skill, int cost, int hours, List<String> prereqNames, double startH, double endH) {
    }

    /**
     * 路线：候选 = 目标技能集里我还没有的技能；每轮从「前置已满足」的候选中选 priority 最大者（同分取 w ÷ learnCost 大者），
     * 学时 = learnCost × 15；按每周学时填满 2 周为一个阶段，阶段末重算可投数。
     */
    @Transactional
    public Map<String, Object> createPlan(long userId, DiagnoseReq req) {
        int weeks = req.weeks() == null ? 8 : req.weeks();
        int hpw = req.hoursPerWeek() == null ? 12 : req.hoursPerWeek();
        if (weeks < 2 || weeks > 24 || hpw < 4 || hpw > 40) {
            throw ApiException.bad("weeks 须在 2–24，hoursPerWeek 须在 4–40");
        }
        Ctx c = context(userId, req);
        Snapshot snap = c.snap;
        Set<String> have = new LinkedHashSet<>(c.mine.keySet());
        int baseline = c.eligible(have);
        double[] scores = scores(c, have);
        Map<String, Snapshot.GroupSkill> cands = new LinkedHashMap<>();
        c.t.stream().filter(s -> !have.contains(s.skillId())).forEach(s -> cands.put(s.skillId(), s));

        double capacity = weeks * (double) hpw;
        double clock = 0;
        List<Pick> picks = new ArrayList<>();
        while (!cands.isEmpty()) {
            // ACT: 前置只看「也在候选里的」技能（目标集之外的前置只展示不阻塞）；出现环时放开前置约束。
            List<Snapshot.GroupSkill> avail = cands.values().stream()
                    .filter(s -> snap.prereqs.getOrDefault(s.skillId(), List.of()).stream().noneMatch(cands::containsKey)).toList();
            if (avail.isEmpty()) {
                avail = new ArrayList<>(cands.values());
            }
            Pick best = null;
            double bestP = -1;
            double bestTie = -1;
            for (Snapshot.GroupSkill s : avail) {
                int cost = learnCost(snap, s.skillId());
                int hours = cost * HOURS_PER_COST;
                if (clock + hours > capacity + 1e-9) {
                    continue;
                }
                double p = unlock(c, scores, s.skillId()) * s.weight() / cost;
                double tie = s.weight() / cost;
                if (p > bestP + 1e-12 || (Math.abs(p - bestP) <= 1e-12 && tie > bestTie)) {
                    List<String> pre = snap.prereqs.getOrDefault(s.skillId(), List.of()).stream()
                            .map(id -> snap.dict.skill(id) == null ? id : snap.dict.skill(id).name()).toList();
                    best = new Pick(s, cost, hours, pre, clock, clock + hours);
                    bestP = p;
                    bestTie = tie;
                }
            }
            if (best == null) {
                break; // 剩余学时放不下任何一项
            }
            picks.add(best);
            cands.remove(best.skill().skillId());
            learn(c, scores, best.skill().skillId());
            clock = best.endH();
        }

        // 分阶段：累计学时填满 2 周（2 × 每周学时）收一个阶段
        double stageCap = 2.0 * hpw;
        List<List<Pick>> stages = new ArrayList<>();
        List<Pick> cur = new ArrayList<>();
        double curH = 0;
        for (Pick p : picks) {
            cur.add(p);
            curH += p.hours();
            if (curH >= stageCap - 1e-9) {
                stages.add(cur);
                cur = new ArrayList<>();
                curH = 0;
            }
        }
        if (!cur.isEmpty()) {
            stages.add(cur);
        }
        List<Map<String, Object>> stageMeta = new ArrayList<>();
        Set<String> learned = new LinkedHashSet<>(have);
        int before = baseline;
        for (int i = 0; i < stages.size(); i++) {
            List<Pick> st = stages.get(i);
            st.forEach(p -> learned.add(p.skill().skillId()));
            int after = c.eligible(learned);
            double startH = st.get(0).startH();
            double endH = st.get(st.size() - 1).endH();
            int wf = (int) Math.floor(startH / hpw) + 1;
            int wt = Math.max(wf, (int) Math.ceil(endH / hpw - 1e-9));
            Pick lead = st.stream().max(Comparator.comparingDouble(p -> p.skill().pen())).orElse(st.get(0));
            String names = String.join("、", st.stream().map(p -> p.skill().skillName()).toList());
            String reason = "学完 " + names + " 后，可投岗位 " + before + " → " + after + "（+" + (after - before) + "）；"
                    + lead.skill().skillName() + " 被 " + pct(lead.skill().pen()) + " 的目标岗位要求。";
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("index", i + 1);
            m.put("weekFrom", wf);
            m.put("weekTo", wt);
            m.put("hours", st.stream().mapToInt(Pick::hours).sum());
            m.put("eligibleAfter", after);
            m.put("reason", reason);
            stageMeta.add(m);
            before = after;
        }
        List<Map<String, Object>> curve = new ArrayList<>();
        for (int w = 0; w <= weeks; w++) {
            double h = w * (double) hpw;
            Set<String> s = new HashSet<>(have);
            picks.stream().filter(p -> p.endH() <= h + 1e-9).forEach(p -> s.add(p.skill().skillId()));
            curve.add(Map.of("week", w, "eligible", c.eligible(s)));
        }

        jdbc.update("DELETE i FROM learning_plan_item i JOIN learning_plan p ON p.id = i.plan_id WHERE p.user_id = ?", userId);
        jdbc.update("DELETE FROM learning_plan WHERE user_id = ?", userId);
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO learning_plan (user_id, category, region_scope, education_level, theta, "
                    + "weeks, hours_per_week, baseline, total, stages_json, curve_json) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, c.target.category());
            ps.setString(3, c.scopeUsed);
            ps.setString(4, c.target.educationLevel());
            ps.setDouble(5, c.theta);
            ps.setInt(6, weeks);
            ps.setInt(7, hpw);
            ps.setInt(8, baseline);
            ps.setInt(9, c.groupJobs.size());
            ps.setString(10, Rows.toJson(stageMeta));
            ps.setString(11, Rows.toJson(curve));
            return ps;
        }, kh);
        long planId = kh.getKey().longValue();
        for (int i = 0; i < stages.size(); i++) {
            int seq = 0;
            for (Pick p : stages.get(i)) {
                jdbc.update("INSERT INTO learning_plan_item (plan_id, stage_index, seq, skill_id, skill_name, category_l1, learn_cost, hours, prereqs_json) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", planId, i + 1, seq++, p.skill().skillId(), p.skill().skillName(),
                        p.skill().l1(), p.cost(), p.hours(), Rows.toJson(p.prereqNames()));
            }
        }
        return currentPlan(userId);
    }

    public Map<String, Object> currentPlan(long userId) {
        List<Map<String, Object>> plans = jdbc.queryForList("SELECT * FROM learning_plan WHERE user_id = ? ORDER BY id DESC LIMIT 1", userId);
        if (plans.isEmpty()) {
            return null;
        }
        Map<String, Object> p = plans.get(0);
        long planId = ((Number) p.get("id")).longValue();
        Map<Integer, List<Map<String, Object>>> items = new HashMap<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT * FROM learning_plan_item WHERE plan_id = ? ORDER BY stage_index, seq", planId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("itemId", ((Number) r.get("id")).longValue());
            m.put("skillId", r.get("skill_id"));
            m.put("skillName", r.get("skill_name"));
            m.put("categoryL1", r.get("category_l1"));
            m.put("learnCost", r.get("learn_cost"));
            m.put("hours", r.get("hours"));
            m.put("prereqs", Rows.readJson((String) r.get("prereqs_json"), new TypeReference<List<String>>() {
            }, List.of()));
            m.put("done", Rows.truthy(r.get("done")));
            items.computeIfAbsent(((Number) r.get("stage_index")).intValue(), k -> new ArrayList<>()).add(m);
        }
        List<Map<String, Object>> stages = Rows.readJson((String) p.get("stages_json"), new TypeReference<List<Map<String, Object>>>() {
        }, new ArrayList<>());
        for (Map<String, Object> s : stages) {
            s.put("items", items.getOrDefault(((Number) s.get("index")).intValue(), List.of()));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", planId);
        out.put("category", p.get("category"));
        out.put("regionScope", p.get("region_scope"));
        out.put("educationLevel", p.get("education_level"));
        out.put("theta", p.get("theta"));
        out.put("weeks", p.get("weeks"));
        out.put("hoursPerWeek", p.get("hours_per_week"));
        out.put("baseline", p.get("baseline"));
        out.put("total", p.get("total"));
        out.put("stages", stages);
        out.put("curve", Rows.parseJson(p.get("curve_json")));
        out.put("createdAt", Rows.value(p.get("created_at")));
        return out;
    }

    /** 勾选 / 取消；勾成完成时技能以 familiar 加入档案（已有则不降级），取消时不从档案删。 */
    @Transactional
    public Map<String, Object> toggle(long userId, long itemId) {
        List<Map<String, Object>> r = jdbc.queryForList("SELECT i.id, i.done, i.skill_id FROM learning_plan_item i "
                + "JOIN learning_plan p ON p.id = i.plan_id WHERE i.id = ? AND p.user_id = ?", itemId, userId);
        if (r.isEmpty()) {
            throw ApiException.notFound("路线条目不存在");
        }
        boolean done = !Rows.truthy(r.get(0).get("done"));
        jdbc.update("UPDATE learning_plan_item SET done = ?, done_at = IF(? = 1, NOW(), NULL) WHERE id = ?", done ? 1 : 0, done ? 1 : 0, itemId);
        if (done) {
            jdbc.update("INSERT IGNORE INTO student_skill_profile (user_id, skill_id, level, source) VALUES (?, ?, 'familiar', 'plan')",
                    userId, r.get(0).get("skill_id"));
        }
        return currentPlan(userId);
    }
}
