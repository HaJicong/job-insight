package com.jobcompass.common;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 数据库行 → 接口 JSON：列名转 camelCase，时间转 ISO-8601，JSON 字符串列解析成对象（契约 §0）。 */
public final class Rows {
    public static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> JSON_COLS = Set.of("tier_mix", "edu_mix", "top_skills", "category_mix",
            "top_categories", "top_cities", "top_cooccur", "suggest_payload", "raw_examples");
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_LOCAL_DATE_TIME;

    private Rows() {
    }

    public static List<Map<String, Object>> camel(List<Map<String, Object>> rows) {
        List<Map<String, Object>> out = new ArrayList<>(rows.size());
        for (Map<String, Object> r : rows) {
            out.add(camel(r));
        }
        return out;
    }

    public static Map<String, Object> camel(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        row.forEach((k, v) -> out.put(toCamel(k), JSON_COLS.contains(k.toLowerCase()) ? parseJson(v) : value(v)));
        return out;
    }

    public static String toCamel(String col) {
        StringBuilder sb = new StringBuilder(col.length());
        boolean up = false;
        for (char c : col.toCharArray()) {
            if (c == '_') {
                up = sb.length() > 0;
                continue;
            }
            sb.append(up ? Character.toUpperCase(c) : c);
            up = false;
        }
        return sb.toString();
    }

    public static Object value(Object v) {
        if (v instanceof Timestamp ts) {
            return iso(ts.toLocalDateTime());
        }
        if (v instanceof LocalDateTime t) {
            return iso(t);
        }
        if (v instanceof BigDecimal d) {
            return d.scale() <= 0 ? (Object) d.longValue() : (Object) d.doubleValue();
        }
        return v;
    }

    public static String iso(LocalDateTime t) {
        return t == null ? null : t.withNano(0).format(ISO);
    }

    /** JSON 字符串列：解析失败原样返回字符串。 */
    public static Object parseJson(Object v) {
        if (!(v instanceof String s) || s.isBlank()) {
            return v;
        }
        try {
            return JSON.readValue(s, Object.class);
        } catch (Exception e) {
            return s;
        }
    }

    public static <T> T readJson(String s, TypeReference<T> type, T fallback) {
        if (s == null || s.isBlank()) {
            return fallback;
        }
        try {
            return JSON.readValue(s, type);
        } catch (Exception e) {
            return fallback;
        }
    }

    public static String toJson(Object v) {
        try {
            return JSON.writeValueAsString(v);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 逗号串拆数组（skill_ids、required_ids）。 */
    public static List<String> splitIds(String s) {
        if (s == null || s.isBlank()) {
            return List.of();
        }
        return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }

    public static String str(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    public static Long lng(Object v) {
        return v instanceof Number n ? n.longValue() : null;
    }

    public static Double dbl(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    public static int intOr(Object v, int dflt) {
        return v instanceof Number n ? n.intValue() : dflt;
    }

    public static boolean truthy(Object v) {
        return v instanceof Number n ? n.intValue() != 0 : Boolean.TRUE.equals(v);
    }

    public static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    public static double round(double v, int digits) {
        double f = Math.pow(10, digits);
        return Math.round(v * f) / f;
    }
}
