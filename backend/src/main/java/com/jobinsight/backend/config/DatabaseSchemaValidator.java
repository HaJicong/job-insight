package com.jobinsight.backend.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class DatabaseSchemaValidator implements ApplicationRunner {
    private static final List<String> REQUIRED_TABLES = List.of(
            "analysis_run_summary",
            "analysis_job_category_summary",
            "analysis_city_salary_summary",
            "analysis_education_summary",
            "analysis_experience_summary",
            "analysis_source_summary",
            "analysis_skill_frequency",
            "analysis_data_quality_summary",
            "analysis_salary_distribution",
            "analysis_city_category_matrix",
            "analysis_skill_cooccurrence",
            "clean_jobs",
            "sys_user",
            "sys_role",
            "sys_user_role",
            "sys_login_log",
            "sys_operation_log",
            "user_saved_view",
            "data_pipeline_run_log",
            "agent_chat_session",
            "agent_chat_message"
    );

    private final AppProperties properties;
    private final JdbcTemplate jdbcTemplate;

    public DatabaseSchemaValidator(AppProperties properties, JdbcTemplate jdbcTemplate) {
        this.properties = properties;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (properties.getMock().isEnabled()) {
            return;
        }
        List<String> missingTables = new ArrayList<>();
        for (String table : REQUIRED_TABLES) {
            Integer count = jdbcTemplate.queryForObject("""
                    SELECT COUNT(*)
                    FROM information_schema.tables
                    WHERE table_schema = DATABASE()
                      AND table_name = ?
                    """, Integer.class, table);
            if (count == null || count == 0) {
                missingTables.add(table);
            }
        }
        if (!missingTables.isEmpty()) {
            throw new IllegalStateException("Missing required MariaDB tables: " + String.join(", ", missingTables));
        }
    }
}
