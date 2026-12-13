package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.Snapshot;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 学生意向岗位备选池与投递状态管理。 */
@Service
public class BookmarkService {
    static final int MAX_BOOKMARKS = 100;
    static final Set<String> STATUSES = Set.of("saved", "applied", "interview", "offer");
    private static final String TABLE_NOT_READY_MSG = "备选池表尚未初始化，请先执行 sql/mariadb/migrate_v04_bookmarks.sql";

    private final JdbcTemplate jdbc;
    private final IndexService index;
    private final JobService jobService;

    public BookmarkService(JdbcTemplate jdbc, IndexService index, JobService jobService) {
        this.jdbc = jdbc;
        this.index = index;
        this.jobService = jobService;
    }

    public record BookmarkReq(String jobId, String status, String note) {
    }

    /** 查询当前用户的岗位备选池（支持按投递状态筛选），附带岗位摘要、当前匹配度与各状态计数。 */
    public Map<String, Object> list(long userId, String statusFilter) {
        String filter = null;
        if (statusFilter != null && !statusFilter.isBlank()) {
            filter = validStatus(statusFilter, false);
        }

        Map<String, Integer> counts = zeroCounts();
        List<Map<String, Object>> rows;
        try {
            if (filter == null) {
                rows = jdbc.queryForList(
                        "SELECT job_id, status, note, created_at, updated_at FROM student_job_bookmark "
                                + "WHERE user_id = ? ORDER BY updated_at DESC, created_at DESC, job_id ASC",
                        userId);
                for (Map<String, Object> r : rows) {
                    String st = Rows.str(r.get("status"));
                    counts.put("all", counts.get("all") + 1);
                    if (st != null && counts.containsKey(st)) {
                        counts.put(st, counts.get(st) + 1);
                    }
                }
            } else {
                for (Map<String, Object> r : jdbc.queryForList(
                        "SELECT status, COUNT(*) AS cnt FROM student_job_bookmark WHERE user_id = ? GROUP BY status",
                        userId)) {
                    String st = Rows.str(r.get("status"));
                    int cnt = Rows.intOr(r.get("cnt"), 0);
                    counts.put("all", counts.get("all") + cnt);
                    if (st != null && counts.containsKey(st)) {
                        counts.put(st, counts.get(st) + cnt);
                    }
                }
                rows = jdbc.queryForList(
                        "SELECT job_id, status, note, created_at, updated_at FROM student_job_bookmark "
                                + "WHERE user_id = ? AND status = ? ORDER BY updated_at DESC, created_at DESC, job_id ASC",
                        userId, filter);
            }
        } catch (BadSqlGrammarException e) {
            return notReadyResponse();
        }

        if (rows.isEmpty()) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("tableReady", true);
            out.put("items", List.of());
            out.put("counts", counts);
            return out;
        }

        List<String> jobIds = rows.stream().map(r -> Rows.str(r.get("job_id"))).toList();
        Map<String, Map<String, Object>> briefById = new HashMap<>();
        try {
            for (Map<String, Object> b : jobService.briefsByIds(jobIds)) {
                briefById.put(Rows.str(b.get("jobId")), b);
            }
        } catch (BadSqlGrammarException ignored) {
            // 数仓回流表尚未就绪时，仍返回备选池记录并标记 available = false
        }

        Snapshot snap = index.get();
        Set<String> mine = new HashSet<>(jdbc.queryForList(
                "SELECT skill_id FROM student_skill_profile WHERE user_id = ?", String.class, userId));
        List<String> eduRows = jdbc.queryForList(
                "SELECT education_level FROM student_target WHERE user_id = ?", String.class, userId);
        int defaultRank = snap.eduRank.getOrDefault("本科", 2);
        int myRank = eduRows.isEmpty() || !JobService.notBlank(eduRows.get(0))
                ? defaultRank
                : snap.eduRank.getOrDefault(eduRows.get(0), defaultRank);

        List<Map<String, Object>> items = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            String jobId = Rows.str(r.get("job_id"));
            Map<String, Object> brief = briefById.get(jobId);
            Snapshot.Job snapJob = snap.jobById.get(jobId);
            boolean available = brief != null;

            Map<String, Object> m = new LinkedHashMap<>();
            if (brief != null) {
                m.putAll(brief);
            } else {
                m.put("jobId", jobId);
            }
            m.put("status", Rows.str(r.get("status")));
            m.put("note", Rows.str(r.get("note")));
            m.put("createdAt", Rows.value(r.get("created_at")));
            m.put("updatedAt", Rows.value(r.get("updated_at")));
            m.put("available", available);

            Double matchScore = null;
            Double salaryPct = null;
            Boolean eduOk = null;
            if (available) {
                if (snapJob != null) {
                    if (snapJob.lvTotal() > 0) {
                        matchScore = Rows.round(JobService.score(snapJob, mine), 4);
                    }
                    double[] pct = snap.salaryPct(snapJob.city(), snapJob.category(), snapJob.salaryAvg());
                    salaryPct = pct == null ? null : Rows.round(pct[0], 4);
                    eduOk = snapJob.eduRank() <= myRank;
                } else {
                    double[] pct = snap.salaryPct(Rows.str(brief.get("city")), Rows.str(brief.get("jobCategory")),
                            Rows.lng(brief.get("salaryAvg")));
                    salaryPct = pct == null ? null : Rows.round(pct[0], 4);
                    String jobEdu = Rows.str(brief.get("educationLevel"));
                    if (jobEdu != null && snap.eduRank.containsKey(jobEdu)) {
                        eduOk = snap.eduRank.get(jobEdu) <= myRank;
                    }
                }
            }
            m.put("matchScore", matchScore);
            m.put("salaryPct", salaryPct);
            m.put("eduOk", eduOk);
            items.add(m);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tableReady", true);
        out.put("items", items);
        out.put("counts", counts);
        return out;
    }

    /** 收藏岗位或更新已有收藏（UPSERT）；每用户上限 100 条。 */
    @Transactional
    public Map<String, Object> save(long userId, BookmarkReq req) {
        if (req == null) {
            throw ApiException.bad("参数错误");
        }
        String jobId = validJobId(req.jobId());
        String status = validStatus(req.status(), true);
        String note = normalizeNote(req.note());

        ensureJobExists(jobId);

        // 按用户行锁串行化备选池上限校验与写入，防止并发 TOCTOU 突破 100 条上限
        jdbc.queryForList("SELECT id FROM sys_user WHERE id = ? FOR UPDATE", userId);
        try {
            Integer existing = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ? AND job_id = ?",
                    Integer.class, userId, jobId);
            if (existing == null || existing == 0) {
                Integer total = jdbc.queryForObject(
                        "SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?",
                        Integer.class, userId);
                if (total != null && total >= MAX_BOOKMARKS) {
                    throw ApiException.conflict("备选池最多收藏 " + MAX_BOOKMARKS + " 个岗位");
                }
            }
            jdbc.update("INSERT INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?) "
                            + "ON DUPLICATE KEY UPDATE status = VALUES(status), note = VALUES(note), updated_at = NOW()",
                    userId, jobId, status, note);
        } catch (BadSqlGrammarException e) {
            throw ApiException.unavailable(TABLE_NOT_READY_MSG);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("status", status);
        out.put("note", note);
        out.put("bookmarked", true);
        return out;
    }

    /** 更新收藏的投递状态与/或备注（仅限本人记录，不存在返回 404）。 */
    @Transactional
    public Map<String, Object> update(long userId, BookmarkReq req) {
        if (req == null) {
            throw ApiException.bad("参数错误");
        }
        String jobId = validJobId(req.jobId());
        String reqStatus = req.status() == null ? null : validStatus(req.status(), false);
        boolean hasNote = req.note() != null;
        String reqNote = hasNote ? normalizeNote(req.note()) : null;

        String finalStatus;
        String finalNote;
        try {
            List<Map<String, Object>> rows = jdbc.queryForList(
                    "SELECT status, note FROM student_job_bookmark WHERE user_id = ? AND job_id = ? FOR UPDATE",
                    userId, jobId);
            if (rows.isEmpty()) {
                throw ApiException.notFound("收藏记录不存在");
            }
            finalStatus = reqStatus != null ? reqStatus : Rows.str(rows.get(0).get("status"));
            finalNote = hasNote ? reqNote : Rows.str(rows.get(0).get("note"));
            int updated = jdbc.update(
                    "UPDATE student_job_bookmark SET status = ?, note = ?, updated_at = NOW() WHERE user_id = ? AND job_id = ?",
                    finalStatus, finalNote, userId, jobId);
            if (updated <= 0) {
                throw ApiException.notFound("收藏记录不存在");
            }
        } catch (BadSqlGrammarException e) {
            throw ApiException.unavailable(TABLE_NOT_READY_MSG);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("status", finalStatus);
        out.put("note", finalNote);
        return out;
    }

    /** 取消收藏（仅限本人记录，幂等）。 */
    public Map<String, Object> delete(long userId, String rawJobId) {
        String jobId = validJobId(rawJobId);
        int n;
        try {
            n = jdbc.update("DELETE FROM student_job_bookmark WHERE user_id = ? AND job_id = ?", userId, jobId);
        } catch (BadSqlGrammarException e) {
            throw ApiException.unavailable(TABLE_NOT_READY_MSG);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("jobId", jobId);
        out.put("deleted", n > 0);
        return out;
    }

    private void ensureJobExists(String jobId) {
        Snapshot snap = index.get();
        if (snap != null && snap.jobById.containsKey(jobId)) {
            return;
        }
        Integer cnt;
        try {
            cnt = jdbc.queryForObject("SELECT COUNT(*) FROM ji_ads.srv_job_detail WHERE job_id = ?", Integer.class, jobId);
        } catch (BadSqlGrammarException e) {
            throw ApiException.unavailable("岗位数据表尚未初始化");
        }
        if (cnt == null || cnt <= 0) {
            throw ApiException.notFound("岗位不存在");
        }
    }

    private static String validJobId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw ApiException.bad("jobId 不能为空");
        }
        String id = raw.strip();
        if (id.length() > 191) {
            throw ApiException.bad("jobId 长度不能超过 191");
        }
        return id;
    }

    private static String validStatus(String raw, boolean defaultToSaved) {
        if (raw == null || raw.isBlank()) {
            if (defaultToSaved) {
                return "saved";
            }
            throw ApiException.bad("status 只能是 saved / applied / interview / offer");
        }
        String st = raw.strip();
        if (!STATUSES.contains(st)) {
            throw ApiException.bad("status 只能是 saved / applied / interview / offer");
        }
        return st;
    }

    private static String normalizeNote(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.strip();
        if (s.length() > 255) {
            throw ApiException.bad("备注不能超过 255 字");
        }
        return s.isEmpty() ? null : s;
    }

    private static Map<String, Object> notReadyResponse() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tableReady", false);
        out.put("items", List.of());
        out.put("counts", zeroCounts());
        return out;
    }

    private static Map<String, Integer> zeroCounts() {
        Map<String, Integer> c = new LinkedHashMap<>();
        c.put("all", 0);
        c.put("saved", 0);
        c.put("applied", 0);
        c.put("interview", 0);
        c.put("offer", 0);
        return c;
    }
}
