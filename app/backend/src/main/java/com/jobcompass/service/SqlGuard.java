package com.jobcompass.service;

import net.sf.jsqlparser.expression.AnalyticExpression;
import net.sf.jsqlparser.expression.Expression;
import net.sf.jsqlparser.expression.Function;
import net.sf.jsqlparser.expression.LongValue;
import net.sf.jsqlparser.expression.operators.relational.ExpressionList;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.schema.Column;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.GroupByElement;
import net.sf.jsqlparser.statement.select.Limit;
import net.sf.jsqlparser.statement.select.Offset;
import net.sf.jsqlparser.statement.select.OrderByElement;
import net.sf.jsqlparser.statement.select.PlainSelect;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.statement.select.SetOperationList;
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
 * 必须有 LIMIT 且 ≤ 500（OFFSET ≤ 100000），不满足直接拒绝、不静默改写。
 * 词法层先挡分号、注释、变量、零参系统关键字与危险函数（不屏蔽反引号标识符），再用 JSqlParser 解析并遍历 AST 做纵深校验。
 */
public final class SqlGuard {
    public static final Set<String> VIEWS = Set.of("v_q_job", "v_q_job_skill", "v_q_city_stats", "v_q_skill_stats");
    public static final int MAX_LIMIT = 500;
    public static final int MAX_OFFSET = 100_000;

    private static final Set<String> DENY_ZERO_PAREN = Set.of(
            "current_user", "current_role", "session_user", "system_user"
    );

    private static final Set<String> DENY_FN_SET = Set.of(
            "user", "current_user", "current_role", "session_user", "system_user",
            "database", "schema", "version", "connection_id", "last_insert_id",
            "found_rows", "row_count", "uuid", "uuid_short",
            "extractvalue", "updatexml", "name_const", "gtid_subset",
            "load_file", "sleep", "benchmark",
            "get_lock", "release_lock", "is_free_lock", "is_used_lock",
            "release_all_locks", "master_pos_wait",
            "sys_exec", "sys_eval"
    );

    private static final Pattern DENY = Pattern.compile("\\b("
            + "into|outfile|dumpfile|load_file|sleep|benchmark"
            + "|get_lock|release_lock|is_free_lock|is_used_lock|release_all_locks|master_pos_wait"
            + "|procedure|handler|lock\\s+in\\s+share\\s+mode|for\\s+update|for\\s+share"
            + "|current_user|current_role|session_user|system_user"
            + ")\\b");

    private static final Pattern DENY_FN = Pattern.compile("\\b("
            + String.join("|", new TreeSet<>(DENY_FN_SET))
            + ")\\s*\\(");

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
                if (quote == '`') {
                    if (c == '`') {
                        if (n == '`') {
                            i++;
                            bare.append('`');
                        } else {
                            quote = 0;
                            bare.append(' ');
                        }
                    } else {
                        bare.append(Character.toLowerCase(c));
                    }
                    continue;
                }
                if (c == '\\') {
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
        GuardVisitor visitor = new GuardVisitor();
        Set<String> raw;
        try {
            raw = visitor.getTables((Statement) sel);
        } catch (Exception e) {
            return fail("无法识别查询涉及的表", List.of());
        }
        List<String> tables = new ArrayList<>(new TreeSet<>(raw));
        if (visitor.violation != null) {
            return fail(visitor.violation, tables);
        }
        for (String t : raw) {
            String name = normalizeIdent(t);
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
        if (limit.getOffset() != null) {
            if (!(limit.getOffset() instanceof LongValue ov) || ov.getValue() < 0 || ov.getValue() > MAX_OFFSET) {
                return fail("OFFSET 必须是不超过 " + MAX_OFFSET + " 的非负整数", tables);
            }
        }
        Offset offset = sel.getOffset();
        if (offset != null) {
            if (!(offset.getOffset() instanceof LongValue ov) || ov.getValue() < 0 || ov.getValue() > MAX_OFFSET) {
                return fail("OFFSET 必须是不超过 " + MAX_OFFSET + " 的非负整数", tables);
            }
        }
        return new Check(true, null, tables);
    }

    private static String normalizeIdent(String ident) {
        return ident.replace("`", "").replace("\"", "").toLowerCase(Locale.ROOT);
    }

    private static Check fail(String reason, List<String> tables) {
        return new Check(false, reason, tables);
    }

    private static final class GuardVisitor extends TablesNamesFinder {
        private String violation;

        private void deny(String reason) {
            if (violation == null) {
                violation = reason;
            }
        }

        private void visitOrderBy(List<OrderByElement> orderByElements) {
            if (orderByElements != null) {
                for (OrderByElement obe : orderByElements) {
                    if (obe.getExpression() != null) {
                        obe.getExpression().accept(this);
                    }
                }
            }
        }

        private void visitLimitAndOffset(Limit limit, Offset offset) {
            if (limit != null) {
                if (limit.getRowCount() != null) {
                    limit.getRowCount().accept(this);
                }
                if (limit.getOffset() != null) {
                    limit.getOffset().accept(this);
                }
            }
            if (offset != null && offset.getOffset() != null) {
                offset.getOffset().accept(this);
            }
        }

        @Override
        public void visit(Function function) {
            List<String> parts = function.getMultipartName();
            if (parts != null && parts.size() > 1) {
                deny("不允许调用带库前缀的函数");
            }
            String rawName = function.getName();
            if (rawName != null) {
                String fn = normalizeIdent(rawName);
                if (DENY_FN_SET.contains(fn)) {
                    deny("不允许调用系统或危险函数：" + fn.toUpperCase(Locale.ROOT));
                }
            }
            super.visit(function);
            if (function.getNamedParameters() != null) {
                visit(function.getNamedParameters());
            }
            visitOrderBy(function.getOrderByElements());
        }

        @Override
        public void visit(AnalyticExpression aexpr) {
            String rawName = aexpr.getName();
            if (rawName != null) {
                if (rawName.contains(".")) {
                    deny("不允许调用带库前缀的函数");
                }
                String fn = normalizeIdent(rawName);
                if (DENY_FN_SET.contains(fn)) {
                    deny("不允许调用系统或危险函数：" + fn.toUpperCase(Locale.ROOT));
                }
            }
            super.visit(aexpr);
            if (aexpr.getPartitionExpressionList() != null) {
                visit((ExpressionList<?>) aexpr.getPartitionExpressionList());
            }
            visitOrderBy(aexpr.getOrderByElements());
            visitOrderBy(aexpr.getFuncOrderBy());
            if (aexpr.getFilterExpression() != null) {
                aexpr.getFilterExpression().accept(this);
            }
        }

        @Override
        public void visit(PlainSelect plainSelect) {
            if (plainSelect.getWithItemsList() != null && !plainSelect.getWithItemsList().isEmpty()) {
                deny("不支持 WITH 子句，请改用子查询");
            }
            if ((plainSelect.getIntoTables() != null && !plainSelect.getIntoTables().isEmpty())
                    || plainSelect.getIntoTempTable() != null) {
                deny("不允许使用 INTO 子句");
            }
            if (plainSelect.getForMode() != null
                    || plainSelect.getForClause() != null
                    || plainSelect.getForUpdateTable() != null) {
                deny("不允许使用加锁查询");
            }
            super.visit(plainSelect);
            GroupByElement gb = plainSelect.getGroupBy();
            if (gb != null) {
                if (gb.getGroupByExpressionList() != null) {
                    visit((ExpressionList<?>) gb.getGroupByExpressionList());
                }
                if (gb.getGroupingSets() != null) {
                    for (Object gs : gb.getGroupingSets()) {
                        if (gs instanceof ExpressionList<?> el) {
                            visit(el);
                        } else if (gs instanceof Expression e) {
                            e.accept(this);
                        }
                    }
                }
            }
            visitOrderBy(plainSelect.getOrderByElements());
            if (plainSelect.getQualify() != null) {
                plainSelect.getQualify().accept(this);
            }
            visitLimitAndOffset(plainSelect.getLimit(), plainSelect.getOffset());
        }

        @Override
        public void visit(SetOperationList setOpList) {
            if (setOpList.getWithItemsList() != null && !setOpList.getWithItemsList().isEmpty()) {
                deny("不支持 WITH 子句，请改用子查询");
            }
            if (setOpList.getForClause() != null) {
                deny("不允许使用加锁查询");
            }
            super.visit(setOpList);
            visitOrderBy(setOpList.getOrderByElements());
            visitLimitAndOffset(setOpList.getLimit(), setOpList.getOffset());
        }

        @Override
        public void visit(Column column) {
            String col = column.getColumnName();
            if (column.getTable() == null && col != null) {
                String norm = col.replace("`", "").toLowerCase(Locale.ROOT);
                if (DENY_ZERO_PAREN.contains(norm)) {
                    deny("不允许访问系统信息关键字：" + norm.toUpperCase(Locale.ROOT));
                }
            }
            super.visit(column);
        }
    }
}
