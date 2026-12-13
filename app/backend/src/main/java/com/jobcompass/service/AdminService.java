package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** S7 标签治理中心：抽样校验、候选技能审批、别名与黑名单、评测 / 质量 / 调度看板、校验结果导出。 */
@Service
public class AdminService {
    static final Set<String> VERDICTS = Set.of("confirmed", "rejected", "corrected", "added");
    private static final Set<String> GROUPS = Set.of("none", "ai_tool", "llm_app", "ai_core", "bigdata_base");
    private static final Set<String> TYPES = Set.of("language", "framework", "tool", "method", "knowledge", "cert");
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final JdbcTemplate jdbc;
    private final IndexService index;
    private final JobService jobs;
    private final TransactionTemplate tx;
    private final Object govLock = new Object();

    public AdminService(JdbcTemplate jdbc, IndexService index, JobService jobs, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.index = index;
        this.jobs = jobs;
        this.tx = tx;
    }

    // ---------------------------------------------------------------- 抽样校验

    public List<Map<String, Object>> rounds() {
        Map<String, Long> done = new HashMap<>();
        jdbc.queryForList("SELECT round_id, COUNT(DISTINCT job_id) n FROM llm_review_record GROUP BY round_id")
                .forEach(r -> done.put((String) r.get("round_id"), ((Number) r.get("n")).longValue()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT round_id, name, sample_size, precision_est, recall_est, ci_low, ci_high, created_at "
                + "FROM llm_review_round ORDER BY created_at DESC, round_id DESC")) {
            out.add(round(r, done.getOrDefault((String) r.get("round_id"), 0L)));
        }
        return out;
    }

    private static Map<String, Object> round(Map<String, Object> r, long done) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("roundId", r.get("round_id"));
        m.put("name", r.get("name"));
        m.put("sampleSize", r.get("sample_size"));
        m.put("done", done);
        m.put("precision", r.get("precision_est"));
        m.put("recall", r.get("recall_est"));
        m.put("ciLow", r.get("ci_low"));
        m.put("ciHigh", r.get("ci_high"));
        m.put("createdAt", Rows.value(r.get("created_at")));
        return m;
    }

    /** 从有技能的岗位中按 sha1(round_id:job_id) 排序取前 sampleSize 个（可复现的伪随机抽样）。 */
    public Map<String, Object> createRound(String name, Integer sampleSize, String admin) {
        if (name == null || name.isBlank() || name.length() > 100) {
            throw ApiException.bad("name 须为 1–100 字");
        }
        if (sampleSize == null || sampleSize < 10 || sampleSize > 200) {
            throw ApiException.bad("sampleSize 须在 10–200");
        }
        List<String> all = jdbc.queryForList("SELECT DISTINCT job_id FROM ji_ads.srv_job_skill", String.class);
        if (all.isEmpty()) {
            throw ApiException.conflict("没有可抽样的岗位（ji_ads 尚无技能数据）");
        }
        String roundId = "R" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round WHERE round_id = ?", Integer.class, roundId);
        if (exists != null && exists > 0) {
            throw ApiException.conflict("刚刚已创建过轮次，请稍后再试");
        }
        List<String> sample = sample(all, roundId, sampleSize);
        jdbc.update("INSERT INTO llm_review_round (round_id, name, sample_size, sample_job_ids, created_by) VALUES (?, ?, ?, ?, ?)",
                roundId, name.strip(), sample.size(), Rows.toJson(sample), admin);
        return round(jdbc.queryForMap("SELECT * FROM llm_review_round WHERE round_id = ?", roundId), 0);
    }

    static List<String> sample(List<String> all, String roundId, int n) {
        Map<String, String> key = new HashMap<>();
        all.forEach(id -> key.put(id, sha1(roundId + ":" + id)));
        return all.stream().sorted((a, b) -> key.get(a).compareTo(key.get(b))).limit(n).toList();
    }

    private static String sha1(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private List<String> sampleOf(String roundId) {
        List<String> r = jdbc.queryForList("SELECT sample_job_ids FROM llm_review_round WHERE round_id = ?", String.class, roundId);
        if (r.isEmpty()) {
            throw ApiException.notFound("轮次不存在");
        }
        return Rows.readJson(r.get(0), new com.fasterxml.jackson.core.type.TypeReference<List<String>>() {
        }, List.of());
    }

    private Set<String> doneOf(String roundId) {
        return new HashSet<>(jdbc.queryForList("SELECT DISTINCT job_id FROM llm_review_record WHERE round_id = ?", String.class, roundId));
    }

    public Map<String, Object> next(String roundId) {
        List<String> sample = sampleOf(roundId);
        Set<String> done = doneOf(roundId);
        Map<String, Object> job = null;
        for (String id : sample) {
            if (!done.contains(id)) {
                try {
                    job = jobs.detail(id);
                    break;
                } catch (ApiException e) {
                    // 岗位已不在当前回流批次里：跳过
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("roundId", roundId);
        out.put("progress", progress(sample, done));
        out.put("job", job);
        return out;
    }

    private static Map<String, Object> progress(List<String> sample, Set<String> done) {
        return Map.of("done", sample.stream().filter(done::contains).count(), "total", sample.size());
    }

    public record ReviewItem(String skillId, String skillName, String verdict, String correctedSkillId, String level, String evidence) {
    }

    @Transactional
    public Map<String, Object> saveRecords(String roundId, String jobId, List<ReviewItem> items, String admin) {
        List<String> sample = sampleOf(roundId);
        if (jobId == null || !sample.contains(jobId)) {
            throw ApiException.bad("该岗位不在本轮抽样中");
        }
        if (items == null || items.isEmpty() || items.size() > 100) {
            throw ApiException.bad("items 须为 1–100 条");
        }
        Snapshot snap = index.get();
        List<Object[]> rows = new ArrayList<>();
        for (ReviewItem it : items) {
            if (it == null || !VERDICTS.contains(it.verdict())) {
                throw ApiException.bad("verdict 只能是 confirmed / rejected / corrected / added");
            }
            String skillId = it.skillId();
            String skillName = null;
            if ("added".equals(it.verdict()) && (skillId == null || skillId.isBlank())) {
                if (it.skillName() == null || it.skillName().isBlank()) {
                    throw ApiException.bad("added 需要 skillId 或 skillName");
                }
                SkillDict.Hit h = snap.dict.lookup(NormKey.of(it.skillName()));
                skillId = h.matched() ? h.skillId() : null;
                skillName = h.matched() ? null : it.skillName().strip();
            } else if (skillId == null || skillId.isBlank()) {
                throw ApiException.bad(it.verdict() + " 需要 skillId");
            }
            if ("corrected".equals(it.verdict()) && snap.dict.skill(it.correctedSkillId()) == null) {
                throw ApiException.bad("corrected 需要有效的 correctedSkillId");
            }
            if (it.level() != null && !"required".equals(it.level()) && !"preferred".equals(it.level())) {
                throw ApiException.bad("level 只能是 required / preferred");
            }
            String ev = it.evidence() == null ? null : it.evidence().length() > 1000 ? it.evidence().substring(0, 1000) : it.evidence();
            rows.add(new Object[]{roundId, jobId, skillId, it.verdict(), "corrected".equals(it.verdict()) ? it.correctedSkillId() : null,
                    it.level(), ev, admin, skillName});
        }
        jdbc.update("DELETE FROM llm_review_record WHERE round_id = ? AND job_id = ?", roundId, jobId);
        jdbc.batchUpdate("INSERT INTO llm_review_record (round_id, job_id, skill_id, verdict, corrected_skill_id, level, evidence, reviewer, "
                + "reviewed_at, skill_name) VALUES (?, ?, ?, ?, ?, ?, ?, ?, NOW(), ?)", rows);
        Map<String, Object> stats = refreshStats(roundId);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("progress", progress(sample, doneOf(roundId)));
        out.putAll(stats);
        return out;
    }

    /** precision = confirmed ÷ (confirmed + rejected + corrected)，Wilson 95%；recall ≈ confirmed ÷ (confirmed + added)。 */
    Map<String, Object> refreshStats(String roundId) {
        Map<String, Long> cnt = new HashMap<>();
        jdbc.queryForList("SELECT verdict, COUNT(*) n FROM llm_review_record WHERE round_id = ? GROUP BY verdict", roundId)
                .forEach(r -> cnt.put((String) r.get("verdict"), ((Number) r.get("n")).longValue()));
        long c = cnt.getOrDefault("confirmed", 0L);
        long n = c + cnt.getOrDefault("rejected", 0L) + cnt.getOrDefault("corrected", 0L);
        long a = cnt.getOrDefault("added", 0L);
        double p = n == 0 ? 0 : c / (double) n;
        double[] ci = wilson(c, n);
        Double recall = c + a == 0 ? null : Rows.round(c / (double) (c + a), 4);
        jdbc.update("UPDATE llm_review_round SET precision_est = ?, recall_est = ?, ci_low = ?, ci_high = ? WHERE round_id = ?",
                n == 0 ? null : Rows.round(p, 4), recall, n == 0 ? null : ci[0], n == 0 ? null : ci[1], roundId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("precision", Rows.round(p, 4));
        m.put("ciLow", ci[0]);
        m.put("ciHigh", ci[1]);
        m.put("recall", recall);
        return m;
    }

    static double[] wilson(long k, long n) {
        if (n == 0) {
            return new double[]{0, 0};
        }
        double z = 1.96;
        double p = k / (double) n;
        double den = 1 + z * z / n;
        double center = (p + z * z / (2.0 * n)) / den;
        double half = z * Math.sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / den;
        return new double[]{Rows.round(Math.max(0, center - half), 4), Rows.round(Math.min(1, center + half), 4)};
    }

    // ---------------------------------------------------------------- 候选技能

    public List<Map<String, Object>> candidates(String source, String status) {
        Snapshot snap = index.get();
        List<Map<String, Object>> out = new ArrayList<>();
        if (source == null || source.isBlank() || "batch".equals(source)) {
            Map<String, Map<String, Object>> decided = new HashMap<>();
            jdbc.queryForList("SELECT norm_key, status, skill_id, merged_skill_id FROM skill_candidate_online WHERE source = 'batch' ORDER BY id")
                    .forEach(r -> decided.put((String) r.get("norm_key"), r));
            List<Map<String, Object>> rows;
            try {
                rows = jdbc.queryForList("SELECT * FROM ji_ads.skill_candidate ORDER BY freq DESC, norm_key");
            } catch (org.springframework.jdbc.BadSqlGrammarException e) {
                rows = List.of();
            }
            for (Map<String, Object> r : rows) {
                Map<String, Object> d = decided.get((String) r.get("norm_key"));
                String st = d == null ? "pending" : (String) d.get("status");
                if (status != null && !status.isBlank() && !status.equals(st)) {
                    continue;
                }
                Object ex = Rows.parseJson(r.get("raw_examples"));
                String sug = (String) r.get("suggested_skill_id");
                SkillDict.Skill sk = snap.dict.skill(sug);
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("source", "batch");
                m.put("key", r.get("norm_key"));
                m.put("name", ex instanceof List<?> l && !l.isEmpty() ? String.valueOf(l.get(0)) : r.get("norm_key"));
                m.put("normKey", r.get("norm_key"));
                m.put("rawExamples", ex);
                m.put("freq", r.get("freq"));
                m.put("mentionCnt", r.get("mention_cnt"));
                m.put("sampleEvidence", r.get("sample_evidence"));
                m.put("sampleJobId", r.get("sample_job_id"));
                m.put("topCategory", r.get("top_category"));
                m.put("suggestedSkillId", sug);
                m.put("suggestedSkillName", sk == null ? null : sk.name());
                m.put("suggestType", r.get("suggest_type"));
                m.put("suggestReason", r.get("suggest_reason"));
                m.put("suggestPayload", Rows.parseJson(r.get("suggest_payload")));
                m.put("status", st);
                m.put("skillId", d == null ? null : d.get("skill_id") != null ? d.get("skill_id") : d.get("merged_skill_id"));
                out.add(m);
            }
            return out;
        }
        if (!"online".equals(source)) {
            throw ApiException.bad("source 只能是 batch / online");
        }
        List<Object> args = new ArrayList<>();
        String where = "";
        if (status != null && !status.isBlank()) {
            where = " AND status = ?";
            args.add(status);
        }
        for (Map<String, Object> r : jdbc.queryForList("SELECT * FROM skill_candidate_online WHERE source = 'online'" + where
                + " ORDER BY status = 'pending' DESC, mention_cnt DESC, id DESC", args.toArray())) {
            String nk = r.get("norm_key") != null ? (String) r.get("norm_key") : NormKey.of((String) r.get("skill_name"));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("source", "online");
            m.put("key", String.valueOf(r.get("id")));
            m.put("name", r.get("skill_name"));
            m.put("normKey", nk);
            m.put("freq", null);
            m.put("mentionCnt", r.get("mention_cnt"));
            m.put("sampleEvidence", r.get("sample_evidence"));
            m.put("sampleJobId", null);
            m.put("topCategory", null);
            m.put("suggestedSkillId", null);
            m.put("suggestedSkillName", null);
            m.put("suggestType", null);
            m.put("suggestReason", null);
            m.put("suggestPayload", null);
            m.put("status", r.get("status"));
            m.put("skillId", r.get("skill_id") != null ? r.get("skill_id") : r.get("merged_skill_id"));
            m.put("skillType", r.get("skill_type"));
            m.put("categoryL1", r.get("category_l1"));
            m.put("emergingGroup", r.get("emerging_group"));
            m.put("learnCost", r.get("learn_cost"));
            m.put("createdAt", Rows.value(r.get("created_at")));
            out.add(m);
        }
        return out;
    }

    public record Decision(String source, String key, String action, String skillId, String skillName, String skillType,
                           String categoryL1, String emergingGroup, Integer learnCost, String reason) {
    }

    /**
     * approve_new → skill_candidate_online（approved，分配 SK 编号）并补一条 approved 别名（norm_key → 新技能，数仓据此归一）；
     * merge → skill_alias_pending（alias，approved）；block → skill_alias_pending（block，approved）；reject 只记决定。
     * 批处理候选的决定也记在 skill_candidate_online（source=batch，status 为 approved / merged / blocked / rejected）。
     */
    public Map<String, Object> decide(Decision d, String admin) {
        synchronized (govLock) {
            return tx.execute(status -> decideInTx(d, admin));
        }
    }

    private Map<String, Object> decideInTx(Decision d, String admin) {
        if (d == null || d.key() == null || d.action() == null) {
            throw ApiException.bad("缺少 source / key / action");
        }
        boolean batch = d.source() == null || "batch".equals(d.source());
        if (!batch && !"online".equals(d.source())) {
            throw ApiException.bad("source 只能是 batch / online");
        }
        Snapshot snap = index.get();
        String normKey;
        String name;
        Map<String, Object> payload = Map.of();
        Long onlineId = null;
        if (batch) {
            List<Map<String, Object>> r = jdbc.queryForList("SELECT * FROM ji_ads.skill_candidate WHERE norm_key = ?", d.key());
            if (r.isEmpty()) {
                throw ApiException.notFound("候选不存在");
            }
            Integer decided = jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'batch' AND norm_key = ?",
                    Integer.class, d.key());
            if (decided != null && decided > 0) {
                throw ApiException.conflict("该候选已处理");
            }
            normKey = d.key();
            Object p = Rows.parseJson(r.get(0).get("suggest_payload"));
            if (p instanceof Map<?, ?> pm) {
                payload = new HashMap<>();
                for (Map.Entry<?, ?> e : pm.entrySet()) {
                    payload.put(String.valueOf(e.getKey()), e.getValue());
                }
            }
            Object ex = Rows.parseJson(r.get(0).get("raw_examples"));
            name = ex instanceof List<?> l && !l.isEmpty() ? String.valueOf(l.get(0)) : normKey;
        } else {
            try {
                onlineId = Long.parseLong(d.key());
            } catch (NumberFormatException e) {
                throw ApiException.bad("online 候选的 key 是数字 id");
            }
            List<Map<String, Object>> r = jdbc.queryForList("SELECT * FROM skill_candidate_online WHERE id = ? AND source = 'online'", onlineId);
            if (r.isEmpty()) {
                throw ApiException.notFound("候选不存在");
            }
            if (!"pending".equals(r.get(0).get("status"))) {
                throw ApiException.conflict("该候选已处理");
            }
            name = (String) r.get(0).get("skill_name");
            normKey = r.get(0).get("norm_key") != null ? (String) r.get(0).get("norm_key") : NormKey.of(name);
        }
        String reason = d.reason() == null ? null : d.reason().length() > 500 ? d.reason().substring(0, 500) : d.reason();
        String newId = null;
        switch (d.action()) {
            case "approve_new" -> {
                String sn = notBlank(d.skillName()) ? d.skillName().strip() : str(payload.get("name"), name);
                sn = sn == null ? "" : sn.strip();
                if (sn.isEmpty() || sn.length() > 191) {
                    throw ApiException.bad("skillName 须为 1–191 字");
                }
                String type = notBlank(d.skillType()) ? d.skillType() : str(payload.get("type"), "tool");
                String l1 = notBlank(d.categoryL1()) ? d.categoryL1() : str(payload.get("l1"), null);
                String eg = notBlank(d.emergingGroup()) ? d.emergingGroup() : str(payload.get("emerging_group"), "none");
                int cost = d.learnCost() != null ? d.learnCost() : payload.get("learn_cost") instanceof Number n ? n.intValue() : 2;
                if (!TYPES.contains(type) || l1 == null || !MarketService.L1_CN.containsKey(l1) || !GROUPS.contains(eg) || cost < 1 || cost > 5) {
                    throw ApiException.bad("新技能需要有效的 skillType / categoryL1 / emergingGroup / learnCost(1–5)");
                }
                String nameKey = NormKey.of(sn);
                if (nameKey.isEmpty()) {
                    throw ApiException.bad("skillName 规范化后不能为空");
                }
                if (snap.dict.lookup(nameKey).matched()) {
                    throw ApiException.conflict("字典里已有同名技能，请改用 merge");
                }
                ensureAliasFree(normKey, 0);
                if (!nameKey.equals(normKey) && !nameKey.isEmpty()) {
                    ensureAliasFree(nameKey, 0);
                }
                newId = nextSkillId();
                if (batch) {
                    jdbc.update("INSERT INTO skill_candidate_online (skill_id, skill_name, skill_type, category_l1, emerging_group, learn_cost, status, "
                                    + "approved_by, approved_at, norm_key, source) VALUES (?, ?, ?, ?, ?, ?, 'approved', ?, NOW(), ?, 'batch')",
                            newId, sn, type, l1, eg, cost, admin, normKey);
                } else {
                    jdbc.update("UPDATE skill_candidate_online SET skill_id = ?, skill_name = ?, skill_type = ?, category_l1 = ?, emerging_group = ?, "
                            + "learn_cost = ?, status = 'approved', approved_by = ?, approved_at = NOW() WHERE id = ?", newId, sn, type, l1, eg, cost, admin, onlineId);
                }
                alias(normKey, newId, "alias", "新技能审批：" + sn, admin);
                if (!nameKey.equals(normKey) && !nameKey.isEmpty()) {
                    alias(nameKey, newId, "alias", "新技能审批：" + sn, admin);
                }
            }
            case "merge" -> {
                SkillDict.Skill target = snap.dict.skill(d.skillId());
                if (target == null || !target.active()) {
                    throw ApiException.bad("merge 需要有效的 skillId");
                }
                ensureAliasFree(normKey, 0);
                alias(normKey, target.id(), "alias", reason != null ? reason : "并入 " + target.name(), admin);
                decision(batch, onlineId, normKey, name, "merged", target.id(), admin);
            }
            case "block" -> {
                ensureAliasFree(normKey, 0);
                alias(normKey, null, "block", reason != null ? reason : "非技能，拉黑", admin);
                decision(batch, onlineId, normKey, name, "blocked", null, admin);
            }
            case "reject" -> decision(batch, onlineId, normKey, name, "rejected", null, admin);
            default -> throw ApiException.bad("action 只能是 approve_new / merge / block / reject");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("skillId", newId != null ? newId : "merge".equals(d.action()) ? d.skillId() : null);
        return out;
    }

    private void decision(boolean batch, Long onlineId, String normKey, String name, String status, String mergedId, String admin) {
        if (batch) {
            jdbc.update("INSERT INTO skill_candidate_online (skill_name, status, approved_by, approved_at, norm_key, source, merged_skill_id) "
                    + "VALUES (?, ?, ?, NOW(), ?, 'batch', ?)", name.length() > 191 ? name.substring(0, 191) : name, status, admin, normKey, mergedId);
        } else {
            jdbc.update("UPDATE skill_candidate_online SET status = ?, merged_skill_id = ?, approved_by = ?, approved_at = NOW() WHERE id = ?",
                    status, mergedId, admin, onlineId);
        }
    }

    private long alias(String normKey, String skillId, String action, String reason, String admin) {
        org.springframework.jdbc.support.GeneratedKeyHolder kh = new org.springframework.jdbc.support.GeneratedKeyHolder();
        jdbc.update(con -> {
            java.sql.PreparedStatement ps = con.prepareStatement("INSERT INTO skill_alias_pending (norm_key, skill_id, action, reason, status, "
                    + "approved_by, approved_at) VALUES (?, ?, ?, ?, 'approved', ?, NOW())", java.sql.Statement.RETURN_GENERATED_KEYS);
            ps.setString(1, normKey);
            ps.setString(2, skillId);
            ps.setString(3, action);
            ps.setString(4, reason);
            ps.setString(5, admin);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    /** 新 SK 编号 = 字典与已审批候选里最大的 SK 数字 + 1。 */
    private String nextSkillId() {
        long max = 0;
        List<String> ids = new ArrayList<>(index.get().dict.skills.keySet());
        ids.addAll(jdbc.queryForList("SELECT skill_id FROM skill_candidate_online WHERE skill_id IS NOT NULL", String.class));
        try {
            ids.addAll(jdbc.queryForList("SELECT skill_id FROM ji_ads.dim_skill", String.class));
        } catch (Exception ignored) {
            // 回流表不存在时只看内存字典
        }
        for (String id : ids) {
            if (id != null && id.matches("SK\\d+")) {
                max = Math.max(max, Long.parseLong(id.substring(2)));
            }
        }
        return String.format("SK%04d", max + 1);
    }

    // ---------------------------------------------------------------- 别名与黑名单

    public List<Map<String, Object>> aliases(String status) {
        Snapshot snap = index.get();
        List<Map<String, Object>> rows = status == null || status.isBlank()
                ? jdbc.queryForList("SELECT * FROM skill_alias_pending ORDER BY id DESC")
                : jdbc.queryForList("SELECT * FROM skill_alias_pending WHERE status = ? ORDER BY id DESC", status);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = Rows.camel(r);
            SkillDict.Skill k = snap.dict.skill((String) r.get("skill_id"));
            m.put("skillName", k == null ? null : k.name());
            out.add(m);
        }
        return out;
    }

    /** 管理员直接提交的别名 / 黑名单规则即时生效（status=approved）。 */
    public Map<String, Object> addAlias(String text, String skillId, String action, String reason, String admin) {
        synchronized (govLock) {
            return tx.execute(status -> addAliasInTx(text, skillId, action, reason, admin));
        }
    }

    private Map<String, Object> addAliasInTx(String text, String skillId, String action, String reason, String admin) {
        String key = NormKey.of(text);
        if (key.isEmpty() || key.length() > 191) {
            throw ApiException.bad("text 规范化后为空或过长");
        }
        if ("alias".equals(action)) {
            SkillDict.Skill k = index.get().dict.skill(skillId);
            if (k == null || !k.active()) {
                throw ApiException.bad("alias 需要有效的 skillId");
            }
        } else if ("block".equals(action)) {
            skillId = null;
        } else {
            throw ApiException.bad("action 只能是 alias / block");
        }
        ensureAliasFree(key, 0);
        long id = alias(key, skillId, action, reason == null ? null : reason.length() > 500 ? reason.substring(0, 500) : reason, admin);
        return aliasRow(id);
    }

    /** 同一规范化写法只能有一条生效规则：字典已映射 / 已拉黑 / 已有待审或已批申请时 409（selfId 为正在审批的那条）。 */
    private void ensureAliasFree(String key, long selfId) {
        SkillDict.Hit h = index.get().dict.lookup(key);
        if (h.matched()) {
            SkillDict.Skill k = index.get().dict.skill(h.skillId());
            throw ApiException.conflict("该写法已映射到 " + (k == null ? h.skillId() : k.name()));
        }
        if ("blocked".equals(h.status())) {
            throw ApiException.conflict("该写法已在黑名单中");
        }
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending WHERE norm_key = ? AND status IN ('pending', 'approved') AND id <> ?",
                Integer.class, key, selfId);
        if (n != null && n > 0) {
            throw ApiException.conflict("已有相同写法的别名申请");
        }
    }

    /** 契约外的补充接口：审批 pending 的别名申请（approve → approved，reject → rejected）。 */
    public Map<String, Object> decideAlias(long id, String action, String admin) {
        synchronized (govLock) {
            return tx.execute(status -> decideAliasInTx(id, action, admin));
        }
    }

    private Map<String, Object> decideAliasInTx(long id, String action, String admin) {
        String st = switch (action == null ? "" : action) {
            case "approve" -> "approved";
            case "reject" -> "rejected";
            default -> throw ApiException.bad("action 只能是 approve / reject");
        };
        if ("approved".equals(st)) {
            List<String> key = jdbc.queryForList("SELECT norm_key FROM skill_alias_pending WHERE id = ? AND status = 'pending'", String.class, id);
            if (!key.isEmpty()) {
                ensureAliasFree(key.get(0), id);
            }
        }
        int n = jdbc.update("UPDATE skill_alias_pending SET status = ?, approved_by = ?, approved_at = NOW() WHERE id = ? AND status = 'pending'",
                st, admin, id);
        if (n == 0) {
            Integer exists = jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending WHERE id = ?", Integer.class, id);
            throw exists != null && exists > 0 ? ApiException.conflict("该申请已处理") : ApiException.notFound("申请不存在");
        }
        return aliasRow(id);
    }

    private Map<String, Object> aliasRow(long id) {
        Map<String, Object> m = Rows.camel(jdbc.queryForMap("SELECT * FROM skill_alias_pending WHERE id = ?", id));
        SkillDict.Skill k = index.get().dict.skill((String) m.get("skillId"));
        m.put("skillName", k == null ? null : k.name());
        return m;
    }

    // ---------------------------------------------------------------- 看板

    public List<Map<String, Object>> llmEval() {
        return Rows.camel(safe("SELECT * FROM ji_ads.ads_llm_eval ORDER BY created_at DESC, composite_score DESC"));
    }

    public Map<String, Object> quality() {
        List<Map<String, Object>> checks = Rows.camel(safe("SELECT * FROM ji_ads.ads_data_quality ORDER BY passed, severity, check_id"));
        Snapshot snap = index.get();
        List<Map<String, Object>> tables = new ArrayList<>();
        if (snap.batch != null) {
            for (Map<String, Object> r : safe("SELECT table_name, row_count, finished_at FROM ji_ads.ads_sync_batch WHERE batch_id = ? ORDER BY table_name",
                    snap.batch.batchId())) {
                tables.add(Map.of("tableName", r.get("table_name"), "rowCount", r.get("row_count"), "finishedAt", Rows.value(r.get("finished_at"))));
            }
        }
        return Map.of("checks", checks, "tables", tables);
    }

    public Map<String, Object> pipeline(Integer days) {
        int d = days == null ? 7 : Math.max(1, Math.min(365, days));
        List<Map<String, Object>> runs = new ArrayList<>();
        for (Map<String, Object> r : safe("SELECT dt, node, event, detail, logged_at, host FROM ji_ads.pipeline_run_log "
                + "WHERE logged_at >= NOW() - INTERVAL ? DAY ORDER BY logged_at DESC, id DESC LIMIT 500", d)) {
            runs.add(Rows.camel(r));
        }
        List<Map<String, Object>> batches = new ArrayList<>();
        for (Map<String, Object> r : safe("SELECT batch_id, MIN(dt) dt, MIN(export_mode) export_mode, COUNT(*) tables, MAX(finished_at) finished_at "
                + "FROM ji_ads.ads_sync_batch GROUP BY batch_id ORDER BY finished_at DESC LIMIT 50")) {
            batches.add(Rows.camel(r));
        }
        return Map.of("runs", runs, "batches", batches);
    }

    private List<Map<String, Object>> safe(String sql, Object... args) {
        try {
            return jdbc.queryForList(sql, args);
        } catch (org.springframework.jdbc.BadSqlGrammarException e) {
            return new ArrayList<>();
        }
    }

    // ---------------------------------------------------------------- 导出（pull_review --from-dir 的降级包）

    public byte[] exportZip() {
        String[][] pulls = {
                {"review_record", "SELECT id AS review_id, round_id, job_id, skill_id, skill_name, verdict, corrected_skill_id, level, evidence, reviewer, reviewed_at "
                        + "FROM llm_review_record ORDER BY id"},
                {"gov_alias", "SELECT id AS change_id, norm_key, skill_id, action, reason, approved_by, approved_at "
                        + "FROM skill_alias_pending WHERE status = 'approved' ORDER BY id"},
                {"gov_skill", "SELECT skill_id, skill_name, skill_type, category_l1, category_l2, emerging_group, learn_cost, approved_by, approved_at "
                        + "FROM skill_candidate_online WHERE status = 'approved' AND skill_id IS NOT NULL ORDER BY id"}};
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bos, StandardCharsets.UTF_8)) {
            for (String[] p : pulls) {
                zip.putNextEntry(new ZipEntry(p[0] + ".jsonl"));
                for (Map<String, Object> r : jdbc.queryForList(p[1])) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    r.forEach((k, v) -> row.put(k, v instanceof Timestamp ts ? ts.toLocalDateTime().format(TS)
                            : v instanceof LocalDateTime t ? t.format(TS) : v));
                    zip.write((Rows.toJson(row) + "\n").getBytes(StandardCharsets.UTF_8));
                }
                zip.closeEntry();
            }
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
        return bos.toByteArray();
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    private static String str(Object v, String dflt) {
        return v instanceof String s && !s.isBlank() ? s : dflt;
    }
}
