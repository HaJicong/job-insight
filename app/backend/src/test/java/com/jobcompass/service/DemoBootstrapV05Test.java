package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.AuthInterceptor;
import com.jobcompass.security.AuthUser;
import com.jobcompass.security.JwtService;
import com.jobcompass.security.RateLimiter;
import com.jobcompass.web.SystemAuthController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DemoBootstrapV05Test {

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private IndexService index;
    @Mock
    private AdminService admin;
    @Mock
    private CareerService career;

    private static AppProps appProps(boolean demoLogin) {
        return new AppProps("0.5.0", "127.0.0.1", 3306, "", "",
                "test-jwt-secret-key-at-least-32-bytes-long!", "tok", "",
                demoLogin, 20, "", "", "", "", "", 30, 30000);
    }

    private static SkillDict presetSkillDict() {
        return new SkillDict(List.of(
                new SkillDict.Skill("SK_PY", "Python", "language", "lang", "编程语言", "none", 2, "active"),
                new SkillDict.Skill("SK_SQL", "SQL", "language", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK_MYSQL", "MySQL", "tool", "database", "数据库", "none", 2, "active"),
                new SkillDict.Skill("SK_LINUX", "Linux", "tool", "ops", "运维与系统", "none", 2, "active"),
                new SkillDict.Skill("SK_SHELL", "Shell", "language", "lang", "编程语言", "none", 1, "active"),
                new SkillDict.Skill("SK_JAVA", "Java", "language", "lang", "编程语言", "none", 3, "active")
        ), List.of(), Set.of());
    }

    private static Snapshot.Job job(String id, String company, String category, Long salaryAvg) {
        Map<String, Double> lv = Map.of("SK_PY", 1.0, "SK_SQL", 1.0);
        return new Snapshot.Job(id, "大数据工程师-" + id, company, category, "北京", "北京", "一线",
                2, "本科", 0, true, salaryAvg - 2000, salaryAvg + 2000, salaryAvg,
                "2026-05-01", lv, 2.0);
    }

    private static Snapshot snapshot(String exportMode) {
        List<Snapshot.Job> jobs = List.of(
                job("J_BD_1", "星河科技", "data_bigdata", 30000L),
                job("J_BD_2", "云帆数据", "data_bigdata", 28000L),
                job("J_BD_3", "深蓝智能", "data_bigdata", 26000L),
                job("J_BD_4", "极光数科", "data_bigdata", 24000L),
                job("J_BE_1", "青云后端", "backend_dev", 25000L)
        );
        Map<String, Snapshot.Job> byId = new LinkedHashMap<>();
        for (Snapshot.Job j : jobs) {
            byId.put(j.jobId(), j);
        }
        Snapshot.Batch batch = new Snapshot.Batch(100L, "B_V05", "2026-05-01",
                LocalDateTime.of(2026, 5, 1, 12, 0), exportMode);
        return new Snapshot(true, LocalDateTime.of(2026, 5, 1, 12, 0), batch, presetSkillDict(),
                List.of(), Map.of(), Map.of(), Map.of(), jobs, byId, Map.of(), Map.of(),
                Map.of("data_bigdata", "数据/大数据", "backend_dev", "后端/服务端"),
                Map.of("大专", 1, "本科", 2, "硕士", 3));
    }

    private static AtomicReference<Consumer<Snapshot>> captureReloadListener(IndexService idx) {
        AtomicReference<Consumer<Snapshot>> ref = new AtomicReference<>();
        doAnswer(inv -> {
            ref.set(inv.getArgument(0));
            return null;
        }).when(idx).onReload(any());
        return ref;
    }

    private static void assertNoJdbcInvocationContaining(JdbcTemplate targetJdbc, String methodName, String sqlFragment) {
        assertTrue(mockingDetails(targetJdbc).getInvocations().stream()
                        .noneMatch(inv -> inv.getMethod().getName().equals(methodName)
                                && inv.getArguments().length > 0
                                && inv.getArguments()[0] instanceof String sql
                                && sql.contains(sqlFragment)),
                "unexpected jdbc." + methodName + " matching: " + sqlFragment);
    }

    @Test
    void dataxModeWithDemoLoginSeedsDemoUserBookmarksAndInitialPlanWithoutGovernance() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener(index);
        new BootstrapService(jdbc, index, admin, appProps(true), career);
        assertNotNull(listenerRef.get());

        Snapshot dataxSnap = snapshot("datax");
        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);

        listenerRef.get().accept(dataxSnap);

        // 1. Demo user created with login_enabled = 0
        verify(jdbc).update(contains("INSERT IGNORE INTO sys_user"), eq(AuthService.DEMO_USER), anyString());

        // 2. All 6 preset skills + target seeded
        String skillSql = "INSERT IGNORE INTO student_skill_profile (user_id, skill_id, level, source) VALUES (?, ?, ?, 'demo')";
        verify(jdbc).update(skillSql, 42L, "SK_PY", "proficient");
        verify(jdbc).update(skillSql, 42L, "SK_SQL", "proficient");
        verify(jdbc).update(skillSql, 42L, "SK_MYSQL", "familiar");
        verify(jdbc).update(skillSql, 42L, "SK_LINUX", "familiar");
        verify(jdbc).update(skillSql, 42L, "SK_SHELL", "proficient");
        verify(jdbc).update(skillSql, 42L, "SK_JAVA", "familiar");
        verify(jdbc).update("INSERT IGNORE INTO student_target (user_id, category, region_scope, education_level) "
                + "VALUES (?, 'data_bigdata', '一线', '本科')", 42L);

        // 3. 4 real bookmarks seeded
        String bmSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_1"), eq("interview"), anyString());
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_2"), eq("applied"), anyString());
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_3"), eq("saved"), anyString());
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_4"), eq("saved"), anyString());

        // 4. 1 initial learning plan created via CareerService
        ArgumentCaptor<CareerService.DiagnoseReq> reqCap = ArgumentCaptor.forClass(CareerService.DiagnoseReq.class);
        verify(career, times(1)).createPlan(eq(42L), reqCap.capture());
        CareerService.DiagnoseReq planReq = reqCap.getValue();
        assertEquals("data_bigdata", planReq.category());
        assertEquals("一线", planReq.regionScope());
        assertEquals("本科", planReq.educationLevel());
        assertNull(planReq.skills());
        assertEquals(0.6, planReq.theta());
        assertEquals(8, planReq.weeks());
        assertEquals(12, planReq.hoursPerWeek());

        // 5. Governance tables are NEVER touched in datax mode
        assertNoJdbcInvocationContaining(jdbc, "queryForObject", "llm_review_round");
        assertNoJdbcInvocationContaining(jdbc, "queryForObject", "skill_candidate_online");
        assertNoJdbcInvocationContaining(jdbc, "queryForObject", "skill_alias_pending");
        verifyNoInteractions(admin);
    }

    @Test
    void ensureDemoPlanSkipsWhenPlanExistsAndSwallowsTransientFailure() {
        // Part A: existing learning plan is NOT recreated
        AtomicReference<Consumer<Snapshot>> listenerA = captureReloadListener(index);
        new BootstrapService(jdbc, index, admin, appProps(true), career);

        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(4);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(1);

        listenerA.get().accept(snapshot("datax"));
        verify(career, never()).createPlan(anyLong(), any());

        // Part B: transient exception from career.createPlan is swallowed and never blocks startup or seedGovernance
        JdbcTemplate jdbcB = mock(JdbcTemplate.class);
        IndexService indexB = mock(IndexService.class);
        AdminService adminB = mock(AdminService.class);
        CareerService careerB = mock(CareerService.class);
        AtomicReference<Consumer<Snapshot>> listenerB = captureReloadListener(indexB);
        new BootstrapService(jdbcB, indexB, adminB, appProps(true), careerB);

        when(jdbcB.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbcB.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbcB.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(4);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(careerB.createPlan(eq(42L), any())).thenThrow(new RuntimeException("transient error"));
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class)).thenReturn(1);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'online'", Integer.class))
                .thenReturn(1);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM skill_alias_pending", Integer.class)).thenReturn(1);

        listenerB.get().accept(snapshot("demo"));

        verify(careerB, times(1)).createPlan(eq(42L), any());
        verify(jdbcB, times(1)).queryForObject("SELECT COUNT(*) FROM llm_review_round", Integer.class);
    }

    @Test
    void resetDemoUserClearsAndReseedsOnlyDemoUser() {
        AtomicReference<Consumer<Snapshot>> listenerRef = captureReloadListener(index);
        BootstrapService bootstrap = new BootstrapService(jdbc, index, admin, appProps(true), career);
        Snapshot dataxSnap = snapshot("datax");

        // Initial reload marks demoBookmarksChecked = true
        when(jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = 'admin'", Integer.class)).thenReturn(1);
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(7, 0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(4, 0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(1, 0);

        listenerRef.get().accept(dataxSnap);
        verify(career, never()).createPlan(anyLong(), any());

        // Now reset demo user
        when(index.get()).thenReturn(dataxSnap);
        when(jdbc.queryForList("SELECT id FROM sys_user WHERE username = ? FOR UPDATE", Long.class, AuthService.DEMO_USER))
                .thenReturn(List.of(42L));

        Map<String, Object> result = bootstrap.resetDemoUser();
        assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), result);

        // Verify all 7 user-scoped tables cleared strictly for demo user id 42L
        verify(jdbc).update("DELETE FROM student_skill_profile WHERE user_id = ?", 42L);
        verify(jdbc).update("DELETE FROM student_target WHERE user_id = ?", 42L);
        verify(jdbc).update("DELETE i FROM learning_plan_item i JOIN learning_plan p ON p.id = i.plan_id WHERE p.user_id = ?", 42L);
        verify(jdbc).update("DELETE FROM learning_plan WHERE user_id = ?", 42L);
        verify(jdbc).update("DELETE m FROM agent_chat_message m JOIN agent_chat_session s ON s.id = m.session_id WHERE s.user_id = ?", 42L);
        verify(jdbc).update("DELETE FROM agent_chat_session WHERE user_id = ?", 42L);
        verify(jdbc).update("DELETE FROM student_job_bookmark WHERE user_id = ?", 42L);

        // Exactly those 7 user-scoped DELETEs ran (no other users or sys_user touched)
        long deleteCount = mockingDetails(jdbc).getInvocations().stream()
                .filter(inv -> inv.getMethod().getName().equals("update")
                        && inv.getArguments().length > 0
                        && inv.getArguments()[0] instanceof String sql
                        && sql.startsWith("DELETE"))
                .count();
        assertEquals(7L, deleteCount);
        assertNoJdbcInvocationContaining(jdbc, "update", "DELETE FROM sys_user");

        // Verify clean re-seeding: skills, target, 4 bookmarks (proving demoBookmarksChecked was reset), and fresh plan
        verify(jdbc).update("INSERT IGNORE INTO student_skill_profile (user_id, skill_id, level, source) VALUES (?, ?, ?, 'demo')",
                42L, "SK_PY", "proficient");
        verify(jdbc).update("INSERT IGNORE INTO student_target (user_id, category, region_scope, education_level) "
                + "VALUES (?, 'data_bigdata', '一线', '本科')", 42L);
        String bmSql = "INSERT IGNORE INTO student_job_bookmark (user_id, job_id, status, note) VALUES (?, ?, ?, ?)";
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_1"), eq("interview"), anyString());
        verify(jdbc).update(eq(bmSql), eq(42L), eq("J_BD_4"), eq("saved"), anyString());
        verify(career, times(1)).createPlan(eq(42L), any());
    }

    @Test
    void resetDemoUserRejectsWhenDisabledAndHandlesAbsentUserOrUnmigratedBookmarkTable() {
        // Subcase A: demoLogin=false -> 403 Forbidden, zero DB writes
        BootstrapService disabled = new BootstrapService(jdbc, index, admin, appProps(false), career);
        ApiException forbidden = assertThrows(ApiException.class, disabled::resetDemoUser);
        assertEquals(HttpStatus.FORBIDDEN, forbidden.status());
        assertEquals("演示登录未开启", forbidden.getMessage());
        verifyNoInteractions(jdbc, career);

        // Subcase B: demo user absent -> creates & seeds without DELETEs
        JdbcTemplate jdbcB = mock(JdbcTemplate.class);
        IndexService indexB = mock(IndexService.class);
        CareerService careerB = mock(CareerService.class);
        BootstrapService bootstrapB = new BootstrapService(jdbcB, indexB, admin, appProps(true), careerB);
        Snapshot snap = snapshot("datax");

        when(indexB.get()).thenReturn(snap);
        when(jdbcB.queryForList("SELECT id FROM sys_user WHERE username = ? FOR UPDATE", Long.class, AuthService.DEMO_USER))
                .thenReturn(List.of());
        when(jdbcB.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(99L);
        when(jdbcB.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(99L), eq(99L)))
                .thenReturn(0);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 99L))
                .thenReturn(0);
        when(jdbcB.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 99L))
                .thenReturn(0);

        Map<String, Object> resB = bootstrapB.resetDemoUser();
        assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), resB);
        assertNoJdbcInvocationContaining(jdbcB, "update", "DELETE");
        verify(jdbcB).update(contains("INSERT IGNORE INTO sys_user"), eq(AuthService.DEMO_USER), anyString());
        verify(careerB, times(1)).createPlan(eq(99L), any());

        // Subcase C: student_job_bookmark table not yet migrated -> swallows BadSqlGrammarException cleanly
        JdbcTemplate jdbcC = mock(JdbcTemplate.class);
        IndexService indexC = mock(IndexService.class);
        CareerService careerC = mock(CareerService.class);
        BootstrapService bootstrapC = new BootstrapService(jdbcC, indexC, admin, appProps(true), careerC);

        when(indexC.get()).thenReturn(snap);
        when(jdbcC.queryForList("SELECT id FROM sys_user WHERE username = ? FOR UPDATE", Long.class, AuthService.DEMO_USER))
                .thenReturn(List.of(42L));
        when(jdbcC.update(anyString(), any(Object[].class))).thenAnswer(inv -> {
            String sql = inv.getArgument(0);
            if ("DELETE FROM student_job_bookmark WHERE user_id = ?".equals(sql)) {
                throw new BadSqlGrammarException("delete", sql,
                        new SQLException("Table 'ji_app.student_job_bookmark' doesn't exist"));
            }
            return 1;
        });
        when(jdbcC.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbcC.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(0);
        when(jdbcC.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenThrow(new BadSqlGrammarException("query", "SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?",
                        new SQLException("Table 'ji_app.student_job_bookmark' doesn't exist")));
        when(jdbcC.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);

        Map<String, Object> resC = bootstrapC.resetDemoUser();
        assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), resC);
        verify(careerC, times(1)).createPlan(eq(42L), any());
    }

    @Test
    void resetDemoUserCommitsResetTransactionBeforeCreatingPlanSoPlanErrorNeverRollsBackReset() {
        AtomicInteger commits = new AtomicInteger();
        AtomicInteger rollbacks = new AtomicInteger();
        AbstractPlatformTransactionManager txManager = new AbstractPlatformTransactionManager() {
            @Override
            protected Object doGetTransaction() {
                return new Object();
            }

            @Override
            protected void doBegin(Object transaction, TransactionDefinition definition) {
            }

            @Override
            protected void doCommit(DefaultTransactionStatus status) {
                commits.incrementAndGet();
            }

            @Override
            protected void doRollback(DefaultTransactionStatus status) {
                rollbacks.incrementAndGet();
            }
        };

        BootstrapService bootstrap = new BootstrapService(jdbc, index, admin, appProps(true), career, txManager);
        Snapshot snap = snapshot("datax");
        when(index.get()).thenReturn(snap);

        AtomicBoolean txActiveDuringResetDb = new AtomicBoolean(false);
        when(jdbc.queryForList("SELECT id FROM sys_user WHERE username = ? FOR UPDATE", Long.class, AuthService.DEMO_USER))
                .thenAnswer(inv -> {
                    txActiveDuringResetDb.set(TransactionSynchronizationManager.isActualTransactionActive());
                    return List.of(42L);
                });
        when(jdbc.queryForObject("SELECT id FROM sys_user WHERE username = ?", Long.class, AuthService.DEMO_USER))
                .thenReturn(42L);
        when(jdbc.queryForObject(contains("FROM student_skill_profile"), eq(Integer.class), eq(42L), eq(42L)))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM student_job_bookmark WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);
        when(jdbc.queryForObject("SELECT COUNT(*) FROM learning_plan WHERE user_id = ?", Integer.class, 42L))
                .thenReturn(0);

        AtomicBoolean txActiveDuringCreatePlan = new AtomicBoolean(true);
        when(career.createPlan(eq(42L), any())).thenAnswer(inv -> {
            txActiveDuringCreatePlan.set(TransactionSynchronizationManager.isActualTransactionActive());
            throw new RuntimeException("simulated plan failure");
        });

        Map<String, Object> result = bootstrap.resetDemoUser();
        assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), result);
        assertTrue(txActiveDuringResetDb.get(), "resetDemoDb must run inside active DB transaction");
        assertFalse(txActiveDuringCreatePlan.get(), "career.createPlan must run OUTSIDE reset DB transaction");
        assertEquals(1, commits.get(), "reset DB transaction must commit cleanly even if createPlan throws");
        assertEquals(0, rollbacks.get(), "createPlan failure must NOT mark reset transaction rollback-only");
    }

    @Test
    void authServiceDemoNotReadyReturnsUpdatedMessage() {
        AppProps props = appProps(true);
        AuthService auth = new AuthService(jdbc, new JwtService(props), props, new RateLimiter());
        when(jdbc.queryForList("SELECT id, username, display_name, role FROM sys_user WHERE username = ?",
                AuthService.DEMO_USER)).thenReturn(List.of());

        ApiException ex = assertThrows(ApiException.class, () -> auth.demo("127.0.0.1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.status());
        assertEquals("演示账号暂未就绪，请稍后重试", ex.getMessage());
    }

    @Test
    void systemAuthControllerResetDemoEnforcesRoleRateLimitAndJwtProtection() throws Exception {
        AppProps props = appProps(true);
        AuthService auth = mock(AuthService.class);
        LlmGateway llm = mock(LlmGateway.class);
        BootstrapService bootstrap = mock(BootstrapService.class);
        RateLimiter rateLimiter = new RateLimiter();
        SystemAuthController controller = new SystemAuthController(auth, index, llm, props, bootstrap, rateLimiter);

        when(bootstrap.resetDemoUser()).thenReturn(Map.of("reset", true, "username", AuthService.DEMO_USER));

        // 1. AuthInterceptor treats /api/auth/demo/reset as protected (401 without JWT)
        JwtService jwt = new JwtService(props);
        AuthInterceptor interceptor = new AuthInterceptor(jwt, props);
        MockHttpServletRequest unauthReq = new MockHttpServletRequest("POST", "/api/auth/demo/reset");
        MockHttpServletResponse unauthRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(unauthReq, unauthRes, new Object()));
        assertEquals(401, unauthRes.getStatus());

        // 2. Regular student is rejected with 403
        withAuthUser(new AuthUser(10L, "alice", "student"), () -> {
            ApiException ex = assertThrows(ApiException.class, controller::resetDemo);
            assertEquals(HttpStatus.FORBIDDEN, ex.status());
            assertEquals("仅体验账号或管理员可重置演示数据", ex.getMessage());
        });
        verify(bootstrap, never()).resetDemoUser();

        // 3. Demo user allowed up to 5 times/min, 6th call rejected with 429
        withAuthUser(new AuthUser(42L, AuthService.DEMO_USER, "student"), () -> {
            for (int i = 0; i < 5; i++) {
                ApiResponse<Map<String, Object>> resp = controller.resetDemo();
                assertEquals(0, resp.code());
                assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), resp.data());
            }
            ApiException limited = assertThrows(ApiException.class, controller::resetDemo);
            assertEquals(HttpStatus.TOO_MANY_REQUESTS, limited.status());
            assertEquals("重置过于频繁，请稍后再试", limited.getMessage());
        });
        verify(bootstrap, times(5)).resetDemoUser();

        // 4. Admin user is also allowed (independent rate-limit bucket)
        withAuthUser(new AuthUser(1L, "admin", "admin"), () -> {
            ApiResponse<Map<String, Object>> resp = controller.resetDemo();
            assertEquals(0, resp.code());
            assertEquals(Map.of("reset", true, "username", AuthService.DEMO_USER), resp.data());
        });
        verify(bootstrap, times(6)).resetDemoUser();
    }

    private static void withAuthUser(AuthUser user, Runnable action) {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/demo/reset");
        req.setAttribute(AuthUser.ATTR, user);
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        try {
            action.run();
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }
}
