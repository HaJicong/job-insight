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
import java.util.Arrays;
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
        if (index != null) {
            index.onReload(s -> summaryCache.clear());
        }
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
                double sc = JobService.score(j, have);
                if (sc > 0 && sc >= theta - 1e-9) {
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
        c.theta = validTheta(req.theta());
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
            String key = Rows.sha256(llm.model() + "|" + c.snap.batchKey() + "|" + json);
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
        return unlock(c.eduOkJobs, scores, c.theta, skillId);
    }

    private static int unlock(List<Snapshot.Job> eduOkJobs, double[] scores, double theta, String skillId) {
        int n = 0;
        for (int i = 0; i < scores.length; i++) {
            if (scores[i] > 0 && scores[i] >= theta - 1e-9) {
                continue;
            }
            Snapshot.Job j = eduOkJobs.get(i);
            Double lv = j.lv().get(skillId);
            if (lv != null) {
                double after = scores[i] + lv / j.lvTotal();
                if (after > 0 && after >= theta - 1e-9) {
                    n++;
                }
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

    // ---------------------------------------------------------------- 全赛道罗盘横评（Feature 3A）

    public record CompareTracksReq(String regionScope, String educationLevel, Double theta, List<ProfileSkill> skills) {
    }

    public Map<String, Object> compareTracks(long userId, CompareTracksReq rawReq) {
        CompareTracksReq req = rawReq == null ? new CompareTracksReq(null, null, null, null) : rawReq;
        Snapshot snap = index.get();
        Target saved = target(userId);
        String regionScope = resolveScope(req.regionScope(), saved.regionScope());
        String educationLevel = resolveEdu(snap, req.educationLevel(), saved.educationLevel());
        double theta = validTheta(req.theta());
        Map<String, Double> mine = loadMine(userId, snap, req.skills());
        Set<String> have = mine.keySet();
        int myRank = snap.eduRank.getOrDefault(educationLevel, 2);

        List<String> cats = new ArrayList<>();
        for (String cat : snap.categoryCn.keySet()) {
            if (!"other".equals(cat)) {
                cats.add(cat);
            }
        }
        if (cats.isEmpty() && snap.categoryCn.containsKey("other")) {
            cats.add("other");
        }

        Map<String, List<Snapshot.Job>> jobsByCat = new HashMap<>();
        for (Snapshot.Job j : snap.jobs) {
            if (j.category() != null && j.lvTotal() > 0) {
                jobsByCat.computeIfAbsent(j.category(), k -> new ArrayList<>()).add(j);
            }
        }

        record GapCand(Snapshot.GroupSkill skill, int unlock, int cost, int hours, double priority) {
        }
        record TrackRow(double composite, int eligible, int totalInGroup, String category, Map<String, Object> data) {
        }

        List<TrackRow> rows = new ArrayList<>(cats.size());
        for (String cat : cats) {
            String scopeUsed = regionScope;
            boolean fallback = false;
            List<Snapshot.GroupSkill> g = snap.group(cat, scopeUsed);
            if (!"ALL".equals(scopeUsed) && (g.isEmpty() || g.get(0).nGroup() < MIN_GROUP)) {
                scopeUsed = "ALL";
                fallback = true;
                g = snap.group(cat, "ALL");
            }
            List<Snapshot.GroupSkill> topT = g.subList(0, Math.min(TOP_T, g.size()));
            double sumW = 0;
            double got = 0;
            List<Map<String, Object>> topStrengths = new ArrayList<>(3);
            for (Snapshot.GroupSkill s : topT) {
                sumW += s.weight();
                double lv = mine.getOrDefault(s.skillId(), 0.0);
                got += s.weight() * lv;
                if (mine.containsKey(s.skillId()) && topStrengths.size() < 3) {
                    Map<String, Object> st = new LinkedHashMap<>();
                    st.put("skillId", s.skillId());
                    st.put("skillName", s.skillName());
                    st.put("categoryL1", s.l1());
                    topStrengths.add(st);
                }
            }
            double match = sumW > 0 ? got / sumW : 0.0;

            String sc = scopeUsed;
            List<Snapshot.Job> catJobs = jobsByCat.getOrDefault(cat, List.of());
            List<Snapshot.Job> groupJobs = "ALL".equals(sc)
                    ? catJobs
                    : catJobs.stream().filter(j -> sc.equals(j.tier())).toList();
            List<Snapshot.Job> eduOkJobs = groupJobs.stream().filter(j -> j.eduRank() <= myRank).toList();

            double[] jobScores = new double[eduOkJobs.size()];
            int eligible = 0;
            List<Long> eligSalaries = new ArrayList<>();
            for (int i = 0; i < eduOkJobs.size(); i++) {
                Snapshot.Job j = eduOkJobs.get(i);
                double score = JobService.score(j, have);
                jobScores[i] = score;
                if (score > 0 && score >= theta - 1e-9) {
                    eligible++;
                    if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                        eligSalaries.add(j.salaryAvg());
                    }
                }
            }
            int totalInGroup = groupJobs.size();
            double eligibleRatio = totalInGroup > 0 ? eligible / (double) totalInGroup : 0.0;
            Long eligibleMedianSalary = percentile(sortedSalaries(eligSalaries), 0.5);
            Long trackMedianSalary = medianSalaryOfJobs(groupJobs);

            List<GapCand> gapCands = new ArrayList<>();
            for (Snapshot.GroupSkill s : topT) {
                if (mine.containsKey(s.skillId())) {
                    continue;
                }
                int u = unlock(eduOkJobs, jobScores, theta, s.skillId());
                int cost = learnCost(snap, s.skillId());
                int hours = cost * HOURS_PER_COST;
                double priority = u * s.weight() / cost;
                gapCands.add(new GapCand(s, u, cost, hours, priority));
            }
            gapCands.sort(Comparator.comparingDouble((GapCand x) -> -x.priority())
                    .thenComparingDouble(x -> -x.skill().weight())
                    .thenComparingInt(x -> x.skill().rankNo())
                    .thenComparing(x -> x.skill().skillId()));

            List<Map<String, Object>> topGaps = new ArrayList<>(3);
            Set<String> sprintHave = new HashSet<>(have);
            int sprintHours = 0;
            for (int i = 0; i < Math.min(3, gapCands.size()); i++) {
                GapCand gc = gapCands.get(i);
                Map<String, Object> gm = new LinkedHashMap<>();
                gm.put("skillId", gc.skill().skillId());
                gm.put("skillName", gc.skill().skillName());
                gm.put("categoryL1", gc.skill().l1());
                gm.put("unlock", gc.unlock());
                gm.put("learnCost", gc.cost());
                gm.put("hours", gc.hours());
                topGaps.add(gm);
                sprintHave.add(gc.skill().skillId());
                sprintHours += gc.hours();
            }
            int eligibleAfterSprint = topGaps.isEmpty() ? eligible : countEligible(eduOkJobs, sprintHave, theta);

            Map<String, Object> track = new LinkedHashMap<>();
            track.put("category", cat);
            track.put("categoryCn", snap.categoryCn.get(cat));
            track.put("isTech", snap.isTechCategory(cat));
            track.put("scopeUsed", scopeUsed);
            track.put("fallback", fallback);
            track.put("match", Rows.round(match, 4));
            track.put("eligible", eligible);
            track.put("totalInGroup", totalInGroup);
            track.put("eligibleRatio", Rows.round(eligibleRatio, 4));
            track.put("eligibleMedianSalary", eligibleMedianSalary);
            track.put("trackMedianSalary", trackMedianSalary);
            track.put("topStrengths", topStrengths);
            track.put("topGaps", topGaps);
            track.put("sprintHours", sprintHours);
            track.put("eligibleAfterSprint", eligibleAfterSprint);
            track.put("recommended", false);

            double composite = match * 0.6 + eligibleRatio * 0.4;
            rows.add(new TrackRow(composite, eligible, totalInGroup, cat, track));
        }

        rows.sort(Comparator.comparingDouble((TrackRow r) -> -r.composite())
                .thenComparingInt(r -> -r.eligible())
                .thenComparingInt(r -> -r.totalInGroup())
                .thenComparing(TrackRow::category));

        List<Map<String, Object>> tracks = new ArrayList<>(rows.size());
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> m = rows.get(i).data();
            if (i == 0 && (rows.get(0).composite() > 0 || rows.get(0).eligible() > 0)) {
                m.put("recommended", true);
            }
            tracks.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("regionScope", regionScope);
        out.put("educationLevel", educationLevel);
        out.put("theta", theta);
        out.put("currentTargetCategory", saved.category());
        out.put("tracks", tracks);
        return out;
    }

    // ---------------------------------------------------------------- What-If 薪资与岗位反事实模拟器（Feature 3B）

    public record SimulateReq(String category, String regionScope, String educationLevel, Double theta,
                              List<ProfileSkill> baseSkills, List<ProfileSkill> addSkills, List<String> removeSkillIds,
                              String overrideRegionScope, String overrideEducationLevel) {
    }

    public Map<String, Object> simulate(long userId, SimulateReq rawReq) {
        SimulateReq req = rawReq == null
                ? new SimulateReq(null, null, null, null, null, null, null, null, null)
                : rawReq;
        Snapshot snap = index.get();
        Target saved = (notBlank(req.category()) && notBlank(req.regionScope()) && notBlank(req.educationLevel()))
                ? null : target(userId);
        String cat = resolveCategory(snap, req.category(), saved == null ? null : saved.category());
        String baseScope = resolveScope(req.regionScope(), saved == null ? null : saved.regionScope());
        String baseEdu = resolveEdu(snap, req.educationLevel(), saved == null ? null : saved.educationLevel());
        double theta = validTheta(req.theta());

        String afterScope = notBlank(req.overrideRegionScope()) ? resolveScope(req.overrideRegionScope(), baseScope) : baseScope;
        String afterEdu = notBlank(req.overrideEducationLevel()) ? resolveEdu(snap, req.overrideEducationLevel(), baseEdu) : baseEdu;

        Map<String, Double> baseMap = loadMine(userId, snap, req.baseSkills());
        Set<String> removeSet = new LinkedHashSet<>();
        if (req.removeSkillIds() != null) {
            if (req.removeSkillIds().size() > 200) {
                throw ApiException.bad("模拟移除技能不超过 200 项");
            }
            for (String rawId : req.removeSkillIds()) {
                if (!notBlank(rawId)) {
                    continue;
                }
                SkillDict.Skill k = snap.dict.skill(rawId.strip());
                if (k == null || !k.active()) {
                    continue;
                }
                removeSet.add(k.id());
            }
        }

        Map<String, Double> normalizedAdds = new LinkedHashMap<>();
        if (req.addSkills() != null) {
            if (req.addSkills().size() > 20) {
                throw ApiException.bad("模拟新增技能不超过 20 项");
            }
            for (ProfileSkill s : req.addSkills()) {
                if (s == null || !notBlank(s.skillId())) {
                    continue;
                }
                SkillDict.Skill k = snap.dict.skill(s.skillId().strip());
                if (k == null || !k.active()) {
                    continue;
                }
                double lv = "familiar".equals(level(s.level())) ? 0.5 : 1.0;
                normalizedAdds.merge(k.id(), lv, Math::max);
            }
        }

        for (String sid : normalizedAdds.keySet()) {
            if (removeSet.contains(sid)) {
                throw ApiException.bad("同一技能不能同时新增和移除");
            }
        }

        Map<String, Double> afterMap = new LinkedHashMap<>(baseMap);
        boolean removedOwned = false;
        for (String id : removeSet) {
            if (afterMap.remove(id) != null) {
                removedOwned = true;
            }
        }

        List<Map<String, Object>> addedSkills = new ArrayList<>();
        int addedHours = 0;
        int newSkillHours = 0;
        for (Map.Entry<String, Double> e : normalizedAdds.entrySet()) {
            String sid = e.getKey();
            double addLv = e.getValue();
            Double baseLv = baseMap.get(sid);
            afterMap.merge(sid, addLv, Math::max);
            SkillDict.Skill k = snap.dict.skill(sid);
            int cost = learnCost(snap, sid);
            if (baseLv == null && addLv >= 1.0) {
                int hours = cost * HOURS_PER_COST;
                addedHours += hours;
                newSkillHours += hours;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("skillId", sid);
                item.put("skillName", k == null ? sid : k.name());
                item.put("categoryL1", k == null ? null : k.l1());
                item.put("learnCost", cost);
                item.put("hours", hours);
                item.put("action", "add");
                item.put("targetLevel", "proficient");
                addedSkills.add(item);
            } else if (baseLv == null) {
                int hours = Math.max(1, cost * HOURS_PER_COST / 2);
                addedHours += hours;
                newSkillHours += hours;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("skillId", sid);
                item.put("skillName", k == null ? sid : k.name());
                item.put("categoryL1", k == null ? null : k.l1());
                item.put("learnCost", cost);
                item.put("hours", hours);
                item.put("action", "add");
                item.put("targetLevel", "familiar");
                addedSkills.add(item);
            } else if (baseLv < 1.0 && addLv >= 1.0) {
                int hours = Math.max(1, cost * HOURS_PER_COST / 2);
                addedHours += hours;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("skillId", sid);
                item.put("skillName", k == null ? sid : k.name());
                item.put("categoryL1", k == null ? null : k.l1());
                item.put("learnCost", cost);
                item.put("hours", hours);
                item.put("action", "upgrade");
                item.put("targetLevel", "proficient");
                addedSkills.add(item);
            }
        }

        boolean sameTarget = afterScope.equals(baseScope) && afterEdu.equals(baseEdu);
        Ctx beforeCtx = buildCtx(snap, new Target(cat, baseScope, baseEdu), theta, baseMap);
        Ctx afterCtx;
        if (sameTarget) {
            afterCtx = new Ctx();
            afterCtx.snap = beforeCtx.snap;
            afterCtx.target = beforeCtx.target;
            afterCtx.scopeUsed = beforeCtx.scopeUsed;
            afterCtx.fallback = beforeCtx.fallback;
            afterCtx.nGroup = beforeCtx.nGroup;
            afterCtx.theta = beforeCtx.theta;
            afterCtx.mine = new LinkedHashMap<>(afterMap);
            afterCtx.t = beforeCtx.t;
            afterCtx.sumW = beforeCtx.sumW;
            afterCtx.groupJobs = beforeCtx.groupJobs;
            afterCtx.eduOkJobs = beforeCtx.eduOkJobs;
        } else {
            afterCtx = buildCtx(snap, new Target(cat, afterScope, afterEdu), theta, afterMap);
        }

        SimState beforeState = evaluateSimState(beforeCtx);
        SimState afterState = evaluateSimState(afterCtx);

        int eligibleDelta = afterState.eligible() - beforeState.eligible();
        Double eligibleDeltaPct = beforeState.eligible() > 0
                ? Rows.round(eligibleDelta / (double) beforeState.eligible(), 4)
                : null;
        Long salaryMedianDelta = (beforeState.salaryMedian() != null && afterState.salaryMedian() != null)
                ? afterState.salaryMedian() - beforeState.salaryMedian()
                : null;
        Double salaryMedianDeltaPct = (beforeState.salaryMedian() != null && beforeState.salaryMedian() > 0 && salaryMedianDelta != null)
                ? Rows.round(salaryMedianDelta / (double) beforeState.salaryMedian(), 4)
                : null;
        Double unlockPer15h = (!removedOwned && sameTarget && newSkillHours > 0)
                ? Rows.round(eligibleDelta * 15.0 / newSkillHours, 2)
                : null;

        Map<String, Object> delta = new LinkedHashMap<>();
        delta.put("matchDelta", Rows.round(afterState.match() - beforeState.match(), 4));
        delta.put("eligibleDelta", eligibleDelta);
        delta.put("eligibleDeltaPct", eligibleDeltaPct);
        delta.put("salaryMedianDelta", salaryMedianDelta);
        delta.put("salaryMedianDeltaPct", salaryMedianDeltaPct);
        delta.put("addedSkills", addedSkills);
        delta.put("addedHours", addedHours);
        delta.put("unlockPer15h", unlockPer15h);

        record UnlockedSample(Snapshot.Job job, double beforeScore, double afterScore) {
        }
        Set<String> beforeHave = beforeCtx.mine.keySet();
        double[] beforeScores = beforeState.scores();
        double[] afterScores = afterState.scores();
        List<UnlockedSample> unlocked = new ArrayList<>();
        for (int i = 0; i < afterCtx.eduOkJobs.size(); i++) {
            double afterScore = afterScores[i];
            if (afterScore <= 0 || afterScore < theta - 1e-9) {
                continue;
            }
            Snapshot.Job j = afterCtx.eduOkJobs.get(i);
            if (sameTarget) {
                double beforeScore = beforeScores[i];
                if (beforeScore > 0 && beforeScore >= theta - 1e-9) {
                    continue;
                }
                unlocked.add(new UnlockedSample(j, beforeScore, afterScore));
            } else {
                if (beforeState.eligibleJobIds().contains(j.jobId())) {
                    continue;
                }
                double beforeScore = JobService.score(j, beforeHave);
                unlocked.add(new UnlockedSample(j, beforeScore, afterScore));
            }
        }
        unlocked.sort(Comparator.comparingInt((UnlockedSample s) -> hasPositiveSalary(s.job()) ? 0 : 1)
                .thenComparingLong(s -> hasPositiveSalary(s.job()) ? -s.job().salaryAvg() : 0L)
                .thenComparingDouble(s -> -s.afterScore())
                .thenComparing(s -> s.job().jobId()));

        List<Map<String, Object>> newlyUnlockedSamples = new ArrayList<>(5);
        for (int i = 0; i < Math.min(5, unlocked.size()); i++) {
            UnlockedSample s = unlocked.get(i);
            Snapshot.Job j = s.job();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("jobId", j.jobId());
            item.put("jobTitle", j.title());
            item.put("companyName", j.company());
            item.put("city", j.city());
            item.put("cityTier", j.tier());
            item.put("salaryAvg", j.salaryAvg());
            item.put("educationLevel", j.educationLevel());
            item.put("beforeScore", Rows.round(s.beforeScore(), 4));
            item.put("afterScore", Rows.round(s.afterScore(), 4));
            newlyUnlockedSamples.add(item);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("before", beforeState.toMap());
        out.put("after", afterState.toMap());
        out.put("delta", delta);
        out.put("newlyUnlockedSamples", newlyUnlockedSamples);
        return out;
    }

    private record SimState(double match, int eligible, int totalInGroup, String scopeUsed, boolean fallback,
                            String educationLevel, int salarySampleN, Long salaryP25, Long salaryMedian, Long salaryP75,
                            Set<String> eligibleJobIds, double[] scores) {
        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("match", Rows.round(match, 4));
            m.put("eligible", eligible);
            m.put("totalInGroup", totalInGroup);
            m.put("scopeUsed", scopeUsed);
            m.put("fallback", fallback);
            m.put("educationLevel", educationLevel);
            m.put("salarySampleN", salarySampleN);
            m.put("salaryP25", salaryP25);
            m.put("salaryMedian", salaryMedian);
            m.put("salaryP75", salaryP75);
            return m;
        }
    }

    private static SimState evaluateSimState(Ctx c) {
        double got = 0;
        for (Snapshot.GroupSkill s : c.t) {
            got += s.weight() * c.mine.getOrDefault(s.skillId(), 0.0);
        }
        double match = c.sumW > 0 ? got / c.sumW : 0.0;
        Set<String> have = c.mine.keySet();
        Set<String> eligIds = new HashSet<>();
        List<Long> eligSalaries = new ArrayList<>();
        double[] scores = new double[c.eduOkJobs.size()];
        for (int i = 0; i < c.eduOkJobs.size(); i++) {
            Snapshot.Job j = c.eduOkJobs.get(i);
            double sc = JobService.score(j, have);
            scores[i] = sc;
            if (sc > 0 && sc >= c.theta - 1e-9) {
                eligIds.add(j.jobId());
                if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                    eligSalaries.add(j.salaryAvg());
                }
            }
        }
        long[] sorted = sortedSalaries(eligSalaries);
        return new SimState(match, eligIds.size(), c.groupJobs.size(), c.scopeUsed, c.fallback,
                c.target.educationLevel(), sorted.length, percentile(sorted, 0.25), percentile(sorted, 0.5),
                percentile(sorted, 0.75), eligIds, scores);
    }

    // ---------------------------------------------------------------- 黄金技术栈推荐（Feature 4：Louvain 社区 × Lift 共现）

    public record GoldenStacksReq(String category, String regionScope, String educationLevel, Double theta,
                                  List<ProfileSkill> skills) {
    }

    public Map<String, Object> goldenStacks(long userId, GoldenStacksReq rawReq) {
        GoldenStacksReq req = rawReq == null ? new GoldenStacksReq(null, null, null, null, null) : rawReq;
        Snapshot snap = index.get();
        Target saved = (notBlank(req.category()) && notBlank(req.regionScope()) && notBlank(req.educationLevel()))
                ? null : target(userId);
        String cat = resolveCategory(snap, req.category(), saved == null ? null : saved.category());
        String regionScope = resolveScope(req.regionScope(), saved == null ? null : saved.regionScope());
        String educationLevel = resolveEdu(snap, req.educationLevel(), saved == null ? null : saved.educationLevel());
        double theta = validTheta(req.theta());
        Target target = new Target(cat, regionScope, educationLevel);
        Map<String, Double> mine = loadMine(userId, snap, req.skills());
        Set<String> have = mine.keySet();

        Ctx c = buildCtx(snap, target, theta, mine);
        double[] baseScores = scores(c, have);

        Map<String, Double> trackWeights = new HashMap<>();
        List<Snapshot.GroupSkill> groupProfile = snap.group(cat, c.scopeUsed);
        if (groupProfile.isEmpty() && !"ALL".equals(c.scopeUsed)) {
            groupProfile = snap.group(cat, "ALL");
        }
        for (Snapshot.GroupSkill gs : groupProfile) {
            trackWeights.put(gs.skillId(), gs.weight());
        }

        String scopeUsed = target.category();
        boolean fallback = false;
        GroupedCommunities grouped = groupActiveCommunities(snap, snap.communities(scopeUsed));
        if (!"ALL".equals(scopeUsed) && (grouped.activeNodeCount() < 6 || grouped.byComm().isEmpty())) {
            scopeUsed = "ALL";
            fallback = true;
            grouped = groupActiveCommunities(snap, snap.communities("ALL"));
        }
        Map<Integer, List<Snapshot.CommunityNode>> byComm = grouped.byComm();

        Map<String, List<Snapshot.CooccurEdge>> cooccurAdj = snap.cooccurs(scopeUsed);
        if (cooccurAdj.isEmpty() && !"ALL".equals(scopeUsed)) {
            cooccurAdj = snap.cooccurs("ALL");
        }

        List<Snapshot.Job> evalJobs;
        if (!"ALL".equals(scopeUsed)) {
            evalJobs = !c.eduOkJobs.isEmpty() ? c.eduOkJobs : c.groupJobs;
        } else {
            int myRank = snap.eduRank.getOrDefault(target.educationLevel(), 2);
            String regionUsed = c.scopeUsed;
            List<Snapshot.Job> filtered = snap.jobs.stream()
                    .filter(j -> j.lvTotal() > 0 && j.eduRank() <= myRank
                            && ("ALL".equals(regionUsed) || regionUsed.equals(j.tier())))
                    .toList();
            evalJobs = filtered.isEmpty() ? snap.jobs : filtered;
        }
        Set<Snapshot.Job> evalSet = Collections.newSetFromMap(new IdentityHashMap<>(Math.max(16, evalJobs.size())));
        evalSet.addAll(evalJobs);

        record StackCand(int communityId, boolean hasFoundation, boolean hasMissing, int unlockJobs, double avgLift,
                         int stackJobCnt, double trackWeightSum, Map<String, Object> data) {
        }

        List<StackCand> cands = new ArrayList<>();
        for (Map.Entry<Integer, List<Snapshot.CommunityNode>> entry : byComm.entrySet()) {
            int commId = entry.getKey();
            List<Snapshot.CommunityNode> members = new ArrayList<>(entry.getValue());
            if (members.size() < 2) {
                continue;
            }
            members.sort(Comparator
                    .comparingInt((Snapshot.CommunityNode n) -> trackWeights.getOrDefault(n.skillId(), 0.0) > 0 ? 0 : 1)
                    .thenComparingDouble(n -> -trackWeights.getOrDefault(n.skillId(), 0.0))
                    .thenComparingDouble(n -> -n.weightedDegree())
                    .thenComparing(Snapshot.CommunityNode::skillId));

            List<Snapshot.CommunityNode> coreNodes = members.size() > 6 ? members.subList(0, 6) : members;
            Set<String> commSkillIds = new HashSet<>();
            for (Snapshot.CommunityNode n : members) {
                commSkillIds.add(n.skillId());
            }

            List<Map<String, Object>> ownedSkills = new ArrayList<>();
            List<Map<String, Object>> missingSkills = new ArrayList<>();
            Set<String> missingIds = new LinkedHashSet<>();
            int missingHours = 0;
            double trackWeightSum = 0;
            Map<String, Double> anchorLiftByPair = new LinkedHashMap<>();

            for (Snapshot.CommunityNode n : coreNodes) {
                SkillDict.Skill sk = snap.dict.skill(n.skillId());
                String skillName = notBlank(sk.name()) ? sk.name() : n.skillName();
                trackWeightSum += trackWeights.getOrDefault(n.skillId(), 0.0);
                if (mine.containsKey(n.skillId())) {
                    Map<String, Object> om = new LinkedHashMap<>();
                    om.put("skillId", n.skillId());
                    om.put("skillName", skillName);
                    om.put("categoryL1", sk.l1());
                    om.put("userLevel", mine.get(n.skillId()) < 1.0 ? "familiar" : "proficient");
                    ownedSkills.add(om);
                } else {
                    int cost = learnCost(snap, n.skillId());
                    int hours = cost * HOURS_PER_COST;
                    missingHours += hours;
                    missingIds.add(n.skillId());

                    List<Snapshot.CooccurEdge> edges = cooccurAdj.getOrDefault(n.skillId(), List.of());
                    Snapshot.CooccurEdge bestEdge = null;
                    if (!have.isEmpty()) {
                        bestEdge = bestCooccurEdge(edges, have, n.skillId());
                    }
                    if (bestEdge == null) {
                        bestEdge = bestCooccurEdge(edges, commSkillIds, n.skillId());
                    }

                    String topAnchor = null;
                    Double lift = null;
                    Double conf = null;
                    Long pairCnt = null;
                    if (bestEdge != null) {
                        SkillDict.Skill peerSk = snap.dict.skill(bestEdge.peerId());
                        topAnchor = notBlank(bestEdge.peerName()) ? bestEdge.peerName()
                                : (peerSk != null ? peerSk.name() : bestEdge.peerId());
                        lift = Rows.round(bestEdge.lift(), 4);
                        conf = Rows.round(bestEdge.reverseConf(), 4);
                        pairCnt = bestEdge.pairCnt();
                        String a = n.skillId();
                        String b = bestEdge.peerId();
                        String pairKey = a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
                        anchorLiftByPair.putIfAbsent(pairKey, bestEdge.lift());
                    }

                    Map<String, Object> mm = new LinkedHashMap<>();
                    mm.put("skillId", n.skillId());
                    mm.put("skillName", skillName);
                    mm.put("categoryL1", sk.l1());
                    mm.put("learnCost", cost);
                    mm.put("hours", hours);
                    mm.put("topAnchor", topAnchor);
                    mm.put("lift", lift);
                    mm.put("conf", conf);
                    mm.put("pairCnt", pairCnt);
                    missingSkills.add(mm);
                }
            }

            // 真实岗位统计：top 3–4 核心技能中命中 >= 2 个为组合栈岗位，严格命中 == 1 个为单技能对比基线
            int coreLimit = Math.min(4, coreNodes.size());
            List<String> coreIds = new ArrayList<>(coreLimit);
            for (int i = 0; i < coreLimit; i++) {
                coreIds.add(coreNodes.get(i).skillId());
            }
            int stackJobCnt = 0;
            List<Long> stackSalaries = new ArrayList<>();
            List<Long> singleSalaries = new ArrayList<>();
            if (!evalJobs.isEmpty()) {
                if (!snap.jobsBySkill.isEmpty()) {
                    IdentityHashMap<Snapshot.Job, Integer> hitCounts = new IdentityHashMap<>();
                    for (String sid : coreIds) {
                        for (Snapshot.Job j : snap.jobsBySkill.getOrDefault(sid, List.of())) {
                            if (evalSet.contains(j)) {
                                hitCounts.merge(j, 1, Integer::sum);
                            }
                        }
                    }
                    for (Map.Entry<Snapshot.Job, Integer> he : hitCounts.entrySet()) {
                        int hits = he.getValue();
                        Snapshot.Job j = he.getKey();
                        if (hits == 1) {
                            if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                                singleSalaries.add(j.salaryAvg());
                            }
                        } else if (hits >= 2) {
                            stackJobCnt++;
                            if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                                stackSalaries.add(j.salaryAvg());
                            }
                        }
                    }
                } else {
                    for (Snapshot.Job j : evalJobs) {
                        int hits = 0;
                        for (String sid : coreIds) {
                            if (j.lv().containsKey(sid)) {
                                hits++;
                            }
                        }
                        if (hits == 1) {
                            if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                                singleSalaries.add(j.salaryAvg());
                            }
                        } else if (hits >= 2) {
                            stackJobCnt++;
                            if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                                stackSalaries.add(j.salaryAvg());
                            }
                        }
                    }
                }
            }
            Long stackMedianSalary = percentile(sortedSalaries(stackSalaries), 0.5);
            Long singleMedianSalary = percentile(sortedSalaries(singleSalaries), 0.5);
            Double bundlePremium = (singleMedianSalary != null && singleMedianSalary > 0 && stackMedianSalary != null)
                    ? Rows.round((stackMedianSalary - singleMedianSalary) / (double) singleMedianSalary, 4)
                    : null;

            int unlockJobs = 0;
            if (!missingIds.isEmpty()) {
                for (int i = 0; i < baseScores.length; i++) {
                    if (baseScores[i] > 0 && baseScores[i] >= theta - 1e-9) {
                        continue;
                    }
                    Snapshot.Job j = c.eduOkJobs.get(i);
                    double addLv = 0;
                    for (String sid : missingIds) {
                        Double lv = j.lv().get(sid);
                        if (lv != null) {
                            addLv += lv;
                        }
                    }
                    if (addLv > 0) {
                        double afterScore = baseScores[i] + addLv / j.lvTotal();
                        if (afterScore > 0 && afterScore >= theta - 1e-9) {
                            unlockJobs++;
                        }
                    }
                }
            }

            // 平均 Lift：优先聚合社区核心内部无向边；无内部边时才回退到锚点边
            Map<String, Double> liftByPair = new LinkedHashMap<>();
            Set<String> coreAllSet = new HashSet<>();
            for (Snapshot.CommunityNode n : coreNodes) {
                coreAllSet.add(n.skillId());
            }
            for (Snapshot.CommunityNode n : coreNodes) {
                String u = n.skillId();
                for (Snapshot.CooccurEdge edge : cooccurAdj.getOrDefault(u, List.of())) {
                    String v = edge.peerId();
                    if (coreAllSet.contains(v) && u.compareTo(v) < 0) {
                        liftByPair.putIfAbsent(u + "|" + v, edge.lift());
                    }
                }
            }
            if (liftByPair.isEmpty()) {
                anchorLiftByPair.forEach(liftByPair::putIfAbsent);
            }
            double liftSum = 0;
            for (double l : liftByPair.values()) {
                liftSum += l;
            }
            double avgLift = liftByPair.isEmpty() ? 0.0 : Rows.round(liftSum / liftByPair.size(), 4);
            double completion = Rows.round(ownedSkills.size() / (double) coreNodes.size(), 4);

            String label = null;
            for (Snapshot.CommunityNode n : coreNodes) {
                if (notBlank(n.communityLabel())) {
                    label = n.communityLabel().strip();
                    break;
                }
            }
            if (label == null) {
                List<String> topNames = new ArrayList<>();
                for (int i = 0; i < Math.min(3, coreNodes.size()); i++) {
                    SkillDict.Skill sk = snap.dict.skill(coreNodes.get(i).skillId());
                    topNames.add(sk != null && notBlank(sk.name()) ? sk.name() : coreNodes.get(i).skillId());
                }
                label = String.join(" · ", topNames);
            }

            Map<String, Object> stack = new LinkedHashMap<>();
            stack.put("communityId", commId);
            stack.put("communityLabel", label);
            stack.put("ownedSkills", ownedSkills);
            stack.put("missingSkills", missingSkills);
            stack.put("stackJobCnt", stackJobCnt);
            stack.put("stackMedianSalary", stackMedianSalary);
            stack.put("singleMedianSalary", singleMedianSalary);
            stack.put("bundlePremium", bundlePremium);
            stack.put("unlockJobs", unlockJobs);
            stack.put("missingHours", missingHours);
            stack.put("avgLift", avgLift);
            stack.put("completion", completion);

            boolean hasFoundation = !ownedSkills.isEmpty() && !missingSkills.isEmpty();
            cands.add(new StackCand(commId, hasFoundation, !missingSkills.isEmpty(), unlockJobs, avgLift,
                    stackJobCnt, trackWeightSum, stack));
        }

        int maxUnlock = cands.stream().mapToInt(StackCand::unlockJobs).max().orElse(0);
        double maxLift = cands.stream().mapToDouble(sc -> Math.max(0.0, Math.min(sc.avgLift(), 5.0))).max().orElse(0.0);
        int maxJobCnt = cands.stream().mapToInt(StackCand::stackJobCnt).max().orElse(0);
        double maxTrack = cands.stream().mapToDouble(StackCand::trackWeightSum).max().orElse(0.0);

        cands.sort(Comparator.comparingDouble((StackCand sc) -> {
            double normUnlock = maxUnlock > 0 ? sc.unlockJobs() / (double) maxUnlock : 0.0;
            double normLift = maxLift > 0 ? Math.max(0.0, Math.min(sc.avgLift(), 5.0)) / maxLift : 0.0;
            double normJobCnt = maxJobCnt > 0 ? Math.log1p(sc.stackJobCnt()) / Math.log1p(maxJobCnt) : 0.0;
            double normTrack = maxTrack > 0 ? sc.trackWeightSum() / maxTrack : 0.0;
            double score = (sc.hasMissing() ? 1.0 : 0.0)
                    + (sc.hasFoundation() ? 0.45 : 0.0)
                    + normUnlock * 0.35
                    + normJobCnt * 0.20
                    + normLift * 0.15
                    + normTrack * 0.10;
            return -score;
        }).thenComparingInt(sc -> -sc.unlockJobs())
                .thenComparingInt(sc -> -sc.stackJobCnt())
                .thenComparingDouble(sc -> -sc.avgLift())
                .thenComparingInt(StackCand::communityId));

        List<Map<String, Object>> stacks = new ArrayList<>(Math.min(4, cands.size()));
        for (int i = 0; i < Math.min(4, cands.size()); i++) {
            stacks.add(cands.get(i).data());
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("category", target.category());
        out.put("categoryCn", snap.categoryCn.get(target.category()));
        out.put("scopeUsed", scopeUsed);
        out.put("fallback", fallback);
        out.put("regionScopeUsed", c.scopeUsed);
        out.put("regionFallback", c.fallback);
        out.put("stacks", stacks);
        return out;
    }

    // ---------------------------------------------------------------- 分析通用辅助方法

    private record GroupedCommunities(int activeNodeCount, Map<Integer, List<Snapshot.CommunityNode>> byComm) {
    }

    private static GroupedCommunities groupActiveCommunities(Snapshot snap, List<Snapshot.CommunityNode> nodes) {
        Map<Integer, List<Snapshot.CommunityNode>> raw = new LinkedHashMap<>();
        Map<Integer, Set<String>> seenInComm = new HashMap<>();
        int activeNodes = 0;
        for (Snapshot.CommunityNode n : nodes) {
            SkillDict.Skill sk = snap.dict.skill(n.skillId());
            if (sk == null || !sk.active()) {
                continue;
            }
            if (seenInComm.computeIfAbsent(n.communityId(), k -> new HashSet<>()).add(n.skillId())) {
                raw.computeIfAbsent(n.communityId(), k -> new ArrayList<>()).add(n);
                activeNodes++;
            }
        }
        Map<Integer, List<Snapshot.CommunityNode>> valid = new LinkedHashMap<>();
        for (Map.Entry<Integer, List<Snapshot.CommunityNode>> e : raw.entrySet()) {
            if (e.getValue().size() >= 2) {
                valid.put(e.getKey(), e.getValue());
            }
        }
        return new GroupedCommunities(activeNodes, valid);
    }

    private static boolean hasPositiveSalary(Snapshot.Job j) {
        return j.salaryAvg() != null && j.salaryAvg() > 0;
    }

    private Map<String, Double> loadMine(long userId, Snapshot snap, List<ProfileSkill> reqSkills) {
        Map<String, Double> mine = new LinkedHashMap<>();
        if (reqSkills != null) {
            if (reqSkills.size() > 200) {
                throw ApiException.bad("技能不超过 200 项");
            }
            for (ProfileSkill s : reqSkills) {
                if (s == null || !notBlank(s.skillId())) {
                    continue;
                }
                SkillDict.Skill k = snap.dict.skill(s.skillId().strip());
                if (k == null || !k.active()) {
                    continue;
                }
                mine.merge(k.id(), "familiar".equals(level(s.level())) ? 0.5 : 1.0, Math::max);
            }
        } else {
            for (Map<String, Object> r : jdbc.queryForList(
                    "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", userId)) {
                String rawId = (String) r.get("skill_id");
                if (!notBlank(rawId)) {
                    continue;
                }
                SkillDict.Skill k = snap.dict.skill(rawId.strip());
                if (k == null || !k.active()) {
                    continue;
                }
                mine.merge(k.id(), "familiar".equals(r.get("level")) ? 0.5 : 1.0, Math::max);
            }
        }
        return mine;
    }

    private static Ctx buildCtx(Snapshot snap, Target target, double theta, Map<String, Double> mine) {
        Ctx c = new Ctx();
        c.snap = snap;
        c.target = target;
        c.theta = theta;
        c.mine = new LinkedHashMap<>(mine);
        String cat = target.category();
        c.scopeUsed = target.regionScope();
        List<Snapshot.GroupSkill> g = snap.group(cat, c.scopeUsed);
        if (!"ALL".equals(c.scopeUsed) && (g.isEmpty() || g.get(0).nGroup() < MIN_GROUP)) {
            c.scopeUsed = "ALL";
            c.fallback = true;
            g = snap.group(cat, "ALL");
        }
        c.nGroup = g.isEmpty() ? 0 : g.get(0).nGroup();
        c.t = g.subList(0, Math.min(TOP_T, g.size()));
        c.sumW = c.t.stream().mapToDouble(Snapshot.GroupSkill::weight).sum();
        int myRank = snap.eduRank.getOrDefault(target.educationLevel(), 2);
        String scope = c.scopeUsed;
        c.groupJobs = snap.jobs.stream()
                .filter(j -> cat.equals(j.category()) && ("ALL".equals(scope) || scope.equals(j.tier())) && j.lvTotal() > 0)
                .toList();
        c.eduOkJobs = c.groupJobs.stream().filter(j -> j.eduRank() <= myRank).toList();
        return c;
    }

    private static Snapshot.CooccurEdge bestCooccurEdge(List<Snapshot.CooccurEdge> edges, Set<String> allowedPeers,
                                                        String selfId) {
        Snapshot.CooccurEdge best = null;
        for (Snapshot.CooccurEdge e : edges) {
            if (e == null || e.peerId() == null || e.peerId().equals(selfId) || !allowedPeers.contains(e.peerId())) {
                continue;
            }
            if (best == null
                    || e.lift() > best.lift() + 1e-12
                    || (Math.abs(e.lift() - best.lift()) <= 1e-12 && e.pairCnt() > best.pairCnt())) {
                best = e;
            }
        }
        return best;
    }

    private static int countEligible(List<Snapshot.Job> eduOkJobs, Set<String> have, double theta) {
        int n = 0;
        for (Snapshot.Job j : eduOkJobs) {
            double sc = JobService.score(j, have);
            if (sc > 0 && sc >= theta - 1e-9) {
                n++;
            }
        }
        return n;
    }

    private static Long medianSalaryOfJobs(List<Snapshot.Job> jobs) {
        List<Long> sal = new ArrayList<>();
        for (Snapshot.Job j : jobs) {
            if (j.salaryAvg() != null && j.salaryAvg() > 0) {
                sal.add(j.salaryAvg());
            }
        }
        return percentile(sortedSalaries(sal), 0.5);
    }

    private static long[] sortedSalaries(List<Long> values) {
        if (values == null || values.isEmpty()) {
            return new long[0];
        }
        long[] arr = new long[values.size()];
        for (int i = 0; i < values.size(); i++) {
            arr[i] = values.get(i);
        }
        Arrays.sort(arr);
        return arr;
    }

    private static Long percentile(long[] sorted, double p) {
        if (sorted == null || sorted.length == 0) {
            return null;
        }
        if (sorted.length == 1) {
            return sorted[0];
        }
        double pos = p * (sorted.length - 1);
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        if (lo == hi) {
            return sorted[lo];
        }
        double val = sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
        return Math.round(val);
    }

    private static double validTheta(Double theta) {
        double t = theta == null ? 0.6 : theta;
        if (Double.isNaN(t) || Double.isInfinite(t) || t < 0.01 || t > 1.0) {
            throw ApiException.bad("theta 须在 [0.01, 1]");
        }
        return t;
    }

    private static String resolveCategory(Snapshot snap, String requested, String saved) {
        String cat = notBlank(requested) ? requested.strip() : (notBlank(saved) ? saved.strip() : "data_bigdata");
        if (!snap.categoryCn.isEmpty() && !snap.categoryCn.containsKey(cat)) {
            throw ApiException.bad("岗位类别无效：" + cat);
        }
        return cat;
    }

    private static String resolveScope(String requested, String saved) {
        String sc = notBlank(requested) ? requested.strip() : (notBlank(saved) ? saved.strip() : "ALL");
        if (!SCOPES.contains(sc)) {
            throw ApiException.bad("regionScope 只能是 ALL / 一线 / 新一线 / 其他");
        }
        return sc;
    }

    private static String resolveEdu(Snapshot snap, String requested, String saved) {
        String ed = notBlank(requested) ? requested.strip() : (notBlank(saved) ? saved.strip() : "本科");
        if (!snap.eduRank.isEmpty() && !snap.eduRank.containsKey(ed)) {
            throw ApiException.bad("学历无效：" + ed);
        }
        return ed;
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }
}
