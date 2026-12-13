package com.jobcompass.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminServiceTest {
    private static final String SQL_BATCH_CANDIDATE = "SELECT * FROM ji_ads.skill_candidate WHERE norm_key = ?";
    private static final String SQL_BATCH_DECIDED = "SELECT COUNT(*) FROM skill_candidate_online WHERE source = 'batch' AND norm_key = ?";
    private static final String SQL_ONLINE_CANDIDATE = "SELECT * FROM skill_candidate_online WHERE id = ? AND source = 'online'";
    private static final String SQL_ALIAS_PENDING_COUNT = "SELECT COUNT(*) FROM skill_alias_pending WHERE norm_key = ? AND status IN ('pending', 'approved') AND id <> ?";

    @Mock
    private JdbcTemplate jdbc;
    @Mock
    private IndexService index;
    @Mock
    private JobService jobs;
    @Mock
    private TransactionTemplate tx;

    private AdminService adminService;

    @BeforeEach
    void setUp() {
        adminService = new AdminService(jdbc, index, jobs, tx);
    }

    private void stubTxPassThrough() {
        when(tx.execute(any())).thenAnswer(inv -> {
            TransactionCallback<?> cb = inv.getArgument(0);
            return cb.doInTransaction(new SimpleTransactionStatus());
        });
    }

    private static Snapshot snapshotWith(SkillDict dict) {
        return new Snapshot(true, LocalDateTime.now(), null, dict, List.of(), Map.of(), Map.of(),
                Map.of(), List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
    }

    private static Map<String, Object> batchCandidateRow(String normKey, String rawExample) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("norm_key", normKey);
        row.put("raw_examples", rawExample == null ? "[]" : "[\"" + rawExample + "\"]");
        row.put("suggest_payload", null);
        return row;
    }

    private void assertNoDbWritesOrSkillIdAllocation() {
        assertTrue(mockingDetails(jdbc).getInvocations().stream()
                        .noneMatch(inv -> inv.getMethod().getName().equals("update")),
                "must not insert/update database rows when validation fails");
        assertTrue(mockingDetails(jdbc).getInvocations().stream()
                        .noneMatch(inv -> inv.getArguments().length > 0
                                && inv.getArguments()[0] instanceof String sql
                                && sql.contains("SELECT skill_id FROM skill_candidate_online")),
                "must not allocate nextSkillId() when validation fails");
    }

    @Test
    void exportZipPreservesSkillNameInReviewRecordJsonl() throws Exception {
        Map<String, Object> confirmedRow = new LinkedHashMap<>();
        confirmedRow.put("review_id", 1L);
        confirmedRow.put("round_id", "R0001");
        confirmedRow.put("job_id", "J001");
        confirmedRow.put("skill_id", "SK0001");
        confirmedRow.put("skill_name", null);
        confirmedRow.put("verdict", "confirmed");
        confirmedRow.put("corrected_skill_id", null);
        confirmedRow.put("level", "required");
        confirmedRow.put("evidence", "熟练掌握 Python");
        confirmedRow.put("reviewer", "admin");
        confirmedRow.put("reviewed_at", Timestamp.valueOf(LocalDateTime.of(2026, 5, 1, 10, 30, 0)));

        Map<String, Object> addedRow = new LinkedHashMap<>();
        addedRow.put("review_id", 2L);
        addedRow.put("round_id", "R0001");
        addedRow.put("job_id", "J001");
        addedRow.put("skill_id", null);
        addedRow.put("skill_name", "FlowMind");
        addedRow.put("verdict", "added");
        addedRow.put("corrected_skill_id", null);
        addedRow.put("level", "preferred");
        addedRow.put("evidence", "了解 FlowMind 工作流编排");
        addedRow.put("reviewer", "admin");
        addedRow.put("reviewed_at", LocalDateTime.of(2026, 5, 1, 10, 31, 0));

        when(jdbc.queryForList(argThat((String sql) -> sql != null
                && sql.contains("FROM llm_review_record")
                && sql.contains("skill_name"))))
                .thenReturn(List.of(confirmedRow, addedRow));
        when(jdbc.queryForList(argThat((String sql) -> sql != null && sql.contains("FROM skill_alias_pending"))))
                .thenReturn(List.of());
        when(jdbc.queryForList(argThat((String sql) -> sql != null && sql.contains("FROM skill_candidate_online"))))
                .thenReturn(List.of());

        byte[] zipBytes = adminService.exportZip();

        Map<String, String> entries = new LinkedHashMap<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.put(entry.getName(), new String(zis.readAllBytes(), StandardCharsets.UTF_8));
                zis.closeEntry();
            }
        }

        assertTrue(entries.containsKey("review_record.jsonl"));
        assertTrue(entries.containsKey("gov_alias.jsonl"));
        assertTrue(entries.containsKey("gov_skill.jsonl"));

        String[] lines = entries.get("review_record.jsonl").strip().split("\n");
        assertEquals(2, lines.length);

        Map<String, Object> parsed0 = Rows.JSON.readValue(lines[0], new TypeReference<Map<String, Object>>() {
        });
        assertEquals("SK0001", parsed0.get("skill_id"));
        assertTrue(parsed0.containsKey("skill_name"));
        assertNull(parsed0.get("skill_name"));
        assertEquals("2026-05-01 10:30:00", parsed0.get("reviewed_at"));

        assertTrue(lines[1].contains("\"skill_name\":\"FlowMind\""));
        Map<String, Object> parsed1 = Rows.JSON.readValue(lines[1], new TypeReference<Map<String, Object>>() {
        });
        assertNull(parsed1.get("skill_id"));
        assertEquals("FlowMind", parsed1.get("skill_name"));
        assertEquals("added", parsed1.get("verdict"));
        assertEquals("2026-05-01 10:31:00", parsed1.get("reviewed_at"));
    }

    @Test
    void approveNewRejectsConflictWhenNormKeyExistsInAliasPending() {
        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of())));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("flowmind")))
                .thenReturn(List.of(batchCandidateRow("flowmind", "FlowMind")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("flowmind"))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmind"), eq(0L))).thenReturn(1);

        AdminService.Decision decision = new AdminService.Decision(
                "batch", "flowmind", "approve_new", null, "FlowMind", "tool", "llm", "llm_app", 2, null);

        ApiException ex = assertThrows(ApiException.class, () -> adminService.decide(decision, "admin"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertNoDbWritesOrSkillIdAllocation();
    }

    @Test
    void approveNewRejectsConflictWhenNameKeyExistsInAliasPending() {
        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of())));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("flowmind")))
                .thenReturn(List.of(batchCandidateRow("flowmind", "FlowMind")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("flowmind"))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmind"), eq(0L))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmindai"), eq(0L))).thenReturn(1);

        AdminService.Decision decision = new AdminService.Decision(
                "batch", "flowmind", "approve_new", null, "FlowMind AI", "tool", "llm", "llm_app", 2, null);

        ApiException ex = assertThrows(ApiException.class, () -> adminService.decide(decision, "admin"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertNoDbWritesOrSkillIdAllocation();
    }

    @Test
    void approveNewRejectsConflictWhenNormKeyInBlocklist() {
        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of("officeword"))));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("officeword")))
                .thenReturn(List.of(batchCandidateRow("officeword", "OfficeWord")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("officeword"))).thenReturn(0);

        AdminService.Decision decision = new AdminService.Decision(
                "batch", "officeword", "approve_new", null, "OfficeSuite", "tool", "office", "none", 1, null);

        ApiException ex = assertThrows(ApiException.class, () -> adminService.decide(decision, "admin"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertNoDbWritesOrSkillIdAllocation();
    }

    @Test
    void approveNewRejectsConflictWhenNameKeyInBlocklist() {
        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of("blockedtool"))));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("flowmind")))
                .thenReturn(List.of(batchCandidateRow("flowmind", "FlowMind")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("flowmind"))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmind"), eq(0L))).thenReturn(0);

        AdminService.Decision decision = new AdminService.Decision(
                "batch", "flowmind", "approve_new", null, "Blocked Tool", "tool", "llm", "llm_app", 2, null);

        ApiException ex = assertThrows(ApiException.class, () -> adminService.decide(decision, "admin"));
        assertEquals(HttpStatus.CONFLICT, ex.status());
        assertNoDbWritesOrSkillIdAllocation();
    }

    @Test
    void approveNewRejectsEmptyOrOverlongSkillName() {
        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of())));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("longkey")))
                .thenReturn(List.of(batchCandidateRow("longkey", "LongKey")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("longkey"))).thenReturn(0);

        AdminService.Decision tooLong = new AdminService.Decision(
                "batch", "longkey", "approve_new", null, "a".repeat(192), "tool", "llm", "llm_app", 2, null);
        ApiException exLong = assertThrows(ApiException.class, () -> adminService.decide(tooLong, "admin"));
        assertEquals(HttpStatus.BAD_REQUEST, exLong.status());

        Map<String, Object> blankOnlineRow = new LinkedHashMap<>();
        blankOnlineRow.put("id", 42L);
        blankOnlineRow.put("status", "pending");
        blankOnlineRow.put("skill_name", "   ");
        blankOnlineRow.put("norm_key", "blankkey");
        when(jdbc.queryForList(eq(SQL_ONLINE_CANDIDATE), eq(42L))).thenReturn(List.of(blankOnlineRow));

        AdminService.Decision blank = new AdminService.Decision(
                "online", "42", "approve_new", null, "   ", "tool", "llm", "llm_app", 2, null);
        ApiException exBlank = assertThrows(ApiException.class, () -> adminService.decide(blank, "admin"));
        assertEquals(HttpStatus.BAD_REQUEST, exBlank.status());

        assertNoDbWritesOrSkillIdAllocation();
    }

    @Test
    void approveNewSucceedsWhenNormKeyAndNameKeyAreFree() {
        stubTxPassThrough();
        SkillDict dict = new SkillDict(
                List.of(new SkillDict.Skill("SK0010", "Python", "language", "lang", "编程语言", "none", 2, "active")),
                List.of(),
                Set.of());
        when(index.get()).thenReturn(snapshotWith(dict));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("flowmind")))
                .thenReturn(List.of(batchCandidateRow("flowmind", "FlowMind")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("flowmind"))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmind"), eq(0L))).thenReturn(0);
        when(jdbc.queryForObject(eq(SQL_ALIAS_PENDING_COUNT), eq(Integer.class), eq("flowmindai"), eq(0L))).thenReturn(0);
        when(jdbc.queryForList("SELECT skill_id FROM skill_candidate_online WHERE skill_id IS NOT NULL", String.class))
                .thenReturn(List.of("SK0011"));
        when(jdbc.queryForList("SELECT skill_id FROM ji_ads.dim_skill", String.class))
                .thenReturn(List.of("SK0010"));
        when(jdbc.update(contains("INSERT INTO skill_candidate_online"),
                eq("SK0012"), eq("FlowMind AI"), eq("tool"), eq("llm"), eq("llm_app"), eq(2), eq("admin"), eq("flowmind")))
                .thenReturn(1);
        when(jdbc.update(any(PreparedStatementCreator.class), any(KeyHolder.class))).thenAnswer(inv -> {
            KeyHolder kh = inv.getArgument(1);
            kh.getKeyList().add(Map.of("GENERATED_KEY", 101L));
            return 1;
        });

        AdminService.Decision decision = new AdminService.Decision(
                "batch", "flowmind", "approve_new", null, "FlowMind AI", "tool", "llm", "llm_app", 2, null);

        Map<String, Object> res = adminService.decide(decision, "admin");
        assertEquals(true, res.get("ok"));
        assertEquals("SK0012", res.get("skillId"));
        verify(jdbc).update(contains("INSERT INTO skill_candidate_online"),
                eq("SK0012"), eq("FlowMind AI"), eq("tool"), eq("llm"), eq("llm_app"), eq(2), eq("admin"), eq("flowmind"));
        verify(jdbc, times(2)).update(any(PreparedStatementCreator.class), any(KeyHolder.class));
    }

    @Test
    void governanceWriteMethodsUseTransactionTemplateWithoutTransactionalAnnotation() throws Exception {
        Method decide = AdminService.class.getMethod("decide", AdminService.Decision.class, String.class);
        Method addAlias = AdminService.class.getMethod("addAlias", String.class, String.class, String.class, String.class, String.class);
        Method decideAlias = AdminService.class.getMethod("decideAlias", long.class, String.class, String.class);

        for (Method m : List.of(decide, addAlias, decideAlias)) {
            assertFalse(m.isAnnotationPresent(Transactional.class),
                    m.getName() + " must use TransactionTemplate inside govLock instead of @Transactional");
            assertFalse(Modifier.isSynchronized(m.getModifiers()),
                    m.getName() + " must lock on govLock instead of synchronized method modifier");
        }

        stubTxPassThrough();
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of())));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("cand_reject")))
                .thenReturn(List.of(batchCandidateRow("cand_reject", "CandReject")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("cand_reject"))).thenReturn(0);

        Map<String, Object> out = adminService.decide(
                new AdminService.Decision("batch", "cand_reject", "reject", null, null, null, null, null, null, null),
                "admin");
        assertEquals(true, out.get("ok"));
        assertNull(out.get("skillId"));

        assertThrows(ApiException.class, () -> adminService.addAlias("foo", "SK0001", "invalid", null, "admin"));
        assertThrows(ApiException.class, () -> adminService.decideAlias(1L, "invalid", "admin"));

        verify(tx, times(3)).execute(any());
    }

    @Test
    void decideSerializesTransactionCommitUnderGovLock() throws Exception {
        final class IdStatus extends SimpleTransactionStatus {
            final int id;

            IdStatus(int id) {
                this.id = id;
            }
        }

        List<String> events = new CopyOnWriteArrayList<>();
        AtomicInteger seq = new AtomicInteger();
        AtomicInteger executeCalls = new AtomicInteger();
        CountDownLatch firstInTx = new CountDownLatch(1);
        CountDownLatch secondSubmitted = new CountDownLatch(1);

        PlatformTransactionManager txManager = new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(TransactionDefinition definition) {
                int id = seq.incrementAndGet();
                events.add("begin-" + id);
                if (id == 1) {
                    firstInTx.countDown();
                }
                return new IdStatus(id);
            }

            @Override
            public void commit(TransactionStatus status) {
                int id = ((IdStatus) status).id;
                if (id == 1) {
                    try {
                        secondSubmitted.await(2, TimeUnit.SECONDS);
                        Thread.sleep(60);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                events.add("commit-" + id);
            }

            @Override
            public void rollback(TransactionStatus status) {
                int id = ((IdStatus) status).id;
                events.add("rollback-" + id);
            }
        };

        TransactionTemplate realTx = new TransactionTemplate(txManager) {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                executeCalls.incrementAndGet();
                return super.execute(action);
            }
        };

        AdminService service = new AdminService(jdbc, index, jobs, realTx);
        when(index.get()).thenReturn(snapshotWith(new SkillDict(List.of(), List.of(), Set.of())));
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("cand1")))
                .thenReturn(List.of(batchCandidateRow("cand1", "Cand1")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("cand1"))).thenReturn(0);
        when(jdbc.queryForList(eq(SQL_BATCH_CANDIDATE), eq("cand2")))
                .thenReturn(List.of(batchCandidateRow("cand2", "Cand2")));
        when(jdbc.queryForObject(eq(SQL_BATCH_DECIDED), eq(Integer.class), eq("cand2"))).thenReturn(0);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            AdminService.Decision d1 = new AdminService.Decision("batch", "cand1", "reject", null, null, null, null, null, null, null);
            AdminService.Decision d2 = new AdminService.Decision("batch", "cand2", "reject", null, null, null, null, null, null, null);

            Future<Map<String, Object>> f1 = pool.submit(() -> service.decide(d1, "admin"));
            assertTrue(firstInTx.await(2, TimeUnit.SECONDS));

            Future<Map<String, Object>> f2 = pool.submit(() -> {
                secondSubmitted.countDown();
                return service.decide(d2, "admin");
            });

            assertEquals(true, f1.get(5, TimeUnit.SECONDS).get("ok"));
            assertEquals(true, f2.get(5, TimeUnit.SECONDS).get("ok"));
        } finally {
            pool.shutdownNow();
        }

        assertEquals(2, executeCalls.get());
        assertEquals(List.of("begin-1", "commit-1", "begin-2", "commit-2"), events);
    }
}
