package com.jobcompass.security;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;

/**
 * 进程内线程安全滑动窗口限流器：按 key 记录时间窗口内时间戳，并限制最大 key 数量以防内存耗尽。
 */
@Component
public class RateLimiter {
    static final int MAX_KEYS = 20_000;
    private static final long MAX_IDLE_MS = 24L * 60 * 60_000L;
    private static final int MAX_EVENTS_PER_KEY = 10_000;

    private static final class WindowBucket {
        final ArrayDeque<Long> timestamps = new ArrayDeque<>();
        volatile long maxWindowMs;
        volatile long lastSeenMs;
    }

    private final ConcurrentHashMap<String, WindowBucket> buckets = new ConcurrentHashMap<>();
    private final AtomicBoolean pruning = new AtomicBoolean(false);
    private final LongSupplier clock;

    @Autowired
    public RateLimiter() {
        this(System::currentTimeMillis);
    }

    RateLimiter(LongSupplier clock) {
        this.clock = clock;
    }

    /** 尝试获取一次配额：若当前窗口 [now - windowMs, now] 内计数 < maxRequests 则记录并返回 true。 */
    public boolean tryAcquire(String key, int maxRequests, long windowMs) {
        if (key == null || maxRequests <= 0) {
            return false;
        }
        long now = clock.getAsLong();
        if (buckets.size() >= MAX_KEYS && !buckets.containsKey(key)) {
            prune(now);
        }
        boolean[] allowed = new boolean[1];
        buckets.compute(key, (k, b) -> {
            if (b == null) {
                b = new WindowBucket();
            }
            evictExpired(b.timestamps, now, windowMs);
            if (b.timestamps.size() < maxRequests) {
                b.timestamps.addLast(now);
                b.lastSeenMs = now;
                if (windowMs > b.maxWindowMs) {
                    b.maxWindowMs = windowMs;
                }
                allowed[0] = true;
            }
            return b.timestamps.isEmpty() ? null : b;
        });
        return allowed[0];
    }

    /** 只读检查：当前窗口内事件数是否已达到或超过 maxRequests（不消费配额）。 */
    public boolean isBlocked(String key, int maxRequests, long windowMs) {
        if (key == null || maxRequests <= 0) {
            return true;
        }
        long now = clock.getAsLong();
        boolean[] blocked = new boolean[1];
        buckets.computeIfPresent(key, (k, b) -> {
            evictExpired(b.timestamps, now, windowMs);
            blocked[0] = b.timestamps.size() >= maxRequests;
            return b.timestamps.isEmpty() ? null : b;
        });
        return blocked[0];
    }

    /** 记录一次事件（例如登录失败），不阻断当前调用。 */
    public void record(String key, long windowMs) {
        if (key == null) {
            return;
        }
        long now = clock.getAsLong();
        if (buckets.size() >= MAX_KEYS && !buckets.containsKey(key)) {
            prune(now);
        }
        buckets.compute(key, (k, b) -> {
            if (b == null) {
                b = new WindowBucket();
            }
            evictExpired(b.timestamps, now, windowMs);
            if (b.timestamps.size() >= MAX_EVENTS_PER_KEY) {
                b.timestamps.pollFirst();
            }
            b.timestamps.addLast(now);
            b.lastSeenMs = now;
            if (windowMs > b.maxWindowMs) {
                b.maxWindowMs = windowMs;
            }
            return b;
        });
    }

    /** 清除指定 key 的记录（例如登录成功后清除失败计数）。 */
    public void clear(String key) {
        if (key != null) {
            buckets.remove(key);
        }
    }

    private static void evictExpired(ArrayDeque<Long> timestamps, long now, long windowMs) {
        if (windowMs <= 0) {
            timestamps.clear();
            return;
        }
        while (!timestamps.isEmpty() && now - timestamps.peekFirst() >= windowMs) {
            timestamps.pollFirst();
        }
    }

    private void prune(long now) {
        if (!pruning.compareAndSet(false, true)) {
            return;
        }
        try {
            for (String k : buckets.keySet()) {
                buckets.computeIfPresent(k, (kk, b) -> {
                    long ttl = b.maxWindowMs > 0 ? Math.min(b.maxWindowMs, MAX_IDLE_MS) : MAX_IDLE_MS;
                    return (b.timestamps.isEmpty() || now - b.lastSeenMs >= ttl) ? null : b;
                });
            }
            if (buckets.size() >= MAX_KEYS) {
                int target = MAX_KEYS * 3 / 4;
                int toRemove = buckets.size() - target;
                List<Map.Entry<String, Long>> snapshot = new ArrayList<>(buckets.size());
                buckets.forEach((k, b) -> snapshot.add(Map.entry(k, b.lastSeenMs)));
                snapshot.sort(Map.Entry.comparingByValue());
                for (int i = 0; i < Math.min(toRemove, snapshot.size()); i++) {
                    String k = snapshot.get(i).getKey();
                    long seen = snapshot.get(i).getValue();
                    buckets.computeIfPresent(k, (kk, b) -> b.lastSeenMs <= seen ? null : b);
                }
            }
        } finally {
            pruning.set(false);
        }
    }

    /**
     * 提取客户端 IP：仅当直连来源为回环或私网/Docker 网桥地址时，信任反代（Nginx）设置的 X-Real-IP；
     * 否则直接使用 remoteAddr，避免公网直连伪造请求头绕过限流。
     */
    public static String clientIp(HttpServletRequest req) {
        if (req == null) {
            return "unknown";
        }
        String remote = req.getRemoteAddr();
        if (remote == null || remote.isBlank()) {
            remote = "unknown";
        } else {
            remote = remote.trim();
        }
        if (isTrustedProxy(remote)) {
            String realIp = firstNonBlankHeader(req, "X-Real-IP");
            if (realIp != null) {
                return realIp;
            }
        }
        return remote;
    }

    private static boolean isTrustedProxy(String ip) {
        if ("::1".equals(ip) || "0:0:0:0:0:0:0:1".equals(ip)) {
            return true;
        }
        String v4 = ip.toLowerCase(Locale.ROOT);
        if (v4.startsWith("::ffff:")) {
            v4 = v4.substring(7);
        }
        if (v4.startsWith("127.") || v4.startsWith("10.") || v4.startsWith("192.168.")) {
            return true;
        }
        if (v4.startsWith("172.")) {
            int dot2 = v4.indexOf('.', 4);
            if (dot2 > 4) {
                try {
                    int second = Integer.parseInt(v4.substring(4, dot2));
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    return false;
                }
            }
        }
        return false;
    }

    private static String firstNonBlankHeader(HttpServletRequest req, String name) {
        Enumeration<String> headers = req.getHeaders(name);
        if (headers != null) {
            while (headers.hasMoreElements()) {
                String v = sanitizeIpHeader(headers.nextElement());
                if (v != null) {
                    return v;
                }
            }
        }
        return sanitizeIpHeader(req.getHeader(name));
    }

    private static String sanitizeIpHeader(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String s = raw.trim();
        int comma = s.indexOf(',');
        if (comma >= 0) {
            s = s.substring(0, comma).trim();
        }
        if (s.isEmpty() || s.length() > 64) {
            return null;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c <= 0x20 || c >= 0x7f) {
                return null;
            }
        }
        return s;
    }
}
