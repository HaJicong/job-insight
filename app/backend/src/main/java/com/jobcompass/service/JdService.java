package com.jobcompass.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.AuthUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S1 JD 透镜：规范化 → 截断 1,500 字 → 缓存（sha256(promptVersion + model + text)）→ 配额 → 大模型抽取（失败降级规则抽取）
 * → 证据定位 → 别名归一 → 市场画像与相似岗位。原文不落库：jd_parse_record 只存哈希与抽取结果。
 */
@Service
public class JdService {
    static final String PROMPT = "skill_extract.v1";
    static final String RULE_VERSION = "rule.v1";
    private static final int MAX_CHARS = 1500;
    private static final Pattern WS = Pattern.compile("[ \\t\\u3000]+");
    private static final Pattern NL = Pattern.compile("\\n{2,}");
    private static final Set<String> TYPES = Set.of("language", "framework", "tool", "method", "knowledge", "cert");

    private static final int QUOTA_LOCK_STRIPES = 64;
    private final IndexService index;
    private final LlmGateway llm;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final AppProps props;
    private final Object[] userQuotaLocks = new Object[QUOTA_LOCK_STRIPES];
    private final ConcurrentHashMap<Long, AtomicInteger> inFlightQuota = new ConcurrentHashMap<>();
    private final Object candidateLock = new Object();

    public JdService(IndexService index, LlmGateway llm, JdbcTemplate jdbc, NamedParameterJdbcTemplate named, AppProps props) {
        this.index = index;
        this.llm = llm;
        this.jdbc = jdbc;
        this.named = named;
        this.props = props;
        for (int i = 0; i < QUOTA_LOCK_STRIPES; i++) {
            this.userQuotaLocks[i] = new Object();
        }
    }

    /** textprep._clean：压空白、压空行、去首尾。 */
    static String clean(String s) {
        String t = WS.matcher(s == null ? "" : s.replace("\r\n", "\n").replace('\r', '\n')).replaceAll(" ").strip();
        return NL.matcher(t).replaceAll("\n");
    }

    public Map<String, Object> parse(AuthUser user, String rawText, String rawTitle) {
        long t0 = System.currentTimeMillis();
        String trimmed = rawText == null ? "" : rawText.strip();
        if (trimmed.length() < 20 || trimmed.length() > 6000) {
            throw ApiException.bad("JD 文本须为 20–6000 字");
        }
        String text = clean(trimmed);
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        String title = clean(rawTitle);
        if (title.length() > 80) {
            title = title.substring(0, 80);
        }
        Snapshot snap = index.get();

        String method;
        String model = null;
        String pv;
        String hash;
        String degraded = null;
        boolean cached = false;
        Map<String, Object> extraction = null;
        boolean reserved = false;
        List<Map<String, Object>> skills;
        String category;

        try {
            if (llm.enabled()) {
                method = "llm";
                model = llm.model();
                pv = PROMPT;
                hash = Rows.sha256(pv + model + text);
                extraction = cacheGet(hash);
                cached = extraction != null;
                if (!cached) {
                    reserveQuota(user.id());
                    reserved = true;
                    try {
                        extraction = llmExtract(snap, user.id(), title, text);
                    } catch (LlmGateway.Unavailable e) {
                        degraded = e.getMessage();
                    }
                }
            } else {
                degraded = "未配置大模型";
                method = "llm";
                pv = null;
                hash = null;
            }
            if (extraction == null) {
                method = "rule";
                model = null;
                pv = RULE_VERSION;
                hash = Rows.sha256(pv + "rule" + text);
                extraction = cacheGet(hash);
                cached = extraction != null;
                if (!cached) {
                    if (!reserved) {
                        reserveQuota(user.id());
                        reserved = true;
                    }
                    extraction = ruleExtract(snap, title, text);
                }
            }

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> extractedSkills = (List<Map<String, Object>>) extraction.get("skills");
            skills = extractedSkills;
            category = (String) extraction.get("category");
            int elapsed = (int) (System.currentTimeMillis() - t0);
            if (reserved) {
                synchronized (quotaLock(user.id())) {
                    jdbc.update("INSERT INTO jd_parse_record (user_id, text_hash, method, model, prompt_version, category, result_json, cached, elapsed_ms) "
                                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", user.id(), hash, method, model, pv, category,
                            cached ? null : Rows.toJson(extraction), cached ? 1 : 0, elapsed);
                    releaseQuotaLocked(user.id());
                    reserved = false;
                }
            } else {
                jdbc.update("INSERT INTO jd_parse_record (user_id, text_hash, method, model, prompt_version, category, result_json, cached, elapsed_ms) "
                                + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", user.id(), hash, method, model, pv, category,
                        cached ? null : Rows.toJson(extraction), cached ? 1 : 0, elapsed);
            }
        } finally {
            if (reserved) {
                synchronized (quotaLock(user.id())) {
                    releaseQuotaLocked(user.id());
                }
            }
        }
        if (!cached) {
            skills.stream().filter(s -> !Boolean.TRUE.equals(s.get("known"))).forEach(s ->
                    addCandidate(snap, (String) s.get("name"), (String) s.get("type"), (String) s.get("evidence")));
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hash", hash);
        out.put("cached", cached);
        out.put("method", method);
        out.put("model", model);
        out.put("promptVersion", pv);
        out.put("text", text);
        out.put("category", category);
        out.put("categoryCn", category == null ? null : snap.categoryCn.get(category));
        out.put("skills", lens(snap, skills));
        out.put("similarJobs", similar(snap, skills));
        out.put("quota", Map.of("used", used(user.id()), "limit", props.jdDailyQuota()));
        out.put("elapsedMs", (int) (System.currentTimeMillis() - t0));
        out.put("degradedReason", degraded);
        return out;
    }

    private Map<String, Object> cacheGet(String hash) {
        List<String> r = jdbc.queryForList("SELECT result_json FROM jd_parse_record WHERE text_hash = ? AND result_json IS NOT NULL "
                + "ORDER BY id DESC LIMIT 1", String.class, hash);
        return r.isEmpty() ? null : Rows.readJson(r.get(0), new TypeReference<Map<String, Object>>() {
        }, null);
    }

    private int used(long userId) {
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM jd_parse_record WHERE user_id = ? AND cached = 0 AND created_at >= CURDATE()",
                Integer.class, userId);
        return n == null ? 0 : n;
    }

    private Object quotaLock(long userId) {
        return userQuotaLocks[Math.floorMod(Long.hashCode(userId), QUOTA_LOCK_STRIPES)];
    }

    private void reserveQuota(long userId) {
        synchronized (quotaLock(userId)) {
            AtomicInteger inFlight = inFlightQuota.get(userId);
            int cur = inFlight == null ? 0 : inFlight.get();
            if (used(userId) + cur >= props.jdDailyQuota()) {
                throw ApiException.tooMany("今日 JD 解析次数已用完（每日 " + props.jdDailyQuota() + " 次，命中缓存不计）");
            }
            if (inFlight == null) {
                inFlight = new AtomicInteger(0);
                inFlightQuota.put(userId, inFlight);
            }
            inFlight.incrementAndGet();
        }
    }

    private void releaseQuotaLocked(long userId) {
        AtomicInteger inFlight = inFlightQuota.get(userId);
        if (inFlight != null && inFlight.decrementAndGet() <= 0) {
            inFlightQuota.remove(userId, inFlight);
        }
    }

    /** 大模型抽取：skill_extract.v1（与批处理同一提示词），整段 JD 放在「任职要求」，职责写原文未区分（同 textprep）。 */
    private Map<String, Object> llmExtract(Snapshot snap, long userId, String title, String text) throws LlmGateway.Unavailable {
        JsonNode obj = llm.callJson("jd_parse", PROMPT, Map.of("job_title", title.isEmpty() ? "（未提供）" : title,
                "responsibility_text", "（原文未区分职责与要求）", "requirement_text", text), userId);
        JsonNode arr = obj.path("skills");
        if (!arr.isArray()) {
            throw new LlmGateway.Unavailable("大模型输出缺少 skills");
        }
        NormKey.Mapped m = new NormKey.Mapped(text);
        List<Map<String, Object>> skills = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode it : arr) {
            String name = it.path("name").asText("").strip();
            String raw = it.path("raw").asText(name).strip();
            if (name.isEmpty()) {
                name = raw;
            }
            if (name.isEmpty()) {
                continue;
            }
            SkillDict.Hit h = snap.dict.lookup(name, raw);
            if ("blocked".equals(h.status()) || "inactive".equals(h.status())) {
                continue;
            }
            int[] span = locate(m, text, it.path("evidence").asText(""), raw);
            if (span == null) {
                continue; // 证据与原写法都找不到：按幻觉丢弃
            }
            SkillDict.Skill s = h.matched() ? snap.dict.skill(h.skillId()) : null;
            if (!seen.add(s != null ? s.id() : "nk:" + NormKey.of(name))) {
                continue;
            }
            String type = it.path("type").asText("");
            skills.add(item(s != null ? s.id() : null, s != null ? s.name() : name, raw,
                    s != null ? s.type() : (TYPES.contains(type) ? type : null),
                    "preferred".equals(it.path("level").asText()) ? "preferred" : "required",
                    text.substring(span[0], span[1]), span[0], span[1], s != null));
        }
        String cat = obj.path("category").asText("");
        if (!snap.categoryCn.containsKey(cat)) {
            cat = ruleCategory(snap, title, skills);
        }
        Map<String, Object> ex = new LinkedHashMap<>();
        ex.put("category", cat);
        ex.put("skills", skills);
        return ex;
    }

    /** 证据定位（同 grounding.py）：证据规范化后是原文子串 → 原文片段；否则按原写法定位并取前后 15 字窗口。 */
    static int[] locate(NormKey.Mapped m, String text, String evidence, String raw) {
        if (NormKey.normText(evidence).length() >= 2) {
            int[] s = m.find(evidence, 0);
            if (s != null) {
                return new int[]{s[0], s[1]};
            }
        }
        int[] r = null;
        String rr = raw == null ? "" : raw.strip();
        if (!rr.isEmpty() && rr.length() <= 3 && rr.chars().allMatch(c -> c < 128)) {
            Matcher mm = Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(rr) + "(?![A-Za-z0-9+#])", Pattern.CASE_INSENSITIVE).matcher(text);
            if (mm.find()) {
                r = new int[]{mm.start(), mm.end()};
            }
        } else if (!rr.isEmpty()) {
            int[] s = m.find(rr, 0);
            if (s != null) {
                r = new int[]{s[0], s[1]};
            }
        }
        if (r == null) {
            return null;
        }
        int a = Math.max(0, r[0] - 15);
        int b = Math.min(text.length(), r[1] + 15);
        while (a < b && Character.isWhitespace(text.charAt(a))) {
            a++;
        }
        while (b > a && Character.isWhitespace(text.charAt(b - 1))) {
            b--;
        }
        return new int[]{a, b};
    }

    private Map<String, Object> ruleExtract(Snapshot snap, String title, String text) {
        List<Map<String, Object>> skills = new ArrayList<>();
        for (RuleExtractor.Found f : RuleExtractor.extract(snap, text)) {
            skills.add(item(f.skillId(), f.name(), f.raw(), f.type(), f.level(), f.evidence(), f.evStart(), f.evEnd(), f.known()));
        }
        Map<String, Object> ex = new LinkedHashMap<>();
        ex.put("category", ruleCategory(snap, title, skills));
        ex.put("skills", skills);
        return ex;
    }

    private static String ruleCategory(Snapshot snap, String title, List<Map<String, Object>> skills) {
        String c = RuleExtractor.categoryByTitle(title);
        if (c == null) {
            Set<String> ids = new HashSet<>();
            skills.forEach(s -> {
                if (s.get("skillId") != null) {
                    ids.add((String) s.get("skillId"));
                }
            });
            c = RuleExtractor.categoryBySkills(snap, ids);
        }
        return c != null && snap.categoryCn.containsKey(c) ? c : (snap.categoryCn.containsKey("other") ? "other" : c);
    }

    private static Map<String, Object> item(String skillId, String name, String raw, String type, String level, String evidence,
                                            int a, int b, boolean known) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("skillId", skillId);
        m.put("name", name);
        m.put("raw", raw);
        m.put("type", type);
        m.put("level", level);
        m.put("evidence", evidence);
        m.put("spans", List.of(List.of(a, b)));
        m.put("known", known);
        return m;
    }

    /** 补市场画像：全市场渗透率、必备占比、薪资溢价、含该技能的薪资中位数、岗位数、最常共现的 3 个技能。 */
    private static List<Map<String, Object>> lens(Snapshot snap, List<Map<String, Object>> skills) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : skills) {
            Map<String, Object> m = new LinkedHashMap<>(s);
            SkillDict.Skill k = snap.dict.skill((String) s.get("skillId"));
            m.put("categoryL1", k == null ? null : k.l1());
            m.put("categoryL1Cn", k == null ? null : k.l1Cn());
            Snapshot.Market mk = k == null ? null : snap.market.get(k.id());
            if (mk != null) {
                Map<String, Object> mm = new LinkedHashMap<>();
                mm.put("pen", mk.pen());
                mm.put("reqRatio", mk.reqRatio());
                mm.put("prem", mk.prem());
                mm.put("salaryMedianWith", mk.salaryMedianWith());
                mm.put("jobCnt", mk.jobCnt());
                List<Map<String, Object>> co = new ArrayList<>();
                for (Map<String, Object> c : mk.topCooccur()) {
                    if (co.size() >= 3) {
                        break;
                    }
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("skillId", c.get("id"));
                    x.put("skillName", c.get("name"));
                    x.put("lift", c.get("lift"));
                    co.add(x);
                }
                mm.put("topCooccur", co);
                m.put("market", mm);
            } else {
                m.put("market", null);
            }
            out.add(m);
        }
        return out;
    }

    /** 技能集合 Jaccard 最相似的 5 个库内岗位。 */
    private List<Map<String, Object>> similar(Snapshot snap, List<Map<String, Object>> skills) {
        Set<String> mine = new HashSet<>();
        skills.forEach(s -> {
            if (s.get("skillId") != null) {
                mine.add((String) s.get("skillId"));
            }
        });
        if (mine.isEmpty()) {
            return List.of();
        }
        Map<String, Integer> inter = new HashMap<>();
        for (String sid : mine) {
            for (Snapshot.Job j : snap.jobsBySkill.getOrDefault(sid, List.of())) {
                inter.merge(j.jobId(), 1, Integer::sum);
            }
        }
        List<Map.Entry<String, Double>> scored = new ArrayList<>();
        inter.forEach((id, n) -> {
            Snapshot.Job j = snap.jobById.get(id);
            scored.add(Map.entry(id, n / (double) (mine.size() + j.lv().size() - n)));
        });
        scored.sort(Map.Entry.<String, Double>comparingByValue().reversed().thenComparing(Map.Entry::getKey));
        List<Map.Entry<String, Double>> top = scored.subList(0, Math.min(5, scored.size()));
        Map<String, String> salaryText = new HashMap<>();
        if (!top.isEmpty()) {
            named.queryForList("SELECT job_id, salary_text FROM ji_ads.srv_job_detail WHERE job_id IN (:ids)",
                            Map.of("ids", top.stream().map(Map.Entry::getKey).toList()))
                    .forEach(r -> salaryText.put((String) r.get("job_id"), (String) r.get("salary_text")));
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Double> e : top) {
            Snapshot.Job j = snap.jobById.get(e.getKey());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("jobId", j.jobId());
            m.put("jobTitle", j.title());
            m.put("companyName", j.company());
            m.put("city", j.city());
            m.put("salaryText", salaryText.get(j.jobId()));
            m.put("jaccard", Rows.round(e.getValue(), 4));
            out.add(m);
        }
        return out;
    }

    /** 字典外技能写入 skill_candidate_online（source=online，同 norm_key 去重并累计提及次数）。 */
    private void addCandidate(Snapshot snap, String name, String type, String evidence) {
        String key = NormKey.of(name);
        if (key.isEmpty() || key.length() > 191 || snap.dict.blocked.contains(key)) {
            return;
        }
        String ev = evidence == null ? null : evidence.length() > 255 ? evidence.substring(0, 255) : evidence;
        String safeName = name.length() > 191 ? name.substring(0, 191) : name;
        synchronized (candidateLock) {
            int n = jdbc.update("UPDATE skill_candidate_online SET mention_cnt = mention_cnt + 1 WHERE source = 'online' AND norm_key = ?", key);
            if (n == 0) {
                jdbc.update("INSERT INTO skill_candidate_online (skill_name, skill_type, status, norm_key, source, mention_cnt, sample_evidence) "
                        + "VALUES (?, ?, 'pending', ?, 'online', 1, ?)", safeName, type, key, ev);
            }
        }
    }
}
