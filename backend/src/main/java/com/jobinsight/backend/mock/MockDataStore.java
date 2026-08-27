package com.jobinsight.backend.mock;

import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.model.AgentMessageRecord;
import com.jobinsight.backend.model.OperationLogRecord;
import com.jobinsight.backend.model.SavedViewRecord;
import com.jobinsight.backend.model.UserAccount;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

@Component
public class MockDataStore {
    private final AppProperties properties;
    private final AtomicLong loginLogId = new AtomicLong(1);
    private final AtomicLong operationLogId = new AtomicLong(1);
    private final AtomicLong savedViewId = new AtomicLong(1);
    private final AtomicLong sessionId = new AtomicLong(1);
    private final AtomicLong messageId = new AtomicLong(1);
    private final AtomicLong customUserId = new AtomicLong(100);
    private final List<Map<String, Object>> loginLogs = new CopyOnWriteArrayList<>();
    private final List<Map<String, Object>> operationLogs = new CopyOnWriteArrayList<>();
    private final Map<Long, Map<String, Object>> customUsers = new ConcurrentHashMap<>();
    private final Map<String, String> customPasswords = new ConcurrentHashMap<>();
    private final Map<Long, String> builtinUsernameOverrides = new ConcurrentHashMap<>();
    private final Map<String, String> displayNameOverrides = new ConcurrentHashMap<>();
    private final Map<String, String> emailOverrides = new ConcurrentHashMap<>();
    private final Map<Long, List<Map<String, Object>>> savedViews = new ConcurrentHashMap<>();
    private final Map<Long, Map<String, Object>> agentSessions = new ConcurrentHashMap<>();
    private final Map<Long, List<Map<String, Object>>> agentMessages = new ConcurrentHashMap<>();

    public MockDataStore(AppProperties properties) {
        this.properties = properties;
    }

    public boolean mockEnabled() {
        return properties.getMock().isEnabled();
    }

    public boolean fallbackEnabled() {
        return properties.getMock().isOnDatabaseError();
    }

    public Optional<UserAccount> findUser(String username) {
        String adminUsername = builtinUsername(1L, "admin");
        String analystUsername = builtinUsername(2L, "analyst");
        if (adminUsername.equals(username)) {
            return Optional.of(user(1L, adminUsername, "Administrator", List.of("admin", "analyst", "viewer")));
        }
        if (analystUsername.equals(username)) {
            return Optional.of(user(2L, analystUsername, "Analyst", List.of("analyst", "viewer")));
        }
        return customUsers.values().stream()
                .filter(row -> username.equals(row.get("username")))
                .findFirst()
                .map(this::userFromRow);
    }

    public Optional<UserAccount> findUserByUsernameOrEmail(String identifier) {
        Optional<UserAccount> byUsername = findUser(identifier);
        if (byUsername.isPresent()) {
            return byUsername;
        }
        for (Map.Entry<String, String> entry : emailOverrides.entrySet()) {
            if (identifier.equals(entry.getValue())) {
                return findUser(entry.getKey());
            }
        }
        String adminUsername = builtinUsername(1L, "admin");
        String analystUsername = builtinUsername(2L, "analyst");
        if ((adminUsername + "@local").equals(identifier)) {
            return findUser(adminUsername);
        }
        if ((analystUsername + "@local").equals(identifier)) {
            return findUser(analystUsername);
        }
        return customUsers.values().stream()
                .filter(row -> identifier.equals(row.get("email")))
                .findFirst()
                .map(this::userFromRow);
    }

    public boolean matchesPassword(String username, String password) {
        if (password != null && customPasswords.containsKey(username)) {
            return password.equals(customPasswords.get(username));
        }
        if (builtinUsername(1L, "admin").equals(username)) {
            return properties.getMock().getAdminPassword().equals(password);
        }
        if (builtinUsername(2L, "analyst").equals(username)) {
            return properties.getMock().getAnalystPassword().equals(password);
        }
        return password != null && password.equals(customPasswords.get(username));
    }

    public Map<String, Object> overview() {
        Map<String, Object> row = row();
        row.put("totalRows", 550L);
        row.put("distinctJobIds", 550L);
        row.put("salaryRecordCount", 438L);
        row.put("aiRelatedCount", 140L);
        row.put("llmRelatedCount", 51L);
        row.put("freshGraduateFriendlyCount", 112L);
        row.put("columnCount", 34L);
        row.put("inputPath", "hdfs:///job-insight/clean/v1/jobs_jsonl");
        row.put("outputPath", "hdfs:///job-insight/analysis_tabular/v1");
        row.put("syncedAt", LocalDateTime.now());
        return row;
    }

    public List<Map<String, Object>> categories() {
        return List.of(
                salaryRow("jobCategory", "software_dev", 180, 145, 18500, 18000, 6000, 48000, 18, 3, 35),
                salaryRow("jobCategory", "ai_algorithm", 140, 122, 28500, 26000, 9000, 65000, 140, 51, 12),
                salaryRow("jobCategory", "data", 120, 98, 20500, 19000, 7000, 52000, 20, 4, 28),
                salaryRow("jobCategory", "frontend", 65, 48, 15500, 15000, 5000, 35000, 2, 0, 18),
                salaryRow("jobCategory", "other", 45, 25, 12000, 11000, 4000, 30000, 0, 0, 19)
        );
    }

    public List<Map<String, Object>> cities(int limit) {
        List<Map<String, Object>> rows = List.of(
                salaryRowWith("province", "北京", "city", "北京", 95, 82, 28200, 26000, 8000, 65000),
                salaryRowWith("province", "上海", "city", "上海", 88, 75, 26500, 25000, 7500, 60000),
                salaryRowWith("province", "广东", "city", "深圳", 82, 70, 25500, 24000, 7000, 58000),
                salaryRowWith("province", "广东", "city", "广州", 55, 45, 19800, 18000, 6000, 42000),
                salaryRowWith("province", "浙江", "city", "杭州", 52, 44, 23500, 22000, 6500, 50000),
                salaryRowWith("province", "四川", "city", "成都", 45, 33, 17500, 16000, 5000, 38000)
        );
        return rows.stream().limit(limit).toList();
    }

    public List<Map<String, Object>> skills(int limit) {
        List<Map<String, Object>> rows = List.of(
                skill("Python", 29),
                skill("PLC", 26),
                skill("C", 25),
                skill("C++", 24),
                skill("JavaScript", 20),
                skill("Vue", 17),
                skill("SQL", 16),
                skill("Java", 15),
                skill("Spark", 12),
                skill("Hadoop", 10)
        );
        return rows.stream().limit(limit).toList();
    }

    public List<Map<String, Object>> education() {
        return List.of(
                salaryRow("educationLevel", "bachelor", 300, 245, 21000, 19500, 6000, 58000),
                salaryRow("educationLevel", "master", 120, 105, 28500, 26000, 9000, 65000),
                salaryRow("educationLevel", "college", 85, 58, 13500, 12000, 4000, 32000),
                salaryRow("educationLevel", "unknown", 45, 30, 16000, 15000, 5000, 36000)
        );
    }

    public List<Map<String, Object>> experience() {
        return List.of(
                salaryRow("experienceBucket", "1-3 years", 175, 140, 18000, 17000, 6000, 42000),
                salaryRow("experienceBucket", "3-5 years", 150, 130, 25500, 24000, 9000, 60000),
                salaryRow("experienceBucket", "fresh graduate", 112, 76, 12000, 11000, 4000, 28000),
                salaryRow("experienceBucket", "5+ years", 80, 72, 33000, 31000, 12000, 65000),
                salaryRow("experienceBucket", "unknown", 33, 20, 15000, 14000, 5000, 35000)
        );
    }

    public List<Map<String, Object>> sources() {
        return List.of(
                salaryRow("source", "zhilian", 340, 270, 20500, 19000, 5000, 58000),
                salaryRow("source", "tencent", 210, 168, 24500, 23000, 7000, 65000)
        );
    }

    public Map<String, Object> dataQualitySummary() {
        Map<String, Object> row = row();
        row.put("totalRows", 550L);
        row.put("distinctJobIds", 550L);
        row.put("duplicateCount", 0L);
        row.put("salaryParseSuccessRate", 0.7964);
        row.put("cityMissingCount", 0L);
        row.put("educationMissingCount", 18L);
        row.put("experienceMissingCount", 25L);
        row.put("skillsEmptyCount", 42L);
        row.put("aiRelatedCount", 140L);
        row.put("llmRelatedCount", 51L);
        row.put("qualityScore", 88.42);
        row.put("syncedAt", LocalDateTime.now());
        return row;
    }

    public Map<String, Object> jobDetails(int page, int pageSize) {
        List<Map<String, Object>> rows = List.of(
                jobDetail("job-001", "AI 算法工程师", "智岗科技", "北京", "北京", "25-45k",
                        25000, 45000, 35000, "master", "3-5年", "ai_algorithm",
                        List.of("Python", "机器学习", "PyTorch"), true, true, false, "zhilian"),
                jobDetail("job-002", "数据开发工程师", "数仓云", "深圳", "广东", "18-30k",
                        18000, 30000, 24000, "bachelor", "1-3年", "data",
                        List.of("SQL", "Spark", "Hadoop"), false, false, false, "tencent"),
                jobDetail("job-003", "前端开发工程师", "未来应用", "杭州", "浙江", "12-22k",
                        12000, 22000, 17000, "bachelor", "应届", "frontend",
                        List.of("JavaScript", "Vue"), false, false, true, "zhilian")
        );
        int offset = Math.max(page - 1, 0) * pageSize;
        Map<String, Object> result = row();
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("total", rows.size());
        result.put("records", rows.stream().skip(offset).limit(pageSize).toList());
        return result;
    }

    public List<Map<String, Object>> salaryDistribution() {
        return List.of(
                salaryBucket("0-10k", 1, 45, 2, 0, 20),
                salaryBucket("10-20k", 2, 190, 35, 8, 58),
                salaryBucket("20-30k", 3, 180, 55, 18, 24),
                salaryBucket("30-50k", 4, 75, 36, 18, 7),
                salaryBucket("50k+", 5, 28, 12, 7, 1)
        );
    }

    public List<Map<String, Object>> skillCooccurrence(int limit) {
        List<Map<String, Object>> rows = List.of(
                skillPair("Python", "机器学习", 18),
                skillPair("Spark", "SQL", 14),
                skillPair("JavaScript", "Vue", 12),
                skillPair("Python", "PyTorch", 10),
                skillPair("Hadoop", "Spark", 9)
        );
        return rows.stream().limit(limit).toList();
    }

    public List<Map<String, Object>> compare(String dimension, List<String> items) {
        List<Map<String, Object>> source = switch (dimension) {
            case "city" -> cities(20).stream()
                    .map(row -> compareRow(String.valueOf(row.get("city")), row))
                    .toList();
            case "jobCategory" -> categories().stream()
                    .map(row -> compareRow(String.valueOf(row.get("jobCategory")), row))
                    .toList();
            case "educationLevel" -> education().stream()
                    .map(row -> compareRow(String.valueOf(row.get("educationLevel")), row))
                    .toList();
            case "experienceBucket" -> experience().stream()
                    .map(row -> compareRow(String.valueOf(row.get("experienceBucket")), row))
                    .toList();
            default -> List.of();
        };
        return source.stream()
                .filter(row -> items.contains(String.valueOf(row.get("item"))))
                .toList();
    }

    public List<Map<String, Object>> users() {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.add(builtinUserRow(1L, "admin", "Administrator", "active", "admin,analyst,viewer"));
        rows.add(builtinUserRow(2L, "analyst", "Analyst", "active", "analyst,viewer"));
        rows.addAll(customUsers.values().stream().map(LinkedHashMap::new).toList());
        return rows;
    }

    public Map<String, Object> createUser(String username, String displayName, String email,
                                          String status, List<String> roles) {
        long id = customUserId.getAndIncrement();
        Map<String, Object> row = userRow(id, username, displayName, status, String.join(",", roles));
        row.put("email", email == null || email.isBlank() ? username + "@local" : email);
        customUsers.put(id, row);
        return rowWithRoles(row);
    }

    public UserAccount registerUser(String username, String password, String displayName, String email) {
        Map<String, Object> row = createUser(username, displayName, email, "active", List.of("viewer"));
        customPasswords.put(username, password);
        return userFromRow(row);
    }

    public boolean updatePassword(String username, String password) {
        if (findUser(username).isEmpty()) {
            return false;
        }
        customPasswords.put(username, password);
        return true;
    }

    public boolean usernameExists(String username, Long exceptUserId) {
        if (username == null || username.isBlank()) {
            return false;
        }
        return findUser(username)
                .map(account -> exceptUserId == null || !exceptUserId.equals(account.getUserId()))
                .orElse(false);
    }

    public Optional<UserAccount> updateProfile(String currentUsername, String username, String displayName, String email) {
        Optional<UserAccount> current = findUser(currentUsername);
        if (current.isEmpty()) {
            return Optional.empty();
        }
        Long userId = current.get().getUserId();
        String nextUsername = username == null || username.isBlank() ? current.get().getUsername() : username;
        customUsers.values().stream()
                .filter(row -> userId.equals(row.get("userId")))
                .findFirst()
                .ifPresent(row -> {
                    row.put("username", nextUsername);
                    row.put("displayName", displayName);
                    row.put("email", email);
                });
        moveUsernameState(current.get().getUsername(), nextUsername);
        if (userId != null && (userId == 1L || userId == 2L)) {
            builtinUsernameOverrides.put(userId, nextUsername);
        }
        displayNameOverrides.put(nextUsername, displayName);
        if (email == null || email.isBlank()) {
            emailOverrides.remove(nextUsername);
        } else {
            emailOverrides.put(nextUsername, email);
        }
        return findUser(nextUsername);
    }

    public Map<String, Object> updateUserStatus(Long userId, String status) {
        Map<String, Object> row = customUsers.get(userId);
        if (row == null) {
            if (userId != null && userId == 1L) {
                row = builtinUserRow(1L, "admin", "Administrator", status, "admin,analyst,viewer");
            } else if (userId != null && userId == 2L) {
                row = builtinUserRow(2L, "analyst", "Analyst", status, "analyst,viewer");
            }
        } else {
            row.put("status", status);
        }
        return row == null ? Map.of() : rowWithRoles(row);
    }

    public Map<String, Object> updateUser(Long userId, String username, String displayName, String email,
                                          String status, List<String> roles) {
        Map<String, Object> row = customUsers.get(userId);
        if (row == null) {
            if (userId != null && userId == 1L) {
                row = builtinUserRow(1L, "admin", "Administrator", status, String.join(",", roles));
            } else if (userId != null && userId == 2L) {
                row = builtinUserRow(2L, "analyst", "Analyst", status, String.join(",", roles));
            }
        }
        if (row == null) {
            return Map.of();
        }
        String currentUsername = String.valueOf(row.get("username"));
        String nextUsername = username == null || username.isBlank() ? currentUsername : username;
        moveUsernameState(currentUsername, nextUsername);
        if (userId != null && (userId == 1L || userId == 2L)) {
            builtinUsernameOverrides.put(userId, nextUsername);
        }
        row.put("username", nextUsername);
        row.put("displayName", displayName == null || displayName.isBlank() ? nextUsername : displayName);
        row.put("email", email == null || email.isBlank() ? nextUsername + "@local" : email);
        row.put("status", status);
        row.put("rolesCsv", String.join(",", roles));
        displayNameOverrides.put(nextUsername, String.valueOf(row.get("displayName")));
        emailOverrides.put(nextUsername, String.valueOf(row.get("email")));
        if (customUsers.containsKey(userId)) {
            customUsers.put(userId, row);
        }
        return rowWithRoles(row);
    }

    public List<Map<String, Object>> roles() {
        return List.of(
                role(1L, "admin", "Administrator", "Manage users and logs"),
                role(2L, "analyst", "Analyst", "Use dashboards and agent"),
                role(3L, "viewer", "Viewer", "Read analysis data")
        );
    }

    public void recordLogin(Long userId, String username, boolean success, String ipAddress, String userAgent, String failureReason) {
        Map<String, Object> row = row();
        row.put("logId", loginLogId.getAndIncrement());
        row.put("userId", userId);
        row.put("username", username);
        row.put("success", success);
        row.put("ipAddress", ipAddress);
        row.put("userAgent", userAgent);
        row.put("failureReason", failureReason);
        row.put("createdAt", LocalDateTime.now());
        loginLogs.add(row);
    }

    public List<Map<String, Object>> loginLogs(int limit, int offset) {
        return page(reverse(loginLogs), limit, offset);
    }

    public void recordOperation(OperationLogRecord record) {
        Map<String, Object> row = row();
        row.put("logId", operationLogId.getAndIncrement());
        row.put("userId", record.getUserId());
        row.put("username", record.getUsername());
        row.put("moduleName", record.getModuleName());
        row.put("actionName", record.getActionName());
        row.put("httpMethod", record.getHttpMethod());
        row.put("requestPath", record.getRequestPath());
        row.put("responseStatus", record.getResponseStatus());
        row.put("latencyMs", record.getLatencyMs());
        row.put("ipAddress", record.getIpAddress());
        row.put("errorMessage", record.getErrorMessage());
        row.put("createdAt", LocalDateTime.now());
        operationLogs.add(row);
    }

    public List<Map<String, Object>> operationLogs(int limit, int offset) {
        return page(reverse(operationLogs), limit, offset);
    }

    public Map<String, Object> latestPipeline() {
        Map<String, Object> row = row();
        row.put("runId", 1L);
        row.put("pipelineName", "full_chain");
        row.put("stageName", "datax");
        row.put("status", "success");
        row.put("inputPath", "hdfs:///job-insight/analysis_tabular/v1");
        row.put("outputPath", "mariadb://localhost:3306/job_insight");
        row.put("rowCount", 550L);
        row.put("message", "Mock fallback for verified Spark/DataX analysis handoff.");
        row.put("startedAt", LocalDateTime.now().minusMinutes(20));
        row.put("finishedAt", LocalDateTime.now().minusMinutes(18));
        row.put("createdAt", LocalDateTime.now().minusMinutes(18));
        return row;
    }

    public List<Map<String, Object>> pipelineRuns(int limit, int offset) {
        return page(List.of(latestPipeline()), limit, offset);
    }

    public List<Map<String, Object>> savedViews(Long userId) {
        return savedViews.getOrDefault(userId, List.of()).stream()
                .sorted(Comparator.comparing(row -> String.valueOf(((Map<String, Object>) row).get("updatedAt"))))
                .toList();
    }

    public Map<String, Object> saveView(Long userId, SavedViewRecord record) {
        long id = savedViewId.getAndIncrement();
        Map<String, Object> row = row();
        row.put("viewId", id);
        row.put("userId", userId);
        row.put("viewName", record.getViewName());
        row.put("pageKey", record.getPageKey());
        row.put("filtersJson", record.getFiltersJson());
        row.put("chartConfigJson", record.getChartConfigJson());
        row.put("createdAt", LocalDateTime.now());
        row.put("updatedAt", LocalDateTime.now());
        savedViews.computeIfAbsent(userId, key -> new CopyOnWriteArrayList<>()).add(row);
        return row;
    }

    public Long createAgentSession(Long userId, String title, String intent) {
        long id = sessionId.getAndIncrement();
        Map<String, Object> row = row();
        row.put("sessionId", id);
        row.put("userId", userId);
        row.put("title", title);
        row.put("intentSummary", intent);
        row.put("createdAt", LocalDateTime.now());
        row.put("updatedAt", LocalDateTime.now());
        agentSessions.put(id, row);
        return id;
    }

    public void touchAgentSession(Long id, String intent) {
        Map<String, Object> row = agentSessions.get(id);
        if (row != null) {
            row.put("intentSummary", intent);
            row.put("updatedAt", LocalDateTime.now());
        }
    }

    public boolean agentSessionBelongsToUser(Long id, Long userId) {
        Map<String, Object> row = agentSessions.get(id);
        return row != null && userId.equals(row.get("userId"));
    }

    public void addAgentMessage(AgentMessageRecord message) {
        Map<String, Object> row = row();
        row.put("messageId", messageId.getAndIncrement());
        row.put("sessionId", message.getSessionId());
        row.put("userId", message.getUserId());
        row.put("role", message.getRole());
        row.put("content", message.getContent());
        row.put("intent", message.getIntent());
        row.put("dataAvailable", message.getDataAvailable());
        row.put("metricsJson", message.getMetricsJson());
        row.put("createdAt", LocalDateTime.now());
        agentMessages.computeIfAbsent(message.getSessionId(), key -> new CopyOnWriteArrayList<>()).add(row);
    }

    public List<Map<String, Object>> agentSessions(Long userId, int limit) {
        return agentSessions.values().stream()
                .filter(row -> userId.equals(row.get("userId")))
                .sorted((left, right) -> String.valueOf(right.get("updatedAt")).compareTo(String.valueOf(left.get("updatedAt"))))
                .limit(limit)
                .toList();
    }

    public List<Map<String, Object>> agentMessages(Long id) {
        return agentMessages.getOrDefault(id, List.of());
    }

    private String builtinUsername(Long userId, String fallback) {
        return builtinUsernameOverrides.getOrDefault(userId, fallback);
    }

    private Map<String, Object> builtinUserRow(Long userId, String fallbackUsername,
                                               String displayName, String status, String rolesCsv) {
        String username = builtinUsername(userId, fallbackUsername);
        Map<String, Object> row = userRow(userId, username,
                displayNameOverrides.getOrDefault(username, displayName), status, rolesCsv);
        row.put("email", emailOverrides.getOrDefault(username, username + "@local"));
        return row;
    }

    private void moveUsernameState(String currentUsername, String nextUsername) {
        if (currentUsername == null || nextUsername == null || currentUsername.equals(nextUsername)) {
            return;
        }
        String password = customPasswords.remove(currentUsername);
        if (password != null) {
            customPasswords.put(nextUsername, password);
        }
        String displayName = displayNameOverrides.remove(currentUsername);
        if (displayName != null) {
            displayNameOverrides.put(nextUsername, displayName);
        }
        String email = emailOverrides.remove(currentUsername);
        if (email != null) {
            emailOverrides.put(nextUsername, email);
        }
    }

    private UserAccount user(Long userId, String username, String displayName, List<String> roles) {
        UserAccount account = new UserAccount();
        account.setUserId(userId);
        account.setUsername(username);
        account.setDisplayName(displayNameOverrides.getOrDefault(username, displayName));
        account.setEmail(emailOverrides.getOrDefault(username, username + "@local"));
        account.setStatus("active");
        account.setRoles(roles);
        return account;
    }

    private UserAccount userFromRow(Map<String, Object> row) {
        UserAccount account = new UserAccount();
        Object id = row.get("userId");
        account.setUserId(id instanceof Number number ? number.longValue() : null);
        account.setUsername(String.valueOf(row.get("username")));
        account.setDisplayName(String.valueOf(row.get("displayName")));
        account.setEmail(row.get("email") == null ? null : String.valueOf(row.get("email")));
        account.setStatus(String.valueOf(row.getOrDefault("status", "active")));
        Object roles = row.get("roles");
        if (roles instanceof List<?> list) {
            account.setRoles(list.stream().map(String::valueOf).toList());
        } else {
            Object rolesCsv = row.get("rolesCsv");
            account.setRoles(rolesCsv == null || rolesCsv.toString().isBlank()
                    ? List.of()
                    : Arrays.stream(rolesCsv.toString().split(","))
                    .map(String::trim)
                    .filter(role -> !role.isBlank())
                    .toList());
        }
        return account;
    }

    private Map<String, Object> row() {
        return new LinkedHashMap<>();
    }

    private Map<String, Object> skill(String skill, long count) {
        Map<String, Object> row = row();
        row.put("skill", skill);
        row.put("skillCount", count);
        row.put("syncedAt", LocalDateTime.now());
        return row;
    }

    private Map<String, Object> jobDetail(String jobId, String title, String company, String city, String province,
                                          String salaryText, int salaryMin, int salaryMax, int salaryAvg,
                                          String educationLevel, String experienceText, String category,
                                          List<String> skills, boolean ai, boolean llm, boolean fresh,
                                          String source) {
        Map<String, Object> row = row();
        row.put("jobId", jobId);
        row.put("source", source);
        row.put("sourceJobId", jobId);
        row.put("jobUrl", "https://example.local/jobs/" + jobId);
        row.put("jobTitle", title);
        row.put("jobCategory", category);
        row.put("companyName", company);
        row.put("province", province);
        row.put("city", city);
        row.put("district", "");
        row.put("salaryText", salaryText);
        row.put("salaryMin", salaryMin);
        row.put("salaryMax", salaryMax);
        row.put("salaryAvg", salaryAvg);
        row.put("experienceText", experienceText);
        row.put("experienceMin", 0);
        row.put("experienceMax", 5);
        row.put("educationLevel", educationLevel);
        row.put("companySize", "100-499人");
        row.put("industry", "互联网");
        row.put("skills", skills);
        row.put("isAiRelated", ai);
        row.put("isLlmRelated", llm);
        row.put("isFreshGraduateFriendly", fresh);
        row.put("postedDate", "2026-06-20");
        row.put("crawlDate", java.time.LocalDate.now());
        return row;
    }

    private Map<String, Object> salaryBucket(String bucket, int order, long jobCount,
                                             long aiCount, long llmCount, long freshCount) {
        Map<String, Object> row = row();
        row.put("salaryBucket", bucket);
        row.put("bucketOrder", order);
        row.put("jobCount", jobCount);
        row.put("aiRelatedCount", aiCount);
        row.put("llmRelatedCount", llmCount);
        row.put("freshGraduateFriendlyCount", freshCount);
        row.put("syncedAt", LocalDateTime.now());
        return row;
    }

    private Map<String, Object> skillPair(String skillA, String skillB, long pairCount) {
        Map<String, Object> row = row();
        row.put("skillA", skillA);
        row.put("skillB", skillB);
        row.put("pairCount", pairCount);
        row.put("syncedAt", LocalDateTime.now());
        return row;
    }

    private Map<String, Object> compareRow(String item, Map<String, Object> source) {
        Map<String, Object> row = row();
        row.put("item", item);
        row.put("jobCount", source.getOrDefault("jobCount", 0L));
        row.put("salaryRecordCount", source.getOrDefault("salaryRecordCount", 0L));
        row.put("salaryAvgMean", source.getOrDefault("salaryAvgMean", BigDecimal.ZERO));
        row.put("salaryAvgMedian", source.getOrDefault("salaryAvgMedian", 0L));
        row.put("aiRelatedCount", source.getOrDefault("aiRelatedCount", 0L));
        row.put("llmRelatedCount", source.getOrDefault("llmRelatedCount", 0L));
        row.put("freshGraduateFriendlyCount", source.getOrDefault("freshGraduateFriendlyCount", 0L));
        row.put("topSkills", List.of());
        return row;
    }

    private Map<String, Object> salaryRow(String dimensionName, String dimensionValue, long jobCount,
                                          long salaryRecordCount, long mean, long median, long min, long max) {
        Map<String, Object> row = row();
        row.put(dimensionName, dimensionValue);
        putSalary(row, jobCount, salaryRecordCount, mean, median, min, max);
        return row;
    }

    private Map<String, Object> salaryRow(String dimensionName, String dimensionValue, long jobCount,
                                          long salaryRecordCount, long mean, long median, long min, long max,
                                          long aiCount, long llmCount, long freshCount) {
        Map<String, Object> row = salaryRow(dimensionName, dimensionValue, jobCount, salaryRecordCount, mean, median, min, max);
        row.put("aiRelatedCount", aiCount);
        row.put("llmRelatedCount", llmCount);
        row.put("freshGraduateFriendlyCount", freshCount);
        return row;
    }

    private Map<String, Object> salaryRowWith(String nameA, String valueA, String nameB, String valueB,
                                              long jobCount, long salaryRecordCount, long mean, long median, long min, long max) {
        Map<String, Object> row = row();
        row.put(nameA, valueA);
        row.put(nameB, valueB);
        putSalary(row, jobCount, salaryRecordCount, mean, median, min, max);
        return row;
    }

    private void putSalary(Map<String, Object> row, long jobCount, long salaryRecordCount,
                           long mean, long median, long min, long max) {
        row.put("jobCount", jobCount);
        row.put("salaryRecordCount", salaryRecordCount);
        row.put("salaryAvgMean", BigDecimal.valueOf(mean));
        row.put("salaryAvgMedian", median);
        row.put("salaryAvgMin", min);
        row.put("salaryAvgMax", max);
        row.put("syncedAt", LocalDateTime.now());
    }

    private Map<String, Object> userRow(Long userId, String username, String displayName, String status, String rolesCsv) {
        Map<String, Object> row = row();
        row.put("userId", userId);
        row.put("username", username);
        row.put("displayName", displayName);
        row.put("email", username + "@local");
        row.put("status", status);
        row.put("lastLoginAt", null);
        row.put("createdAt", LocalDateTime.now());
        row.put("rolesCsv", rolesCsv);
        return row;
    }

    private Map<String, Object> rowWithRoles(Map<String, Object> source) {
        Map<String, Object> row = new LinkedHashMap<>(source);
        Object rolesCsv = row.remove("rolesCsv");
        if (rolesCsv == null || rolesCsv.toString().isBlank()) {
            row.put("roles", List.of());
        } else {
            row.put("roles", Arrays.stream(rolesCsv.toString().split(","))
                    .map(String::trim)
                    .filter(role -> !role.isBlank())
                    .toList());
        }
        return row;
    }

    private Map<String, Object> role(Long roleId, String roleCode, String roleName, String description) {
        Map<String, Object> row = row();
        row.put("roleId", roleId);
        row.put("roleCode", roleCode);
        row.put("roleName", roleName);
        row.put("description", description);
        row.put("createdAt", LocalDateTime.now());
        return row;
    }

    private List<Map<String, Object>> reverse(List<Map<String, Object>> source) {
        List<Map<String, Object>> rows = new ArrayList<>(source);
        rows.sort((left, right) -> String.valueOf(right.get("createdAt")).compareTo(String.valueOf(left.get("createdAt"))));
        return rows;
    }

    private List<Map<String, Object>> page(List<Map<String, Object>> source, int limit, int offset) {
        return source.stream().skip(offset).limit(limit).toList();
    }
}
