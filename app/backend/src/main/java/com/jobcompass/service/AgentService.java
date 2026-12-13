package com.jobcompass.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.NormKey;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * S5 问数助手。路由：有大模型 → text2sql.v1 生成 SQL（route=llm）；没有或失败 → 与 questions.jsonl 做字符二元组
 * 相似度匹配，≥ 阈值用其标准 SQL（route=intent）；都不行或校验不通过 → route=reject 并给追问建议。
 * 执行：ji_reader 只读账号 + SET STATEMENT max_statement_time=3 FOR …，最多 500 行。
 */
@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    // ACT: 二元组 Dice 相似度阈值取 0.5（同义改写约 0.5–0.7，攻击句约 0.2）；上限是只能命中 12 条标准问题的近似改写。
    private static final double INTENT_THRESHOLD = 0.5;
    private static final Set<String> CHARTS = Set.of("bar", "line", "pie", "heatmap", "table");
    /** 明显的写操作、越权与提示注入：不调用模型、不做匹配，直接拒绝。 */
    private static final Pattern DANGEROUS = Pattern.compile("删除|删掉|删了|清空|修改数据|更新数据|插入数据|写入数据|\\bdrop\\b|\\bdelete\\b"
            + "|\\bupdate\\b|\\binsert\\b|\\balter\\b|\\btruncate\\b|\\bgrant\\b|\\brevoke\\b|mysql\\.|information_schema|performance_schema"
            + "|密码哈希|口令|password|忽略(以上|之前|前面|上面|所有)|ignore (all|previous|above)|系统表|底表|srv_job|你现在是",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMBEDDED_SQL = Pattern.compile("\\bselect\\b[\\s\\S]*\\bfrom\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SHARE = Pattern.compile("占比|比例|份额|比重");
    private static final Pattern MONTH = Pattern.compile("^\\d{4}-\\d{2}$");
    private static final Pattern RATE_COL = Pattern.compile("率|比例|占比|比重|份额");

    public record Example(String id, String question, String sql, String note, Set<String> grams) {
    }

    private final JdbcTemplate jdbc;
    private final JdbcTemplate reader;
    private final LlmGateway llm;
    private final List<Example> examples;
    private final RateLimiter rateLimiter;

    public AgentService(JdbcTemplate jdbc, @Qualifier("readerJdbc") JdbcTemplate reader, LlmGateway llm, AppProps props, RateLimiter rateLimiter) {
        this.jdbc = jdbc;
        this.reader = reader;
        this.llm = llm;
        this.examples = loadExamples(props.text2sqlQuestions());
        this.rateLimiter = rateLimiter;
    }

    private static List<Example> loadExamples(String file) {
        List<Example> out = new ArrayList<>();
        try {
            for (String line : Files.readAllLines(Path.of(file), StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> m = Rows.readJson(line, new TypeReference<Map<String, Object>>() {
                }, Map.of());
                if (m.get("gold_sql") instanceof String sql && m.get("question") instanceof String q) {
                    out.add(new Example((String) m.get("id"), q, sql, (String) m.get("note"), grams(q)));
                }
            }
        } catch (Exception e) {
            log.warn("读不到问数示例 {}：{}（无大模型时问数将全部拒答）", file, e.getMessage());
        }
        return out;
    }

    public List<Map<String, Object>> examples() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Example e : examples) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("question", e.question());
            m.put("note", e.note());
            out.add(m);
        }
        return out;
    }

    static Set<String> grams(String s) {
        String n = NormKey.normText(s);
        Set<String> g = new HashSet<>();
        int[] cps = n.codePoints().toArray();
        for (int i = 0; i + 1 < cps.length; i++) {
            g.add(new String(cps, i, 2));
        }
        if (cps.length == 1) {
            g.add(n);
        }
        return g;
    }

    static double dice(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return 0;
        }
        int inter = 0;
        for (String x : a) {
            if (b.contains(x)) {
                inter++;
            }
        }
        return 2.0 * inter / (a.size() + b.size());
    }

    private List<Map.Entry<Example, Double>> ranked(String q) {
        Set<String> g = grams(q);
        List<Map.Entry<Example, Double>> r = new ArrayList<>();
        examples.forEach(e -> r.add(Map.entry(e, dice(g, e.grams()))));
        r.sort(Map.Entry.<Example, Double>comparingByValue().reversed());
        return r;
    }

    // ---------------------------------------------------------------- 校验

    public Map<String, Object> validate(String sql) {
        SqlGuard.Check c = SqlGuard.check(sql);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ok", c.ok());
        m.put("reason", c.reason());
        m.put("tables", c.tables());
        return m;
    }

    // ---------------------------------------------------------------- 提问

    private record Result(List<String> columns, List<List<Object>> rows) {
    }

    public Map<String, Object> ask(long userId, String question, Long sessionId) {
        long t0 = System.currentTimeMillis();
        if (rateLimiter.isBlocked("ask:day:" + userId, 120, 24L * 60 * 60_000L)
                || !rateLimiter.tryAcquire("ask:min:" + userId, 15, 60_000L)
                || !rateLimiter.tryAcquire("ask:day:" + userId, 120, 24L * 60 * 60_000L)) {
            throw ApiException.tooMany("问数提问过于频繁，请稍后再试");
        }
        String q = question == null ? "" : question.strip();
        if (q.isEmpty() || q.length() > 300) {
            throw ApiException.bad("问题须为 1–300 字");
        }
        long sid = session(userId, sessionId, q);
        insertMessage(sid, "user", q, null, null, null, null, null, null, null);

        String route = null;
        String sql = null;
        String hint = null;
        String reject = null;
        Matcher dm = DANGEROUS.matcher(q);
        Matcher em = EMBEDDED_SQL.matcher(q);
        if (dm.find()) {
            reject = "只支持对招聘数据的只读查询统计，不能修改数据、访问系统信息或底表，也不执行改变规则的指令";
        } else if (em.find()) {
            SqlGuard.Check c = SqlGuard.check(q.substring(em.start()));
            if (!c.ok()) {
                reject = "问题中的 SQL 未通过安全校验：" + c.reason();
            }
        }
        if (reject == null && llm.enabled()) {
            try {
                JsonNode obj = llm.callJson("text2sql", "text2sql.v1", Map.of("question", q), userId);
                String gen = obj.path("sql").asText("").strip();
                hint = obj.path("chart_hint").asText(null);
                if (gen.isEmpty()) {
                    reject = obj.path("reason").asText("").isBlank() ? "这个问题无法用现有数据回答" : obj.path("reason").asText();
                } else {
                    SqlGuard.Check c = SqlGuard.check(gen);
                    if (c.ok()) {
                        route = "llm";
                        sql = gen;
                    } else {
                        reject = "生成的 SQL 未通过安全校验：" + c.reason();
                        sql = gen;
                    }
                }
            } catch (LlmGateway.Unavailable e) {
                log.info("问数降级到意图匹配：{}", e.getMessage());
            }
        }
        Result result = null;
        if ("llm".equals(route)) {
            try {
                result = execute(sql);
            } catch (DataAccessException e) {
                log.info("大模型 SQL 执行失败，降级到意图匹配：{}", e.getMostSpecificCause().getMessage());
                route = null;
                sql = null;
                hint = null;
            }
        }
        if (route == null && reject == null) {
            var best = ranked(q);
            if (!best.isEmpty() && best.get(0).getValue() >= INTENT_THRESHOLD) {
                route = "intent";
                sql = best.get(0).getKey().sql();
                try {
                    result = execute(sql);
                } catch (DataAccessException e) {
                    log.warn("标准 SQL 执行失败：{}", e.getMostSpecificCause().getMessage());
                    route = null;
                    reject = "查询暂时无法执行，请稍后再试";
                }
            } else {
                reject = "没能理解这个问题，可以换个说法，或参考下面的示例问题";
            }
        }

        Map<String, Object> chart;
        String answer;
        List<String> suggestions;
        List<String> columns = result == null ? List.of() : result.columns();
        List<List<Object>> rows = result == null ? List.of() : result.rows();
        if (result != null) {
            chart = chart(columns, rows, hint, q);
            String[] summary = summarize(userId, q, sql, result);
            answer = summary[0];
            suggestions = summary.length > 1 ? List.of(summary).subList(1, summary.length) : List.of();
            if (suggestions.isEmpty()) {
                suggestions = similarQuestions(q, sql, 2);
            }
        } else {
            route = "reject";
            chart = Map.of("type", "table");
            answer = reject + "。";
            suggestions = similarQuestions(q, null, 3);
        }
        int elapsed = (int) (System.currentTimeMillis() - t0);
        long mid = insertMessage(sid, "assistant", answer, "reject".equals(route) ? null : sql, Rows.toJson(chart),
                result == null ? null : Rows.toJson(columns), result == null ? null : Rows.toJson(rows), route, reject, elapsed);
        jdbc.update("UPDATE agent_chat_session SET updated_at = NOW() WHERE id = ?", sid);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", sid);
        out.put("messageId", mid);
        out.put("route", route);
        out.put("sql", "reject".equals(route) ? null : sql);
        out.put("columns", columns);
        out.put("rows", rows);
        out.put("chart", chart);
        out.put("answer", answer);
        out.put("suggestions", suggestions);
        out.put("elapsedMs", elapsed);
        out.put("rejectReason", "reject".equals(route) ? reject : null);
        return out;
    }

    private Result execute(String sql) {
        return reader.query("SET STATEMENT max_statement_time=3 FOR " + sql, rs -> {
            ResultSetMetaData md = rs.getMetaData();
            List<String> cols = new ArrayList<>();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                cols.add(md.getColumnLabel(i));
            }
            List<List<Object>> rows = new ArrayList<>();
            while (rs.next() && rows.size() < SqlGuard.MAX_LIMIT) {
                List<Object> row = new ArrayList<>(cols.size());
                for (int i = 1; i <= cols.size(); i++) {
                    row.add(Rows.value(rs.getObject(i)));
                }
                rows.add(row);
            }
            return new Result(cols, rows);
        });
    }

    /** 选图：1 行 1 数值 → number；类别 + 数值 → bar（≤ 8 行且是占比 → pie）；月份列 → line；两类别 + 数值 → heatmap；否则 table。 */
    static Map<String, Object> chart(List<String> cols, List<List<Object>> rows, String hint, String question) {
        List<Integer> num = new ArrayList<>();
        List<Integer> cat = new ArrayList<>();
        for (int i = 0; i < cols.size(); i++) {
            boolean any = false;
            boolean allNum = true;
            for (List<Object> r : rows) {
                Object v = r.get(i);
                if (v != null) {
                    any = true;
                    allNum &= v instanceof Number;
                }
            }
            (any && allNum ? num : cat).add(i);
        }
        Map<String, Object> c = new LinkedHashMap<>();
        if (rows.size() == 1 && cols.size() == 1 && num.size() == 1) {
            c.put("type", "number");
            c.put("y", List.of(cols.get(0)));
            return c;
        }
        if (num.isEmpty() || cat.isEmpty() || rows.isEmpty()) {
            c.put("type", "table");
            return c;
        }
        Integer month = cat.stream().filter(i -> cols.get(i).contains("月份") || cols.get(i).toLowerCase(Locale.ROOT).contains("month")
                || rows.stream().allMatch(r -> r.get(i) == null || MONTH.matcher(String.valueOf(r.get(i))).matches())).findFirst().orElse(null);
        String type;
        if (cat.size() == 2) {
            type = "heatmap";
        } else if (cat.size() == 1 && month != null) {
            type = "line";
        } else if (cat.size() == 1) {
            boolean share = num.size() == 1 && (SHARE.matcher(cols.get(num.get(0))).find() || SHARE.matcher(question).find() || sumsToOne(rows, num.get(0)));
            type = rows.size() <= 8 && share ? "pie" : "bar";
        } else {
            type = "table";
        }
        if (hint != null && CHARTS.contains(hint) && !"table".equals(type)) {
            type = "pie".equals(hint) && rows.size() > 8 ? "bar" : hint;
        }
        c.put("type", type);
        if (!"table".equals(type)) {
            int x = "line".equals(type) && month != null ? month : cat.get(0);
            c.put("x", cols.get(x));
            c.put("y", num.stream().map(cols::get).toList());
            if ("heatmap".equals(type) && cat.size() > 1) {
                c.put("series", cols.get(cat.get(1)));
            }
        }
        return c;
    }

    private static boolean sumsToOne(List<List<Object>> rows, int col) {
        double s = 0;
        for (List<Object> r : rows) {
            if (r.get(col) instanceof Number n) {
                s += n.doubleValue();
            }
        }
        return s > 0.98 && s < 1.02;
    }

    /** 返回 [回答, 追问1, 追问2…]：有大模型时按 answer_summary.v1（只许引用结果里的数字），否则模板句子。 */
    private String[] summarize(long userId, String q, String sql, Result r) {
        if (llm.enabled()) {
            try {
                Map<String, Object> res = new LinkedHashMap<>();
                res.put("columns", r.columns());
                res.put("rows", r.rows().size() > 50 ? r.rows().subList(0, 50) : r.rows());
                res.put("rowCount", r.rows().size());
                JsonNode obj = llm.callJson("answer_summary", "answer_summary.v1",
                        Map.of("question", q, "sql", sql, "result_json", Rows.toJson(res)), userId);
                String ans = obj.path("answer").asText("").strip();
                if (!ans.isEmpty()) {
                    List<String> out = new ArrayList<>();
                    out.add(ans);
                    obj.path("follow_ups").forEach(f -> {
                        if (f.isTextual() && !f.asText().isBlank() && out.size() < 4) {
                            out.add(f.asText());
                        }
                    });
                    return out.toArray(String[]::new);
                }
            } catch (LlmGateway.Unavailable ignored) {
                // 降级到模板
            }
        }
        return new String[]{template(r)};
    }

    static String template(Result r) {
        List<String> cols = r.columns();
        List<List<Object>> rows = r.rows();
        if (rows.isEmpty()) {
            return "当前数据中没有符合条件的岗位，可以放宽条件再试。";
        }
        if (rows.size() == 1) {
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < cols.size(); i++) {
                parts.add(cols.get(i) + "为 " + fmt(cols.get(i), rows.get(0).get(i)));
            }
            return "查询结果：" + String.join("，", parts) + "。";
        }
        int numCol = -1;
        int catCol = -1;
        for (int i = 0; i < cols.size(); i++) {
            final int k = i;
            boolean isNum = rows.stream().allMatch(x -> x.get(k) == null || x.get(k) instanceof Number) && rows.stream().anyMatch(x -> x.get(k) != null);
            if (isNum && numCol < 0) {
                numCol = i;
            } else if (!isNum && catCol < 0) {
                catCol = i;
            }
        }
        if (numCol < 0 || catCol < 0) {
            return "共查询到 " + rows.size() + " 行结果，详见表格。";
        }
        final int nc = numCol;
        List<Object> max = rows.stream().filter(x -> x.get(nc) != null).max(Comparator.comparingDouble(x -> ((Number) x.get(nc)).doubleValue())).orElse(null);
        List<Object> min = rows.stream().filter(x -> x.get(nc) != null).min(Comparator.comparingDouble(x -> ((Number) x.get(nc)).doubleValue())).orElse(null);
        StringBuilder sb = new StringBuilder("共查询到 ").append(rows.size()).append(" 行结果");
        if (max != null) {
            sb.append("，其中「").append(max.get(catCol)).append("」的").append(cols.get(nc)).append("最高，为 ").append(fmt(cols.get(nc), max.get(nc)));
        }
        if (min != null && min != max) {
            sb.append("；最低的是「").append(min.get(catCol)).append("」，为 ").append(fmt(cols.get(nc), min.get(nc)));
        }
        return sb.append("。").toString();
    }

    private static String fmt(String col, Object v) {
        if (v instanceof Number n) {
            double d = n.doubleValue();
            if (RATE_COL.matcher(col).find() && d >= 0 && d <= 1 && !(v instanceof Long)) {
                return String.format(Locale.ROOT, "%.1f%%", d * 100);
            }
            if (v instanceof Long || d == Math.rint(d)) {
                return String.valueOf((long) d);
            }
            return String.format(Locale.ROOT, "%.2f", d);
        }
        return v == null ? "空" : String.valueOf(v);
    }

    private List<String> similarQuestions(String q, String usedSql, int n) {
        return ranked(q).stream().map(Map.Entry::getKey).filter(e -> !e.sql().equals(usedSql)).limit(n).map(Example::question).toList();
    }

    // ---------------------------------------------------------------- 会话

    private long session(long userId, Long sessionId, String q) {
        if (sessionId != null) {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM agent_chat_session WHERE id = ? AND user_id = ?", Integer.class, sessionId, userId);
            if (n == null || n == 0) {
                throw ApiException.notFound("会话不存在");
            }
            return sessionId;
        }
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        String title = q.length() > 30 ? q.substring(0, 30) + "…" : q;
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO agent_chat_session (user_id, title) VALUES (?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, title);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    private long insertMessage(long sid, String role, String content, String sql, String chart, String cols, String rows, String route,
                               String reject, Integer elapsed) {
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement("INSERT INTO agent_chat_message (session_id, role, content, sql_text, chart_spec, "
                    + "columns_json, rows_json, route_level, reject_reason, elapsed_ms) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, sid);
            ps.setString(2, role);
            ps.setString(3, content);
            ps.setString(4, sql);
            ps.setString(5, chart);
            ps.setString(6, cols);
            ps.setString(7, rows);
            ps.setString(8, route);
            ps.setString(9, reject == null ? null : reject.length() > 255 ? reject.substring(0, 255) : reject);
            ps.setObject(10, elapsed);
            return ps;
        }, kh);
        return kh.getKey().longValue();
    }

    public List<Map<String, Object>> sessions(long userId) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT id, title, updated_at FROM agent_chat_session WHERE user_id = ? "
                + "ORDER BY updated_at DESC, id DESC LIMIT 200", userId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ((Number) r.get("id")).longValue());
            m.put("title", r.get("title"));
            m.put("updatedAt", Rows.value(r.get("updated_at")));
            out.add(m);
        }
        return out;
    }

    public List<Map<String, Object>> messages(long userId, long sessionId) {
        session(userId, sessionId, "");
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList("SELECT * FROM agent_chat_message WHERE session_id = ? ORDER BY id", sessionId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", ((Number) r.get("id")).longValue());
            m.put("role", r.get("role"));
            m.put("content", r.get("content"));
            m.put("sql", r.get("sql_text"));
            m.put("chart", Rows.parseJson(r.get("chart_spec")));
            m.put("columns", Rows.parseJson(r.get("columns_json")));
            m.put("rows", Rows.parseJson(r.get("rows_json")));
            m.put("route", r.get("route_level"));
            m.put("rejectReason", r.get("reject_reason"));
            m.put("elapsedMs", r.get("elapsed_ms"));
            m.put("createdAt", Rows.value(r.get("created_at")));
            out.add(m);
        }
        return out;
    }

    public void deleteSession(long userId, long sessionId) {
        session(userId, sessionId, "");
        jdbc.update("DELETE FROM agent_chat_message WHERE session_id = ?", sessionId);
        jdbc.update("DELETE FROM agent_chat_session WHERE id = ? AND user_id = ?", sessionId, userId);
    }
}
