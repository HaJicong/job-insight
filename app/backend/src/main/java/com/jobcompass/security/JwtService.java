package com.jobcompass.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobcompass.common.ApiException;
import com.jobcompass.config.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

/** 手写 HS256 JWT：载荷 sub=用户 ID、username、role、iat、exp（7 天）。 */
@Service
public class JwtService {
    private static final Logger log = LoggerFactory.getLogger(JwtService.class);
    private static final long TTL_SECONDS = 7L * 24 * 3600;
    private static final Base64.Encoder ENC = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DEC = Base64.getUrlDecoder();
    private static final String HEADER = ENC.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));

    private final byte[] secret;
    private final ObjectMapper mapper = new ObjectMapper();

    public JwtService(AppProps props) {
        if (AppProps.notBlank(props.jwtSecret())) {
            secret = props.jwtSecret().getBytes(StandardCharsets.UTF_8);
            if (secret.length < 32) {
                log.warn("JI_JWT_SECRET 少于 32 字节，建议加长");
            }
        } else {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
            log.warn("未设置 JI_JWT_SECRET：使用进程内随机密钥，重启后所有令牌失效");
        }
    }

    public String issue(long userId, String username, String role) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("sub", String.valueOf(userId));
        payload.put("username", username);
        payload.put("role", role);
        payload.put("iat", now);
        payload.put("exp", now + TTL_SECONDS);
        try {
            String body = HEADER + "." + ENC.encodeToString(mapper.writeValueAsBytes(payload));
            return body + "." + sign(body);
        } catch (Exception e) {
            throw new IllegalStateException("签发令牌失败", e);
        }
    }

    public AuthUser parse(String token) {
        String[] parts = token == null ? new String[0] : token.split("\\.");
        if (parts.length != 3 || !parts[0].equals(HEADER)) {
            throw ApiException.unauthorized("令牌无效");
        }
        String body = parts[0] + "." + parts[1];
        if (!MessageDigest.isEqual(sign(body).getBytes(StandardCharsets.US_ASCII), parts[2].getBytes(StandardCharsets.US_ASCII))) {
            throw ApiException.unauthorized("令牌无效");
        }
        try {
            Map<?, ?> p = mapper.readValue(DEC.decode(parts[1]), Map.class);
            long exp = ((Number) p.get("exp")).longValue();
            if (Instant.now().getEpochSecond() >= exp) {
                throw ApiException.unauthorized("令牌已过期");
            }
            return new AuthUser(Long.parseLong(String.valueOf(p.get("sub"))), String.valueOf(p.get("username")),
                    String.valueOf(p.get("role")));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.unauthorized("令牌无效");
        }
    }

    private String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return ENC.encodeToString(mac.doFinal(body.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
