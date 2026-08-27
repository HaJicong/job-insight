package com.jobinsight.backend.security;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.common.BusinessException;
import com.jobinsight.backend.config.AppProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class JwtService {
    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();
    private static final long PASSWORD_RESET_EXPIRATION_SECONDS = 15 * 60;

    private final AppProperties properties;
    private final ObjectMapper objectMapper;

    public JwtService(AppProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public String createToken(AuthUser user) {
        try {
            long now = Instant.now().getEpochSecond();
            long exp = now + properties.getJwt().getExpirationSeconds();
            Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
            Map<String, Object> payload = new HashMap<>();
            payload.put("sub", user.username());
            payload.put("uid", user.userId());
            payload.put("name", user.displayName());
            payload.put("roles", user.roles());
            payload.put("purpose", "access");
            payload.put("iat", now);
            payload.put("exp", exp);
            return signedToken(header, payload);
        } catch (Exception ex) {
            throw new BusinessException(500, "failed to create token", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    public String createPasswordResetToken(Long userId, String username) {
        try {
            long now = Instant.now().getEpochSecond();
            Map<String, Object> header = Map.of("alg", "HS256", "typ", "JWT");
            Map<String, Object> payload = new HashMap<>();
            payload.put("sub", username);
            payload.put("uid", userId);
            payload.put("purpose", "password_reset");
            payload.put("nonce", UUID.randomUUID().toString());
            payload.put("iat", now);
            payload.put("exp", now + PASSWORD_RESET_EXPIRATION_SECONDS);
            return signedToken(header, payload);
        } catch (Exception ex) {
            throw new BusinessException(500, "failed to create reset token", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    public AuthUser parseToken(String token) {
        try {
            Map<String, Object> payload = readPayload(token);
            Object purpose = payload.get("purpose");
            if (purpose != null && !"access".equals(String.valueOf(purpose))) {
                throw unauthorized();
            }
            Long userId = ((Number) payload.get("uid")).longValue();
            String username = String.valueOf(payload.get("sub"));
            String displayName = String.valueOf(payload.getOrDefault("name", username));
            @SuppressWarnings("unchecked")
            List<String> roles = (List<String>) payload.getOrDefault("roles", List.of());
            return new AuthUser(userId, username, displayName, roles);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw unauthorized();
        }
    }

    public PasswordResetToken parsePasswordResetToken(String token) {
        try {
            Map<String, Object> payload = readPayload(token);
            if (!"password_reset".equals(String.valueOf(payload.get("purpose")))) {
                throw unauthorized();
            }
            Long userId = ((Number) payload.get("uid")).longValue();
            String username = String.valueOf(payload.get("sub"));
            return new PasswordResetToken(userId, username);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw unauthorized();
        }
    }

    public Instant passwordResetExpiresAt() {
        return Instant.now().plusSeconds(PASSWORD_RESET_EXPIRATION_SECONDS);
    }

    private Map<String, Object> readPayload(String token) throws Exception {
        String[] parts = token.split("\\.");
        if (parts.length != 3) {
            throw unauthorized();
        }
        String signed = parts[0] + "." + parts[1];
        if (!constantEquals(sign(signed), parts[2])) {
            throw unauthorized();
        }
        Map<String, Object> payload = objectMapper.readValue(URL_DECODER.decode(parts[1]),
                new TypeReference<Map<String, Object>>() {
                });
        long exp = ((Number) payload.get("exp")).longValue();
        if (Instant.now().getEpochSecond() >= exp) {
            throw new BusinessException(401, "token expired", HttpStatus.UNAUTHORIZED);
        }
        return payload;
    }

    private String encodeJson(Object value) throws Exception {
        return URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(value));
    }

    private String signedToken(Map<String, Object> header, Map<String, Object> payload) throws Exception {
        String headerPart = encodeJson(header);
        String payloadPart = encodeJson(payload);
        String signed = headerPart + "." + payloadPart;
        return signed + "." + sign(signed);
    }

    private String sign(String value) throws Exception {
        String secret = properties.getJwt().getSecret();
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET is not configured.");
        }
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return URL_ENCODER.encodeToString(mac.doFinal(value.getBytes(StandardCharsets.UTF_8)));
    }

    private boolean constantEquals(String left, String right) {
        if (left == null || right == null || left.length() != right.length()) {
            return false;
        }
        int diff = 0;
        for (int i = 0; i < left.length(); i++) {
            diff |= left.charAt(i) ^ right.charAt(i);
        }
        return diff == 0;
    }

    private BusinessException unauthorized() {
        return new BusinessException(401, "invalid token", HttpStatus.UNAUTHORIZED);
    }
}
