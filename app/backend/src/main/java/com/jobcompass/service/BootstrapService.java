package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 启动引导：① 无 admin 且 JI_ADMIN_PASSWORD 非空时建管理员；② 载入内存索引；
 * ③ 只要 JI_DEMO_LOGIN=true（不限 demo / datax 模式），确保共享体验学生 demo 并预置技能档案、求职目标、
 * 意向备选岗位与初始学习路线；
 * ④ 仅当回流最新批次 export_mode=demo（演示数据）时，治理表为空则灌少量演示内容
 * （1 个校验轮次、几条线上新技能候选与别名申请），绝不污染真实 datax 数据的治理表。
 * 数据库暂时连不上时不阻塞启动，由索引的 60 秒巡检在重载成功后补做。
 */
@Service
public class BootstrapService {
    private static final Logger log = LoggerFactory.getLogger(BootstrapService.class);

    private static final String[][] DEMO_PRESET_SKILLS = {
            {"Python", "proficient"}, {"SQL", "proficient"}, {"MySQL", "familiar"},
            {"Linux", "familiar"}, {"Shell", "proficient"}, {"Java", "familiar"}
    };

    private record DemoSeedResult(Long uid, boolean bookmarksChecked) {
    }

    private final JdbcTemplate jdbc;
    private final IndexService index;
    private final AdminService admin;
    private final AppProps props;
    private final CareerService career;
    private final PlatformTransactionManager txManager;
    private final Object demoLock = new Object();
    private volatile boolean adminChecked;
    private volatile boolean demoBookmarksChecked;
    private volatile boolean demoBookmarkTableWarned;

    public BootstrapService(JdbcTemplate jdbc, IndexService index, AdminService admin, AppProps props) {
        this(jdbc, index, admin, props, null, null);
    }

    public BootstrapService(JdbcTemplate jdbc, IndexService index, AdminService admin, AppProps props, CareerService career) {
        this(jdbc, index, admin, props, career, null);
    }

    @Autowired
    public BootstrapService(JdbcTemplate jdbc, IndexService index, AdminService admin, AppProps props, CareerService career,
                            @Autowired(required = false) PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.index = index;
        this.admin = admin;
        this.props = props;
        this.career = career;
        this.txManager = txManager;
        index.onReload(this::afterReload);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void start() {
        try {
            index.reload();
        } catch (Exception e) {
            log.warn("启动时载入索引失败（60 秒后重试）：{}", e.getMessage());
        }
    }

    private void afterReload(Snapshot snap) {
        ensureAdmin();
        if (props.demoLogin()) {
            ensureDemoUser(snap);
        }
        if (snap.demo()) {
            seedGovernance(snap);
        }
    }

    /**
     * 一键重置演示体验账号（仅 demo 用户）：清空其技能档案、求职目标、学习路线、问数会话与备选池，
     * 并重新预置干净的技能档案、目标、4 条真实备选岗位及初始学习路线。
     */
    public Map<String, Object> resetDemoUser() {
        if (!props.demoLogin()) {
            throw ApiException.forbidden("演示登录未开启");
        }
        Snapshot snap = index.get();
        if (snap == null) {
            snap = Snapshot.empty();
        }
        final Snapshot targetSnap = snap;
        synchronized (demoLock) {
            DemoSeedResult res = txManager != null
                    ? new TransactionTemplate(txManager).execute(st -> resetDemoDb(targetSnap))
                    : resetDemoDb(targetSnap);
            if (res != null) {
                demoBookmarksChecked = res.bookmarksChecked();
                if (res.uid() != null) {
                    ensureDemoPlan(targetSnap, res.uid());
                }
            }
        }
        log.info("已重置演示账号 {} 的档案、备选池、学习路线与问数会话", AuthService.DEMO_USER);
        return Map.of("reset", true, "username", AuthService.DEMO_USER);
    }

    private DemoSeedResult resetDemoDb(Snapshot snap) {
        List<Long> ids = jdbc.queryForList("SELECT id FROM sys_user WHERE username = ? FOR UPDATE", Long.class, AuthService.DEMO_USER);
        Long uid = ids.isEmpty() ? null : ids.get(0);
        if (uid != null) {
            jdbc.update("DELETE FROM student_skill_profile WHERE user_id = ?", uid);
            jdbc.update("DELETE FROM student_target WHERE user_id = ?", uid);
            jdbc.update("DELETE i FROM learning_plan_item i JOIN learning_plan p ON p.id = i.plan_id WHERE p.user_id = ?", uid);
            jdbc.update("DELETE FROM learning_plan WHERE user_id = ?", uid);
            jdbc.update("DELETE m FROM agent_chat_message m JOIN agent_chat_session s ON s.id = m.session_id WHERE s.user_id = ?", uid);
            jdbc.update("DELETE FROM agent_chat_session WHERE user_id = ?", uid);
            try {
                jdbc.update("DELETE FROM student_job_bookmark WHERE user_id = ?", uid);
            } catch (BadSqlGrammarException e) {
                if (!demoBookmarkTableWarned) {
                    demoBookmarkTableWarned = true;
                    log.info("student_job_bookmark 尚未建表，跳过清理演示备选池");
                }
            }
        }
        return ensureDemoUserBase(snap, true);
    }

    private void ensureAdmin() {
        if (adminChecked) {
            return;
        }
        Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class);
        if (n != null && n == 0) {
            if (AppProps.notBlank(props.adminPassword())) {
                jdbc.update("INSERT IGNORE INTO sys_user (username, password_hash, display_name, role) VALUES ('admin', ?, '管理员', 'admin')",
                        new BCryptPasswordEncoder().encode(props.adminPassword()));
                log.info("已创建管理员账号 admin");
            } else {
                log.warn("未设置 JI_ADMIN_PASSWORD，未创建管理员账号 admin");
            }
        }
        adminChecked = true;
    }

    private void ensureDemoUser(Snapshot snap) {
        Snapshot targetSnap = snap == null ? Snapshot.empty() : snap;
        synchronized (demoLock) {
            DemoSeedResult res = ensureDemoUserBase(targetSnap, false);
            if (res.bookmarksChecked()) {
                demoBookmarksChecked = true;
            }
            if (res.uid() != null) {
                ensureDemoPlan(targetSnap, res.uid());
            }
        }
    }

    private DemoSeedResult ensureDemoUserBase(Snapshot snap, boolean forceBookmarks) {
        if (snap == null) {
            snap = Snapshot.empty();
        }
        byte[] rnd = new byte[24];
        new SecureRandom().nextBytes(rnd);
        jdbc.update("INSERT IGNORE INTO sys_user (username, password_hash, display_name, role, login_enabled) VALUES (?, ?, '小林（演示）', 'student', 0)",
                AuthService.DEMO_USER, new BCryptPasswordEncoder().encode(Base64.getEncoder().encodeToString(rnd)));
        Long uid = jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER);
        if (uid == null) {
            return new DemoSeedResult(null, false);
        }
        Integer has = jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM student_skill_profile WHERE user_id = ?) "
                + "+ (SELECT COUNT(*) FROM student_target WHERE user_id = ?)", Integer.class, uid, uid);
        if ((has == null || has == 0) && (!snap.dict.skills.isEmpty() || !snap.jobs.isEmpty())) {
            for (String[] p : DEMO_PRESET_SKILLS) {
                String id = byName(snap, p[0]);
                if (id != null) {
                    jdbc.update("INSERT IGNORE INTO student_skill_profile (user_id, skill_id, level, source) VALUES (?, ?, ?, 'demo')", uid, id, p[1]);
                }
            }
            jdbc.update("INSERT IGNORE INTO student_target (user_id, category, region_scope, education_level) VALUES (?, 'data_bigdata', '一线', '本科')", uid);
            log.info("已预置演示学生 demo 的技能档案与目标");
        }
        boolean bmChecked = ensureDemoBookmarks(snap, uid, forceBookmarks);
        return new DemoSeedResult(uid, bmChecked);
    }

    private void ensureDemoPlan(Snapshot snap, long uid) {
        if (career == null || snap.jobs.isEmpty()) {
            return;
        }
        if (!snap.categoryCn.isEmpty() && !snap.categoryCn.containsKey("data_bigdata")) {
            return;
        }
        try {
            Integer plans = jdbc.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, uid);
            if (plans == null || plans == 0) {
                career.createPlan(uid, new CareerService.DiagnoseReq("data_bigdata", "一线", "本科", null, 0.6, 8, 12));
                log.info("已预置演示账号初始学习路线");
            }
        } catch (Exception e) {
            log.warn("预置演示学习路线失败：{}", e.getMessage());
        }
    }

    private boolean ensureDemoBookmarks(Snapshot snap, long uid, boolean forceBookmarks) {
        if ((!forceBookmarks && demoBookmarksChecked) || snap.jobs.isEmpty()) {
            return !forceBookmarks && demoBookmarksChecked;
        }
        try {
            Integer existing = jdbc.queryForObject(
                    "SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, uid);
            if (existing != null && existing > 0) {
                return true;
            }
            Set<String> presetSkillIds = new HashSet<>();
            for (String[] p : DEMO_PRESET_SKILLS) {
                String id = byName(snap, p[0]);
                if (id != null) {
                    presetSkillIds.add(id);
                }
            }
            Comparator<Snapshot.Job> jobRanker = Comparator
                    .comparingInt((Snapshot.Job j) -> j.eduRank() <= 2 ? 0 : 1)
                    .thenComparing(Comparator.comparingInt((Snapshot.Job j) -> presetSkillOverlap(j, presetSkillIds)).reversed())
                    .thenComparing(Comparator.comparingLong((Snapshot.Job j) -> j.salaryAvg() == null ? Long.MIN_VALUE : j.salaryAvg()).reversed())
                    .thenComparing(Snapshot.Job::jobId);

            List<Snapshot.Job> primary = snap.jobs.stream()
                    .filter(j -> "data_bigdata".equals(j.category())
                            && j.jobId() != null && !j.jobId().isBlank()
                            && j.lvTotal() > 0
                            && j.salaryAvg() != null && j.salaryAvg() > 0)
                    .sorted(jobRanker)
                    .toList();

            List<String> picked = new ArrayList<>(4);
            Set<String> pickedIds = new HashSet<>();
            Set<String> seenCompanies = new HashSet<>();

            pickFromPool(primary, picked, pickedIds, seenCompanies, 4);
            if (picked.size() < 4) {
                List<Snapshot.Job> fallback = snap.jobs.stream()
                        .filter(j -> j.jobId() != null && !j.jobId().isBlank()
                                && j.lvTotal() > 0
                                && !pickedIds.contains(j.jobId()))
                        .sorted(Comparator
                                .comparingInt((Snapshot.Job j) -> "data_bigdata".equals(j.category()) ? 0 : 1)
                                .thenComparing(jobRanker))
                        .toList();
                pickFromPool(fallback, picked, pickedIds, seenCompanies, 4);
            }

            if (picked.isEmpty()) {
                return false;
            }

            String[][] templates = {
                    {"interview", "一面已约，重点复习数仓分层建模与 SQL 窗口函数"},
                    {"applied", "已投递，岗位与当前 Python/SQL 栈高度匹配"},
                    {"saved", "高薪冲刺岗，计划补齐 Spark/Flink 后投递"},
                    {"saved", "备选对比岗，用于横向对比核心技能门槛"}
            };
            for (int i = 0; i < picked.size(); i++) {
                jdbc.update("INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)",
                        uid, picked.get(i), templates[i][0], templates[i][1]);
            }
            log.info("已预置 {} 条演示账号意向备选岗位", picked.size());
            return true;
        } catch (BadSqlGrammarException e) {
            if (!demoBookmarkTableWarned) {
                demoBookmarkTableWarned = true;
                log.info("student_job_bookmark 尚未建表，跳过演示备选池预置");
            }
            return false;
        }
    }

    private static int presetSkillOverlap(Snapshot.Job j, Set<String> presetSkillIds) {
        if (presetSkillIds.isEmpty() || j.lv() == null || j.lv().isEmpty()) {
            return 0;
        }
        int overlap = 0;
        for (String sid : j.lv().keySet()) {
            if (presetSkillIds.contains(sid)) {
                overlap++;
            }
        }
        return overlap;
    }

    private static void pickFromPool(List<Snapshot.Job> pool, List<String> picked,
                                     Set<String> pickedIds, Set<String> seenCompanies, int limit) {
        for (Snapshot.Job j : pool) {
            if (picked.size() >= limit) {
                return;
            }
            String comp = j.company() == null ? "" : j.company().strip();
            if (!comp.isEmpty() && !pickedIds.contains(j.jobId()) && seenCompanies.add(comp)) {
                pickedIds.add(j.jobId());
                picked.add(j.jobId());
            }
        }
        for (Snapshot.Job j : pool) {
            if (picked.size() >= limit) {
                return;
            }
            if (pickedIds.add(j.jobId())) {
                picked.add(j.jobId());
            }
        }
    }

    private static String byName(Snapshot snap, String name) {
        String k = NormKey.of(name);
        return snap.dict.skills.values().stream().filter(s -> s.active() && NormKey.of(s.name()).equals(k)).map(SkillDict.Skill::id)
                .findFirst().orElse(null);
    }

    private void seedGovernance(Snapshot snap) {
        Integer rounds = jdbc.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class);
        if (rounds != null && rounds == 0) {
            seedRound(snap);
        }
        Integer online = jdbc.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class);
        if (online != null && online == 0) {
            // 虚构但合理的新技术名（演示用，不对应任何真实产品）
            String[][] cands = {{"FlowMind", "熟悉 FlowMind 等 Agent 编排框架者优先", "7"}, {"VecLake", "了解 VecLake 向量数据湖的使用", "4"},
                    {"PromptOps", "有 PromptOps 平台提示词管理经验", "3"}, {"EvalHub", "能使用 EvalHub 搭建大模型评测流程", "2"}};
            int n = 0;
            for (String[] c : cands) {
                String key = NormKey.of(c[0]);
                if (snap.dict.lookup(key).matched()) {
                    continue;
                }
                jdbc.update("INSERT INTO skill_candidate_online (skill_name, skill_type, status, norm_key, source, mention_cnt, sample_evidence) "
                        + "VALUES (?, 'tool', 'pending', ?, 'online', ?, ?)", c[0], key, Integer.parseInt(c[2]), c[1]);
                n++;
            }
            log.info("已灌入 {} 条演示用线上新技能候选", n);
        }
        Integer alias = jdbc.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class);
        if (alias != null && alias == 0) {
            String[][] rows = {{"SpringBoot3", "Spring Boot", "alias", "approved", "版本号写法并入"}, {"pgsql", "PostgreSQL", "alias", "pending", "常见简写"},
                    {"py3", "Python", "alias", "pending", "常见简写"}, {"沟通协调", null, "block", "approved", "通用素质，不是技能"},
                    {"办公软件", null, "block", "pending", "过于笼统"}};
            int n = 0;
            for (String[] r : rows) {
                String key = NormKey.of(r[0]);
                SkillDict.Hit h = snap.dict.lookup(key);
                String target = r[1] == null ? null : byName(snap, r[1]);
                if (h.matched() || "blocked".equals(h.status()) || (r[1] != null && target == null)) {
                    continue;
                }
                boolean approved = "approved".equals(r[3]);
                jdbc.update("INSERT INTO skill_alias_pending (norm_key, skill_id, action, reason, status, approved_by, approved_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, " + (approved ? "NOW()" : "NULL") + ")", key, target, r[2], r[4], r[3], approved ? "admin" : null);
                n++;
            }
            log.info("已灌入 {} 条演示用别名申请", n);
        }
    }

    /** 1 个校验轮次：30 个抽样岗位中已审 12 个，多数 confirmed，少数 rejected / corrected，另有少量 added。 */
    private void seedRound(Snapshot snap) {
        List<String> all = jdbc.queryForList("SELECT DISTINCT job_id FROM ji_ads.srv_job_skill WHERE is_effective = 1", String.class);
        if (all.size() < 30) {
            return;
        }
        String roundId = "R0001";
        List<String> sample = AdminService.sample(all, roundId, 30);
        jdbc.update("INSERT INTO llm_review_round (round_id, name, sample_size, sample_job_ids, created_by, created_at) "
                + "VALUES (?, '第 1 轮抽样校验（演示）', 30, ?, 'admin', NOW() - INTERVAL 1 DAY)", roundId, com.jobcompass.common.Rows.toJson(sample));
        String added = java.util.stream.Stream.of("Git", "Docker", "Linux").map(n -> byName(snap, n)).filter(java.util.Objects::nonNull)
                .findFirst().orElse(null);
        int k = 0;
        for (int i = 0; i < 12; i++) {
            String jobId = sample.get(i);
            List<Map<String, Object>> skills = jdbc.queryForList("SELECT skill_id, level, evidence FROM ji_ads.srv_job_skill "
                    + "WHERE job_id = ? AND is_effective = 1 ORDER BY skill_id", jobId);
            List<Object[]> rows = new ArrayList<>();
            int hoursAgo = 20 - i;
            for (Map<String, Object> s : skills) {
                k++;
                String sid = (String) s.get("skill_id");
                String verdict = "confirmed";
                String corrected = null;
                if (k % 13 == 5) {
                    verdict = "rejected";
                } else if (k % 17 == 8) {
                    corrected = sibling(snap, sid);
                    verdict = corrected == null ? "confirmed" : "corrected";
                }
                rows.add(new Object[]{roundId, jobId, sid, verdict, corrected, s.get("level"), s.get("evidence"), hoursAgo});
            }
            if (i % 4 == 3 && added != null && skills.stream().noneMatch(s -> added.equals(s.get("skill_id")))) {
                rows.add(new Object[]{roundId, jobId, added, "added", null, "preferred", null, hoursAgo});
            }
            jdbc.batchUpdate("INSERT INTO llm_review_record (round_id, job_id, skill_id, verdict, corrected_skill_id, level, evidence, reviewer, reviewed_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, 'admin', NOW() - INTERVAL ? HOUR)", rows);
        }
        admin.refreshStats(roundId);
        log.info("已灌入演示用校验轮次 {}（30 个抽样岗位，已审 12 个）", roundId);
    }

    /** 同一技能大类里的另一个技能（演示 corrected 用）。 */
    private static String sibling(Snapshot snap, String skillId) {
        SkillDict.Skill s = snap.dict.skill(skillId);
        if (s == null || s.l1() == null) {
            return null;
        }
        Map<String, String> byL1 = new HashMap<>();
        snap.dict.skills.values().stream().filter(x -> x.active() && s.l1().equals(x.l1()) && !x.id().equals(skillId))
                .sorted(java.util.Comparator.comparing(SkillDict.Skill::id)).forEach(x -> byL1.putIfAbsent(s.l1(), x.id()));
        return byL1.get(s.l1());
    }
}
