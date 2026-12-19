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
import com.jobcompass.security.RateLimiter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S1 JD 透镜：规范化 → 截断 1,500 字 → 缓存（sha256(promptVersion|model|batchKey|title|text)）→ 配额 → 大模型抽取（失败降级规则抽取）
 * → 证据定位 → 别名归一 → 市场画像、人岗即时匹配（不写入共享缓存）与相似岗位；另提供按需投递/面试建议（原文不落库）。
 */
@Service
public class JdService {
    static final String PROMPT = "skill_extract.v1";
    static final String ADVICE_PROMPT = "jd_advice.v1";
    static final String RULE_VERSION = "rule.v1";
    private static final int MAX_CHARS = 1500;
    private static final int HOURS_PER_COST = 15;
    private static final Pattern WS = Pattern.compile("[ \\t\\u3000]+");
    private static final Pattern NL = Pattern.compile("\\n{2,}");
    private static final Set<String> TYPES = Set.of("language", "framework", "tool", "method", "knowledge", "cert");

    public record AdviceSkill(String skillId, String name, String level, String evidence) {
    }

    public record AdviceReq(String title, String category, List<AdviceSkill> skills) {
    }

    private static final int QUOTA_LOCK_STRIPES = 64;
    private static final int ADVICE_CACHE_MAX = 200;
    private final IndexService index;
    private final LlmGateway llm;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;
    private final AppProps props;
    private final RateLimiter rateLimiter;
    private final Object[] userQuotaLocks = new Object[QUOTA_LOCK_STRIPES];
    private final ConcurrentHashMap<Long, AtomicInteger> inFlightQuota = new ConcurrentHashMap<>();
    private final Object candidateLock = new Object();
    private final Map<String, Map<String, Object>> adviceCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Map<String, Object>> e) {
                    return size() > ADVICE_CACHE_MAX;
                }
            });

    public JdService(IndexService index, LlmGateway llm, JdbcTemplate jdbc, NamedParameterJdbcTemplate named,
                     AppProps props, RateLimiter rateLimiter) {
        this.index = index;
        this.llm = llm;
        this.jdbc = jdbc;
        this.named = named;
        this.props = props;
        this.rateLimiter = rateLimiter;
        for (int i = 0; i < QUOTA_LOCK_STRIPES; i++) {
            this.userQuotaLocks[i] = new Object();
        }
        if (index != null) {
            index.onReload(s -> adviceCache.clear());
        }
    }

    static String cacheHash(String pv, String modelOrRule, String batchKey, String title, String text) {
        return Rows.sha256(pv + "|" + modelOrRule + "|" + (batchKey == null ? "" : batchKey) + "|"
                + (title == null ? "" : title) + "|" + (text == null ? "" : text));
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
                hash = cacheHash(pv, model, snap.batchKey(), title, text);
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
                hash = cacheHash(pv, "rule", snap.batchKey(), title, text);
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

        Map<String, String> userLevels = loadUserLevels(user.id());

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hash", hash);
        out.put("cached", cached);
        out.put("method", method);
        out.put("model", model);
        out.put("promptVersion", pv);
        out.put("text", text);
        out.put("category", category);
        out.put("categoryCn", category == null ? null : snap.categoryCn.get(category));
        out.put("skills", lens(snap, skills, userLevels));
        out.put("fit", computeFit(snap, skills, userLevels));
        out.put("similarJobs", similar(snap, skills));
        out.put("quota", Map.of("used", used(user.id()), "limit", props.jdDailyQuota()));
        out.put("elapsedMs", (int) (System.currentTimeMillis() - t0));
        out.put("degradedReason", degraded);
        return out;
    }

    /** 最近 JD 解析历史（按 text_hash 去重，批量补齐缓存命中行的抽取结果，按当前技能档案实时重算匹配度；不存也不返原文）。 */
    public List<Map<String, Object>> history(AuthUser user, Integer limitReq) {
        if (user == null) {
            throw ApiException.unauthorized("未登录");
        }
        int lim = Math.max(1, Math.min(20, limitReq == null ? 10 : limitReq));
        int scanLimit = Math.max(60, lim * 5);
        int dedupCap = Math.min(scanLimit, Math.max(lim * 2, lim + 10));
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, text_hash, method, category, result_json, cached, elapsed_ms, created_at "
                        + "FROM jd_parse_record WHERE user_id = ? ORDER BY id DESC LIMIT ?",
                user.id(), scanLimit);
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> deduped = new ArrayList<>();
        Set<String> seenHash = new HashSet<>();
        List<String> needHashes = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            String hash = Rows.str(r.get("text_hash"));
            if (hash == null || hash.isBlank() || !seenHash.add(hash)) {
                continue;
            }
            deduped.add(r);
            String rj = Rows.str(r.get("result_json"));
            if (rj == null || rj.isBlank()) {
                needHashes.add(hash);
            }
            if (deduped.size() >= dedupCap) {
                break;
            }
        }
        if (deduped.isEmpty()) {
            return List.of();
        }

        Map<String, String> resolvedJson = new HashMap<>();
        if (!needHashes.isEmpty()) {
            List<Map<String, Object>> batch = named.queryForList(
                    "SELECT text_hash, result_json FROM jd_parse_record WHERE text_hash IN (:hashes) AND result_json IS NOT NULL ORDER BY id DESC",
                    Map.of("hashes", needHashes));
            if (batch != null) {
                for (Map<String, Object> br : batch) {
                    String h = Rows.str(br.get("text_hash"));
                    String rj = Rows.str(br.get("result_json"));
                    if (h != null && rj != null && !rj.isBlank()) {
                        resolvedJson.putIfAbsent(h, rj);
                    }
                }
            }
        }

        Snapshot snap = index.get();
        Map<String, String> userLevels = loadUserLevels(user.id());
        List<Map<String, Object>> out = new ArrayList<>(Math.min(lim, deduped.size()));
        for (Map<String, Object> r : deduped) {
            if (out.size() >= lim) {
                break;
            }
            String hash = Rows.str(r.get("text_hash"));
            String rj = Rows.str(r.get("result_json"));
            if (rj == null || rj.isBlank()) {
                rj = resolvedJson.get(hash);
            }
            if (rj == null || rj.isBlank()) {
                continue;
            }
            Map<String, Object> extraction = Rows.readJson(rj, new TypeReference<Map<String, Object>>() {
            }, null);
            if (extraction == null || !(extraction.get("skills") instanceof List<?> rawList)) {
                continue;
            }
            List<Map<String, Object>> rawSkills = new ArrayList<>(rawList.size());
            for (Object el : rawList) {
                if (el instanceof Map<?, ?> sm) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    sm.forEach((k, v) -> copy.put(String.valueOf(k), v));
                    rawSkills.add(copy);
                }
            }
            List<Map<String, Object>> lensSkills = lens(snap, rawSkills, userLevels);
            Map<String, Object> fit = computeFit(snap, rawSkills, userLevels);

            List<String> topSkills = new ArrayList<>();
            Set<String> seenName = new HashSet<>();
            for (Map<String, Object> sk : lensSkills) {
                String sName = Rows.str(sk.get("name"));
                if ((sName == null || sName.isBlank()) && sk.get("skillId") != null) {
                    SkillDict.Skill ds = snap.dict.skill(Rows.str(sk.get("skillId")));
                    sName = ds != null ? ds.name() : Rows.str(sk.get("skillId"));
                }
                if (sName != null && !sName.isBlank() && seenName.add(sName)) {
                    topSkills.add(sName);
                    if (topSkills.size() >= 6) {
                        break;
                    }
                }
            }

            String cat = Rows.str(r.get("category"));
            if (cat == null || cat.isBlank()) {
                cat = Rows.str(extraction.get("category"));
            }
            String catCn = (cat == null || cat.isBlank()) ? null : snap.categoryCn.get(cat);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", Rows.lng(r.get("id")));
            item.put("category", cat);
            item.put("categoryCn", catCn);
            item.put("method", Rows.str(r.get("method")));
            item.put("cached", Rows.truthy(r.get("cached")));
            item.put("elapsedMs", r.get("elapsed_ms") instanceof Number n ? n.intValue() : null);
            item.put("createdAt", Rows.value(r.get("created_at")));
            item.put("skillCount", lensSkills.size());
            item.put("topSkills", topSkills);
            item.put("skills", lensSkills);
            item.put("fit", fit);
            out.add(item);
        }
        return out;
    }

    /** 按需生成简历优化、高频面试题与补齐行动计划（原文与证据仅在内存中处理，绝不落库或写日志）。 */
    public Map<String, Object> advice(AuthUser user, AdviceReq req) {
        if (req == null || req.skills() == null || req.skills().isEmpty() || req.skills().size() > 60) {
            throw ApiException.bad("技能列表不能为空且不超过 60 项");
        }
        Snapshot snap = index.get();
        List<Map<String, Object>> normalizedSkills = new ArrayList<>();
        Map<String, String> evidenceBySkillId = new LinkedHashMap<>();
        for (AdviceSkill s : req.skills()) {
            if (s == null) {
                continue;
            }
            String rawSid = s.skillId() == null ? null : s.skillId().strip();
            if (rawSid != null && rawSid.length() > 32) {
                rawSid = rawSid.substring(0, 32);
            }
            String sid = (rawSid == null || rawSid.isEmpty()) ? null : rawSid;
            if (sid != null) {
                SkillDict.Skill sk = snap.dict.skill(sid);
                if (sk == null || !sk.active()) {
                    sid = null;
                }
            }
            String name = sanitizeInline(s.name(), 64);
            if (sid == null && !name.isEmpty()) {
                SkillDict.Hit h = snap.dict.lookup(NormKey.of(name));
                if (h.matched()) {
                    SkillDict.Skill sk = snap.dict.skill(h.skillId());
                    if (sk != null && sk.active()) {
                        sid = sk.id();
                    }
                }
            }
            if (sid == null && name.isEmpty()) {
                continue;
            }
            String lv = "preferred".equals(s.level()) ? "preferred" : "required";
            String ev = sanitizeInline(s.evidence(), 160);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("skillId", sid);
            m.put("name", name);
            m.put("level", lv);
            m.put("evidence", ev);
            normalizedSkills.add(m);
            if (sid != null && !ev.isEmpty()) {
                evidenceBySkillId.putIfAbsent(sid, ev);
            }
        }
        if (normalizedSkills.isEmpty()) {
            throw ApiException.bad("技能列表缺少有效技能项");
        }
        if (!rateLimiter.tryAcquire("jd_advice:min:" + user.id(), 15, 60_000L)) {
            throw ApiException.tooMany("投递建议请求过于频繁，请稍后再试");
        }

        Map<String, String> userLevels = loadUserLevels(user.id());
        Map<String, Object> fit = computeFit(snap, normalizedSkills, userLevels);

        String title = sanitizeInline(req.title(), 80);
        String jobTitle = title.isEmpty() ? "目标岗位" : title;
        String catCode = req.category() == null ? "" : req.category().strip();
        String mappedCat = catCode.isEmpty() ? null : snap.categoryCn.get(catCode);
        String categoryCn = (mappedCat == null || mappedCat.isBlank()) ? "通用岗位" : mappedCat;

        String rawBatchKey = snap == null ? null : snap.batchKey();
        String batchKey = rawBatchKey == null ? "" : rawBatchKey;
        boolean cacheable = snap != null && snap.ok && !batchKey.isEmpty();

        if (llm.enabled()) {
            Map<String, Object> payload = buildAdvicePayload(fit, evidenceBySkillId);
            String payloadJson = Rows.toJson(payload);
            String model = llm.model();
            String cacheKey = cacheable ? Rows.sha256(Rows.toJson(List.of(
                    batchKey,
                    model == null ? "" : model,
                    ADVICE_PROMPT,
                    jobTitle,
                    categoryCn,
                    payloadJson
            ))) : null;
            Map<String, Object> hit = cacheKey == null ? null : adviceCache.get(cacheKey);
            if (hit != null) {
                Map<String, Object> copy = new LinkedHashMap<>(hit);
                copy.put("fit", fit);
                return copy;
            }
            if (!rateLimiter.tryAcquire("jd_advice:day:" + user.id(), 60, 24L * 60 * 60_000L)) {
                throw ApiException.tooMany("投递建议请求过于频繁，请稍后再试");
            }
            try {
                JsonNode obj = llm.callJson("jd_advice", ADVICE_PROMPT, Map.of(
                        "job_title", jobTitle,
                        "category_cn", categoryCn,
                        "advice_json", payloadJson
                ), user.id());
                Map<String, Object> parsed = parseLlmAdvice(obj, fit);
                if (parsed != null) {
                    if (cacheable && cacheKey != null && (index == null || index.get() == snap)) {
                        Map<String, Object> toCache = new LinkedHashMap<>(parsed);
                        toCache.remove("fit");
                        adviceCache.put(cacheKey, Collections.unmodifiableMap(toCache));
                    }
                    return parsed;
                }
            } catch (LlmGateway.Unavailable ignored) {
                // 降级到模板建议
            }
        } else if (!rateLimiter.tryAcquire("jd_advice:day:" + user.id(), 60, 24L * 60 * 60_000L)) {
            throw ApiException.tooMany("投递建议请求过于频繁，请稍后再试");
        }
        return templateAdvice(jobTitle, categoryCn, fit, evidenceBySkillId);
    }

    private static String sanitizeInline(String s, int maxLen) {
        String cleaned = WS.matcher(clean(s).replace('\n', ' ')).replaceAll(" ").strip();
        return cleaned.length() > maxLen ? cleaned.substring(0, maxLen) : cleaned;
    }

    private Map<String, String> loadUserLevels(long userId) {
        Map<String, String> levels = new LinkedHashMap<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", userId)) {
            String sid = Rows.str(r.get("skill_id"));
            if (sid != null && !sid.isBlank()) {
                levels.put(sid, "familiar".equals(Rows.str(r.get("level"))) ? "familiar" : "proficient");
            }
        }
        return levels;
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

    /** 补市场画像 + 当前用户的掌握程度（仅用于响应，绝不写回共享缓存）。 */
    static List<Map<String, Object>> lens(Snapshot snap, List<Map<String, Object>> skills, Map<String, String> userLevels) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : skills) {
            Map<String, Object> m = new LinkedHashMap<>(s);
            String sid = (String) s.get("skillId");
            SkillDict.Skill k = snap.dict.skill(sid);
            m.put("categoryL1", k == null ? null : k.l1());
            m.put("categoryL1Cn", k == null ? null : k.l1Cn());
            m.put("userLevel", sid != null && userLevels != null ? userLevels.get(sid) : null);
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

    /** 基于用户技能档案与 JD 抽取技能计算即时人岗匹配度（必备=1.0、加分=0.5；proficient=1.0、familiar=0.7、缺失=0）。 */
    static Map<String, Object> computeFit(Snapshot snap, List<Map<String, Object>> skills, Map<String, String> userLevels) {
        boolean hasProfile = userLevels != null && !userLevels.isEmpty();
        Map<String, Map<String, Object>> dedup = new LinkedHashMap<>();
        if (skills != null) {
            for (Map<String, Object> s : skills) {
                String sid = Rows.str(s.get("skillId"));
                if (sid == null || sid.isBlank()) {
                    continue;
                }
                String jdLv = "preferred".equals(Rows.str(s.get("level"))) ? "preferred" : "required";
                Map<String, Object> prev = dedup.get(sid);
                if (prev == null || ("required".equals(jdLv) && "preferred".equals(prev.get("level")))) {
                    Map<String, Object> copy = new LinkedHashMap<>();
                    copy.put("skillId", sid);
                    copy.put("name", Rows.str(s.get("name")));
                    copy.put("level", jdLv);
                    dedup.put(sid, copy);
                }
            }
        }

        double totalW = 0.0;
        double gotW = 0.0;
        int requiredTotal = 0;
        int requiredHave = 0;
        int preferredTotal = 0;
        int preferredHave = 0;
        List<Map<String, Object>> haveSkills = new ArrayList<>();
        List<Map<String, Object>> missingRequired = new ArrayList<>();
        List<Map<String, Object>> missingPreferred = new ArrayList<>();

        for (Map.Entry<String, Map<String, Object>> e : dedup.entrySet()) {
            String sid = e.getKey();
            Map<String, Object> item = e.getValue();
            String jdLv = (String) item.get("level");
            boolean isReq = !"preferred".equals(jdLv);
            double jdW = isReq ? 1.0 : 0.5;
            totalW += jdW;

            SkillDict.Skill k = snap.dict.skill(sid);
            String skillName = k != null ? k.name()
                    : (item.get("name") != null && !String.valueOf(item.get("name")).isBlank() ? String.valueOf(item.get("name")) : sid);
            String l1 = k == null ? null : k.l1();
            String uLv = hasProfile ? userLevels.get(sid) : null;
            double cov = "proficient".equals(uLv) ? 1.0 : "familiar".equals(uLv) ? 0.7 : 0.0;
            gotW += jdW * cov;

            if (isReq) {
                requiredTotal++;
                if (uLv != null) {
                    requiredHave++;
                }
            } else {
                preferredTotal++;
                if (uLv != null) {
                    preferredHave++;
                }
            }

            if (uLv != null) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("skillId", sid);
                m.put("skillName", skillName);
                m.put("categoryL1", l1);
                m.put("jdLevel", jdLv);
                m.put("userLevel", uLv);
                haveSkills.add(m);
            } else {
                Snapshot.Market mk = snap.market.get(sid);
                int cost = k == null ? 3 : Math.max(1, Math.min(5, k.learnCost()));
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("skillId", sid);
                m.put("skillName", skillName);
                m.put("categoryL1", l1);
                m.put("learnCost", cost);
                m.put("pen", mk == null ? null : Rows.round(mk.pen(), 4));
                m.put("prem", mk == null || mk.prem() == null ? null : Rows.round(mk.prem(), 4));
                if (isReq) {
                    missingRequired.add(m);
                } else {
                    missingPreferred.add(m);
                }
            }
        }

        haveSkills.sort(Comparator
                .comparing((Map<String, Object> m) -> !"required".equals(m.get("jdLevel")))
                .thenComparing(m -> !"proficient".equals(m.get("userLevel"))));
        Comparator<Map<String, Object>> missOrder = Comparator
                .comparingDouble((Map<String, Object> m) -> m.get("pen") instanceof Number n ? -n.doubleValue() : 1.0)
                .thenComparingInt(m -> ((Number) m.get("learnCost")).intValue())
                .thenComparing(m -> String.valueOf(m.get("skillId")));
        missingRequired.sort(missOrder);
        missingPreferred.sort(missOrder);

        Double matchScore = (!hasProfile || totalW <= 0) ? null : Rows.round(gotW / totalW, 4);
        String verdict;
        String verdictLabel;
        if (totalW <= 0) {
            verdict = hasProfile ? "gap" : "no_profile";
            verdictLabel = "暂未识别到词典标准技能，建议补充核心技术栈关键词后重新解析";
        } else if (!hasProfile) {
            verdict = "no_profile";
            verdictLabel = "尚未建立技能档案，载入画像后可评估投递把握";
        } else if (matchScore >= 0.75) {
            verdict = "strong";
            verdictLabel = "高度匹配，建议直接投递";
        } else if (matchScore >= 0.45) {
            verdict = "reach";
            verdictLabel = missingRequired.isEmpty()
                    ? "冲刺可投（补齐加分技能可进一步提升把握）"
                    : "冲刺可投（补齐 " + missingRequired.size() + " 项必备即可稳投）";
        } else {
            verdict = "gap";
            verdictLabel = "缺口较大（建议先补齐核心必备技能）";
        }

        Map<String, Object> fit = new LinkedHashMap<>();
        fit.put("hasProfile", hasProfile);
        fit.put("matchScore", matchScore);
        fit.put("requiredTotal", requiredTotal);
        fit.put("requiredHave", requiredHave);
        fit.put("preferredTotal", preferredTotal);
        fit.put("preferredHave", preferredHave);
        fit.put("verdict", verdict);
        fit.put("verdictLabel", verdictLabel);
        fit.put("haveSkills", haveSkills);
        fit.put("missingRequired", missingRequired);
        fit.put("missingPreferred", missingPreferred);
        return fit;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> buildAdvicePayload(Map<String, Object> fit, Map<String, String> evidenceBySkillId) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("hasProfile", fit.get("hasProfile"));
        p.put("matchScore", fit.get("matchScore"));
        p.put("verdict", fit.get("verdict"));
        p.put("requiredTotal", fit.get("requiredTotal"));
        p.put("requiredHave", fit.get("requiredHave"));
        p.put("preferredTotal", fit.get("preferredTotal"));
        p.put("preferredHave", fit.get("preferredHave"));
        p.put("haveSkills", attachEvidence((List<Map<String, Object>>) fit.get("haveSkills"), evidenceBySkillId));
        p.put("missingRequired", attachEvidence((List<Map<String, Object>>) fit.get("missingRequired"), evidenceBySkillId));
        p.put("missingPreferred", attachEvidence((List<Map<String, Object>>) fit.get("missingPreferred"), evidenceBySkillId));
        return p;
    }

    private static List<Map<String, Object>> attachEvidence(List<Map<String, Object>> list, Map<String, String> evMap) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (list == null) {
            return out;
        }
        for (Map<String, Object> item : list) {
            Map<String, Object> m = new LinkedHashMap<>(item);
            String sid = Rows.str(item.get("skillId"));
            String ev = sid == null ? null : evMap.get(sid);
            if (ev != null && !ev.isEmpty()) {
                m.put("evidence", ev);
            }
            out.add(m);
        }
        return out;
    }

    private static Map<String, Object> parseLlmAdvice(JsonNode obj, Map<String, Object> fit) {
        if (obj == null || !obj.isObject()) {
            return null;
        }
        String summary = obj.path("summary").asText("").strip();
        String actionPlan = obj.path("actionPlan").asText("").strip();
        if (summary.isEmpty() || actionPlan.isEmpty()) {
            return null;
        }
        List<Map<String, String>> resumeTips = new ArrayList<>();
        JsonNode tips = obj.path("resumeTips");
        if (tips.isArray()) {
            for (JsonNode it : tips) {
                String skill = it.path("skill").asText("").strip();
                String tip = it.path("tip").asText("").strip();
                if (!skill.isEmpty() && !tip.isEmpty() && resumeTips.size() < 5) {
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("skill", skill);
                    m.put("tip", tip);
                    resumeTips.add(Collections.unmodifiableMap(m));
                }
            }
        }
        List<Map<String, String>> interviewQuestions = new ArrayList<>();
        JsonNode qs = obj.path("interviewQuestions");
        if (qs.isArray()) {
            for (JsonNode it : qs) {
                String skill = it.path("skill").asText("").strip();
                String question = it.path("question").asText("").strip();
                String focus = it.path("focus").asText("").strip();
                if (!skill.isEmpty() && !question.isEmpty() && interviewQuestions.size() < 5) {
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("skill", skill);
                    m.put("question", question);
                    m.put("focus", focus);
                    interviewQuestions.add(Collections.unmodifiableMap(m));
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("method", "llm");
        out.put("summary", summary);
        out.put("resumeTips", List.copyOf(resumeTips));
        out.put("interviewQuestions", List.copyOf(interviewQuestions));
        out.put("actionPlan", actionPlan);
        out.put("fit", fit);
        return out;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> templateAdvice(String jobTitle, String categoryCn, Map<String, Object> fit,
                                                      Map<String, String> evMap) {
        boolean hasProfile = Boolean.TRUE.equals(fit.get("hasProfile"));
        Double matchScore = fit.get("matchScore") instanceof Number n ? n.doubleValue() : null;
        int reqTotal = ((Number) fit.get("requiredTotal")).intValue();
        int reqHave = ((Number) fit.get("requiredHave")).intValue();
        int prefTotal = ((Number) fit.get("preferredTotal")).intValue();
        int prefHave = ((Number) fit.get("preferredHave")).intValue();
        String verdictLabel = Rows.str(fit.get("verdictLabel"));
        List<Map<String, Object>> haveSkills = (List<Map<String, Object>>) fit.get("haveSkills");
        List<Map<String, Object>> missingRequired = (List<Map<String, Object>>) fit.get("missingRequired");
        List<Map<String, Object>> missingPreferred = (List<Map<String, Object>>) fit.get("missingPreferred");

        String summary;
        if (reqTotal == 0 && prefTotal == 0) {
            summary = "「" + jobTitle + "」（" + categoryCn + "）暂未识别到技能词典内的标准技能，暂无法量化人岗匹配度，建议补充核心技术栈关键词后重新解析。";
        } else if (!hasProfile) {
            summary = "当前尚未建立个人技能档案。「" + jobTitle + "」（" + categoryCn + "）共识别出 "
                    + reqTotal + " 项必备技能与 " + prefTotal + " 项加分技能，建议先在技能体检页完善个人档案以获取精准投递把握度。";
        } else {
            summary = "对照「" + jobTitle + "」（" + categoryCn + "）的岗位要求，你的技能匹配度为 "
                    + pct(matchScore == null ? 0.0 : matchScore) + "（必备命中 " + reqHave + "/" + reqTotal
                    + "，加分命中 " + prefHave + "/" + prefTotal + "），综合评估：" + verdictLabel + "。";
        }

        List<Map<String, String>> resumeTips = new ArrayList<>();
        for (Map<String, Object> s : haveSkills) {
            if (resumeTips.size() >= 3) {
                break;
            }
            String sid = Rows.str(s.get("skillId"));
            String name = Rows.str(s.get("skillName"));
            String uLv = Rows.str(s.get("userLevel"));
            String ev = clipEvidence(evMap.get(sid));
            String tip;
            if (!ev.isEmpty()) {
                tip = "proficient".equals(uLv)
                        ? "JD 明确要求「" + ev + "」，建议在简历核心项目首位量化呈现你使用 " + name + " 落地的模块规模、性能指标或架构设计。"
                        : "JD 提到「" + ev + "」，你已具备 " + name + " 基础，建议补充 1 个可演示的实战项目细节并突出问题排查与个人产出。";
            } else {
                tip = "你在 " + name + " 上已具备" + ("proficient".equals(uLv) ? "熟练" : "熟悉")
                        + "水平，建议在简历中围绕业务场景、技术选型与量化成果重点展开。";
            }
            Map<String, String> item = new LinkedHashMap<>();
            item.put("skill", name);
            item.put("tip", tip);
            resumeTips.add(item);
        }
        if (resumeTips.isEmpty()) {
            for (Map<String, Object> s : missingRequired) {
                if (resumeTips.size() >= 2) {
                    break;
                }
                String name = Rows.str(s.get("skillName"));
                String ev = clipEvidence(evMap.get(Rows.str(s.get("skillId"))));
                Map<String, String> item = new LinkedHashMap<>();
                item.put("skill", name);
                item.put("tip", ev.isEmpty()
                        ? "若已有相关课程或实践经历，建议在简历中补充与 " + name + " 相关的项目成果，并同步更新个人技能档案。"
                        : "JD 重点关注「" + ev + "」，若你有 " + name + " 相关实践或课程项目，建议显式写入简历并同步到个人档案。");
                resumeTips.add(item);
            }
        }
        if (resumeTips.isEmpty()) {
            for (Map<String, Object> s : missingPreferred) {
                if (resumeTips.size() >= 2) {
                    break;
                }
                String name = Rows.str(s.get("skillName"));
                String ev = clipEvidence(evMap.get(Rows.str(s.get("skillId"))));
                Map<String, String> item = new LinkedHashMap<>();
                item.put("skill", name);
                item.put("tip", ev.isEmpty()
                        ? "岗位将 " + name + " 列为加分项，若你有相关课程或实践经历，建议在简历中突出呈现并同步更新个人技能档案。"
                        : "JD 提到加分项「" + ev + "」，若你有 " + name + " 相关实践或项目经验，建议显式写入简历并同步到个人档案。");
                resumeTips.add(item);
            }
        }

        List<Map<String, String>> interviewQuestions = new ArrayList<>();
        int missLimit = Math.min(2, missingRequired.size());
        for (int i = 0; i < missLimit; i++) {
            Map<String, Object> s = missingRequired.get(i);
            String sid = Rows.str(s.get("skillId"));
            String name = Rows.str(s.get("skillName"));
            String ev = clipEvidence(evMap.get(sid));
            Double pen = s.get("pen") instanceof Number n ? n.doubleValue() : null;
            Map<String, String> q = new LinkedHashMap<>();
            q.put("skill", name);
            q.put("question", "针对岗位关注的 " + name + (ev.isEmpty() ? "" : "（" + ev + "）")
                    + "，请说明其核心工作原理、常见线上问题以及你会在项目中如何选型与落地？");
            q.put("focus", "必备缺口技能" + (pen != null ? "（全市场渗透率 " + pct(pen) + "）" : "")
                    + "，重点考察底层机制理解与快速上手潜力，建议提前搭建最小可运行 Demo 准备答辩要点。");
            interviewQuestions.add(q);
        }
        for (Map<String, Object> s : haveSkills) {
            if (interviewQuestions.size() >= 3) {
                break;
            }
            String name = Rows.str(s.get("skillName"));
            String uLv = Rows.str(s.get("userLevel"));
            Map<String, String> q = new LinkedHashMap<>();
            q.put("skill", name);
            q.put("question", "结合你简历中最复杂的一次 " + name + " 实战经历，讲清当时的性能瓶颈、方案权衡和最终量化收益。");
            q.put("focus", "已掌握核心项（" + ("proficient".equals(uLv) ? "熟练" : "熟悉")
                    + "），面试官通常会顺着项目细节追问底层原理与边界场景，避免仅停留在 API 使用层面。");
            interviewQuestions.add(q);
        }
        for (Map<String, Object> s : missingPreferred) {
            if (interviewQuestions.size() >= 3) {
                break;
            }
            String name = Rows.str(s.get("skillName"));
            Map<String, String> q = new LinkedHashMap<>();
            q.put("skill", name);
            q.put("question", "你在过往项目中是否接触过 " + name + "？如果要在当前业务中引入它，你会如何评估收益与成本？");
            q.put("focus", "属于加分项技能，重点考察技术视野与场景判断力，讲清适用边界即可形成区分度。");
            interviewQuestions.add(q);
        }

        String actionPlan = buildActionPlan(hasProfile, matchScore, reqTotal, prefTotal, haveSkills, missingRequired, missingPreferred);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("method", "template");
        out.put("summary", summary);
        out.put("resumeTips", resumeTips);
        out.put("interviewQuestions", interviewQuestions);
        out.put("actionPlan", actionPlan);
        out.put("fit", fit);
        return out;
    }

    private static String buildActionPlan(boolean hasProfile, Double matchScore, int reqTotal, int prefTotal,
                                          List<Map<String, Object>> haveSkills, List<Map<String, Object>> missingRequired,
                                          List<Map<String, Object>> missingPreferred) {
        if (reqTotal == 0 && prefTotal == 0) {
            return "当前未识别到技能词典内的标准技能，建议补充岗位核心技术关键词后重新解析，并结合个人技能档案评估投递把握。";
        }
        if (!missingRequired.isEmpty()) {
            List<Map<String, Object>> topMiss = missingRequired.subList(0, Math.min(3, missingRequired.size()));
            int totalHours = topMiss.stream().mapToInt(m -> ((Number) m.get("learnCost")).intValue() * HOURS_PER_COST).sum();
            int weeks = Math.max(1, (int) Math.ceil(totalHours / 12.0));
            String names = String.join("、", topMiss.stream().map(m -> Rows.str(m.get("skillName"))).toList());
            if (!hasProfile) {
                return "建议先完善个人技能档案，并围绕 " + names + " 等核心必备技能制定约 " + totalHours
                        + " 学时（约 " + weeks + " 周）的专项复习与小项目演练计划。";
            }
            double totalW = reqTotal * 1.0 + prefTotal * 0.5;
            double curGot = (matchScore == null ? 0.0 : matchScore) * totalW;
            double projected = totalW > 0 ? Math.min(1.0, (curGot + topMiss.size() * 0.7) / totalW) : 0.0;
            return "建议优先补齐 " + names + "（共 " + topMiss.size() + " 项核心必备，预计投入约 " + totalHours
                    + " 学时、约 " + weeks + " 周）；达到熟悉水平后匹配度预计由 " + pct(matchScore == null ? 0.0 : matchScore)
                    + " 提升至 " + pct(projected) + "，同时可先打磨已有优势项目分批投递。";
        }
        if (!missingPreferred.isEmpty()) {
            List<Map<String, Object>> topPref = missingPreferred.subList(0, Math.min(2, missingPreferred.size()));
            int totalHours = topPref.stream().mapToInt(m -> ((Number) m.get("learnCost")).intValue() * HOURS_PER_COST).sum();
            String names = String.join("、", topPref.stream().map(m -> Rows.str(m.get("skillName"))).toList());
            if (reqTotal == 0 || !hasProfile || haveSkills.isEmpty()) {
                if (!hasProfile) {
                    return "当前仅识别到加分项技能且尚未建立个人技能档案，建议先完善个人档案，并结合目标岗位补充 " + names
                            + "（约 " + totalHours + " 学时）以提升竞争力。";
                }
                if (haveSkills.isEmpty()) {
                    return "当前仅识别到加分项技能且尚未命中已掌握技能，建议先围绕 " + names
                            + "（约 " + totalHours + " 学时）补充实战项目，并完善岗位核心必备技能后重新评估投递把握。";
                }
                return "当前仅识别到加分项技能（尚未识别到必备技能），建议在巩固已有技能的同时针对性补充 " + names
                        + "（约 " + totalHours + " 学时），并结合岗位核心要求评估投递时机。";
            }
            return "必备技能已全面覆盖，建议直接投递并复盘已有核心技能的深挖题；余力可补充加分项 " + names
                    + "（约 " + totalHours + " 学时），进一步拉开面试竞争力。";
        }
        long famCount = haveSkills.stream().filter(m -> "familiar".equals(m.get("userLevel"))).count();
        if (hasProfile && famCount > 0) {
            return "当前已覆盖本岗位识别出的全部字典技能，建议直接投递，同时重点将其中 " + famCount
                    + " 项「熟悉」级技能结合项目案例沉淀为可深入追问的「熟练」级表达。";
        }
        return "当前已全面覆盖本岗位识别出的字典技能，建议直接投递，重点打磨简历量化成果并准备高频系统设计与场景追问。";
    }

    private static String clipEvidence(String ev) {
        if (ev == null || ev.isBlank()) {
            return "";
        }
        String t = ev.strip();
        return t.length() > 40 ? t.substring(0, 40) + "…" : t;
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v * 100.0);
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
