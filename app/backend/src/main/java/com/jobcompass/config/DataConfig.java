package com.jobcompass.config;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

import javax.sql.DataSource;

/**
 * 两个数据源：
 * - app：账号 ji_app，默认库 ji_app（读写业务表）；对 ji_ads 只读，SQL 中一律写 ji_ads.表名；
 * - reader：账号 ji_reader，默认库 ji_ads，只能读 4 个 v_q_* 视图，S5 问数专用。
 * 连接池懒启动（首次取连接时才连库），数据库暂时不可用也不影响进程启动；不开 allowMultiQueries。
 */
@Configuration
public class DataConfig {

    @Bean
    @Primary
    public DataSource appDataSource(AppProps p) {
        return pool(p, "ji_app", "ji_app", p.appDbPassword(), 10, "jc-app");
    }

    @Bean
    public DataSource readerDataSource(AppProps p) {
        // ACT: ji_reader 账号限 MAX_USER_CONNECTIONS 5，池上限取 4、最小空闲 0，给连接轮换留 1 个余量。
        HikariDataSource ds = pool(p, "ji_ads", "ji_reader", p.readerDbPassword(), 4, "jc-reader");
        ds.setMinimumIdle(0);
        ds.setReadOnly(true);
        return ds;
    }

    @Bean
    @Primary
    public JdbcTemplate appJdbc(DataSource appDataSource) {
        return new JdbcTemplate(appDataSource);
    }

    @Bean
    @Primary
    public NamedParameterJdbcTemplate appNamedJdbc(DataSource appDataSource) {
        return new NamedParameterJdbcTemplate(appDataSource);
    }

    @Bean
    public JdbcTemplate readerJdbc(@Qualifier("readerDataSource") DataSource readerDataSource) {
        JdbcTemplate t = new JdbcTemplate(readerDataSource);
        // 限时由 SQL 前缀 SET STATEMENT max_statement_time=3 FOR … 完成（驱动的 queryTimeout 也用同一语法，不能叠加）。
        t.setMaxRows(500);
        return t;
    }

    private static HikariDataSource pool(AppProps p, String db, String user, String password, int max, String name) {
        HikariDataSource ds = new HikariDataSource();
        ds.setPoolName(name);
        ds.setJdbcUrl("jdbc:mariadb://" + p.dbHost() + ":" + p.dbPort() + "/" + db + "?connectTimeout=5000&socketTimeout=30000");
        ds.setUsername(user);
        ds.setPassword(password == null ? "" : password);
        ds.setMaximumPoolSize(max);
        ds.setConnectionTimeout(5000);
        ds.setInitializationFailTimeout(-1);
        return ds;
    }
}
