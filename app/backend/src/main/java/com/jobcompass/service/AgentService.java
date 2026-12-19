package com.jobcompass.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.jobcompass.common.ApiException;
import com.jobcompass.common.Rows;
import com.jobcompass.config.AppProps;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.NormKey;
import com.jobcompass.index.SkillDict;
import com.jobcompass.index.Snapshot;
import com.jobcompass.llm.LlmGateway;
import com.jobcompass.security.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * S5 问数助手。路由：有大模型 → text2sql.v1 / text2sql_mt.v1 生成 SQL（route=llm）；没有或失败 → 实体槽位规划器生成白名单参数化
 * SQL（route=slot，支持离线多轮槽位继承）→ 与 questions.jsonl 做字符二元组相似度匹配并经过实体防错配校验（route=intent）；
 * 都不行或校验不通过 → route=reject 并给追问建议。
 * 执行：ji_reader 只读账号 + SET STATEMENT max_statement_time=3 FOR …，最多 500 行。
 */
@Service
public class AgentService {
    private static final Logger log = LoggerFactory.getLogger(AgentService.class);
    // ACT: 二元组 Dice 相似度阈值取 0.5（同义改写约 0.5–0.7，攻击句约 0.2）；另加实体防错配守卫避免跨城/跨类张冠李戴。
    private static final double INTENT_THRESHOLD = 0.5;
    private static final int MAX_HISTORY_TURNS = 3;
    private static final int MAX_HISTORY_CHARS = 1200;
    private static final Set<String> CHARTS = Set.of("bar", "line", "pie", "heatmap", "table");
    private static final Set<String> PERSONAL_INSIGHT_DIMS = Set.of("city", "category", "tier", "skill");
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

    record HistoryTurn(String question, String sql) {
    }

    private static final int LLM_CACHE_MAX = 300;

    private record CachedSql(String sql, String chartHint) {
    }

    private final JdbcTemplate jdbc;
    private final JdbcTemplate reader;
    private final LlmGateway llm;
    private final List<Example> examples;
    private final RateLimiter rateLimiter;
    private final IndexService index;
    private final Map<String, CachedSql> llmSqlCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedSql> e) {
                    return size() > LLM_CACHE_MAX;
                }
            });
    private final Map<String, String[]> llmSummaryCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String[]> e) {
                    return size() > LLM_CACHE_MAX;
                }
            });

    public AgentService(JdbcTemplate jdbc, @Qualifier("readerJdbc") JdbcTemplate reader, LlmGateway llm,
                        AppProps props, RateLimiter rateLimiter, IndexService index) {
        this.jdbc = jdbc;
        this.reader = reader;
        this.llm = llm;
        this.examples = loadExamples(props.text2sqlQuestions());
        this.rateLimiter = rateLimiter;
        this.index = index;
        if (index != null) {
            index.onReload(s -> {
                llmSqlCache.clear();
                llmSummaryCache.clear();
            });
        }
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
                    SqlGuard.Check chk = SqlGuard.check(sql);
                    if (!chk.ok()) {
                        log.warn("跳过未通过安全校验的问数示例 id={}：{}", m.get("id"), chk.reason());
                        continue;
                    }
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
        return ask(userId, question, sessionId, null);
    }

    public Map<String, Object> ask(long userId, String question, Long sessionId, Boolean resetContext) {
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
        List<HistoryTurn> history = (sessionId != null && !Boolean.TRUE.equals(resetContext))
                ? loadHistory(sid)
                : List.of();
        String historyText = formatHistory(history);

        insertMessage(sid, "user", q, null, null, null, null, null, null, null);

        Snapshot snap = index.get();
        String rawBatchKey = snap == null ? null : snap.batchKey();
        String batchKey = rawBatchKey == null ? "" : rawBatchKey;
        boolean cacheable = snap != null && snap.ok && !batchKey.isEmpty();
        String route = null;
        String sql = null;
        String hint = null;
        String reject = null;
        boolean contextUsed = false;
        Map<String, Object> matchedSlots = Map.of();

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
        String sqlCacheKey = null;
        boolean sqlCacheHit = false;
        if (reject == null && llm.enabled()) {
            boolean useMt = !historyText.isEmpty();
            if (cacheable) {
                String model = llm.model();
                sqlCacheKey = Rows.sha256(Rows.toJson(List.of(
                        batchKey,
                        model == null ? "" : model,
                        useMt ? "text2sql_mt.v1" : "text2sql.v1",
                        historyText == null ? "" : historyText,
                        q == null ? "" : q
                )));
                CachedSql cachedSql = llmSqlCache.get(sqlCacheKey);
                if (cachedSql != null) {
                    SqlGuard.Check c = SqlGuard.check(cachedSql.sql());
                    if (c.ok()) {
                        route = "llm";
                        sql = cachedSql.sql();
                        hint = cachedSql.chartHint();
                        contextUsed = useMt;
                        sqlCacheHit = true;
                    } else {
                        llmSqlCache.remove(sqlCacheKey);
                    }
                }
            }
            if (!sqlCacheHit) {
                try {
                    JsonNode obj = useMt
                            ? llm.callJson("text2sql", "text2sql_mt.v1", Map.of("history", historyText, "question", q), userId)
                            : llm.callJson("text2sql", "text2sql.v1", Map.of("question", q), userId);
                    String gen = obj.path("sql").asText("").strip();
                    hint = obj.path("chart_hint").asText(null);
                    if (gen.isEmpty()) {
                        reject = obj.path("reason").asText("").isBlank() ? "这个问题无法用现有数据回答" : obj.path("reason").asText();
                    } else {
                        SqlGuard.Check c = SqlGuard.check(gen);
                        if (c.ok()) {
                            route = "llm";
                            sql = gen;
                            contextUsed = useMt;
                        } else {
                            reject = "生成的 SQL 未通过安全校验：" + c.reason();
                            sql = gen;
                        }
                    }
                } catch (LlmGateway.Unavailable e) {
                    log.info("问数降级到实体槽位规划/意图匹配：{}", e.getMessage());
                }
            }
        }
        Result result = null;
        if ("llm".equals(route)) {
            try {
                result = execute(sql);
                if (result != null && cacheable && sqlCacheKey != null && !sqlCacheHit
                        && (index == null || index.get() == snap)) {
                    llmSqlCache.put(sqlCacheKey, new CachedSql(sql, hint));
                }
                matchedSlots = SlotSqlPlanner.extract(q, snap).toSummaryMap(snap, null);
            } catch (DataAccessException e) {
                if (sqlCacheHit && sqlCacheKey != null) {
                    llmSqlCache.remove(sqlCacheKey);
                }
                log.info("大模型 SQL 执行失败，降级到实体槽位规划/意图匹配：{}", e.getMostSpecificCause().getMessage());
                route = null;
                sql = null;
                hint = null;
                contextUsed = false;
            }
        }
        if (route == null && reject == null) {
            SlotPlan plan = SlotSqlPlanner.plan(q, history, snap);
            if (plan != null) {
                try {
                    result = execute(plan.sql());
                    route = "slot";
                    sql = plan.sql();
                    hint = plan.chartHint();
                    contextUsed = plan.contextUsed();
                    matchedSlots = plan.matchedSlots();
                } catch (DataAccessException e) {
                    log.warn("实体槽位 SQL 执行失败，降级到意图匹配：{}", e.getMostSpecificCause().getMessage());
                }
            }
        }
        if (route == null && reject == null) {
            SlotSqlPlanner.Slots qSlots = SlotSqlPlanner.extract(q, snap);
            matchedSlots = qSlots.toSummaryMap(snap, null);
            var best = ranked(q);
            boolean mismatchBlocked = false;
            Example matchedExample = null;
            for (Map.Entry<Example, Double> cand : best) {
                if (cand.getValue() < INTENT_THRESHOLD) {
                    break;
                }
                if (SlotSqlPlanner.intentExampleMatches(qSlots, cand.getKey(), snap)) {
                    matchedExample = cand.getKey();
                    break;
                }
                mismatchBlocked = true;
            }
            if (matchedExample != null) {
                SqlGuard.Check chk = SqlGuard.check(matchedExample.sql());
                if (!chk.ok()) {
                    log.warn("意图匹配示例 SQL 未通过安全校验 id={}：{}", matchedExample.id(), chk.reason());
                    reject = "匹配的查询未通过安全校验：" + chk.reason();
                } else {
                    route = "intent";
                    sql = matchedExample.sql();
                    try {
                        result = execute(sql);
                    } catch (DataAccessException e) {
                        log.warn("标准 SQL 执行失败：{}", e.getMostSpecificCause().getMessage());
                        route = null;
                        reject = "查询暂时无法执行，请稍后再试";
                    }
                }
            } else if (mismatchBlocked) {
                reject = "未能为当前实体条件匹配到精确查询，可以明确指定城市、岗位类别或技能名称后重试，或参考下面的示例问题";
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
            String[] summary = summarize(userId, snap, q, sql, result);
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
        String finalSql = "reject".equals(route) ? null : sql;
        Map<String, Object> drilldown = drilldown(finalSql, columns, snap);
        Map<String, Object> personalInsight = "reject".equals(route) ? null : personalInsight(userId, drilldown, rows, snap);

        int elapsed = (int) (System.currentTimeMillis() - t0);
        long mid = insertMessage(sid, "assistant", answer, finalSql, Rows.toJson(chart),
                result == null ? null : Rows.toJson(columns), result == null ? null : Rows.toJson(rows), route, reject, elapsed);
        jdbc.update("UPDATE agent_chat_session SET updated_at = NOW() WHERE id = ?", sid);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessionId", sid);
        out.put("messageId", mid);
        out.put("route", route);
        out.put("sql", finalSql);
        out.put("columns", columns);
        out.put("rows", rows);
        out.put("chart", chart);
        out.put("answer", answer);
        out.put("suggestions", suggestions);
        out.put("elapsedMs", elapsed);
        out.put("rejectReason", "reject".equals(route) ? reject : null);
        out.put("contextUsed", contextUsed);
        out.put("matchedSlots", matchedSlots);
        out.put("drilldown", drilldown);
        out.put("personalInsight", personalInsight);
        return out;
    }

    private List<HistoryTurn> loadHistory(long sessionId) {
        List<Map<String, Object>> recent = jdbc.queryForList(
                "SELECT id, role, content, sql_text, route_level FROM agent_chat_message "
                        + "WHERE session_id = ? ORDER BY id DESC LIMIT 8", sessionId);
        if (recent.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> chrono = new ArrayList<>(recent);
        Collections.reverse(chrono);
        List<HistoryTurn> turns = new ArrayList<>();
        for (int i = 0; i + 1 < chrono.size(); i++) {
            Map<String, Object> u = chrono.get(i);
            Map<String, Object> a = chrono.get(i + 1);
            if ("user".equals(u.get("role")) && "assistant".equals(a.get("role"))) {
                String routeLevel = Rows.str(a.get("route_level"));
                String sqlText = Rows.str(a.get("sql_text"));
                String qText = Rows.str(u.get("content"));
                if (!"reject".equals(routeLevel) && sqlText != null && !sqlText.isBlank()
                        && qText != null && !qText.isBlank()) {
                    turns.add(new HistoryTurn(qText.strip(), sqlText.strip()));
                }
                i++;
            }
        }
        if (turns.size() > MAX_HISTORY_TURNS) {
            return new ArrayList<>(turns.subList(turns.size() - MAX_HISTORY_TURNS, turns.size()));
        }
        return turns;
    }

    static String formatHistory(List<HistoryTurn> turns) {
        if (turns == null || turns.isEmpty()) {
            return "";
        }
        List<String> blocks = new ArrayList<>();
        int total = 0;
        for (int i = turns.size() - 1; i >= 0; i--) {
            HistoryTurn t = turns.get(i);
            String cleanQ = t.question().replaceAll("[\\r\\n]+", " ").strip();
            String q = cleanQ.length() > 180 ? cleanQ.substring(0, 180) : cleanQ;
            String cleanS = t.sql().replaceAll("[\\r\\n]+", " ").strip();
            String s = cleanS.length() > 360 ? cleanS.substring(0, 360) : cleanS;
            String block = "问题：" + q + "\nSQL：" + s;
            if (!blocks.isEmpty() && total + block.length() + 12 > MAX_HISTORY_CHARS) {
                break;
            }
            blocks.add(block);
            total += block.length() + 12;
        }
        Collections.reverse(blocks);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < blocks.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            sb.append("第 ").append(i + 1).append(" 轮").append(blocks.get(i));
        }
        String out = sb.toString();
        return out.length() > MAX_HISTORY_CHARS ? out.substring(0, MAX_HISTORY_CHARS) : out;
    }

    private Result execute(String sql) {
        SqlGuard.Check chk = SqlGuard.check(sql);
        if (!chk.ok()) {
            throw new IllegalStateException("SQL 校验未通过: " + chk.reason());
        }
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
    private String[] summarize(long userId, Snapshot snap, String q, String sql, Result r) {
        if (llm.enabled()) {
            Map<String, Object> res = new LinkedHashMap<>();
            res.put("columns", r.columns());
            res.put("rows", r.rows().size() > 50 ? r.rows().subList(0, 50) : r.rows());
            res.put("rowCount", r.rows().size());
            String previewJson = Rows.toJson(res);
            String rawBatchKey = snap == null ? null : snap.batchKey();
            String batchKey = rawBatchKey == null ? "" : rawBatchKey;
            boolean cacheable = snap != null && snap.ok && !batchKey.isEmpty();
            String sumCacheKey = null;
            if (cacheable) {
                String model = llm.model();
                sumCacheKey = Rows.sha256(Rows.toJson(List.of(
                        batchKey,
                        model == null ? "" : model,
                        "answer_summary.v1",
                        q == null ? "" : q,
                        sql == null ? "" : sql,
                        previewJson
                )));
                String[] hit = llmSummaryCache.get(sumCacheKey);
                if (hit != null) {
                    return hit.clone();
                }
            }
            try {
                JsonNode obj = llm.callJson("answer_summary", "answer_summary.v1",
                        Map.of("question", q, "sql", sql, "result_json", previewJson), userId);
                String ans = obj.path("answer").asText("").strip();
                if (!ans.isEmpty()) {
                    List<String> out = new ArrayList<>();
                    out.add(ans);
                    obj.path("follow_ups").forEach(f -> {
                        if (f.isTextual() && !f.asText().isBlank() && out.size() < 4) {
                            out.add(f.asText());
                        }
                    });
                    String[] arr = out.toArray(String[]::new);
                    if (cacheable && sumCacheKey != null && (index == null || index.get() == snap)) {
                        llmSummaryCache.put(sumCacheKey, arr.clone());
                    }
                    return arr;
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
        Snapshot snap = index.get();
        List<Map<String, Object>> out = new ArrayList<>();
        int lastEligibleIdx = -1;
        Map<String, Object> lastDrilldown = null;
        List<List<Object>> lastRows = null;
        for (Map<String, Object> r : jdbc.queryForList("SELECT * FROM agent_chat_message WHERE session_id = ? ORDER BY id", sessionId)) {
            Map<String, Object> m = new LinkedHashMap<>();
            String role = Rows.str(r.get("role"));
            String sqlText = Rows.str(r.get("sql_text"));
            Object colsObj = Rows.parseJson(r.get("columns_json"));
            Object rowsObj = Rows.parseJson(r.get("rows_json"));
            String routeLevel = Rows.str(r.get("route_level"));
            m.put("id", ((Number) r.get("id")).longValue());
            m.put("role", role);
            m.put("content", r.get("content"));
            m.put("sql", sqlText);
            m.put("chart", Rows.parseJson(r.get("chart_spec")));
            m.put("columns", colsObj);
            m.put("rows", rowsObj);
            m.put("route", r.get("route_level"));
            m.put("rejectReason", r.get("reject_reason"));
            m.put("elapsedMs", r.get("elapsed_ms"));
            m.put("createdAt", Rows.value(r.get("created_at")));
            Map<String, Object> dd = null;
            if ("assistant".equals(role) && sqlText != null && !sqlText.isBlank() && colsObj instanceof List<?> rawCols) {
                List<String> cols = rawCols.stream().map(Rows::str).toList();
                dd = drilldown(sqlText, cols, snap);
            }
            m.put("drilldown", dd);
            m.put("personalInsight", null);
            if ("assistant".equals(role) && !"reject".equals(routeLevel)) {
                lastEligibleIdx = out.size();
                lastDrilldown = dd;
                lastRows = toRowLists(rowsObj);
            }
            out.add(m);
        }
        if (lastEligibleIdx >= 0 && lastDrilldown != null && lastRows != null && !lastRows.isEmpty()) {
            out.get(lastEligibleIdx).put("personalInsight", personalInsight(userId, lastDrilldown, lastRows, snap));
        }
        return out;
    }

    private static List<List<Object>> toRowLists(Object rowsObj) {
        if (!(rowsObj instanceof List<?> rawRows) || rawRows.isEmpty()) {
            return List.of();
        }
        List<List<Object>> out = new ArrayList<>(rawRows.size());
        for (Object row : rawRows) {
            if (row instanceof List<?> rawRow) {
                out.add(new ArrayList<>(rawRow));
            }
        }
        return out;
    }

    /** 基于内存岗位索引与当前用户的技能/学历档案，为问数结果叠加轻量个性化可投测算（不改表结构、不走只读账号）。 */
    Map<String, Object> personalInsight(long userId, Map<String, Object> drilldown, List<List<Object>> rows, Snapshot snap) {
        if (drilldown == null || rows == null || rows.isEmpty() || snap == null || !snap.ok || snap.jobs.isEmpty()) {
            return null;
        }
        String dim = Rows.str(drilldown.get("dim"));
        if (dim == null || !PERSONAL_INSIGHT_DIMS.contains(dim)) {
            return null;
        }
        if (!(drilldown.get("columnIndex") instanceof Number colNum)) {
            return null;
        }
        int colIdx = colNum.intValue();
        if (colIdx < 0) {
            return null;
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> baseFilter = drilldown.get("baseFilter") instanceof Map<?, ?> bf
                ? (Map<String, Object>) bf : Map.of();
        String bfIndustry = nonBlankOrNull(Rows.str(baseFilter.get("industry")));
        if (bfIndustry != null) {
            return null;
        }

        Map<String, String> userLevels = new LinkedHashMap<>();
        List<Map<String, Object>> profRows = jdbc.queryForList(
                "SELECT skill_id, level FROM student_skill_profile WHERE user_id = ?", userId);
        if (profRows != null) {
            for (Map<String, Object> r : profRows) {
                String sid = Rows.str(r.get("skill_id"));
                if (sid != null && !sid.isBlank()) {
                    userLevels.put(sid.strip(), "familiar".equals(Rows.str(r.get("level"))) ? "familiar" : "proficient");
                }
            }
        }
        if (userLevels.isEmpty()) {
            Map<String, Object> empty = new LinkedHashMap<>();
            empty.put("hasProfile", false);
            empty.put("summary", "建立个人技能档案后，问数结果将自动叠加你的个人可投岗位测算。");
            return empty;
        }

        List<String> eduRows = jdbc.queryForList(
                "SELECT education_level FROM student_target WHERE user_id = ?", String.class, userId);
        String edu = (eduRows == null || eduRows.isEmpty() || eduRows.get(0) == null || eduRows.get(0).isBlank())
                ? "本科" : eduRows.get(0).strip();
        int defaultRank = snap.eduRank.getOrDefault("本科", 2);
        int myRank = snap.eduRank.getOrDefault(edu, defaultRank);
        double theta = 0.6;

        if ("skill".equals(dim)) {
            List<Map<String, Object>> items = new ArrayList<>();
            List<String> ownedLabels = new ArrayList<>();
            List<String> missingLabels = new ArrayList<>();
            Set<String> seenKeys = new HashSet<>();
            for (List<Object> row : rows) {
                if (items.size() >= 8) {
                    break;
                }
                if (row == null || colIdx >= row.size()) {
                    continue;
                }
                String raw = Rows.str(row.get(colIdx));
                if (raw == null || raw.isBlank()) {
                    continue;
                }
                String trimmed = raw.strip();
                SkillDict.Skill sk = snap.dict == null ? null : snap.dict.skill(trimmed);
                if (sk != null && !sk.active()) {
                    sk = null;
                }
                if (sk == null) {
                    sk = findSkillByName(trimmed, snap);
                }
                String skillId = sk != null ? sk.id() : null;
                String label = sk != null ? sk.name() : trimmed;
                String dedupKey = skillId != null ? skillId : label;
                if (!seenKeys.add(dedupKey)) {
                    continue;
                }
                String uLv = skillId != null ? userLevels.get(skillId) : null;
                boolean owned = uLv != null;
                if (owned) {
                    ownedLabels.add(label);
                } else {
                    missingLabels.add(label);
                }
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("label", label);
                item.put("skillId", skillId);
                item.put("owned", owned);
                item.put("userLevel", uLv);
                items.add(item);
            }
            if (items.isEmpty()) {
                return null;
            }
            int ownedCnt = ownedLabels.size();
            String ownedNames = ownedLabels.size() <= 4
                    ? String.join("、", ownedLabels)
                    : String.join("、", ownedLabels.subList(0, 4)) + "等";
            String topMissingNames = String.join("、", missingLabels.subList(0, Math.min(3, missingLabels.size())));
            String summary;
            if (ownedCnt == 0) {
                summary = "结合你的 " + userLevels.size() + " 项技能档案：榜单前 " + items.size()
                        + " 项技能你暂未覆盖，优先建议补齐 " + topMissingNames + "。";
            } else if (missingLabels.isEmpty()) {
                summary = "结合你的 " + userLevels.size() + " 项技能档案：榜单前 " + items.size()
                        + " 项技能你已全部掌握（" + ownedNames + "），技能覆盖度很强。";
            } else {
                summary = "结合你的 " + userLevels.size() + " 项技能档案：榜单前 " + items.size()
                        + " 项技能中你已掌握 " + ownedCnt + " 项（" + ownedNames + "），优先建议补齐 " + topMissingNames + "。";
            }
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("hasProfile", true);
            out.put("ownedCount", userLevels.size());
            out.put("educationLevel", edu);
            out.put("theta", theta);
            out.put("dim", dim);
            out.put("summary", summary);
            out.put("items", items);
            return out;
        }

        // city / category / tier
        Map<String, String> cnToCode = new LinkedHashMap<>();
        if ("category".equals(dim)) {
            snap.categoryCn.forEach((code, cn) -> {
                if (cn != null && !cn.isBlank()) {
                    cnToCode.putIfAbsent(cn.strip(), code);
                }
            });
        }
        record TargetGroup(String label, String matchKey) {
        }
        List<TargetGroup> targets = new ArrayList<>();
        Set<String> seenTargets = new HashSet<>();
        for (List<Object> row : rows) {
            if (targets.size() >= 5) {
                break;
            }
            if (row == null || colIdx >= row.size()) {
                continue;
            }
            String raw = Rows.str(row.get(colIdx));
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String trimmed = raw.strip();
            String label;
            String matchKey;
            if ("category".equals(dim)) {
                if (snap.categoryCn.containsKey(trimmed)) {
                    matchKey = trimmed;
                    label = snap.categoryCn.get(trimmed);
                } else if (cnToCode.containsKey(trimmed)) {
                    matchKey = cnToCode.get(trimmed);
                    label = trimmed;
                } else {
                    matchKey = trimmed;
                    label = trimmed;
                }
            } else {
                matchKey = trimmed;
                label = trimmed;
            }
            if (seenTargets.add(matchKey)) {
                targets.add(new TargetGroup(label, matchKey));
            }
        }
        if (targets.isEmpty()) {
            return null;
        }

        String bfCity = nonBlankOrNull(Rows.str(baseFilter.get("city")));
        String bfCat = nonBlankOrNull(Rows.str(baseFilter.get("category")));
        String bfTier = nonBlankOrNull(Rows.str(baseFilter.get("tier")));
        String bfEdu = nonBlankOrNull(Rows.str(baseFilter.get("education")));
        String bfSkillId = nonBlankOrNull(Rows.str(baseFilter.get("skillId")));
        boolean bfFresh = Boolean.TRUE.equals(baseFilter.get("fresh"));

        Map<String, List<Snapshot.Job>> buckets = new LinkedHashMap<>();
        for (TargetGroup tg : targets) {
            buckets.put(tg.matchKey(), new ArrayList<>());
        }
        for (Snapshot.Job j : snap.jobs) {
            if (j.lvTotal() <= 0) {
                continue;
            }
            if ((bfCity != null && !bfCity.equals(j.city()))
                    || (bfCat != null && !bfCat.equals(j.category()))
                    || (bfTier != null && !bfTier.equals(j.tier()))
                    || (bfEdu != null && !bfEdu.equals(j.educationLevel()))
                    || (bfSkillId != null && !j.lv().containsKey(bfSkillId))
                    || (bfFresh && !j.fresh())) {
                continue;
            }
            String key = switch (dim) {
                case "city" -> j.city();
                case "category" -> j.category();
                default -> j.tier();
            };
            List<Snapshot.Job> bucket = key == null ? null : buckets.get(key);
            if (bucket != null) {
                bucket.add(j);
            }
        }

        Set<String> mine = userLevels.keySet();
        List<Map<String, Object>> items = new ArrayList<>(targets.size());
        Map<String, Object> bestItem = null;
        int bestEligible = -1;
        int bestTotal = -1;
        for (TargetGroup tg : targets) {
            List<Snapshot.Job> bucket = buckets.get(tg.matchKey());
            int totalJobs = bucket.size();
            int eligibleJobs = 0;
            Map<String, Integer> unlockCnt = new HashMap<>();
            for (Snapshot.Job j : bucket) {
                if (j.eduRank() > myRank) {
                    continue;
                }
                double s = JobService.score(j, mine);
                if (s >= theta - 1e-9) {
                    eligibleJobs++;
                } else {
                    double haveW = s * j.lvTotal();
                    for (Map.Entry<String, Double> e : j.lv().entrySet()) {
                        String sid = e.getKey();
                        if (!mine.contains(sid) && (haveW + e.getValue()) / j.lvTotal() >= theta - 1e-9) {
                            unlockCnt.merge(sid, 1, Integer::sum);
                        }
                    }
                }
            }
            String bestSid = null;
            int bestUnlock = 0;
            double bestPen = -1.0;
            for (Map.Entry<String, Integer> e : unlockCnt.entrySet()) {
                String sid = e.getKey();
                int cnt = e.getValue();
                Snapshot.Market mk = snap.market.get(sid);
                double pen = mk == null ? 0.0 : mk.pen();
                if (cnt > bestUnlock
                        || (cnt == bestUnlock && pen > bestPen)
                        || (cnt == bestUnlock && pen == bestPen && (bestSid == null || sid.compareTo(bestSid) < 0))) {
                    bestSid = sid;
                    bestUnlock = cnt;
                    bestPen = pen;
                }
            }
            SkillDict.Skill gapSk = bestSid == null || snap.dict == null ? null : snap.dict.skill(bestSid);
            String topGapSkill = bestSid == null ? null : (gapSk != null ? gapSk.name() : bestSid);
            double eligibleRatio = totalJobs > 0 ? Rows.round((double) eligibleJobs / totalJobs, 4) : 0.0;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("label", tg.label());
            item.put("totalJobs", totalJobs);
            item.put("eligibleJobs", eligibleJobs);
            item.put("eligibleRatio", eligibleRatio);
            item.put("topGapSkill", topGapSkill);
            item.put("topGapUnlock", bestUnlock);
            items.add(item);

            if (bestItem == null || eligibleJobs > bestEligible || (eligibleJobs == bestEligible && totalJobs > bestTotal)) {
                bestItem = item;
                bestEligible = eligibleJobs;
                bestTotal = totalJobs;
            }
        }

        List<String> summaryParts = new ArrayList<>();
        for (int i = 0; i < Math.min(3, items.size()); i++) {
            Map<String, Object> it = items.get(i);
            String lbl = Rows.str(it.get("label"));
            int el = ((Number) it.get("eligibleJobs")).intValue();
            int tot = ((Number) it.get("totalJobs")).intValue();
            double ratio = ((Number) it.get("eligibleRatio")).doubleValue();
            summaryParts.add(lbl + "可投 " + el + "/" + tot + " 岗（" + String.format(Locale.ROOT, "%.1f%%", ratio * 100.0) + "）");
        }
        String bestLabel = bestItem == null ? null : Rows.str(bestItem.get("label"));
        String bestGap = bestItem == null ? null : Rows.str(bestItem.get("topGapSkill"));
        int bestUnlock = bestItem == null ? 0 : ((Number) bestItem.get("topGapUnlock")).intValue();
        String summary = "结合你的 " + userLevels.size() + " 项技能（" + edu + "，阈值 60%）：" + String.join("、", summaryParts)
                + (bestGap != null && bestUnlock > 0
                ? "；在" + bestLabel + "优先补齐 " + bestGap + " 可额外解锁 +" + bestUnlock + " 岗。"
                : "。");

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("hasProfile", true);
        out.put("ownedCount", userLevels.size());
        out.put("educationLevel", edu);
        out.put("theta", theta);
        out.put("dim", dim);
        out.put("summary", summary);
        out.put("items", items);
        return out;
    }

    private static String nonBlankOrNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    @Transactional
    public void deleteSession(long userId, long sessionId) {
        session(userId, sessionId, "");
        jdbc.update("DELETE FROM agent_chat_message WHERE session_id = ?", sessionId);
        jdbc.update("DELETE FROM agent_chat_session WHERE id = ? AND user_id = ?", sessionId, userId);
    }

    // ---------------------------------------------------------------- 动态下钻元数据（无须改表结构，支持历史消息）

    private static boolean isSqlIdentChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$';
    }

    private static boolean matchesKeywordAt(String sql, int pos, String kw) {
        int len = kw.length();
        if (pos < 0 || pos + len > sql.length()) {
            return false;
        }
        if (pos > 0 && isSqlIdentChar(sql.charAt(pos - 1))) {
            return false;
        }
        if (pos + len < sql.length() && isSqlIdentChar(sql.charAt(pos + len))) {
            return false;
        }
        return sql.regionMatches(true, pos, kw, 0, len);
    }

    private static boolean matchesTwoWordKeywordAt(String sql, int pos, String w1, String w2) {
        if (!matchesKeywordAt(sql, pos, w1)) {
            return false;
        }
        int j = pos + w1.length();
        int n = sql.length();
        int wsStart = j;
        while (j < n && Character.isWhitespace(sql.charAt(j))) {
            j++;
        }
        return j > wsStart && matchesKeywordAt(sql, j, w2);
    }

    private static int skipQuoted(String sql, int start) {
        int n = sql.length();
        char q = sql.charAt(start);
        int i = start + 1;
        if (q == '`') {
            while (i < n) {
                if (sql.charAt(i) == '`') {
                    if (i + 1 < n && sql.charAt(i + 1) == '`') {
                        i += 2;
                    } else {
                        return i + 1;
                    }
                } else {
                    i++;
                }
            }
            return n;
        }
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\\') {
                i += 2;
            } else if (c == q) {
                if (i + 1 < n && sql.charAt(i + 1) == q) {
                    i += 2;
                } else {
                    return i + 1;
                }
            } else {
                i++;
            }
        }
        return n;
    }

    /** 括号深度与引号/反引号感知的 WHERE 子句提取器，正确处理 IN (...) 与子查询边界。 */
    static List<String> extractWhereClauses(String sql) {
        List<String> out = new ArrayList<>();
        if (sql == null || sql.isBlank()) {
            return out;
        }
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = skipQuoted(sql, i);
                continue;
            }
            if (matchesKeywordAt(sql, i, "WHERE")) {
                int start = i + 5;
                int j = start;
                int depth = 0;
                while (j < n) {
                    char cj = sql.charAt(j);
                    if (cj == '\'' || cj == '"' || cj == '`') {
                        j = skipQuoted(sql, j);
                        continue;
                    }
                    if (cj == '(') {
                        depth++;
                        j++;
                        continue;
                    }
                    if (cj == ')') {
                        depth--;
                        if (depth < 0) {
                            break;
                        }
                        j++;
                        continue;
                    }
                    if (depth == 0) {
                        if (matchesTwoWordKeywordAt(sql, j, "GROUP", "BY")
                                || matchesTwoWordKeywordAt(sql, j, "ORDER", "BY")
                                || matchesKeywordAt(sql, j, "HAVING")
                                || matchesKeywordAt(sql, j, "LIMIT")
                                || matchesKeywordAt(sql, j, "OFFSET")
                                || matchesKeywordAt(sql, j, "UNION")
                                || matchesKeywordAt(sql, j, "INTERSECT")
                                || matchesKeywordAt(sql, j, "EXCEPT")) {
                            break;
                        }
                    }
                    j++;
                }
                String clause = sql.substring(start, j).strip();
                if (!clause.isEmpty()) {
                    out.add(clause);
                }
                i = j;
                continue;
            }
            i++;
        }
        return out;
    }

    private static String unwrapOuterParens(String s) {
        while (s.length() >= 2 && s.charAt(0) == '(' && s.charAt(s.length() - 1) == ')') {
            int depth = 0;
            boolean wrapsAll = true;
            int i = 0;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == '\'' || c == '"' || c == '`') {
                    i = skipQuoted(s, i);
                    continue;
                }
                if (c == '(') {
                    depth++;
                } else if (c == ')') {
                    depth--;
                    if (depth == 0 && i < s.length() - 1) {
                        wrapsAll = false;
                        break;
                    }
                }
                i++;
            }
            if (!wrapsAll || depth != 0) {
                break;
            }
            s = s.substring(1, s.length() - 1).strip();
        }
        return s;
    }

    private static boolean hasTopLevelOr(String clause) {
        if (clause == null || clause.isBlank()) {
            return false;
        }
        String s = unwrapOuterParens(clause.strip());
        int n = s.length();
        int depth = 0;
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = skipQuoted(s, i);
                continue;
            }
            if (c == '(') {
                depth++;
                i++;
                continue;
            }
            if (c == ')') {
                depth = Math.max(0, depth - 1);
                i++;
                continue;
            }
            if (depth == 0 && matchesKeywordAt(s, i, "OR")) {
                return true;
            }
            i++;
        }
        return false;
    }

    private static SkillDict.Skill findSkillByName(String sname, Snapshot snap) {
        if (sname == null || sname.isBlank() || snap == null || snap.dict == null) {
            return null;
        }
        String nk = NormKey.of(sname);
        if (nk.isEmpty()) {
            return null;
        }
        SkillDict.Hit h = snap.dict.lookup(nk);
        if (h.matched()) {
            SkillDict.Skill sk = snap.dict.skill(h.skillId());
            if (sk != null && sk.active()) {
                return sk;
            }
        }
        for (SkillDict.Skill sk : snap.dict.skills.values()) {
            if (sk != null && sk.active() && nk.equals(NormKey.of(sk.name()))) {
                return sk;
            }
        }
        return null;
    }

    static Map<String, Object> drilldown(String sql, List<String> columns, Snapshot snap) {
        if (sql == null || sql.isBlank() || columns == null || columns.isEmpty()) {
            return null;
        }
        String dim = null;
        String colName = null;
        int colIdx = -1;
        for (int i = 0; i < columns.size(); i++) {
            String raw = columns.get(i);
            if (raw == null) {
                continue;
            }
            String d = detectDrillDim(raw.trim());
            if (d != null) {
                dim = d;
                colName = raw;
                colIdx = i;
                break;
            }
        }
        if (dim == null) {
            return null;
        }
        Map<String, Object> baseFilter = extractBaseFilter(sql, dim, snap);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("dim", dim);
        out.put("column", colName);
        out.put("columnIndex", colIdx);
        out.put("baseFilter", baseFilter);
        return out;
    }

    private static String detectDrillDim(String col) {
        String low = col.toLowerCase(Locale.ROOT);
        if ("城市".equals(col) || "city".equals(low)) {
            return "city";
        }
        if ("岗位类别".equals(col) || "类别".equals(col) || "category_cn".equals(low) || "job_category".equals(low)) {
            return "category";
        }
        if ("技能".equals(col) || "技能名称".equals(col) || "skill_name".equals(low) || "skill_id".equals(low)) {
            return "skill";
        }
        if ("学历".equals(col) || "学历要求".equals(col) || "education_level".equals(low)) {
            return "education";
        }
        if ("城市档".equals(col) || "城市层级".equals(col) || "city_tier".equals(low)) {
            return "tier";
        }
        if ("行业".equals(col) || "行业大类".equals(col) || "industry_l1".equals(low)) {
            return "industry";
        }
        if ("job_id".equals(low) || "岗位id".equals(low)) {
            return "jobId";
        }
        return null;
    }

    private static Map<String, Object> extractBaseFilter(String sql, String drillDim, Snapshot snap) {
        Map<String, Object> filter = new LinkedHashMap<>();
        List<String> wheres = new ArrayList<>();
        for (String seg : extractWhereClauses(sql)) {
            if (!seg.isBlank() && !hasTopLevelOr(seg)) {
                wheres.add(seg);
            }
        }
        if (wheres.isEmpty()) {
            return filter;
        }
        String joined = String.join(" AND ", wheres);
        if (!"city".equals(drillDim)) {
            String city = singleEqLiteral(joined, "city");
            if (city != null) {
                filter.put("city", city);
            }
        }
        if (!"category".equals(drillDim)) {
            String cat = singleEqLiteral(joined, "job_category");
            if (cat == null) {
                cat = singleEqLiteral(joined, "scope_category");
            }
            if (cat != null && !"ALL".equalsIgnoreCase(cat)) {
                filter.put("category", cat);
            } else if (snap != null) {
                String catCn = singleEqLiteral(joined, "category_cn");
                if (catCn != null) {
                    for (Map.Entry<String, String> e : snap.categoryCn.entrySet()) {
                        if (catCn.equals(e.getValue())) {
                            filter.put("category", e.getKey());
                            break;
                        }
                    }
                }
            }
        }
        if (!"tier".equals(drillDim)) {
            String tier = singleEqLiteral(joined, "city_tier");
            if (tier != null) {
                filter.put("tier", tier);
            }
        }
        if (!"education".equals(drillDim)) {
            String edu = singleEqLiteral(joined, "education_level");
            if (edu != null) {
                filter.put("education", edu);
            }
        }
        if (!"industry".equals(drillDim)) {
            String ind = singleEqLiteral(joined, "industry_l1");
            if (ind != null) {
                filter.put("industry", ind);
            }
        }
        if (!"skill".equals(drillDim)) {
            String sid = singleEqLiteral(joined, "skill_id");
            if (sid != null) {
                filter.put("skillId", sid);
            } else if (snap != null) {
                String sname = singleEqLiteral(joined, "skill_name");
                SkillDict.Skill sk = findSkillByName(sname, snap);
                if (sk != null) {
                    filter.put("skillId", sk.id());
                }
            }
        }
        if (Pattern.compile("(?i)(?:^|[\\s(])(?:[a-z_]+\\.)?`?is_fresh_friendly`?\\s*=\\s*1\\b").matcher(joined).find()) {
            filter.put("fresh", true);
        }
        return filter;
    }

    private static String singleEqLiteral(String whereClause, String column) {
        Pattern p = Pattern.compile("(?i)(?:^|[\\s(])(?:[a-z_]+\\.)?`?" + column + "`?\\s*=\\s*'((?:''|[^'])*)'");
        Matcher m = p.matcher(whereClause);
        Set<String> vals = new LinkedHashSet<>();
        while (m.find()) {
            vals.add(m.group(1).replace("''", "'"));
        }
        return vals.size() == 1 ? vals.iterator().next() : null;
    }

    private static List<String> eqOrInLiterals(String whereClause, String column) {
        Set<String> vals = new LinkedHashSet<>();
        Pattern eq = Pattern.compile("(?i)(?:^|[\\s(])(?:[a-z_]+\\.)?`?" + column + "`?\\s*=\\s*'((?:''|[^'])*)'");
        Matcher em = eq.matcher(whereClause);
        while (em.find()) {
            vals.add(em.group(1).replace("''", "'"));
        }
        Pattern in = Pattern.compile("(?i)(?:^|[\\s(])(?:[a-z_]+\\.)?`?" + column + "`?\\s+IN\\s*\\(\\s*('(?:''|[^'])*'(?:\\s*,\\s*'(?:''|[^'])*')*)\\s*\\)");
        Matcher im = in.matcher(whereClause);
        Pattern lit = Pattern.compile("'((?:''|[^'])*)'");
        while (im.find()) {
            Matcher lm = lit.matcher(im.group(1));
            while (lm.find()) {
                vals.add(lm.group(1).replace("''", "'"));
            }
        }
        return new ArrayList<>(vals);
    }

    // ---------------------------------------------------------------- 实体槽位规划器 + 离线多轮继承 + 防错配守卫

    record SlotPlan(String sql, String chartHint, String template, boolean contextUsed, Map<String, Object> matchedSlots) {
    }

    static final class SlotSqlPlanner {
        private static final Pattern FOLLOW_UP_PREFIX = Pattern.compile(
                "^(那|换成|改[为成看]|只看|再[看看查]|对比|比较|加上|如果|要是|还有|另外|去掉|不看|和|与|跟)");
        private static final Pattern FOLLOW_UP_SUFFIX = Pattern.compile("呢[？?！!。]*$");
        private static final Pattern ADDITIVE_CITY_PREFIX = Pattern.compile("^(对比|比较|和|与|跟|加上)");
        private static final Pattern ADDITIVE_SKILL_PREFIX = Pattern.compile("^(加上|再加|同时|以及)");

        private static final Pattern DOMAIN_CUE = Pattern.compile(
                "岗位|职位|工作|薪|工资|月薪|待遇|招聘|技能|学历|应届|校招|机会|平均|中位数|多少|数量|分布|对比|比较|排行|排名|前\\s*\\d+|top|类别|方向|行业|ai|大模型|算法|开发|工程|测试|运维|产品|运营|数据|硬件|芯片|嵌入式|前端|后端",
                Pattern.CASE_INSENSITIVE);

        private static final Pattern EMERGING_LLM = Pattern.compile("大模型应用|llm\\s*应用|llm_app", Pattern.CASE_INSENSITIVE);
        private static final Pattern EMERGING_AI_TOOL = Pattern.compile("ai\\s*工具|ai_tool", Pattern.CASE_INSENSITIVE);
        private static final Pattern EMERGING_AI_CORE = Pattern.compile("ai\\s*基础|ai_core", Pattern.CASE_INSENSITIVE);
        private static final Pattern EMERGING_BIGDATA = Pattern.compile("大数据基础|bigdata_base", Pattern.CASE_INSENSITIVE);

        private static final List<Map.Entry<String, Pattern>> CATEGORY_ALIASES = List.of(
                Map.entry("llm_aigc", Pattern.compile("大模型|aigc|(?<![a-z0-9])llm(?![a-z0-9])|多模态", Pattern.CASE_INSENSITIVE)),
                Map.entry("hardware_chip_embedded", Pattern.compile("嵌入式|硬件|芯片|单片机|固件", Pattern.CASE_INSENSITIVE)),
                Map.entry("data_bigdata", Pattern.compile("大数据|数据开发|数据分析|数仓|数据类|数据岗", Pattern.CASE_INSENSITIVE)),
                Map.entry("backend_dev", Pattern.compile("后端开发|后端|服务端|后台开发|后台岗", Pattern.CASE_INSENSITIVE)),
                Map.entry("frontend_dev", Pattern.compile("前端开发|web前端|前端", Pattern.CASE_INSENSITIVE)),
                Map.entry("mobile_client_dev", Pattern.compile("移动端|客户端|安卓|(?<![a-z0-9])android(?![a-z0-9])|(?<![a-z0-9])ios(?![a-z0-9])|鸿蒙", Pattern.CASE_INSENSITIVE)),
                Map.entry("test_ops_security", Pattern.compile("测试开发|软件测试|测试岗|测试类|测试|运维|信息安全|网络安全|安全岗|安全", Pattern.CASE_INSENSITIVE)),
                Map.entry("ai_algorithm", Pattern.compile("算法岗|算法类|算法工程|算法|机器学习|深度学习|计算机视觉", Pattern.CASE_INSENSITIVE)),
                Map.entry("product_ops_design", Pattern.compile("产品经理|产品岗|产品类|产品|运营|交互设计|ui设计|设计", Pattern.CASE_INSENSITIVE)),
                Map.entry("sales_marketing_support", Pattern.compile("销售|市场营销|售前|售后|技术支持|客服", Pattern.CASE_INSENSITIVE))
        );
        private static final Pattern AI_STANDALONE = Pattern.compile("(?<![a-z0-9])ai(?![a-z0-9])", Pattern.CASE_INSENSITIVE);
        private static final Pattern AI_RELATED_PAT = Pattern.compile("涉及\\s*ai|ai\\s*相关|涉\\s*ai|人工智能相关|ai\\s*占比|ai\\s*比例", Pattern.CASE_INSENSITIVE);

        private static final Pattern SAL_WAN = Pattern.compile("(?:月薪|薪资|工资)?\\s*(?:不低于|大于|高于|超过|>=)?\\s*(\\d+(?:\\.\\d+)?)\\s*万\\s*(?:以上|起|\\+|及以上)");
        private static final Pattern SAL_K = Pattern.compile("(?:月薪|薪资|工资)?\\s*(?:不低于|大于|高于|超过|>=)?\\s*(\\d+(?:\\.\\d+)?)\\s*[kK千]\\s*(?:以上|起|\\+|及以上)");
        private static final Pattern SAL_YUAN = Pattern.compile("(?:月薪|薪资|工资)\\s*(\\d{4,6})\\s*(?:元)?\\s*(?:以上|起|\\+|及以上)");
        private static final Pattern SAL_CMP = Pattern.compile("(?:月薪|薪资|工资)\\s*(?:大于|高于|超过|>=|不低于)\\s*(\\d+(?:\\.\\d+)?)\\s*(万|[kK千]|元)?");

        private static final Pattern TOP_N_1 = Pattern.compile("(?:前|top|TOP|排前|最多(?:的)?|最高(?:的)?|最常(?:要求)?(?:的)?)\\s*(\\d{1,4})(?!\\d)(?!\\s*(?:万|[kK千]|元|年|岁|个月))\\s*(?:个|名|项|位|条)?");
        private static final Pattern TOP_N_2 = Pattern.compile("(?<!\\d)(\\d{1,4})(?!\\d)\\s*(?:项|个)技能");

        private static final Pattern SQL_HAVING_COOCCUR = Pattern.compile("(?i)\\bHAVING\\s+COUNT\\s*\\(\\s*DISTINCT\\s+(?:[a-z_]+\\.)?`?skill_(?:id|name)`?");
        private static final Pattern SQL_GROUP_SKILL = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+(?:[a-z_]+\\.)?`?skill_name`?\\b");
        private static final Pattern SQL_GROUP_FRESH = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+IF\\s*\\(\\s*(?:[a-z_]+\\.)?`?is_fresh_friendly`?");
        private static final Pattern SQL_GROUP_EDU = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+(?:[a-z_]+\\.)?`?education_level`?\\b");
        private static final Pattern SQL_GROUP_CAT = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+(?:[a-z_]+\\.)?`?category_cn`?\\b");
        private static final Pattern SQL_GROUP_TIER = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+(?:[a-z_]+\\.)?`?city_tier`?\\b");
        private static final Pattern SQL_GROUP_CITY = Pattern.compile("(?i)\\bGROUP\\s+BY\\s+(?:[a-z_]+\\.)?`?city`?\\b");

        private static final Pattern FRESH_COMPARE = Pattern.compile("非应届|应届.{0,8}(?:对比|比较|差异|差距|占比|比例|区别)");
        private static final Pattern FRESH_FILTER = Pattern.compile("应届|校招|毕业生");
        private static final Pattern COOCCUR_CUE = Pattern.compile("同时|一起|兼备|都要求|既.+又|共同|组合");
        private static final Pattern SKILL_RANK_CUE = Pattern.compile(
                "技能(?:(?!岗位).){0,12}(?:排行|排名|最多|最高|最常|渗透率|前\\s*\\d+|top|哪些(?!城市|类别|方向|行业|学历|地区|公司)|核心|热门|必备)|(?:要求|出现|渗透率).{0,6}(?:最多|最高|最常).{0,10}技能|最[多高常](?:要求|出现)?(?:的)?.{0,8}技能|\\d+\\s*(?:项|个)技能",
                Pattern.CASE_INSENSITIVE);
        private static final Pattern OPPORTUNITY_CUE = Pattern.compile("机会指数|综合指数|最值得去");
        private static final Pattern EDU_CUE = Pattern.compile("学历.{0,10}(?:对比|比较|分布|月薪|薪资|要求|各是多少|差别|差异)|各学历|不同学历");
        private static final Pattern CAT_DIST_CUE = Pattern.compile("岗位类别|各.{0,4}类别|哪些.{0,4}类别|什么.{0,4}类别|类别分布|方向分布|哪些方向|各方向|分布在哪些岗位");
        private static final Pattern TIER_COMPARE_CUE = Pattern.compile("城市档|各档城市|城市层级");
        private static final Pattern CITY_COMPARE_CUE = Pattern.compile("哪些城市|什么城市|各城市|城市分布|城市对比|城市排名|城市排行|分布在哪些城市|哪个城市.{0,8}最[多高]");
        private static final Pattern SALARY_RANK_CUE = Pattern.compile("(?:薪资|月薪|待遇).{0,6}(?:最高|排行|排名|前\\s*\\d+|top)|最[高贵]的.{0,6}(?:薪资|月薪)", Pattern.CASE_INSENSITIVE);
        private static final Pattern SALARY_MENTION = Pattern.compile("薪|工资|月薪|收入|待遇");
        private static final Pattern ALL_SCOPE = Pattern.compile("全部岗位|所有岗位|全市场|整体");

        static final class Slots {
            final List<String> cities = new ArrayList<>();
            final List<String> tiers = new ArrayList<>();
            String category;
            final List<SkillDict.Skill> skills = new ArrayList<>();
            final List<String> educations = new ArrayList<>();
            Boolean fresh;
            Integer salaryMin;
            Integer topN;
            String emergingGroup;
            boolean aiRelated;

            boolean askSkillRank;
            boolean askCooccur;
            boolean askEdu;
            boolean askCategoryDist;
            boolean askFreshCompare;
            boolean askOpportunity;
            boolean askCityCompare;
            boolean askTierCompare;
            boolean askSalaryRank;
            boolean askShare;
            boolean askSalaryMention;
            boolean explicitAllCities;
            boolean explicitAllCategories;

            boolean hasExplicitIntent() {
                return askSkillRank || askCooccur || askEdu || askCategoryDist || askFreshCompare
                        || askOpportunity || askCityCompare || askTierCompare;
            }

            boolean hasAnyFilter() {
                return !cities.isEmpty() || !tiers.isEmpty() || category != null || !skills.isEmpty()
                        || !educations.isEmpty() || Boolean.TRUE.equals(fresh) || salaryMin != null
                        || emergingGroup != null || aiRelated;
            }

            int dimensionCount() {
                int c = 0;
                if (!cities.isEmpty() || explicitAllCities) {
                    c++;
                }
                if (!tiers.isEmpty()) {
                    c++;
                }
                if (category != null || explicitAllCategories) {
                    c++;
                }
                if (!skills.isEmpty()) {
                    c++;
                }
                if (!educations.isEmpty()) {
                    c++;
                }
                if (Boolean.TRUE.equals(fresh)) {
                    c++;
                }
                if (salaryMin != null) {
                    c++;
                }
                if (emergingGroup != null || aiRelated) {
                    c++;
                }
                if (topN != null) {
                    c++;
                }
                return c;
            }

            Map<String, Object> toSummaryMap(Snapshot snap, String template) {
                Map<String, Object> m = new LinkedHashMap<>();
                if (!cities.isEmpty()) {
                    m.put("cities", List.copyOf(cities));
                }
                if (!tiers.isEmpty()) {
                    m.put("tiers", List.copyOf(tiers));
                }
                if (category != null) {
                    m.put("category", category);
                    if (snap != null && snap.categoryCn.containsKey(category)) {
                        m.put("categoryCn", snap.categoryCn.get(category));
                    }
                }
                if (!skills.isEmpty()) {
                    m.put("skills", skills.stream().map(SkillDict.Skill::name).toList());
                }
                if (!educations.isEmpty()) {
                    m.put("educations", List.copyOf(educations));
                }
                if (Boolean.TRUE.equals(fresh)) {
                    m.put("fresh", true);
                }
                if (salaryMin != null) {
                    m.put("salaryMin", salaryMin);
                }
                if (topN != null) {
                    m.put("topN", topN);
                }
                if (emergingGroup != null) {
                    m.put("emergingGroup", emergingGroup);
                }
                if (aiRelated) {
                    m.put("aiRelated", true);
                }
                if (template != null) {
                    m.put("template", template);
                }
                return m;
            }
        }

        static SlotPlan plan(String q, List<HistoryTurn> history, Snapshot snap) {
            if (q == null || q.isBlank() || snap == null) {
                return null;
            }
            Slots cur = extract(q, snap);
            boolean hasFollowUpSignal = cur.hasAnyFilter() || cur.hasExplicitIntent()
                    || cur.askSalaryMention || cur.askSalaryRank || cur.askShare
                    || cur.explicitAllCities || cur.explicitAllCategories
                    || DOMAIN_CUE.matcher(q).find();
            boolean followUp = history != null && !history.isEmpty() && hasFollowUpSignal && isFollowUpQuestion(q, cur);
            Slots eff = cur;
            boolean contextUsed = false;
            if (followUp) {
                Slots prev = extractFromHistory(history.get(history.size() - 1), snap);
                MergeResult merged = mergeWithPrev(q, prev, cur);
                eff = merged.slots;
                contextUsed = merged.inherited;
            } else if (!hasJobDomainRelevance(q, cur)) {
                return null;
            }

            Candidate cand = buildSql(eff, snap);
            if (cand == null) {
                return null;
            }
            SqlGuard.Check chk = SqlGuard.check(cand.sql);
            if (!chk.ok()) {
                log.warn("槽位规划器生成的 SQL 未通过 SqlGuard：{} | {}", chk.reason(), cand.sql);
                return null;
            }
            return new SlotPlan(cand.sql, cand.chartHint, cand.template, contextUsed, eff.toSummaryMap(snap, cand.template));
        }

        private static boolean isFollowUpQuestion(String q, Slots cur) {
            if (FOLLOW_UP_PREFIX.matcher(q).find() || FOLLOW_UP_SUFFIX.matcher(q).find()) {
                return !cur.explicitAllCategories || q.length() <= 25;
            }
            return q.length() <= 25 && !cur.hasExplicitIntent() && !cur.explicitAllCategories
                    && cur.dimensionCount() == 1 && !q.contains("多少");
        }

        private static boolean hasJobDomainRelevance(String q, Slots cur) {
            return cur.hasExplicitIntent()
                    || cur.category != null
                    || !cur.skills.isEmpty()
                    || cur.emergingGroup != null
                    || cur.aiRelated
                    || Boolean.TRUE.equals(cur.fresh)
                    || cur.salaryMin != null
                    || DOMAIN_CUE.matcher(q).find();
        }

        static Slots extract(String q, Snapshot snap) {
            Slots s = new Slots();
            if (q == null || q.isBlank() || snap == null) {
                return s;
            }
            boolean[] claimed = new boolean[q.length()];

            // 1. 新兴技能组（先于岗位类别，防止"大模型应用类技能"误判为 llm_aigc 岗位类别）
            Matcher em = EMERGING_LLM.matcher(q);
            if (em.find()) {
                s.emergingGroup = "llm_app";
                claim(claimed, em.start(), em.end());
            } else if ((em = EMERGING_AI_TOOL.matcher(q)).find()) {
                s.emergingGroup = "ai_tool";
                claim(claimed, em.start(), em.end());
            } else if ((em = EMERGING_AI_CORE.matcher(q)).find()) {
                s.emergingGroup = "ai_core";
                claim(claimed, em.start(), em.end());
            } else if ((em = EMERGING_BIGDATA.matcher(q)).find()) {
                s.emergingGroup = "bigdata_base";
                claim(claimed, em.start(), em.end());
            }

            // 2. 城市档与全国范围
            if (q.contains("全国")) {
                s.explicitAllCities = true;
            }
            List<Map.Entry<Integer, String>> tierHits = new ArrayList<>();
            Matcher tm = Pattern.compile("新一线").matcher(q);
            while (tm.find()) {
                if (!anyClaimed(claimed, tm.start(), tm.end())) {
                    tierHits.add(Map.entry(tm.start(), "新一线"));
                    claim(claimed, tm.start(), tm.end());
                }
            }
            tm = Pattern.compile("(?<!新)一线").matcher(q);
            while (tm.find()) {
                if (!anyClaimed(claimed, tm.start(), tm.end())) {
                    tierHits.add(Map.entry(tm.start(), "一线"));
                    claim(claimed, tm.start(), tm.end());
                }
            }
            tm = Pattern.compile("其他城市|其它城市|其他档|二三线").matcher(q);
            while (tm.find()) {
                if (!anyClaimed(claimed, tm.start(), tm.end())) {
                    tierHits.add(Map.entry(tm.start(), "其他"));
                    claim(claimed, tm.start(), tm.end());
                }
            }
            if (!tierHits.isEmpty()) {
                Matcher ot = Pattern.compile("(?:和|及|、)其他").matcher(q);
                if (ot.find() && !anyClaimed(claimed, ot.start(), ot.end())) {
                    tierHits.add(Map.entry(ot.start(), "其他"));
                    claim(claimed, ot.start(), ot.end());
                }
            }
            tierHits.sort(Comparator.comparingInt(Map.Entry::getKey));
            for (Map.Entry<Integer, String> e : tierHits) {
                if (!s.tiers.contains(e.getValue())) {
                    s.tiers.add(e.getValue());
                }
            }

            // 3. 城市（严格来自 Snapshot.cities，最长匹配，按出现顺序保留）
            List<Map.Entry<Integer, String>> cityHits = new ArrayList<>();
            for (Snapshot.CityMeta cm : snap.cities) {
                String cname = cm.city();
                if (cname == null || cname.length() < 2) {
                    continue;
                }
                int from = 0;
                while (true) {
                    int pos = q.indexOf(cname, from);
                    if (pos < 0) {
                        break;
                    }
                    int end = pos + cname.length();
                    if (!anyClaimed(claimed, pos, end)) {
                        int claimEnd = (end < q.length() && q.charAt(end) == '市') ? end + 1 : end;
                        claim(claimed, pos, claimEnd);
                        cityHits.add(Map.entry(pos, cname));
                        break;
                    }
                    from = pos + 1;
                }
            }
            cityHits.sort(Comparator.comparingInt(Map.Entry::getKey));
            for (Map.Entry<Integer, String> e : cityHits) {
                if (!s.cities.contains(e.getValue())) {
                    s.cities.add(e.getValue());
                }
            }

            // 4. 岗位类别（先精确匹配 categoryCn，再匹配常见别名；均需在 snap.categoryCn 白名单内）
            List<Map.Entry<String, String>> catsByLen = new ArrayList<>(snap.categoryCn.entrySet());
            catsByLen.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> -(e.getValue() == null ? 0 : e.getValue().length())));
            String qLow = q.toLowerCase(Locale.ROOT);
            for (Map.Entry<String, String> e : catsByLen) {
                String code = e.getKey();
                String cn = e.getValue();
                if (cn == null || cn.isBlank() || "other".equals(code) || "其他".equals(cn)) {
                    continue;
                }
                String cnLow = cn.toLowerCase(Locale.ROOT);
                int pos = qLow.indexOf(cnLow);
                if (pos >= 0 && !anyClaimed(claimed, pos, pos + cnLow.length())) {
                    s.category = code;
                    claim(claimed, pos, pos + cnLow.length());
                    break;
                }
                String cnNoSpace = cnLow.replace(" ", "");
                if (!cnNoSpace.equals(cnLow)) {
                    pos = qLow.indexOf(cnNoSpace);
                    if (pos >= 0 && !anyClaimed(claimed, pos, pos + cnNoSpace.length())) {
                        s.category = code;
                        claim(claimed, pos, pos + cnNoSpace.length());
                        break;
                    }
                }
            }
            if (s.category == null) {
                for (Map.Entry<String, Pattern> alias : CATEGORY_ALIASES) {
                    String code = alias.getKey();
                    if (!snap.categoryCn.containsKey(code)) {
                        continue;
                    }
                    Matcher am = alias.getValue().matcher(q);
                    if (am.find() && !anyClaimed(claimed, am.start(), am.end())) {
                        // 避免"要求 Android / iOS 的岗位"把显式技能当成类别（仅当后面不是岗位/开发/类且前面有"要求/掌握/熟悉"时跳过）
                        if ("mobile_client_dev".equals(code) && isExplicitSkillMention(q, am.start(), am.end())) {
                            continue;
                        }
                        s.category = code;
                        claim(claimed, am.start(), am.end());
                        break;
                    }
                }
            }
            s.aiRelated = AI_RELATED_PAT.matcher(q).find();
            if (s.category == null && s.emergingGroup == null && !s.aiRelated && snap.categoryCn.containsKey("ai_algorithm")) {
                Matcher aim = AI_STANDALONE.matcher(q);
                if (aim.find() && !anyClaimed(claimed, aim.start(), aim.end())) {
                    s.category = "ai_algorithm";
                    claim(claimed, aim.start(), aim.end());
                }
            }

            // 5. 学历（严格白名单校验 snap.eduRank）
            List<Map.Entry<Integer, String>> eduHits = new ArrayList<>();
            addEduHit(q, claimed, snap, eduHits, "中专及以下", "中专及以下");
            addEduHit(q, claimed, snap, eduHits, "博士", "博士");
            addEduHit(q, claimed, snap, eduHits, "硕士", "硕士");
            addEduHit(q, claimed, snap, eduHits, "研究生", "硕士");
            addEduHit(q, claimed, snap, eduHits, "本科", "本科");
            addEduHit(q, claimed, snap, eduHits, "大专", "大专");
            addEduHit(q, claimed, snap, eduHits, "专科", "大专");
            if (q.contains("不限学历") || q.contains("学历不限")) {
                if (snap.eduRank.containsKey("不限")) {
                    int pos = q.contains("不限学历") ? q.indexOf("不限学历") : q.indexOf("学历不限");
                    eduHits.add(Map.entry(pos, "不限"));
                    claim(claimed, pos, pos + 4);
                }
            }
            eduHits.sort(Comparator.comparingInt(Map.Entry::getKey));
            for (Map.Entry<Integer, String> e : eduHits) {
                if (!s.educations.contains(e.getValue())) {
                    s.educations.add(e.getValue());
                }
            }

            // 6. 技能（基于 Snapshot.terms 最长匹配 + 跳过已被城市/类别/学历占用的区间）
            NormKey.Mapped mapped = new NormKey.Mapped(q);
            boolean[] takenN = new boolean[mapped.norm.length()];
            List<Map.Entry<Integer, SkillDict.Skill>> skillHits = new ArrayList<>();
            Set<String> seenSkill = new HashSet<>();
            List<Map.Entry<String, String>> terms = snap.terms;
            if ((terms == null || terms.isEmpty()) && snap.dict != null && !snap.dict.skills.isEmpty()) {
                terms = new ArrayList<>(snap.dict.terms().entrySet());
                terms.sort(Comparator.comparingInt((Map.Entry<String, String> e) -> -e.getKey().length()).thenComparing(Map.Entry::getKey));
            }
            for (Map.Entry<String, String> term : terms) {
                String key = term.getKey();
                boolean ascii = key.chars().allMatch(c -> c < 128);
                if (key.length() < 2 && ascii) {
                    continue;
                }
                int from = 0;
                while (true) {
                    int pos = mapped.norm.indexOf(key, from);
                    if (pos < 0) {
                        break;
                    }
                    int end = pos + key.length();
                    int a = mapped.start[pos];
                    int b = mapped.end[end - 1];
                    boolean boundary = !ascii || !(asciiAlnum(q, a - 1) || asciiAlnum(q, b));
                    if (boundary && !anyClaimed(takenN, pos, end) && !anyClaimed(claimed, a, b)) {
                        claim(takenN, pos, end);
                        claim(claimed, a, b);
                        SkillDict.Skill sk = snap.dict.skill(term.getValue());
                        if (sk != null && sk.active() && seenSkill.add(sk.id())) {
                            skillHits.add(Map.entry(a, sk));
                        }
                        break;
                    }
                    from = pos + 1;
                }
            }
            skillHits.sort(Comparator.comparingInt(Map.Entry::getKey));
            skillHits.forEach(e -> s.skills.add(e.getValue()));

            // 7. 应届 / 薪资阈值 / Top N / 意图信号
            s.askFreshCompare = FRESH_COMPARE.matcher(q).find();
            if (!s.askFreshCompare && FRESH_FILTER.matcher(q).find()) {
                s.fresh = Boolean.TRUE;
            }
            s.salaryMin = parseSalaryMin(q);
            s.topN = parseTopN(q);
            s.askCooccur = s.skills.size() >= 2 && COOCCUR_CUE.matcher(q).find();
            s.askSkillRank = !s.askCooccur && SKILL_RANK_CUE.matcher(q).find();
            s.askOpportunity = OPPORTUNITY_CUE.matcher(q).find();
            s.askEdu = EDU_CUE.matcher(q).find() || s.educations.size() >= 2;
            s.askCategoryDist = !s.askSkillRank && CAT_DIST_CUE.matcher(q).find();
            s.askTierCompare = s.tiers.size() >= 2 || TIER_COMPARE_CUE.matcher(q).find();
            s.askCityCompare = s.cities.size() >= 2 || CITY_COMPARE_CUE.matcher(q).find();
            s.askSalaryRank = SALARY_RANK_CUE.matcher(q).find();
            s.askShare = SHARE.matcher(q).find();
            s.askSalaryMention = SALARY_MENTION.matcher(q).find();
            s.explicitAllCategories = ALL_SCOPE.matcher(q).find();
            return s;
        }

        private static boolean isExplicitSkillMention(String q, int start, int end) {
            String before = q.substring(Math.max(0, start - 6), start);
            String after = q.substring(end, Math.min(q.length(), end + 4));
            boolean skillBefore = Pattern.compile("要求|掌握|熟悉|会|具备|同时").matcher(before).find();
            boolean catAfter = Pattern.compile("^(开发|岗|类|方向)").matcher(after).find();
            return skillBefore && !catAfter;
        }

        private static void addEduHit(String q, boolean[] claimed, Snapshot snap, List<Map.Entry<Integer, String>> hits,
                                      String needle, String canonical) {
            if (!snap.eduRank.containsKey(canonical)) {
                return;
            }
            int pos = q.indexOf(needle);
            if (pos >= 0 && !anyClaimed(claimed, pos, pos + needle.length())) {
                claim(claimed, pos, pos + needle.length());
                hits.add(Map.entry(pos, canonical));
            }
        }

        private static Integer parseSalaryMin(String q) {
            try {
                Matcher m = SAL_WAN.matcher(q);
                if (m.find()) {
                    return clampSalary(Math.round(Double.parseDouble(m.group(1)) * 10000));
                }
                m = SAL_K.matcher(q);
                if (m.find()) {
                    return clampSalary(Math.round(Double.parseDouble(m.group(1)) * 1000));
                }
                m = SAL_CMP.matcher(q);
                if (m.find()) {
                    double val = Double.parseDouble(m.group(1));
                    String unit = m.group(2);
                    if ("万".equals(unit)) {
                        val *= 10000;
                    } else if (unit != null && (unit.equalsIgnoreCase("k") || "千".equals(unit))) {
                        val *= 1000;
                    }
                    return clampSalary(Math.round(val));
                }
                m = SAL_YUAN.matcher(q);
                if (m.find()) {
                    return safeParseSalary(m.group(1));
                }
            } catch (NumberFormatException ignored) {
                return null;
            }
            return null;
        }

        private static Integer safeParseSalary(String raw) {
            try {
                return clampSalary(Long.parseLong(raw));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static Integer clampSalary(long val) {
            return (val >= 1000 && val <= 500_000) ? (int) val : null;
        }

        static Integer parseTopN(String q) {
            if (q == null || q.isBlank()) {
                return null;
            }
            Matcher m = TOP_N_1.matcher(q);
            if (m.find()) {
                return safeParseTopN(m.group(1));
            }
            m = TOP_N_2.matcher(q);
            if (m.find()) {
                return safeParseTopN(m.group(1));
            }
            return null;
        }

        private static Integer safeParseTopN(String raw) {
            try {
                return clampTopN(Integer.parseInt(raw));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static Integer safeParseInt(String raw) {
            try {
                return Integer.parseInt(raw);
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static Integer clampTopN(int n) {
            return n >= 1 ? Math.min(100, n) : null;
        }

        /** 从上一轮的提问与实际 SQL 重建槽位（支撑多跳离线追问：第 1 轮 → 第 2 轮 → 第 3 轮）。 */
        static Slots extractFromHistory(HistoryTurn prev, Snapshot snap) {
            Slots s = extract(prev.question(), snap);
            String sql = prev.sql();
            if (sql == null || sql.isBlank()) {
                return s;
            }
            List<String> wheres = extractWhereClauses(sql);
            String joined = String.join(" AND ", wheres);
            if (!joined.isEmpty()) {
                List<String> sqlCities = eqOrInLiterals(joined, "city").stream()
                        .filter(c -> snap.cityByName.containsKey(c) || snap.cities.stream().anyMatch(cm -> c.equals(cm.city())))
                        .toList();
                if (!sqlCities.isEmpty()) {
                    s.cities.clear();
                    s.cities.addAll(sqlCities);
                }
                List<String> sqlTiers = eqOrInLiterals(joined, "city_tier").stream()
                        .filter(t -> Set.of("一线", "新一线", "其他").contains(t)).toList();
                if (!sqlTiers.isEmpty()) {
                    s.tiers.clear();
                    s.tiers.addAll(sqlTiers);
                }
                String cat = singleEqLiteral(joined, "job_category");
                if (cat == null) {
                    cat = singleEqLiteral(joined, "scope_category");
                }
                if (cat != null && !"ALL".equalsIgnoreCase(cat) && snap.categoryCn.containsKey(cat)) {
                    s.category = cat;
                }
                List<String> sqlEdus = eqOrInLiterals(joined, "education_level").stream()
                        .filter(e -> snap.eduRank.containsKey(e)).toList();
                if (!sqlEdus.isEmpty()) {
                    s.educations.clear();
                    s.educations.addAll(sqlEdus);
                }
                if (Pattern.compile("(?i)(?:^|[\\s(])(?:[a-z_]+\\.)?`?is_fresh_friendly`?\\s*=\\s*1\\b").matcher(joined).find()) {
                    s.fresh = Boolean.TRUE;
                }
                Matcher salM = Pattern.compile("(?i)salary_avg\\s*>=\\s*(\\d+)").matcher(joined);
                if (salM.find()) {
                    s.salaryMin = safeParseSalary(salM.group(1));
                }
                String emg = singleEqLiteral(joined, "emerging_group");
                if (emg != null && Set.of("llm_app", "ai_tool", "ai_core", "bigdata_base").contains(emg)) {
                    s.emergingGroup = emg;
                }
                if (Pattern.compile("(?i)is_ai_related\\s*=\\s*1\\b").matcher(joined).find()) {
                    s.aiRelated = true;
                }
                List<SkillDict.Skill> sqlSkills = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (String sid : eqOrInLiterals(joined, "skill_id")) {
                    SkillDict.Skill sk = snap.dict.skill(sid);
                    if (sk != null && sk.active() && seen.add(sk.id())) {
                        sqlSkills.add(sk);
                    }
                }
                if (sqlSkills.isEmpty()) {
                    for (String sname : eqOrInLiterals(joined, "skill_name")) {
                        SkillDict.Skill sk = findSkillByName(sname, snap);
                        if (sk != null && seen.add(sk.id())) {
                            sqlSkills.add(sk);
                        }
                    }
                }
                if (!sqlSkills.isEmpty()) {
                    s.skills.clear();
                    s.skills.addAll(sqlSkills);
                }
            }
            String lowSql = sql.toLowerCase(Locale.ROOT);
            if (SQL_HAVING_COOCCUR.matcher(sql).find()) {
                s.askCooccur = true;
                if (SQL_GROUP_CITY.matcher(sql).find()) {
                    s.askCityCompare = true;
                }
            } else if (lowSql.contains("v_q_skill_stats") || SQL_GROUP_SKILL.matcher(sql).find()) {
                s.askSkillRank = true;
            } else if (lowSql.contains("v_q_city_stats") && lowSql.contains("opportunity_index")) {
                s.askOpportunity = true;
            } else if (SQL_GROUP_FRESH.matcher(sql).find()) {
                s.askFreshCompare = true;
            } else if (SQL_GROUP_EDU.matcher(sql).find()) {
                s.askEdu = true;
            } else if (SQL_GROUP_CAT.matcher(sql).find()) {
                s.askCategoryDist = true;
            } else if (SQL_GROUP_TIER.matcher(sql).find()) {
                s.askTierCompare = true;
            } else if (SQL_GROUP_CITY.matcher(sql).find()) {
                s.askCityCompare = true;
            }
            if (s.topN == null) {
                Matcher lm = Pattern.compile("(?i)\\bLIMIT\\s+(\\d+)\\s*$").matcher(sql.strip());
                if (lm.find()) {
                    Integer lim = safeParseInt(lm.group(1));
                    if (lim != null && lim > 1 && lim <= 100) {
                        s.topN = lim;
                    }
                }
            }
            return s;
        }

        private record MergeResult(Slots slots, boolean inherited) {
        }

        private static MergeResult mergeWithPrev(String q, Slots prev, Slots cur) {
            Slots m = new Slots();
            boolean inherited = false;

            // 城市
            if (!cur.explicitAllCities) {
                if (!cur.cities.isEmpty()) {
                    if (ADDITIVE_CITY_PREFIX.matcher(q).find() && cur.cities.size() == 1
                            && !prev.cities.isEmpty() && !prev.cities.contains(cur.cities.get(0))) {
                        m.cities.addAll(prev.cities);
                        m.cities.addAll(cur.cities);
                        m.askCityCompare = true;
                        inherited = true;
                    } else {
                        m.cities.addAll(cur.cities);
                    }
                } else if (cur.tiers.isEmpty() && !prev.cities.isEmpty()) {
                    m.cities.addAll(prev.cities);
                    inherited = true;
                }
            }

            // 城市档
            if (!cur.tiers.isEmpty()) {
                m.tiers.addAll(cur.tiers);
            } else if (cur.cities.isEmpty() && !cur.explicitAllCities && !prev.tiers.isEmpty()) {
                m.tiers.addAll(prev.tiers);
                inherited = true;
            }

            // 岗位类别
            if (!cur.explicitAllCategories) {
                if (cur.category != null) {
                    m.category = cur.category;
                } else if (cur.emergingGroup == null && prev.category != null) {
                    m.category = prev.category;
                    inherited = true;
                }
            }

            // 技能
            if (!cur.skills.isEmpty()) {
                if (ADDITIVE_SKILL_PREFIX.matcher(q).find() && !prev.skills.isEmpty()) {
                    Set<String> seen = new HashSet<>();
                    for (SkillDict.Skill sk : prev.skills) {
                        if (seen.add(sk.id())) {
                            m.skills.add(sk);
                        }
                    }
                    for (SkillDict.Skill sk : cur.skills) {
                        if (seen.add(sk.id())) {
                            m.skills.add(sk);
                        }
                    }
                    inherited = true;
                } else {
                    m.skills.addAll(cur.skills);
                }
            } else if (!prev.skills.isEmpty()) {
                m.skills.addAll(prev.skills);
                inherited = true;
            }

            // 学历
            if (!cur.educations.isEmpty()) {
                m.educations.addAll(cur.educations);
            } else if (!prev.educations.isEmpty()) {
                m.educations.addAll(prev.educations);
                inherited = true;
            }

            // 应届 / 薪资 / TopN / 新兴技能组 / AI 相关
            if (cur.fresh != null) {
                m.fresh = cur.fresh;
            } else if (prev.fresh != null && !cur.askFreshCompare) {
                m.fresh = prev.fresh;
                inherited = true;
            }
            if (cur.salaryMin != null) {
                m.salaryMin = cur.salaryMin;
            } else if (prev.salaryMin != null) {
                m.salaryMin = prev.salaryMin;
                inherited = true;
            }
            if (cur.topN != null) {
                m.topN = cur.topN;
            } else if (prev.topN != null) {
                m.topN = prev.topN;
                inherited = true;
            }
            if (cur.emergingGroup != null) {
                m.emergingGroup = cur.emergingGroup;
            } else if (cur.category == null && prev.emergingGroup != null) {
                m.emergingGroup = prev.emergingGroup;
                inherited = true;
            }
            if (cur.aiRelated) {
                m.aiRelated = true;
            } else if (cur.category == null && prev.aiRelated) {
                m.aiRelated = true;
                inherited = true;
            }

            // 意图继承
            m.askSalaryRank = cur.askSalaryRank || (!cur.hasExplicitIntent() && prev.askSalaryRank);
            m.askShare = cur.askShare || (!cur.hasExplicitIntent() && prev.askShare);
            m.askSalaryMention = cur.askSalaryMention || prev.askSalaryMention;
            if (cur.hasExplicitIntent()) {
                m.askSkillRank = cur.askSkillRank;
                m.askCooccur = cur.askCooccur;
                m.askEdu = cur.askEdu;
                m.askCategoryDist = cur.askCategoryDist;
                m.askFreshCompare = cur.askFreshCompare;
                m.askOpportunity = cur.askOpportunity;
                m.askTierCompare = cur.askTierCompare;
                m.askCityCompare = m.askCityCompare || cur.askCityCompare;
            } else {
                if (prev.askSkillRank) {
                    m.askSkillRank = true;
                    inherited = true;
                } else if (prev.askCooccur || (m.skills.size() >= 2 && cur.skills.size() < 2)) {
                    m.askCooccur = m.skills.size() >= 2;
                    inherited = inherited || m.askCooccur;
                } else if (prev.askOpportunity) {
                    m.askOpportunity = true;
                    inherited = true;
                } else if (prev.askFreshCompare) {
                    m.askFreshCompare = true;
                    inherited = true;
                } else if (prev.askEdu && cur.educations.size() != 1) {
                    m.askEdu = true;
                    inherited = true;
                } else if (prev.askCategoryDist && cur.category == null) {
                    m.askCategoryDist = true;
                    inherited = true;
                } else if (prev.askTierCompare && m.cities.isEmpty()) {
                    m.askTierCompare = true;
                    inherited = true;
                } else if (prev.askCityCompare && m.cities.size() != 1) {
                    m.askCityCompare = true;
                    inherited = true;
                }
            }
            return new MergeResult(m, inherited);
        }

        private record Candidate(String sql, String chartHint, String template) {
        }

        /** 7 类白名单参数化查询模板（所有字面量严格来自 Snapshot 白名单并做转义，所有已匹配槽位均严格保留）。 */
        private static Candidate buildSql(Slots s, Snapshot snap) {
            // 模板 3：技能共现计数（>=2 技能）
            if (s.skills.size() >= 2 && (s.askCooccur || (!s.askSkillRank && !s.askCategoryDist && !s.askEdu && !s.askFreshCompare && !s.askTierCompare))) {
                boolean joinJob = needsJobJoinForSkillQuery(s);
                String jp = joinJob ? "j." : "";
                String sp = joinJob ? "s." : "";
                String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                List<String> where = new ArrayList<>();
                appendSkillPredicates(where, s, sp);
                if (joinJob) {
                    appendJobFilters(where, s, "j.", true);
                } else {
                    appendJobSkillFilters(where, s, true);
                }
                int n = s.skills.size();
                if (s.askCityCompare) {
                    where.add(jp + "city IS NOT NULL");
                    int lim = s.topN != null ? s.topN : 15;
                    String sql = "SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM (SELECT " + jp + "job_id, MAX(" + jp + "city) AS city FROM "
                            + from + " WHERE " + String.join(" AND ", where) + " GROUP BY " + jp + "job_id HAVING COUNT(DISTINCT " + sp + "skill_id) = " + n
                            + ") t GROUP BY city ORDER BY `岗位数` DESC LIMIT " + lim;
                    return new Candidate(sql, "bar", "skill_cooccur");
                }
                String sql = s.askSalaryMention
                        ? "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(avg_sal)) AS `平均月薪` FROM (SELECT " + jp + "job_id, AVG(" + jp + "salary_avg) AS avg_sal FROM "
                                + from + " WHERE " + String.join(" AND ", where) + " GROUP BY " + jp + "job_id HAVING COUNT(DISTINCT " + sp + "skill_id) = " + n + ") t LIMIT 1"
                        : "SELECT COUNT(*) AS `岗位数` FROM (SELECT " + jp + "job_id FROM "
                                + from + " WHERE " + String.join(" AND ", where) + " GROUP BY " + jp + "job_id HAVING COUNT(DISTINCT " + sp + "skill_id) = " + n + ") t LIMIT 1";
                return new Candidate(sql, "table", "skill_cooccur");
            }

            // 模板 2：Top 技能排行（全量或按类别/城市/学历/应届/新兴组/AI相关筛选）
            if (s.askSkillRank) {
                int lim = s.topN != null ? s.topN : 10;
                boolean pureSkillStats = s.cities.isEmpty() && s.tiers.isEmpty() && !Boolean.TRUE.equals(s.fresh)
                        && s.salaryMin == null && s.emergingGroup == null && s.educations.isEmpty() && !s.aiRelated;
                if (pureSkillStats) {
                    String scope = s.category != null ? s.category : "ALL";
                    String sql = s.askSalaryRank
                            ? "SELECT skill_name AS `技能`, job_cnt AS `岗位数`, salary_median_with AS `薪资中位数`, ROUND(prem, 4) AS `薪资溢价` "
                                    + "FROM v_q_skill_stats WHERE scope_category = " + sqlStr(scope)
                                    + " AND salary_median_with IS NOT NULL ORDER BY salary_median_with DESC LIMIT " + lim
                            : "SELECT skill_name AS `技能`, job_cnt AS `岗位数`, ROUND(pen, 4) AS `渗透率`, ROUND(req_ratio, 4) AS `必备比例` "
                                    + "FROM v_q_skill_stats WHERE scope_category = " + sqlStr(scope)
                                    + " ORDER BY rank_no LIMIT " + lim;
                    return new Candidate(sql, "bar", "skill_rank");
                }
                boolean joinJob = needsJobJoinForSkillQuery(s);
                String jp = joinJob ? "j." : "";
                String sp = joinJob ? "s." : "";
                String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                List<String> where = new ArrayList<>();
                if (s.emergingGroup != null) {
                    where.add(sp + "emerging_group = " + sqlStr(s.emergingGroup));
                }
                if (joinJob) {
                    appendJobFilters(where, s, "j.", true);
                } else {
                    appendJobSkillFilters(where, s, true);
                }
                String orderCol = s.askSalaryRank ? "`平均月薪`" : "`岗位数`";
                String sql = "SELECT " + sp + "skill_name AS `技能`, COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` FROM "
                        + from + whereClause(where) + " GROUP BY " + sp + "skill_name ORDER BY " + orderCol + " DESC LIMIT " + lim;
                return new Candidate(sql, "bar", "skill_rank");
            }

            // 模板 7：AI / 大模型新兴技能组分布（按 job_id 派生表去重后再统计岗位数与平均月薪，避免多技能扇出加权）
            if ((s.emergingGroup != null || (s.aiRelated && s.category == null && s.skills.isEmpty()))
                    && !s.askEdu && !s.askFreshCompare && !s.askTierCompare) {
                int lim = s.topN != null ? s.topN : 20;
                if (s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    appendSkillPredicates(where, s, sp);
                    if (joinJob) {
                        appendJobFilters(where, s, "j.", true);
                    } else {
                        appendJobSkillFilters(where, s, true);
                    }
                    String having = havingSkillCooccur(s, sp);
                    if (s.askCategoryDist) {
                        String inner = "SELECT " + jp + "job_id, MAX(" + jp + "category_cn) AS category_cn, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + having;
                        String sql = "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT " + lim;
                        return new Candidate(sql, "bar", "ai_emerging");
                    }
                    if (s.cities.size() == 1 && !s.askCityCompare) {
                        String inner = "SELECT " + jp + "job_id, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + having;
                        String sql = "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t LIMIT 1";
                        return new Candidate(sql, "table", "ai_emerging");
                    }
                    where.add(jp + "city IS NOT NULL");
                    String inner = "SELECT " + jp + "job_id, MAX(" + jp + "city) AS city, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                            + from + whereClause(where) + " GROUP BY " + jp + "job_id" + having;
                    String sql = "SELECT city AS `城市`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                            + inner + ") t GROUP BY city ORDER BY `岗位数` DESC LIMIT " + lim;
                    return new Candidate(sql, "bar", "ai_emerging");
                }
                List<String> where = new ArrayList<>();
                appendJobFilters(where, s);
                if (s.askCategoryDist) {
                    String sql = "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                            + "FROM v_q_job" + whereClause(where) + " GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT " + lim;
                    return new Candidate(sql, "bar", "ai_emerging");
                }
                if (s.cities.size() == 1 && !s.askCityCompare) {
                    String sql = "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job" + whereClause(where) + " LIMIT 1";
                    return new Candidate(sql, "table", "ai_emerging");
                }
                where.add("city IS NOT NULL");
                String sql = "SELECT city AS `城市`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where) + " GROUP BY city ORDER BY `岗位数` DESC LIMIT " + lim;
                return new Candidate(sql, "bar", "ai_emerging");
            }

            // 模板 6：应届友好 vs 非应届友好对比
            if (s.askFreshCompare) {
                String hint = s.askShare && !s.askSalaryMention ? "pie" : "bar";
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    appendSkillPredicates(where, s, sp);
                    if (joinJob) {
                        appendJobFilters(where, s, "j.", false);
                    } else {
                        appendJobSkillFilters(where, s, false);
                    }
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT " + jp + "job_id, MAX(" + jp + "is_fresh_friendly) AS is_fresh_friendly, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + havingSkillCooccur(s, sp);
                        String sql = "SELECT IF(is_fresh_friendly = 1, '应届友好', '非应届友好') AS `岗位类型`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                                + "FROM (" + inner + ") t GROUP BY IF(is_fresh_friendly = 1, '应届友好', '非应届友好') LIMIT 10";
                        return new Candidate(sql, hint, "fresh_compare");
                    }
                    String sql = "SELECT IF(" + jp + "is_fresh_friendly = 1, '应届友好', '非应届友好') AS `岗位类型`, COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` "
                            + "FROM " + from + whereClause(where)
                            + " GROUP BY IF(" + jp + "is_fresh_friendly = 1, '应届友好', '非应届友好') LIMIT 10";
                    return new Candidate(sql, hint, "fresh_compare");
                }
                List<String> where = new ArrayList<>();
                appendJobFiltersWithoutFresh(where, s);
                String sql = "SELECT IF(is_fresh_friendly = 1, '应届友好', '非应届友好') AS `岗位类型`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where)
                        + " GROUP BY IF(is_fresh_friendly = 1, '应届友好', '非应届友好') LIMIT 10";
                return new Candidate(sql, hint, "fresh_compare");
            }

            // 模板 4：学历 × 薪资对比
            if (s.askEdu) {
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    List<String> where = new ArrayList<>();
                    appendSkillPredicates(where, s, "s.");
                    appendJobFilters(where, s, "j.", true);
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT j.job_id, MAX(j.education_level) AS education_level, MAX(j.edu_rank) AS edu_rank, AVG(j.salary_avg) AS salary_avg "
                                + "FROM v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" + whereClause(where)
                                + " GROUP BY j.job_id" + havingSkillCooccur(s, "s.");
                        String sql = "SELECT education_level AS `学历`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t GROUP BY education_level, edu_rank ORDER BY edu_rank LIMIT 10";
                        return new Candidate(sql, "bar", "edu_salary");
                    }
                    String sql = "SELECT j.education_level AS `学历`, COUNT(DISTINCT j.job_id) AS `岗位数`, ROUND(AVG(j.salary_avg)) AS `平均月薪` "
                            + "FROM v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" + whereClause(where)
                            + " GROUP BY j.education_level, j.edu_rank ORDER BY j.edu_rank LIMIT 10";
                    return new Candidate(sql, "bar", "edu_salary");
                }
                List<String> where = new ArrayList<>();
                appendJobFilters(where, s);
                String sql = "SELECT education_level AS `学历`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where) + " GROUP BY education_level, edu_rank ORDER BY edu_rank LIMIT 10";
                return new Candidate(sql, "bar", "edu_salary");
            }

            // 模板 5：岗位类别分布
            if (s.askCategoryDist || (s.salaryMin != null && s.category == null && s.cities.isEmpty()
                    && s.skills.isEmpty() && s.educations.isEmpty() && !s.askCityCompare && !s.askTierCompare && !s.askOpportunity)) {
                int lim = s.topN != null ? s.topN : 20;
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    appendSkillPredicates(where, s, sp);
                    if (joinJob) {
                        appendJobFilters(where, s, "j.", true);
                    } else {
                        appendJobSkillFilters(where, s, true);
                    }
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT " + jp + "job_id, MAX(" + jp + "category_cn) AS category_cn, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + havingSkillCooccur(s, sp);
                        String sql = "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT " + lim;
                        return new Candidate(sql, "bar", "category_dist");
                    }
                    String sql = "SELECT " + jp + "category_cn AS `岗位类别`, COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` "
                            + "FROM " + from + whereClause(where) + " GROUP BY " + jp + "category_cn ORDER BY `岗位数` DESC LIMIT " + lim;
                    return new Candidate(sql, "bar", "category_dist");
                }
                List<String> where = new ArrayList<>();
                appendJobFilters(where, s);
                String sql = "SELECT category_cn AS `岗位类别`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where) + " GROUP BY category_cn ORDER BY `岗位数` DESC LIMIT " + lim;
                return new Candidate(sql, "bar", "category_dist");
            }

            // 模板 1a：城市机会指数排行
            if (s.askOpportunity && s.category == null && s.skills.isEmpty() && s.educations.isEmpty()
                    && s.salaryMin == null && !Boolean.TRUE.equals(s.fresh) && !s.aiRelated && s.emergingGroup == null) {
                int lim = s.topN != null ? s.topN : 10;
                List<String> where = new ArrayList<>();
                where.add("opportunity_index IS NOT NULL");
                if (s.tiers.size() == 1) {
                    where.add("city_tier = " + sqlStr(s.tiers.get(0)));
                } else if (s.tiers.size() > 1) {
                    where.add("city_tier IN (" + joinLiterals(s.tiers) + ")");
                }
                if (s.cities.size() == 1) {
                    where.add("city = " + sqlStr(s.cities.get(0)));
                } else if (s.cities.size() > 1) {
                    where.add("city IN (" + joinLiterals(s.cities) + ")");
                }
                String sql = "SELECT city AS `城市`, ROUND(opportunity_index, 4) AS `机会指数`, salary_median AS `薪资中位数`, job_cnt AS `岗位数` "
                        + "FROM v_q_city_stats" + whereClause(where) + " ORDER BY opportunity_index DESC LIMIT " + lim;
                return new Candidate(sql, "bar", "city_compare");
            }

            // 模板 1b：城市档对比
            if (s.askTierCompare && s.cities.isEmpty()) {
                List<String> tiers = s.tiers.isEmpty() ? List.of("一线", "新一线", "其他") : s.tiers;
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    where.add(jp + "city_tier IN (" + joinLiterals(tiers) + ")");
                    appendSkillPredicates(where, s, sp);
                    if (s.category != null) {
                        where.add(jp + "job_category = " + sqlStr(s.category));
                    }
                    if (joinJob && !s.educations.isEmpty()) {
                        where.add(eqOrIn("j.education_level", s.educations));
                    }
                    if (Boolean.TRUE.equals(s.fresh)) {
                        where.add(jp + "is_fresh_friendly = 1");
                    }
                    if (s.salaryMin != null) {
                        where.add(jp + "salary_avg >= " + s.salaryMin);
                    }
                    if (joinJob && s.aiRelated) {
                        where.add("j.is_ai_related = 1");
                    }
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT " + jp + "job_id, MAX(" + jp + "city_tier) AS city_tier, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + havingSkillCooccur(s, sp);
                        String sql = "SELECT city_tier AS `城市档`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t GROUP BY city_tier ORDER BY `平均月薪` DESC LIMIT 10";
                        return new Candidate(sql, "bar", "city_compare");
                    }
                    String sql = "SELECT " + jp + "city_tier AS `城市档`, COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` "
                            + "FROM " + from + whereClause(where) + " GROUP BY " + jp + "city_tier ORDER BY `平均月薪` DESC LIMIT 10";
                    return new Candidate(sql, "bar", "city_compare");
                }
                List<String> where = new ArrayList<>();
                where.add("city_tier IN (" + joinLiterals(tiers) + ")");
                if (s.category != null) {
                    where.add("job_category = " + sqlStr(s.category));
                }
                if (!s.educations.isEmpty()) {
                    where.add(eqOrIn("education_level", s.educations));
                }
                if (Boolean.TRUE.equals(s.fresh)) {
                    where.add("is_fresh_friendly = 1");
                }
                if (s.salaryMin != null) {
                    where.add("salary_avg >= " + s.salaryMin);
                }
                if (s.aiRelated) {
                    where.add("is_ai_related = 1");
                }
                String sql = "SELECT city_tier AS `城市档`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where) + " GROUP BY city_tier ORDER BY `平均月薪` DESC LIMIT 10";
                return new Candidate(sql, "bar", "city_compare");
            }

            // 模板 1c：多城对比 / 城市排行
            if (s.cities.size() >= 2 || s.askCityCompare) {
                int lim = s.topN != null ? s.topN : Math.max(10, s.cities.size());
                String orderCol = s.askSalaryRank ? "`平均月薪`" : "`岗位数`";
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    where.add(jp + "city IS NOT NULL");
                    appendSkillPredicates(where, s, sp);
                    if (joinJob) {
                        appendJobFilters(where, s, "j.", true);
                    } else {
                        appendJobSkillFilters(where, s, true);
                    }
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT " + jp + "job_id, MAX(" + jp + "city) AS city, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + havingSkillCooccur(s, sp);
                        String sql = "SELECT city AS `城市`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t GROUP BY city ORDER BY " + orderCol + " DESC LIMIT " + lim;
                        return new Candidate(sql, "bar", "city_compare");
                    }
                    String sql = "SELECT " + jp + "city AS `城市`, COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` "
                            + "FROM " + from + whereClause(where) + " GROUP BY " + jp + "city ORDER BY " + orderCol + " DESC LIMIT " + lim;
                    return new Candidate(sql, "bar", "city_compare");
                }
                List<String> where = new ArrayList<>();
                where.add("city IS NOT NULL");
                appendJobFilters(where, s);
                String sql = "SELECT city AS `城市`, COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` "
                        + "FROM v_q_job" + whereClause(where) + " GROUP BY city ORDER BY " + orderCol + " DESC LIMIT " + lim;
                return new Candidate(sql, "bar", "city_compare");
            }

            // 模板 1d：单城 / 条件组合统计汇总
            if (s.hasAnyFilter()) {
                if (!s.skills.isEmpty() || s.emergingGroup != null) {
                    boolean joinJob = needsJobJoinForSkillQuery(s);
                    String jp = joinJob ? "j." : "";
                    String sp = joinJob ? "s." : "";
                    String from = joinJob ? "v_q_job j JOIN v_q_job_skill s ON s.job_id = j.job_id" : "v_q_job_skill";
                    List<String> where = new ArrayList<>();
                    appendSkillPredicates(where, s, sp);
                    if (joinJob) {
                        appendJobFilters(where, s, "j.", true);
                    } else {
                        appendJobSkillFilters(where, s, true);
                    }
                    if (s.skills.size() >= 2 || s.emergingGroup != null) {
                        String inner = "SELECT " + jp + "job_id, AVG(" + jp + "salary_avg) AS salary_avg FROM "
                                + from + whereClause(where) + " GROUP BY " + jp + "job_id" + havingSkillCooccur(s, sp);
                        String sql = "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM ("
                                + inner + ") t LIMIT 1";
                        return new Candidate(sql, "table", "city_summary");
                    }
                    String sql = "SELECT COUNT(DISTINCT " + jp + "job_id) AS `岗位数`, ROUND(AVG(" + jp + "salary_avg)) AS `平均月薪` "
                            + "FROM " + from + whereClause(where) + " LIMIT 1";
                    return new Candidate(sql, "table", "city_summary");
                }
                List<String> where = new ArrayList<>();
                appendJobFilters(where, s);
                String sql = "SELECT COUNT(*) AS `岗位数`, ROUND(AVG(salary_avg)) AS `平均月薪` FROM v_q_job"
                        + whereClause(where) + " LIMIT 1";
                return new Candidate(sql, "table", "city_summary");
            }

            return null;
        }

        /**
         * 12 题 intent 降级双向规范槽位守卫：同时校验用户问题与候选示例的规范化槽位集合，
         * 消除"新一线/一线"、"MySQL/SQL"、"JavaScript/Java"等子串误匹配以及候选示例硬编码额外筛选条件的泄漏。
         */
        static boolean intentExampleMatches(Slots qSlots, Example ex, Snapshot snap) {
            if (qSlots == null || ex == null || snap == null) {
                return false;
            }
            Slots exSlots = extractFromHistory(
                    new HistoryTurn(ex.question() == null ? "" : ex.question(), ex.sql() == null ? "" : ex.sql()),
                    snap);
            if (!new HashSet<>(qSlots.cities).equals(new HashSet<>(exSlots.cities))) {
                return false;
            }
            if (!new HashSet<>(qSlots.tiers).equals(new HashSet<>(exSlots.tiers))) {
                return false;
            }
            if (!Objects.equals(qSlots.category, exSlots.category)) {
                return false;
            }
            if (!new HashSet<>(qSlots.educations).equals(new HashSet<>(exSlots.educations))) {
                return false;
            }
            Set<String> qSkillIds = qSlots.skills.stream().map(SkillDict.Skill::id).collect(Collectors.toSet());
            Set<String> exSkillIds = exSlots.skills.stream().map(SkillDict.Skill::id).collect(Collectors.toSet());
            if (!qSkillIds.equals(exSkillIds)) {
                return false;
            }
            if (!Objects.equals(qSlots.emergingGroup, exSlots.emergingGroup)) {
                return false;
            }
            if (!Objects.equals(qSlots.salaryMin, exSlots.salaryMin)) {
                return false;
            }
            if (Boolean.TRUE.equals(qSlots.fresh) != Boolean.TRUE.equals(exSlots.fresh)) {
                return false;
            }
            if (qSlots.aiRelated != exSlots.aiRelated) {
                return false;
            }
            return true;
        }

        private static boolean needsJobJoinForSkillQuery(Slots s) {
            return !s.educations.isEmpty() || s.aiRelated;
        }

        private static void appendSkillPredicates(List<String> where, Slots s, String sp) {
            if (s.skills.size() == 1) {
                where.add(sp + "skill_id = " + sqlStr(s.skills.get(0).id()));
            } else if (s.skills.size() >= 2) {
                where.add(sp + "skill_id IN (" + joinLiterals(s.skills.stream().map(SkillDict.Skill::id).toList()) + ")");
            }
            if (s.emergingGroup != null) {
                where.add(sp + "emerging_group = " + sqlStr(s.emergingGroup));
            }
        }

        private static String havingSkillCooccur(Slots s, String sp) {
            return s.skills.size() >= 2 ? " HAVING COUNT(DISTINCT " + sp + "skill_id) = " + s.skills.size() : "";
        }

        private static void appendJobFilters(List<String> where, Slots s) {
            appendJobFilters(where, s, "", true);
        }

        private static void appendJobFiltersWithoutFresh(List<String> where, Slots s) {
            appendJobFilters(where, s, "", false);
        }

        private static void appendJobFilters(List<String> where, Slots s, String prefix, boolean includeFresh) {
            if (!s.cities.isEmpty()) {
                where.add(eqOrIn(prefix + "city", s.cities));
            }
            if (!s.tiers.isEmpty()) {
                where.add(eqOrIn(prefix + "city_tier", s.tiers));
            }
            if (s.category != null) {
                where.add(prefix + "job_category = " + sqlStr(s.category));
            }
            if (!s.educations.isEmpty()) {
                where.add(eqOrIn(prefix + "education_level", s.educations));
            }
            if (includeFresh && Boolean.TRUE.equals(s.fresh)) {
                where.add(prefix + "is_fresh_friendly = 1");
            }
            if (s.salaryMin != null) {
                where.add(prefix + "salary_avg >= " + s.salaryMin);
            }
            if (s.aiRelated) {
                where.add(prefix + "is_ai_related = 1");
            }
        }

        private static void appendJobSkillFilters(List<String> where, Slots s, boolean includeFresh) {
            if (!s.cities.isEmpty()) {
                where.add(eqOrIn("city", s.cities));
            }
            if (!s.tiers.isEmpty()) {
                where.add(eqOrIn("city_tier", s.tiers));
            }
            if (s.category != null) {
                where.add("job_category = " + sqlStr(s.category));
            }
            if (includeFresh && Boolean.TRUE.equals(s.fresh)) {
                where.add("is_fresh_friendly = 1");
            }
            if (s.salaryMin != null) {
                where.add("salary_avg >= " + s.salaryMin);
            }
        }

        private static String whereClause(List<String> where) {
            return where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
        }

        private static String eqOrIn(String col, List<String> values) {
            return values.size() == 1
                    ? col + " = " + sqlStr(values.get(0))
                    : col + " IN (" + joinLiterals(values) + ")";
        }

        private static String joinLiterals(List<String> values) {
            List<String> parts = new ArrayList<>(values.size());
            for (String v : values) {
                parts.add(sqlStr(v));
            }
            return String.join(",", parts);
        }

        private static String sqlStr(String val) {
            if (val == null) {
                return "''";
            }
            return "'" + val.replace("\0", "").replace("\\", "\\\\").replace("'", "''") + "'";
        }

        private static void claim(boolean[] taken, int a, int b) {
            for (int i = Math.max(0, a); i < Math.min(taken.length, b); i++) {
                taken[i] = true;
            }
        }

        private static boolean anyClaimed(boolean[] taken, int a, int b) {
            for (int i = Math.max(0, a); i < Math.min(taken.length, b); i++) {
                if (taken[i]) {
                    return true;
                }
            }
            return false;
        }

        private static boolean asciiAlnum(String text, int i) {
            if (i < 0 || i >= text.length()) {
                return false;
            }
            char ch = text.charAt(i);
            return ch < 128 && Character.isLetterOrDigit(ch);
        }
    }
}
