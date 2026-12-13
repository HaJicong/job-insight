package com.jobcompass.security;

import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import com.jobcompass.web.AdminController;
import com.jobcompass.web.InternalController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.method.HandlerMethod;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthInterceptorTest {
    private static final String INTERNAL_TOKEN = "test-internal-secret-token";

    private AuthInterceptor interceptor;
    private String studentToken;
    private String adminToken;
    private HandlerMethod adminRoundsHandler;
    private HandlerMethod internalRefreshHandler;

    @BeforeEach
    void setUp() throws Exception {
        AppProps props = new AppProps(
                "test", "localhost", 3306, "", "",
                "test-jwt-secret-key-at-least-32-bytes-long!",
                INTERNAL_TOKEN, "", false, 20, "", "", "", "", "", 10, 5000
        );
        JwtService jwt = new JwtService(props);
        interceptor = new AuthInterceptor(jwt, props);
        studentToken = jwt.issue(2L, "student1", "student");
        adminToken = jwt.issue(1L, "admin", "admin");
        adminRoundsHandler = new HandlerMethod(new AdminController(null), AdminController.class.getMethod("rounds"));
        internalRefreshHandler = new HandlerMethod(new InternalController(null), InternalController.class.getMethod("refresh"));
    }

    @Test
    void studentBlockedOnAdminPathsAndBypassVariants() throws Exception {
        List<String> paths = List.of(
                "/api/admin/review/rounds",
                "/api/admin;x=1/review/rounds",
                "/api/%61dmin/review/rounds",
                "/api/admin//review/rounds",
                "/api/admin/../admin/review/rounds"
        );
        for (String path : paths) {
            for (Object handler : List.of(adminRoundsHandler, new Object())) {
                MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
                req.addHeader("Authorization", "Bearer " + studentToken);
                MockHttpServletResponse res = new MockHttpServletResponse();

                boolean allowed = interceptor.preHandle(req, res, handler);
                assertFalse(allowed, "student must be blocked on " + path);
                assertTrue(res.getStatus() == 400 || res.getStatus() == 403,
                        "expected 400 or 403 on " + path + ", got " + res.getStatus());
            }
        }

        // Defense-in-depth: even if HandlerMethod is AdminController on an unexpected URI, student is blocked.
        MockHttpServletRequest disguised = new MockHttpServletRequest("GET", "/api/market/overview");
        disguised.addHeader("Authorization", "Bearer " + studentToken);
        MockHttpServletResponse disguisedRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(disguised, disguisedRes, adminRoundsHandler));
        assertEquals(403, disguisedRes.getStatus());
    }

    @Test
    void studentBlockedOnInternalPathsAndBypassVariants() throws Exception {
        List<String> paths = List.of(
                "/api/internal/cache/refresh",
                "/api/internal;x=1/cache/refresh",
                "/api/%69nternal/cache/refresh"
        );
        for (String path : paths) {
            for (Object handler : List.of(internalRefreshHandler, new Object())) {
                MockHttpServletRequest req = new MockHttpServletRequest("POST", path);
                req.addHeader("Authorization", "Bearer " + studentToken);
                MockHttpServletResponse res = new MockHttpServletResponse();

                boolean allowed = interceptor.preHandle(req, res, handler);
                assertFalse(allowed, "student must be blocked on " + path);
                assertTrue(res.getStatus() == 400 || res.getStatus() == 403,
                        "expected 400 or 403 on " + path + ", got " + res.getStatus());
            }
        }

        // Admin JWT alone must NOT bypass X-Internal-Token.
        MockHttpServletRequest adminReq = new MockHttpServletRequest("POST", "/api/internal/cache/refresh");
        adminReq.addHeader("Authorization", "Bearer " + adminToken);
        MockHttpServletResponse adminRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(adminReq, adminRes, internalRefreshHandler));
        assertEquals(403, adminRes.getStatus());
    }

    @Test
    void adminAllowedOnAdminEndpoint() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/admin/review/rounds");
        req.addHeader("Authorization", "Bearer " + adminToken);
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, res, adminRoundsHandler));
        assertEquals(200, res.getStatus());
        AuthUser user = (AuthUser) req.getAttribute(AuthUser.ATTR);
        assertNotNull(user);
        assertTrue(user.admin());
    }

    @Test
    void validInternalTokenAllowed() throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/internal/cache/refresh");
        req.addHeader("X-Internal-Token", INTERNAL_TOKEN);
        MockHttpServletResponse res = new MockHttpServletResponse();

        assertTrue(interceptor.preHandle(req, res, internalRefreshHandler));
        assertEquals(200, res.getStatus());
    }

    @Test
    void publicAndProtectedRoutesWorkAsExpected() throws Exception {
        MockHttpServletRequest pubReq = new MockHttpServletRequest("GET", "/api/market/overview");
        MockHttpServletResponse pubRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(pubReq, pubRes, new Object()));
        assertEquals(200, pubRes.getStatus());

        MockHttpServletRequest matchReq = new MockHttpServletRequest("POST", "/api/jobs/match");
        MockHttpServletResponse matchRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(matchReq, matchRes, new Object()));
        assertEquals(401, matchRes.getStatus());

        MockHttpServletRequest matchAuthReq = new MockHttpServletRequest("POST", "/api/jobs/match");
        matchAuthReq.addHeader("Authorization", "Bearer " + studentToken);
        MockHttpServletResponse matchAuthRes = new MockHttpServletResponse();
        assertTrue(interceptor.preHandle(matchAuthReq, matchAuthRes, new Object()));
        assertEquals(200, matchAuthRes.getStatus());

        // Malformed percent-encoded traversal is rejected with 400.
        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/api/market/%2e%2e/admin/review/rounds");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        assertFalse(interceptor.preHandle(badReq, badRes, new Object()));
        assertEquals(400, badRes.getStatus());
    }

    @Test
    void adminControllerDefenseInDepthBlocksStudent() {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/admin/review/rounds");
        req.setAttribute(AuthUser.ATTR, new AuthUser(2L, "student1", "student"));
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
        try {
            AdminController controller = new AdminController(null);
            ApiException ex = assertThrows(ApiException.class, controller::rounds);
            assertEquals(HttpStatus.FORBIDDEN, ex.status());
        } finally {
            RequestContextHolder.resetRequestAttributes();
        }
    }

    @Test
    void rateLimiterWindowBlockingLockoutClearAndClientIp() {
        AtomicLong now = new AtomicLong(1_000_000L);
        RateLimiter rl = new RateLimiter(now::get);

        // Sliding window blocking & recovery after window expires.
        assertTrue(rl.tryAcquire("ask:min:1", 3, 60_000L));
        assertTrue(rl.tryAcquire("ask:min:1", 3, 60_000L));
        assertTrue(rl.tryAcquire("ask:min:1", 3, 60_000L));
        assertFalse(rl.tryAcquire("ask:min:1", 3, 60_000L));
        now.addAndGet(60_000L);
        assertTrue(rl.tryAcquire("ask:min:1", 3, 60_000L));

        // Failure lockout & clear on success.
        String failKey = "login:fail:1.2.3.4:alice";
        for (int i = 0; i < 7; i++) {
            rl.record(failKey, 5 * 60_000L);
            assertFalse(rl.isBlocked(failKey, 8, 5 * 60_000L));
        }
        rl.record(failKey, 5 * 60_000L);
        assertTrue(rl.isBlocked(failKey, 8, 5 * 60_000L));
        rl.clear(failKey);
        assertFalse(rl.isBlocked(failKey, 8, 5 * 60_000L));

        // clientIp trusts X-Real-IP only behind loopback / RFC1918 / Docker bridge.
        MockHttpServletRequest fromNginx = new MockHttpServletRequest();
        fromNginx.setRemoteAddr("172.18.0.2");
        fromNginx.addHeader("X-Real-IP", "203.0.113.42");
        assertEquals("203.0.113.42", RateLimiter.clientIp(fromNginx));

        MockHttpServletRequest fromLoopback = new MockHttpServletRequest();
        fromLoopback.setRemoteAddr("127.0.0.1");
        fromLoopback.addHeader("X-Real-IP", "198.51.100.9");
        assertEquals("198.51.100.9", RateLimiter.clientIp(fromLoopback));

        MockHttpServletRequest directPublic = new MockHttpServletRequest();
        directPublic.setRemoteAddr("203.0.113.5");
        directPublic.addHeader("X-Real-IP", "1.1.1.1");
        assertEquals("203.0.113.5", RateLimiter.clientIp(directPublic));
    }
}
