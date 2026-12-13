package com.jobcompass.service;

import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.security.JwtService;
import com.jobcompass.security.RateLimiter;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@Service
public class AuthService {
    public static final String DEMO_USER = "demo";
    private static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9_]{3,32}$");
    private static final long MINUTE_MS = 60_000L;
    private static final long FAIL_WINDOW_MS = 5L * 60_000L;
    private static final long HOUR_MS = 60L * 60_000L;
    /** 对不存在的用户名也跑一次 BCrypt，避免按耗时枚举用户名。 */
    private static final String DUMMY_HASH = new BCryptPasswordEncoder().encode("dummy-password-for-timing");

    private final JdbcTemplate jdbc;
    private final JwtService jwt;
    private final AppProps props;
    private final RateLimiter rateLimiter;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();

    public AuthService(JdbcTemplate jdbc, JwtService jwt, AppProps props, RateLimiter rateLimiter) {
        this.jdbc = jdbc;
        this.jwt = jwt;
        this.props = props;
        this.rateLimiter = rateLimiter;
    }

    private static String normIp(String clientIp) {
        return clientIp == null || clientIp.isBlank() ? "unknown" : clientIp.trim();
    }

    public Map<String, Object> login(String username, String password, String clientIp) {
        String ip = normIp(clientIp);
        if (!rateLimiter.tryAcquire("login:ip:" + ip, 30, MINUTE_MS)) {
            throw ApiException.tooMany("登录请求过于频繁，请稍后再试");
        }
        if (username == null || password == null) {
            throw ApiException.bad("用户名和密码不能为空");
        }
        String uname = username.trim();
        if (uname.isEmpty() || uname.length() > 64 || password.length() > 128) {
            throw ApiException.unauthorized("用户名或密码错误");
        }
        String failKey = "login:fail:" + ip + ":" + uname.toLowerCase(Locale.ROOT);
        if (rateLimiter.isBlocked(failKey, 8, FAIL_WINDOW_MS)) {
            throw ApiException.tooMany("登录失败次数过多，请 5 分钟后再试");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, username, display_name, role, password_hash, login_enabled FROM sys_user WHERE username = ?", uname);
        Map<String, Object> u = rows.isEmpty() ? null : rows.get(0);
        boolean ok = bcrypt.matches(password, u == null ? DUMMY_HASH : (String) u.get("password_hash"));
        if (u == null || !ok || ((Number) u.get("login_enabled")).intValue() == 0) {
            rateLimiter.record(failKey, FAIL_WINDOW_MS);
            throw ApiException.unauthorized("用户名或密码错误");
        }
        rateLimiter.clear(failKey);
        return result(u);
    }

    public Map<String, Object> register(String username, String password, String displayName, String clientIp) {
        String ip = normIp(clientIp);
        if (!rateLimiter.tryAcquire("reg:ip:" + ip, 10, HOUR_MS)) {
            throw ApiException.tooMany("注册过于频繁，请稍后再试");
        }
        if (username == null || !USERNAME.matcher(username).matches()) {
            throw ApiException.bad("用户名须为 3–32 位字母、数字或下划线");
        }
        if (password == null || password.length() < 8 || password.length() > 72) {
            throw ApiException.bad("密码须为 8–72 位");
        }
        if (DEMO_USER.equalsIgnoreCase(username) || "admin".equalsIgnoreCase(username)) {
            throw ApiException.conflict("用户名已被占用");
        }
        String name = displayName == null || displayName.isBlank() ? username : displayName.trim();
        if (name.length() > 32) {
            throw ApiException.bad("显示名不超过 32 字");
        }
        try {
            jdbc.update("INSERT INTO sys_user (username, password_hash, display_name, role) VALUES (?, ?, ?, 'student')",
                    username, bcrypt.encode(password), name);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("用户名已被占用");
        }
        return result(jdbc.queryForMap("SELECT id, username, display_name, role FROM sys_user WHERE username = ?", username));
    }

    public Map<String, Object> demo(String clientIp) {
        String ip = normIp(clientIp);
        if (!rateLimiter.tryAcquire("demo:ip:" + ip, 30, MINUTE_MS)) {
            throw ApiException.tooMany("演示登录请求过于频繁，请稍后再试");
        }
        if (!props.demoLogin()) {
            throw ApiException.forbidden("演示登录未开启");
        }
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT id, username, display_name, role FROM sys_user WHERE username = ?", DEMO_USER);
        if (rows.isEmpty()) {
            throw ApiException.forbidden("演示账号不可用（仅演示数据模式下自动创建）");
        }
        return result(rows.get(0));
    }

    public boolean demoAvailable() {
        if (!props.demoLogin()) {
            return false;
        }
        try {
            Integer n = jdbc.queryForObject("SELECT COUNT(*) FROM sys_user WHERE username = ?", Integer.class, DEMO_USER);
            return n != null && n > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public Map<String, Object> me(long userId) {
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, username, display_name, role FROM sys_user WHERE id = ?", userId);
        if (rows.isEmpty()) {
            throw ApiException.unauthorized("用户不存在");
        }
        return user(rows.get(0));
    }

    private Map<String, Object> result(Map<String, Object> u) {
        long id = ((Number) u.get("id")).longValue();
        jdbc.update("UPDATE sys_user SET last_login_at = NOW() WHERE id = ?", id);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("token", jwt.issue(id, (String) u.get("username"), (String) u.get("role")));
        r.put("user", user(u));
        return r;
    }

    static Map<String, Object> user(Map<String, Object> u) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("id", ((Number) u.get("id")).longValue());
        r.put("username", u.get("username"));
        r.put("displayName", u.get("display_name"));
        r.put("role", u.get("role"));
        return r;
    }
}
