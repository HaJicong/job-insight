package com.jobinsight.backend.service;

import com.jobinsight.backend.common.BusinessException;
import com.jobinsight.backend.dto.ChangePasswordRequest;
import com.jobinsight.backend.dto.ForgotPasswordRequest;
import com.jobinsight.backend.dto.ForgotPasswordResult;
import com.jobinsight.backend.dto.LoginRequest;
import com.jobinsight.backend.dto.LoginResult;
import com.jobinsight.backend.dto.RegisterRequest;
import com.jobinsight.backend.dto.ResetPasswordRequest;
import com.jobinsight.backend.dto.UpdateProfileRequest;
import com.jobinsight.backend.dto.UserProfile;
import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.mapper.SystemMapper;
import com.jobinsight.backend.mock.MockDataStore;
import com.jobinsight.backend.model.UserAccount;
import com.jobinsight.backend.security.AuthUser;
import com.jobinsight.backend.security.JwtService;
import com.jobinsight.backend.security.PasswordResetToken;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Service
public class AuthService {
    private static final Logger log = LoggerFactory.getLogger(AuthService.class);
    private static final Map<String, String> AVATAR_EXTENSIONS = Map.of(
            "image/png", ".png",
            "image/jpeg", ".jpg",
            "image/gif", ".gif",
            "image/webp", ".webp"
    );

    private final SystemMapper systemMapper;
    private final JwtService jwtService;
    private final MockDataStore mockDataStore;
    private final AppProperties appProperties;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public AuthService(SystemMapper systemMapper, JwtService jwtService, MockDataStore mockDataStore,
                       AppProperties appProperties) {
        this.systemMapper = systemMapper;
        this.jwtService = jwtService;
        this.mockDataStore = mockDataStore;
        this.appProperties = appProperties;
    }

    public LoginResult login(LoginRequest request, HttpServletRequest servletRequest) {
        if (mockDataStore.mockEnabled()) {
            return mockLogin(request, servletRequest);
        }
        try {
            UserAccount account = systemMapper.findUserByUsername(request.username());
            if (account != null) {
                account.setRoles(systemMapper.findRoleCodesByUserId(account.getUserId()));
                if (!"active".equalsIgnoreCase(account.getStatus())) {
                    recordLogin(account.getUserId(), request.username(), false, servletRequest, "user disabled");
                    throw unauthorized("user disabled");
                }
                if (!matchesPassword(request.password(), account.getPasswordHash())) {
                    recordLogin(account.getUserId(), request.username(), false, servletRequest, "bad credentials");
                    throw unauthorized("bad credentials");
                }
                systemMapper.updateLastLoginAt(account.getUserId());
                recordLogin(account.getUserId(), request.username(), true, servletRequest, null);
                return toLoginResult(account);
            }
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            throw ex;
        }

        recordLogin(null, request.username(), false, servletRequest, "user not found");
        throw unauthorized("bad credentials");
    }

    @Transactional
    public LoginResult register(RegisterRequest request, HttpServletRequest servletRequest) {
        String username = normalizeUsername(request.username());
        String displayName = displayName(request.displayName(), username);
        String email = blankToNull(request.email());

        if (mockDataStore.mockEnabled()) {
            if (mockDataStore.findUser(username).isPresent()) {
                throw conflict("username already exists");
            }
            UserAccount account = mockDataStore.registerUser(username, request.password(), displayName, email);
            mockDataStore.recordLogin(account.getUserId(), username, true,
                    clientIp(servletRequest), truncate(servletRequest.getHeader("User-Agent"), 255), null);
            return toLoginResult(account);
        }

        if (systemMapper.countUsersByUsername(username) > 0) {
            throw conflict("username already exists");
        }

        UserAccount account = new UserAccount();
        account.setUsername(username);
        account.setPasswordHash(passwordEncoder.encode(request.password()));
        account.setDisplayName(displayName);
        account.setEmail(email);
        account.setStatus("active");
        account.setRoles(List.of("viewer"));
        systemMapper.insertUser(account);
        if (systemMapper.insertUserRoleByCode(account.getUserId(), "viewer") == 0) {
            throw new BusinessException(500, "default role not found", HttpStatus.INTERNAL_SERVER_ERROR);
        }
        systemMapper.updateLastLoginAt(account.getUserId());
        recordLogin(account.getUserId(), username, true, servletRequest, null);
        return toLoginResult(account);
    }

    public UserProfile me(AuthUser authUser) {
        if (mockDataStore.mockEnabled()) {
            Optional<UserAccount> account = mockDataStore.findUser(authUser.username());
            return account
                    .map(this::toUserProfile)
                    .orElse(new UserProfile(authUser.userId(), authUser.username(),
                            authUser.displayName(), authUser.roles(), null, "active", avatarUrl(authUser.userId())));
        }
        try {
            UserAccount account = systemMapper.findUserByUsername(authUser.username());
            if (account == null && authUser.userId() != null) {
                account = systemMapper.findUserById(authUser.userId());
            }
            if (account != null) {
                account.setRoles(systemMapper.findRoleCodesByUserId(account.getUserId()));
                return toUserProfile(account);
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
        }
        return new UserProfile(authUser.userId(), authUser.username(), authUser.displayName(),
                authUser.roles(), null, "active", avatarUrl(authUser.userId()));
    }

    @Transactional
    public LoginResult updateProfile(UpdateProfileRequest request, AuthUser authUser) {
        if (authUser == null) {
            throw unauthorized("missing token");
        }
        String requestedUsername = blankToNull(request.username());
        String email = blankToNull(request.email());

        if (mockDataStore.mockEnabled()) {
            UserAccount current = mockDataStore.findUser(authUser.username())
                    .orElseThrow(() -> unauthorized("user disabled or not found"));
            String username = requestedUsername == null ? current.getUsername() : normalizeUsername(requestedUsername);
            if (mockDataStore.usernameExists(username, current.getUserId())) {
                throw conflict("username already exists");
            }
            String displayName = displayName(request.displayName(), username);
            UserAccount account = mockDataStore.updateProfile(authUser.username(), username, displayName, email)
                    .orElseThrow(() -> unauthorized("user disabled or not found"));
            return toLoginResult(account);
        }

        UserAccount account = activeAccountFor(authUser.username(), authUser.userId());
        String username = requestedUsername == null ? account.getUsername() : normalizeUsername(requestedUsername);
        if (!username.equals(account.getUsername())
                && systemMapper.countUsersByUsernameExcept(username, account.getUserId()) > 0) {
            throw conflict("username already exists");
        }
        String displayName = displayName(request.displayName(), username);
        systemMapper.updateAccountProfile(account.getUserId(), username, displayName, email);
        UserAccount updated = systemMapper.findUserById(account.getUserId());
        updated.setRoles(systemMapper.findRoleCodesByUserId(updated.getUserId()));
        return toLoginResult(updated);
    }

    public UserProfile uploadAvatar(MultipartFile file, AuthUser authUser) {
        if (authUser == null) {
            throw unauthorized("missing token");
        }
        UserAccount account = mockDataStore.mockEnabled()
                ? mockDataStore.findUser(authUser.username())
                .orElseThrow(() -> unauthorized("user disabled or not found"))
                : activeAccountFor(authUser.username(), authUser.userId());
        validateAvatar(file);
        saveAvatar(file, account.getUserId());
        return toUserProfile(account);
    }

    @Transactional
    public void changePassword(ChangePasswordRequest request, AuthUser authUser) {
        if (authUser == null) {
            throw unauthorized("missing token");
        }
        validateNewPassword(request.newPassword());

        if (mockDataStore.mockEnabled()) {
            UserAccount account = mockDataStore.findUser(authUser.username())
                    .orElseThrow(() -> unauthorized("user disabled or not found"));
            if (!"active".equalsIgnoreCase(account.getStatus())) {
                throw unauthorized("user disabled");
            }
            if (!mockDataStore.matchesPassword(authUser.username(), request.currentPassword())) {
                throw unauthorized("bad credentials");
            }
            mockDataStore.updatePassword(authUser.username(), request.newPassword());
            return;
        }

        UserAccount account = activeAccountFor(authUser.username(), authUser.userId());
        if (!matchesPassword(request.currentPassword(), account.getPasswordHash())) {
            throw unauthorized("bad credentials");
        }
        systemMapper.updatePasswordHash(account.getUserId(), passwordEncoder.encode(request.newPassword()));
    }

    public ForgotPasswordResult forgotPassword(ForgotPasswordRequest request) {
        String identifier = blankToNull(request.identifier());
        if (identifier == null) {
            throw new BusinessException(400, "invalid identifier", HttpStatus.BAD_REQUEST);
        }

        UserAccount account = mockDataStore.mockEnabled()
                ? mockDataStore.findUserByUsernameOrEmail(identifier).orElse(null)
                : systemMapper.findUserByUsernameOrEmail(identifier);
        if (account == null || !"active".equalsIgnoreCase(account.getStatus())) {
            return new ForgotPasswordResult(false, null, null);
        }
        return new ForgotPasswordResult(true,
                jwtService.createPasswordResetToken(account.getUserId(), account.getUsername()),
                jwtService.passwordResetExpiresAt());
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        validateNewPassword(request.newPassword());
        PasswordResetToken resetToken = jwtService.parsePasswordResetToken(request.resetToken());

        if (mockDataStore.mockEnabled()) {
            UserAccount account = mockDataStore.findUser(resetToken.username())
                    .orElseThrow(() -> unauthorized("user disabled or not found"));
            ensureResetTarget(account, resetToken);
            mockDataStore.updatePassword(account.getUsername(), request.newPassword());
            return;
        }

        UserAccount account = activeAccountFor(resetToken.username(), resetToken.userId());
        systemMapper.updatePasswordHash(account.getUserId(), passwordEncoder.encode(request.newPassword()));
    }

    private LoginResult mockLogin(LoginRequest request, HttpServletRequest servletRequest) {
        Optional<UserAccount> account = mockDataStore.findUser(request.username());
        if (account.isPresent() && mockDataStore.matchesPassword(request.username(), request.password())) {
            mockDataStore.recordLogin(account.get().getUserId(), request.username(), true,
                    clientIp(servletRequest), servletRequest.getHeader("User-Agent"), null);
            return toLoginResult(account.get());
        }
        mockDataStore.recordLogin(null, request.username(), false,
                clientIp(servletRequest), servletRequest.getHeader("User-Agent"), "bad credentials");
        throw unauthorized("bad credentials");
    }

    private LoginResult toLoginResult(UserAccount account) {
        AuthUser authUser = new AuthUser(account.getUserId(), account.getUsername(),
                displayName(account.getDisplayName(), account.getUsername()), account.getRoles());
        return new LoginResult(jwtService.createToken(authUser),
                toUserProfile(account));
    }

    private UserProfile toUserProfile(UserAccount account) {
        return new UserProfile(account.getUserId(), account.getUsername(),
                displayName(account.getDisplayName(), account.getUsername()), account.getRoles(),
                account.getEmail(), account.getStatus(), avatarUrl(account.getUserId()));
    }

    private UserAccount activeAccountFor(String username, Long expectedUserId) {
        UserAccount account = systemMapper.findUserByUsername(username);
        if (expectedUserId != null && (account == null || !expectedUserId.equals(account.getUserId()))) {
            account = systemMapper.findUserById(expectedUserId);
        }
        if (account == null) {
            throw unauthorized("user disabled or not found");
        }
        ensureResetTarget(account, new PasswordResetToken(expectedUserId, username));
        account.setRoles(systemMapper.findRoleCodesByUserId(account.getUserId()));
        return account;
    }

    private void ensureResetTarget(UserAccount account, PasswordResetToken token) {
        if (account.getUserId() == null || !account.getUserId().equals(token.userId())) {
            throw unauthorized("user disabled or not found");
        }
        if (!"active".equalsIgnoreCase(account.getStatus())) {
            throw unauthorized("user disabled");
        }
    }

    private boolean matchesPassword(String raw, String hash) {
        if (hash == null || hash.isBlank()) {
            return false;
        }
        if (hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$")) {
            return passwordEncoder.matches(raw, hash);
        }
        if (mockDataStore.mockEnabled() && hash.startsWith("{noop}")) {
            return raw.equals(hash.substring("{noop}".length()));
        }
        return false;
    }

    private void recordLogin(Long userId, String username, boolean success,
                             HttpServletRequest request, String failureReason) {
        try {
            systemMapper.insertLoginLog(userId, username, success, clientIp(request),
                    truncate(request.getHeader("User-Agent"), 255), failureReason);
        } catch (RuntimeException ignored) {
            log.warn("Failed to write login log for user {}.", username);
            if (mockDataStore.mockEnabled()) {
                mockDataStore.recordLogin(userId, username, success, clientIp(request),
                        truncate(request.getHeader("User-Agent"), 255), failureReason);
            }
        }
    }

    private BusinessException unauthorized(String message) {
        return new BusinessException(401, message, HttpStatus.UNAUTHORIZED);
    }

    private BusinessException conflict(String message) {
        return new BusinessException(409, message, HttpStatus.CONFLICT);
    }

    private String normalizeUsername(String username) {
        String value = username == null ? "" : username.trim();
        if (!value.matches("[A-Za-z0-9_.-]{3,64}")) {
            throw new BusinessException(400, "invalid username", HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    private void validateNewPassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new BusinessException(400, "invalid password", HttpStatus.BAD_REQUEST);
        }
    }

    private void validateAvatar(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(400, "avatar file is required", HttpStatus.BAD_REQUEST);
        }
        if (file.getSize() > appProperties.getUpload().getMaxAvatarBytes()) {
            throw new BusinessException(400, "avatar file is too large", HttpStatus.BAD_REQUEST);
        }
        String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
        if (!AVATAR_EXTENSIONS.containsKey(contentType)) {
            throw new BusinessException(400, "unsupported avatar type", HttpStatus.BAD_REQUEST);
        }
    }

    private void saveAvatar(MultipartFile file, Long userId) {
        Path dir = avatarDir();
        try {
            Files.createDirectories(dir);
            deleteExistingAvatars(userId);
            String contentType = file.getContentType() == null ? "" : file.getContentType().toLowerCase();
            String extension = AVATAR_EXTENSIONS.get(contentType);
            Path target = dir.resolve(userId + extension).normalize();
            if (!target.startsWith(dir)) {
                throw new BusinessException(400, "invalid avatar path", HttpStatus.BAD_REQUEST);
            }
            try (var input = file.getInputStream()) {
                Files.copy(input, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new BusinessException(500, "failed to save avatar", HttpStatus.INTERNAL_SERVER_ERROR);
        }
    }

    private void deleteExistingAvatars(Long userId) throws IOException {
        Path dir = avatarDir();
        for (String extension : AVATAR_EXTENSIONS.values()) {
            Files.deleteIfExists(dir.resolve(userId + extension));
        }
    }

    private String avatarUrl(Long userId) {
        if (userId == null) {
            return null;
        }
        Path dir = avatarDir();
        for (String extension : AVATAR_EXTENSIONS.values()) {
            Path file = dir.resolve(userId + extension);
            if (Files.exists(file)) {
                try {
                    return "/uploads/avatars/" + userId + extension
                            + "?v=" + Files.getLastModifiedTime(file).toMillis();
                } catch (IOException ignored) {
                    return "/uploads/avatars/" + userId + extension;
                }
            }
        }
        return null;
    }

    private Path avatarDir() {
        return Paths.get(appProperties.getUpload().getAvatarDir()).toAbsolutePath().normalize();
    }

    private String displayName(String displayName, String username) {
        return displayName == null || displayName.isBlank() ? username : displayName.trim();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }

    private String truncate(String value, int limit) {
        if (value == null || value.length() <= limit) {
            return value;
        }
        return value.substring(0, limit);
    }
}
