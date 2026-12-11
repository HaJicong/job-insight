package com.jobcompass.service;

import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S5 SQL 校验（只做静态检查，不执行）：单条 SELECT；表只能是 4 个 v_q_* 视图；无 INTO、无用户/系统变量、无注释；
 * 必须有 LIMIT 且 ≤ 500，不满足直接拒绝、不静默改写。词法层先挡分号、注释、变量与危险关键字，再用 JSqlParser 解析 AST。
 */
public final class SqlGuard {
    public static final Set<String> VIEWS = Set.of("v_q_job", "v_q_job_skill", "v_q_city_stats", "v_q_skill_stats");
    public static final int MAX_LIMIT = 500;
    private static final Pattern DENY = Pattern.compile("\\b(into|outfile|dumpfile|load_file|sleep|benchmark|get_lock|release_lock"
            + "|procedure|handler|lock\\s+in\\s+share\\s+mode|for\\s+update|for\\s+share)\\b");
    private static final Pattern DENY_FN = Pattern.compile("\\b(user|current_user|session_user|system_user|database|schema|version"
            + "|connection_id|last_insert_id)\\s*\\(");

    public record Check(boolean ok, String reason, List<String> tables) {
    }

    private SqlGuard() {
    }

    public static Check check(String sql) {
        if (sql == null || sql.isBlank()) {
            return fail("SQL 为空", List.of());
        }
        if (sql.length() > 4000) {
            return fail("SQL 过长", List.of());
        }
        String s = sql.strip();
        StringBuilder bare = new StringBuilder(s.length());
        char quote = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            char n = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (quote != 0) {
                if (c == '\\' && quote != '`') {
                    i++;
                } else if (c == quote) {
                    if (n == quote) {
                        i++;
                    } else {
                        quote = 0;
                    }
                }
                bare.append(' ');
                continue;
            }
            if (c == '\'' || c == '"' || c == '`') {
                quote = c;
                bare.append(' ');
                continue;
            }
            if (c == ';') {
                return fail("只允许单条语句（不允许分号）", List.of());
            }
            if ((c == '-' && n == '-') || c == '#' || (c == '/' && n == '*')) {
                return fail("不允许注释", List.of());
            }
            if (c == '@') {
                return fail("不允许使用变量", List.of());
            }
            bare.append(Character.toLowerCase(c));
        }
        if (quote != 0) {
            return fail("引号未闭合", List.of());
        }
        String low = bare.toString();
        Matcher m = DENY.matcher(low);
        if (m.find()) {
            return fail("包含不允许的关键字：" + m.group(1).toUpperCase(Locale.ROOT), List.of());
        }
        m = DENY_FN.matcher(low);
        if (m.find()) {
            return fail("不允许调用系统函数：" + m.group(1).toUpperCase(Locale.ROOT), List.of());
        }
        Statement st;
        try {
            st = CCJSqlParserUtil.parse(s);
        } catch (Exception e) {
            return fail("SQL 解析失败", List.of());
        }
        if (!(st instanceof Select sel)) {
            return fail("只允许 SELECT 查询", List.of());
        }
        if (sel.getWithItemsList() != null && !sel.getWithItemsList().isEmpty()) {
            return fail("不支持 WITH 子句，请改用子查询", List.of());
        }
        Set<String> raw;
        try {
            raw = new TablesNamesFinder().getTables((Statement) sel);
        } catch (Exception e) {
            return fail("无法识别查询涉及的表", List.of());
        }
        List<String> tables = new ArrayList<>(new TreeSet<>(raw));
        for (String t : raw) {
            String name = t.replace("`", "").toLowerCase(Locale.ROOT);
            int dot = name.lastIndexOf('.');
            if (dot >= 0) {
                String schema = name.substring(0, dot);
                if (!"ji_ads".equals(schema)) {
                    return fail("不允许访问库 " + schema, tables);
                }
                name = name.substring(dot + 1);
            }
            if (!VIEWS.contains(name)) {
                return fail("表不在白名单：" + t + "（只能查询 " + String.join("、", new TreeSet<>(VIEWS)) + "）", tables);
            }
        }
        if (tables.isEmpty()) {
            return fail("查询没有访问任何视图", tables);
        }
        Limit limit = sel.getLimit();
        if (limit == null || limit.getRowCount() == null) {
            return fail("必须带 LIMIT（不超过 " + MAX_LIMIT + "）", tables);
        }
        if (!(limit.getRowCount() instanceof LongValue lv) || lv.getValue() < 0 || lv.getValue() > MAX_LIMIT) {
            return fail("LIMIT 必须是不超过 " + MAX_LIMIT + " 的整数", tables);
        }
        return new Check(true, null, tables);
    }

    private static Check fail(String reason, List<String> tables) {
        return new Check(false, reason, tables);
    }
}
