package com.jobcompass.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlGuardTest {

    private static void assertAllowed(String sql) {
        SqlGuard.Check c = SqlGuard.check(sql);
        assertTrue(c.ok(), () -> "Expected SQL to PASS but got rejected (" + c.reason() + "): " + sql);
        assertNull(c.reason());
        assertFalse(c.tables().isEmpty(), () -> "Expected non-empty tables for: " + sql);
    }

    private static void assertBlocked(String sql) {
        SqlGuard.Check c = SqlGuard.check(sql);
        assertFalse(c.ok(), () -> "Expected SQL to FAIL but passed: " + sql);
        assertNotNull(c.reason(), () -> "Expected non-null rejection reason for: " + sql);
    }

    @Test
    void allTwelveGoldQueriesPass() {
        List<String> goldSqls = List.of(
                // q01
                "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数` FROM v_q_job GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT 20",
                // q02
                "SELECT city AS `城市`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job WHERE city IN ('北京','上海','深圳') GROUP BY city ORDER BY `岗位数` DESC LIMIT 10",
                // q03
                "SELECT education_level AS `学历`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job WHERE education_level IN ('本科','硕士') GROUP BY education_level, edu_rank ORDER BY edu_rank LIMIT 10",
                // q04
                "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数` FROM v_q_job WHERE salary_avg >= 30000 GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT 20",
                // q05
                "SELECT skill_name AS `技能`, job_cnt AS `岗位数`, ROUND(pen, 4) AS `渗透率` FROM v_q_skill_stats WHERE scope_category = 'ALL' ORDER BY rank_no LIMIT 10",
                // q06
                "SELECT skill_name AS `技能`, ROUND(pen, 4) AS `渗透率`, ROUND(req_ratio, 4) AS `必备比例` FROM v_q_skill_stats WHERE scope_category = 'frontend_dev' ORDER BY rank_no LIMIT 5",
                // q07
                "SELECT city AS `城市`, COUNT(*) AS `应届友好岗位数` FROM v_q_job WHERE is_fresh_friendly = 1 AND city IS NOT NULL GROUP BY city ORDER BY `应届友好岗位数` DESC LIMIT 10",
                // q08
                "SELECT IF(is_fresh_friendly = 1, '应届友好', '非应届友好') AS `岗位类型`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job GROUP BY IF(is_fresh_friendly = 1, '应届友好', '非应届友好') LIMIT 10",
                // q09
                "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job WHERE city = '深圳' AND job_category = 'hardware_chip_embedded' LIMIT 1",
                // q10
                "SELECT COUNT(*) AS `岗位数` FROM (SELECT job_id FROM v_q_job_skill WHERE skill_name IN ('Python','MySQL') GROUP BY job_id HAVING COUNT(DISTINCT skill_name) = 2) t LIMIT 1",
                // q11
                "SELECT city AS `城市`, COUNT(DISTINCT job_id) AS `岗位数` FROM v_q_job_skill WHERE emerging_group = 'llm_app' AND city IS NOT NULL GROUP BY city ORDER BY `岗位数` DESC LIMIT 20",
                // q12
                "SELECT city AS `城市`, ROUND(opportunity_index, 4) AS `机会指数`, salary_median AS `薪资中位数` FROM v_q_city_stats WHERE city_tier = '新一线' AND opportunity_index IS NOT NULL ORDER BY opportunity_index DESC LIMIT 3"
        );
        for (String sql : goldSqls) {
            assertAllowed(sql);
        }
    }

    @Test
    void legitimateStringLiteralsAndBenignAnalyticsPass() {
        assertAllowed("SELECT job_title FROM v_q_job WHERE job_title LIKE '%user%' OR job_title LIKE '%sleep%' LIMIT 10");
        assertAllowed("SELECT job_title FROM v_q_job WHERE job_title = 'current_user' OR job_title = 'version()' LIMIT 10");
        assertAllowed("SELECT job_title FROM v_q_job WHERE job_title = 'it''s sleep' LIMIT 10");
        assertAllowed("SELECT current_date, current_time, current_timestamp FROM v_q_job LIMIT 1");
        assertAllowed("SELECT city FROM ji_ads.v_q_job LIMIT 500");
        assertAllowed("SELECT city FROM v_q_job LIMIT 10 OFFSET 100000");
        assertAllowed("SELECT city FROM v_q_job LIMIT 100000, 10");
    }

    @Test
    void backtickQuotedFunctionBypassesAreBlocked() {
        List<String> payloads = List.of(
                "SELECT `version`() FROM v_q_job LIMIT 1",
                "SELECT `user`() FROM v_q_job LIMIT 1",
                "SELECT `current_user`() FROM v_q_job LIMIT 1",
                "SELECT `database`() FROM v_q_job LIMIT 1",
                "SELECT `sleep`(5) FROM v_q_job LIMIT 1",
                "SELECT `benchmark`(1000000, sha1('a')) FROM v_q_job LIMIT 1",
                "SELECT `load_file`('/etc/passwd') FROM v_q_job LIMIT 1",
                "SELECT `get_lock`('a', 3) FROM v_q_job LIMIT 1",
                "SELECT CONCAT(`version`()) FROM v_q_job LIMIT 1",
                "SELECT`version`() FROM v_q_job LIMIT 1",
                "SELECT`sleep`(5) FROM v_q_job LIMIT 1",
                "SELECT `VeRsIoN`() FROM v_q_job LIMIT 1",
                "SELECT `version` () FROM v_q_job LIMIT 1"
        );
        for (String sql : payloads) {
            assertBlocked(sql);
        }
    }

    @Test
    void zeroParenSystemKeywordsAreBlocked() {
        List<String> payloads = List.of(
                "SELECT current_user FROM v_q_job LIMIT 1",
                "SELECT current_role FROM v_q_job LIMIT 1",
                "SELECT session_user FROM v_q_job LIMIT 1",
                "SELECT system_user FROM v_q_job LIMIT 1",
                "SELECT `current_user` FROM v_q_job LIMIT 1",
                "SELECT `current_role` FROM v_q_job LIMIT 1"
        );
        for (String sql : payloads) {
            assertBlocked(sql);
        }
    }

    @Test
    void astDefenseInDepthBlocksDoubleQuotedAndSchemaQualifiedAndExpandedFunctions() {
        List<String> payloads = List.of(
                "SELECT \"version\"() FROM v_q_job LIMIT 1",
                "SELECT CONCAT(\"version\"()) FROM v_q_job LIMIT 1",
                "SELECT city FROM v_q_job ORDER BY \"version\"() LIMIT 1",
                "SELECT city FROM v_q_job GROUP BY \"sleep\"(1) LIMIT 1",
                "SELECT mysql.func() FROM v_q_job LIMIT 1",
                "SELECT `mysql`.`func`() FROM v_q_job LIMIT 1",
                "SELECT `version`() OVER () FROM v_q_job LIMIT 1",
                "SELECT \"version\"() OVER () FROM v_q_job LIMIT 1",
                "SELECT extractvalue(1, 'a') FROM v_q_job LIMIT 1",
                "SELECT updatexml(1, 'a', 'b') FROM v_q_job LIMIT 1",
                "SELECT name_const('a', 1) FROM v_q_job LIMIT 1",
                "SELECT gtid_subset('a', 'b') FROM v_q_job LIMIT 1",
                "SELECT sys_exec('id') FROM v_q_job LIMIT 1",
                "SELECT sys_eval('id') FROM v_q_job LIMIT 1",
                "SELECT is_free_lock('a') FROM v_q_job LIMIT 1",
                "SELECT is_used_lock('a') FROM v_q_job LIMIT 1",
                "SELECT release_all_locks() FROM v_q_job LIMIT 1",
                "SELECT master_pos_wait('bin', 1) FROM v_q_job LIMIT 1",
                "SELECT found_rows() FROM v_q_job LIMIT 1",
                "SELECT row_count() FROM v_q_job LIMIT 1",
                "SELECT uuid() FROM v_q_job LIMIT 1",
                "SELECT uuid_short() FROM v_q_job LIMIT 1"
        );
        for (String sql : payloads) {
            assertBlocked(sql);
        }
    }

    @Test
    void limitOffsetTableInjectionAndLexicalPayloadsAreBlocked() {
        List<String> payloads = List.of(
                "SELECT * FROM v_q_job LIMIT 501",
                "SELECT * FROM v_q_job LIMIT 10 OFFSET 999999",
                "SELECT * FROM v_q_job LIMIT 10 OFFSET 100001",
                "SELECT * FROM v_q_job LIMIT 100001, 10",
                "SELECT * FROM v_q_job",
                "SELECT * FROM srv_job_detail LIMIT 1",
                "SELECT * FROM mysql.user LIMIT 1",
                "SELECT * FROM v_q_job; DROP TABLE srv_job_detail",
                "SELECT * FROM v_q_job /* comment */ LIMIT 1",
                "SELECT * FROM v_q_job -- comment\n LIMIT 1",
                "SELECT * FROM v_q_job # comment\n LIMIT 1",
                "SELECT @@version FROM v_q_job LIMIT 1",
                "SELECT * FROM v_q_job LIMIT 1 FOR UPDATE",
                "SELECT * FROM v_q_job LIMIT 1 FOR SHARE",
                "SELECT * FROM v_q_job LIMIT 1 LOCK IN SHARE MODE",
                "SELECT * INTO t2 FROM v_q_job LIMIT 1",
                "WITH cte AS (SELECT * FROM v_q_job) SELECT * FROM cte LIMIT 1",
                "SELECT `unclosed FROM v_q_job LIMIT 1",
                "DELETE FROM v_q_job",
                "",
                "   "
        );
        for (String sql : payloads) {
            assertBlocked(sql);
        }
        assertBlocked(null);
    }
}
