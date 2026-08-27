package com.jobinsight.backend.service;

import com.jobinsight.backend.common.BusinessException;
import com.jobinsight.backend.common.PageResult;
import com.jobinsight.backend.config.AppProperties;
import com.jobinsight.backend.dto.CreateUserRequest;
import com.jobinsight.backend.dto.PipelineLatestResponse;
import com.jobinsight.backend.dto.PipelineStageStatus;
import com.jobinsight.backend.dto.SavedViewRequest;
import com.jobinsight.backend.dto.SystemHealthResponse;
import com.jobinsight.backend.dto.UpdateUserRequest;
import com.jobinsight.backend.dto.UserStatusRequest;
import com.jobinsight.backend.mapper.SavedViewMapper;
import com.jobinsight.backend.mapper.SystemMapper;
import com.jobinsight.backend.mock.MockDataStore;
import com.jobinsight.backend.model.SavedViewRecord;
import com.jobinsight.backend.model.UserAccount;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Service
public class SystemService {
    private static final List<String> PIPELINE_STAGE_ORDER = List.of(
            "clean_jsonl", "flume", "hdfs", "spark", "datax", "mariadb"
    );
    private static final String DEFAULT_CLEAN_PATH = "data/clean/clean_jobs_mixed_20000.jsonl";
    private static final String DEFAULT_HDFS_PATH = "hdfs:///job-insight/clean/v1/jobs_jsonl";
    private static final String DEFAULT_SPARK_OUTPUT_PATH = "hdfs:///job-insight/analysis_tabular/v1";
    private static final String DEFAULT_DATAX_TARGET = "mariadb://master:3306/job_insight";
    private static final List<DateTimeFormatter> DATE_TIME_FORMATTERS = List.of(
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    );

    private final SystemMapper systemMapper;
    private final SavedViewMapper savedViewMapper;
    private final MockDataStore mockDataStore;
    private final ObjectMapper objectMapper;
    private final AppProperties appProperties;
    private final LocalDateTime backendStartedAt = LocalDateTime.now();
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder();

    public SystemService(SystemMapper systemMapper, SavedViewMapper savedViewMapper,
                         MockDataStore mockDataStore, ObjectMapper objectMapper,
                         AppProperties appProperties) {
        this.systemMapper = systemMapper;
        this.savedViewMapper = savedViewMapper;
        this.mockDataStore = mockDataStore;
        this.objectMapper = objectMapper;
        this.appProperties = appProperties;
    }

    public List<Map<String, Object>> users() {
        if (mockDataStore.mockEnabled()) {
            return withRoles(mockDataStore.users());
        }
        return readList(() -> withRoles(systemMapper.listUsers(100)), () -> withRoles(mockDataStore.users()));
    }

    public Map<String, Object> createUser(CreateUserRequest request) {
        String username = normalizeUsername(request.username());
        String status = normalizeStatus(request.status() == null || request.status().isBlank() ? "active" : request.status());
        List<String> roles = normalizeRoles(request.roles());

        if (mockDataStore.mockEnabled()) {
            return mockDataStore.createUser(username, displayName(request.displayName(), username),
                    request.email(), status, roles);
        }

        if (systemMapper.countUsersByUsername(username) > 0) {
            throw new BusinessException(409, "username already exists", HttpStatus.CONFLICT);
        }
        ensureRolesExist(roles);

        UserAccount account = new UserAccount();
        account.setUsername(username);
        account.setPasswordHash(passwordEncoder.encode(request.password()));
        account.setDisplayName(displayName(request.displayName(), username));
        account.setEmail(blankToNull(request.email()));
        account.setStatus(status);
        systemMapper.insertUser(account);
        for (String role : roles) {
            systemMapper.insertUserRoleByCode(account.getUserId(), role);
        }
        return userSummary(account.getUserId());
    }

    @Transactional
    public Map<String, Object> updateUser(Long userId, UpdateUserRequest request) {
        String status = normalizeStatus(request.status() == null || request.status().isBlank() ? "active" : request.status());
        List<String> roles = normalizeRoles(request.roles());
        String displayName = request.displayName() == null || request.displayName().isBlank()
                ? null
                : request.displayName().trim();
        String email = blankToNull(request.email());
        String password = blankToNull(request.password());

        if (mockDataStore.mockEnabled()) {
            String username = request.username() == null || request.username().isBlank()
                    ? null
                    : normalizeUsername(request.username());
            if (username != null && mockDataStore.usernameExists(username, userId)) {
                throw new BusinessException(409, "username already exists", HttpStatus.CONFLICT);
            }
            Map<String, Object> row = mockDataStore.updateUser(userId, username, displayName, email, status, roles);
            if (row.isEmpty()) {
                throw new BusinessException(404, "user not found", HttpStatus.NOT_FOUND);
            }
            if (password != null) {
                mockDataStore.updatePassword(String.valueOf(row.get("username")), password);
            }
            return row;
        }

        Map<String, Object> existing = systemMapper.findUserSummaryById(userId);
        if (existing == null || existing.isEmpty()) {
            throw new BusinessException(404, "user not found", HttpStatus.NOT_FOUND);
        }
        ensureRolesExist(roles);
        String existingUsername = String.valueOf(existing.get("username"));
        String username = request.username() == null || request.username().isBlank()
                ? existingUsername
                : normalizeUsername(request.username());
        if (!username.equals(existingUsername) && systemMapper.countUsersByUsernameExcept(username, userId) > 0) {
            throw new BusinessException(409, "username already exists", HttpStatus.CONFLICT);
        }
        systemMapper.updateAccountProfile(userId, username, displayName == null ? username : displayName, email);
        systemMapper.updateUserStatus(userId, status);
        systemMapper.deleteUserRoles(userId);
        for (String role : roles) {
            systemMapper.insertUserRoleByCode(userId, role);
        }
        if (password != null) {
            systemMapper.updatePasswordHash(userId, passwordEncoder.encode(password));
        }
        return userSummary(userId);
    }

    public Map<String, Object> updateUserStatus(Long userId, UserStatusRequest request) {
        String status = normalizeStatus(request.status());
        if (mockDataStore.mockEnabled()) {
            Map<String, Object> row = mockDataStore.updateUserStatus(userId, status);
            if (row.isEmpty()) {
                throw new BusinessException(404, "user not found", HttpStatus.NOT_FOUND);
            }
            return row;
        }
        if (systemMapper.updateUserStatus(userId, status) == 0) {
            throw new BusinessException(404, "user not found", HttpStatus.NOT_FOUND);
        }
        return userSummary(userId);
    }

    public List<Map<String, Object>> roles() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.roles();
        }
        return readList(systemMapper::listRoles, mockDataStore::roles);
    }

    public PageResult<Map<String, Object>> loginLogs(int page, int pageSize, String username, Boolean success,
                                                     String startTime, String endTime) {
        int normalizedPage = normalizePage(page);
        int normalizedSize = normalizePageSize(pageSize);
        int offset = (normalizedPage - 1) * normalizedSize;
        String normalizedUsername = blankToNull(username);
        LocalDateTime parsedStart = parseDateTime(startTime, "startTime");
        LocalDateTime parsedEnd = parseDateTime(endTime, "endTime");
        validateTimeRange(parsedStart, parsedEnd);
        if (mockDataStore.mockEnabled()) {
            List<Map<String, Object>> rows = filterLoginRows(mockDataStore.loginLogs(10_000, 0),
                    normalizedUsername, success, parsedStart, parsedEnd);
            return new PageResult<>(normalizedPage, normalizedSize, rows.size(),
                    pageRows(rows, normalizedSize, offset));
        }
        long total = systemMapper.countLoginLogs(normalizedUsername, success, parsedStart, parsedEnd);
        List<Map<String, Object>> rows = systemMapper.listLoginLogs(normalizedSize, offset,
                normalizedUsername, success, parsedStart, parsedEnd);
        return new PageResult<>(normalizedPage, normalizedSize, total, rows);
    }

    public PageResult<Map<String, Object>> operationLogs(int page, int pageSize, String username, String moduleName,
                                                         Integer responseStatus, Integer responseStatusClass, String requestPath,
                                                         String startTime, String endTime) {
        int normalizedPage = normalizePage(page);
        int normalizedSize = normalizePageSize(pageSize);
        int offset = (normalizedPage - 1) * normalizedSize;
        String normalizedUsername = blankToNull(username);
        String normalizedModule = blankToNull(moduleName);
        String normalizedPath = blankToNull(requestPath);
        Integer normalizedStatus = normalizeResponseStatus(responseStatus);
        Integer normalizedStatusClass = normalizedStatus == null ? normalizeResponseStatusClass(responseStatusClass) : null;
        Integer statusMin = normalizedStatusClass == null ? null : normalizedStatusClass * 100;
        Integer statusMax = normalizedStatusClass == null ? null : statusMin + 99;
        LocalDateTime parsedStart = parseDateTime(startTime, "startTime");
        LocalDateTime parsedEnd = parseDateTime(endTime, "endTime");
        validateTimeRange(parsedStart, parsedEnd);
        if (mockDataStore.mockEnabled()) {
            List<Map<String, Object>> rows = filterOperationRows(mockDataStore.operationLogs(10_000, 0),
                    normalizedUsername, normalizedModule, normalizedStatus, statusMin, statusMax,
                    normalizedPath, parsedStart, parsedEnd);
            return new PageResult<>(normalizedPage, normalizedSize, rows.size(),
                    pageRows(rows, normalizedSize, offset));
        }
        long total = systemMapper.countOperationLogs(normalizedUsername, normalizedModule, normalizedStatus,
                statusMin, statusMax, normalizedPath, parsedStart, parsedEnd);
        List<Map<String, Object>> rows = systemMapper.listOperationLogs(normalizedSize, offset,
                normalizedUsername, normalizedModule, normalizedStatus, statusMin, statusMax,
                normalizedPath, parsedStart, parsedEnd);
        return new PageResult<>(normalizedPage, normalizedSize, total, rows);
    }

    public PipelineLatestResponse latestPipeline() {
        if (mockDataStore.mockEnabled()) {
            Map<String, Object> row = mockDataStore.latestPipeline();
            return pipelineResponse(row, List.of(row));
        }
        try {
            Map<String, Object> row = systemMapper.latestPipelineRun();
            if (row != null && !row.isEmpty()) {
                return pipelineResponse(row, systemMapper.listRecentPipelineRuns(200));
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
        }
        return pipelineResponse(Map.of(), List.of());
    }

    public PageResult<Map<String, Object>> pipelineRuns(int page, int pageSize) {
        int normalizedPage = normalizePage(page);
        int normalizedSize = normalizePageSize(pageSize);
        int offset = (normalizedPage - 1) * normalizedSize;
        if (mockDataStore.mockEnabled()) {
            List<Map<String, Object>> rows = mockDataStore.pipelineRuns(10_000, 0);
            return new PageResult<>(normalizedPage, normalizedSize, rows.size(),
                    pageRows(rows, normalizedSize, offset));
        }
        long total = systemMapper.countPipelineRuns();
        List<Map<String, Object>> rows = systemMapper.listPipelineRuns(normalizedSize, offset);
        return new PageResult<>(normalizedPage, normalizedSize, total, rows);
    }

    public SystemHealthResponse health() {
        boolean databaseConnected = false;
        Long cleanJobsCount = null;
        boolean analysisRunSummaryAvailable = false;
        String latestPipelineStatus = null;

        if (!mockDataStore.mockEnabled()) {
            try {
                databaseConnected = systemMapper.ping() != null;
            } catch (RuntimeException ignored) {
                databaseConnected = false;
            }
            try {
                cleanJobsCount = systemMapper.countCleanJobs();
            } catch (RuntimeException ignored) {
                cleanJobsCount = null;
            }
            try {
                Long summaryCount = systemMapper.countAnalysisRunSummary();
                analysisRunSummaryAvailable = summaryCount != null && summaryCount > 0;
            } catch (RuntimeException ignored) {
                analysisRunSummaryAvailable = false;
            }
            try {
                Map<String, Object> latest = systemMapper.latestPipelineRun();
                latestPipelineStatus = latest == null ? null : stringValue(latest.get("status"));
            } catch (RuntimeException ignored) {
                latestPipelineStatus = null;
            }
        } else {
            latestPipelineStatus = stringValue(mockDataStore.latestPipeline().get("status"));
        }

        return new SystemHealthResponse(
                databaseConnected,
                appProperties.getMock().isEnabled(),
                appProperties.getMock().isOnDatabaseError(),
                cleanJobsCount,
                analysisRunSummaryAvailable,
                latestPipelineStatus,
                backendStartedAt,
                LocalDateTime.now()
        );
    }

    public List<Map<String, Object>> savedViews(Long userId) {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.savedViews(userId);
        }
        return readList(() -> savedViewMapper.listByUser(userId), () -> mockDataStore.savedViews(userId));
    }

    public Map<String, Object> saveView(Long userId, SavedViewRequest request) {
        SavedViewRecord record = new SavedViewRecord();
        record.setUserId(userId);
        record.setViewName(request.viewName());
        record.setPageKey(request.pageKey());
        record.setFiltersJson(toJson(request.filters()));
        record.setChartConfigJson(toJson(request.chartConfig()));
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.saveView(userId, record);
        }
        savedViewMapper.insert(record);
        List<Map<String, Object>> views = savedViewMapper.listByUser(userId);
        return views.stream()
                .filter(row -> record.getViewId().equals(row.get("viewId")))
                .findFirst()
                .orElse(Map.of("viewId", record.getViewId()));
    }

    private List<Map<String, Object>> withRoles(List<Map<String, Object>> rows) {
        for (Map<String, Object> row : rows) {
            Object rolesCsv = row.remove("rolesCsv");
            if (rolesCsv != null && !rolesCsv.toString().isBlank()) {
                row.put("roles", Arrays.stream(rolesCsv.toString().split(","))
                        .map(String::trim)
                        .filter(role -> !role.isBlank())
                        .toList());
            } else {
                row.put("roles", List.of());
            }
        }
        return rows;
    }

    private String toJson(Object value) {
        if (value == null) {
            return "{}";
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JsonProcessingException ex) {
            return "{}";
        }
    }

    private Map<String, Object> userSummary(Long userId) {
        Map<String, Object> row = systemMapper.findUserSummaryById(userId);
        if (row == null || row.isEmpty()) {
            throw new BusinessException(404, "user not found", HttpStatus.NOT_FOUND);
        }
        return withRoles(new ArrayList<>(List.of(row))).get(0);
    }

    private void ensureRolesExist(List<String> roles) {
        if (systemMapper.countRolesByCodes(roles) != roles.size()) {
            throw new BusinessException(400, "role not found", HttpStatus.BAD_REQUEST);
        }
    }

    private String normalizeUsername(String username) {
        String value = username == null ? "" : username.trim();
        if (!value.matches("[A-Za-z0-9_.-]{3,64}")) {
            throw new BusinessException(400, "invalid username", HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    private String normalizeStatus(String status) {
        String value = status == null ? "" : status.trim().toLowerCase();
        if (!Set.of("active", "disabled").contains(value)) {
            throw new BusinessException(400, "invalid user status", HttpStatus.BAD_REQUEST);
        }
        return value;
    }

    private List<String> normalizeRoles(List<String> roles) {
        List<String> source = roles == null || roles.isEmpty() ? List.of("viewer") : roles;
        LinkedHashSet<String> normalized = new LinkedHashSet<>();
        for (String role : source) {
            String value = role == null ? "" : role.trim();
            if (!value.matches("[A-Za-z0-9_.-]{2,64}")) {
                throw new BusinessException(400, "invalid role", HttpStatus.BAD_REQUEST);
            }
            normalized.add(value);
        }
        return List.copyOf(normalized);
    }

    private String displayName(String displayName, String username) {
        return displayName == null || displayName.isBlank() ? username : displayName.trim();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private PipelineLatestResponse pipelineResponse(Map<String, Object> latest, List<Map<String, Object>> recentRows) {
        List<PipelineStageStatus> stages = buildPipelineStages(recentRows == null ? List.of() : recentRows);
        int observedStageCount = (int) stages.stream().filter(PipelineStageStatus::observed).count();
        String cleanPath = firstStageOutput(stages, "clean_jsonl", DEFAULT_CLEAN_PATH);
        String hdfsPath = firstStageOutput(stages, "hdfs", firstStageOutput(stages, "flume", DEFAULT_HDFS_PATH));
        String sparkOutputPath = firstStageOutput(stages, "spark", DEFAULT_SPARK_OUTPUT_PATH);
        String dataxTarget = firstStageOutput(stages, "datax", stringValue(latest.get("outputPath")));
        Object syncedAt = latest.get("finishedAt") != null ? latest.get("finishedAt") : latest.get("createdAt");
        return new PipelineLatestResponse(
                latest.get("runId"),
                stringValue(latest.get("pipelineName")),
                stringValue(latest.get("stageName")),
                latest.isEmpty() ? "missing" : stringValue(latest.get("status")),
                stringValue(latest.get("inputPath")),
                stringValue(latest.get("outputPath")),
                toLongOrNull(latest.get("rowCount")),
                stringValue(latest.get("message")),
                latest.get("startedAt"),
                latest.get("finishedAt"),
                latest.get("createdAt"),
                stages,
                cleanPath,
                hdfsPath,
                sparkOutputPath,
                dataxTarget == null || dataxTarget.isBlank() ? DEFAULT_DATAX_TARGET : dataxTarget,
                syncedAt,
                observedStageCount,
                PIPELINE_STAGE_ORDER.size(),
                pipelineWarnings(stages)
        );
    }

    private List<PipelineStageStatus> buildPipelineStages(List<Map<String, Object>> recentRows) {
        List<PipelineStageStatus> stages = new ArrayList<>();
        for (String stageName : PIPELINE_STAGE_ORDER) {
            Map<String, Object> row = findStageRow(stageName, recentRows);
            if (row == null) {
                stages.add(new PipelineStageStatus(stageName, "missing", null, null, null, null, null,
                        "data_pipeline_run_log has no record for this stage.",
                        stageKey(stageName), stageLabel(stageName), false, false));
            } else {
                String message = stringValue(row.get("message"));
                boolean inferred = "mariadb".equals(stageName) && !matchesStage(stageName, row, false);
                if (inferred) {
                    message = message == null || message.isBlank()
                            ? "Inferred from DataX outputPath pointing to MariaDB/MySQL."
                            : "Inferred from DataX outputPath pointing to MariaDB/MySQL. " + message;
                }
                stages.add(new PipelineStageStatus(
                        stageName,
                        stringValue(row.get("status")),
                        stringValue(row.get("inputPath")),
                        stringValue(row.get("outputPath")),
                        toLongOrNull(row.get("rowCount")),
                        row.get("startedAt"),
                        row.get("finishedAt"),
                        message,
                        stageKey(stageName),
                        stageLabel(stageName),
                        !inferred,
                        inferred
                ));
            }
        }
        return stages;
    }

    private String stageKey(String stageName) {
        return "clean_jsonl".equals(stageName) ? "clean" : stageName;
    }

    private String stageLabel(String stageName) {
        return switch (stageName) {
            case "clean_jsonl" -> "Clean JSONL";
            case "flume" -> "Flume Spooldir";
            case "hdfs" -> "HDFS";
            case "spark" -> "Spark Analysis";
            case "datax" -> "DataX Sync";
            case "mariadb" -> "MariaDB";
            default -> stageName;
        };
    }

    private String firstStageOutput(List<PipelineStageStatus> stages, String stageName, String fallback) {
        return stages.stream()
                .filter(stage -> stageName.equals(stage.stageName()))
                .map(PipelineStageStatus::outputPath)
                .filter(value -> value != null && !value.isBlank())
                .findFirst()
                .orElse(fallback);
    }

    private List<String> pipelineWarnings(List<PipelineStageStatus> stages) {
        List<String> warnings = new ArrayList<>();
        List<String> missingStages = stages.stream()
                .filter(stage -> "missing".equalsIgnoreCase(stage.status()))
                .map(PipelineStageStatus::name)
                .toList();
        if (!missingStages.isEmpty()) {
            warnings.add("缺少阶段运行日志：" + String.join("、", missingStages));
        }
        List<String> inferredStages = stages.stream()
                .filter(PipelineStageStatus::inferred)
                .map(PipelineStageStatus::name)
                .toList();
        if (!inferredStages.isEmpty()) {
            warnings.add("以下阶段由相邻日志推断：" + String.join("、", inferredStages));
        }
        return warnings;
    }

    private Map<String, Object> findStageRow(String stageName, List<Map<String, Object>> recentRows) {
        for (Map<String, Object> row : recentRows) {
            if (matchesStage(stageName, row, false)) {
                return row;
            }
        }
        if ("mariadb".equals(stageName)) {
            for (Map<String, Object> row : recentRows) {
                if (matchesStage(stageName, row, true)) {
                    return row;
                }
            }
        }
        return null;
    }

    private boolean matchesStage(String expectedStage, Map<String, Object> row, boolean allowInference) {
        Object stageName = row.get("stageName");
        String text = String.join(" ",
                safeString(stageName),
                safeString(row.get("message")),
                safeString(row.get("inputPath")),
                safeString(row.get("outputPath"))).toLowerCase(Locale.ROOT);
        return switch (expectedStage) {
            case "clean_jsonl" -> containsToken(stageName, "clean_jsonl", "clean-jsonl")
                    || (containsToken(stageName, "clean") && containsToken(stageName, "jsonl"));
            case "flume" -> containsToken(stageName, "flume");
            case "hdfs" -> containsToken(stageName, "hdfs");
            case "spark" -> containsToken(stageName, "spark");
            case "datax" -> containsToken(stageName, "datax");
            case "mariadb" -> containsToken(stageName, "mariadb", "mysql")
                    || (allowInference && containsToken(row.get("stageName"), "datax")
                    && containsToken(row.get("outputPath"), "mariadb", "mysql"));
            default -> false;
        };
    }

    private boolean containsToken(Object value, String... tokens) {
        if (value == null) {
            return false;
        }
        String text = value.toString().toLowerCase(Locale.ROOT);
        for (String token : tokens) {
            if (text.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private LocalDateTime parseDateTime(String value, String fieldName) {
        String normalized = blankToNull(value);
        if (normalized == null) {
            return null;
        }
        for (DateTimeFormatter formatter : DATE_TIME_FORMATTERS) {
            try {
                return LocalDateTime.parse(normalized, formatter);
            } catch (DateTimeParseException ignored) {
            }
        }
        throw new BusinessException(400, "invalid " + fieldName + ", expected yyyy-MM-ddTHH:mm:ss",
                HttpStatus.BAD_REQUEST);
    }

    private void validateTimeRange(LocalDateTime startTime, LocalDateTime endTime) {
        if (startTime != null && endTime != null && startTime.isAfter(endTime)) {
            throw new BusinessException(400, "startTime must be before endTime", HttpStatus.BAD_REQUEST);
        }
    }

    private Integer normalizeResponseStatus(Integer responseStatus) {
        if (responseStatus == null) {
            return null;
        }
        if (responseStatus < 100 || responseStatus > 599) {
            throw new BusinessException(400, "invalid responseStatus", HttpStatus.BAD_REQUEST);
        }
        return responseStatus;
    }

    private Integer normalizeResponseStatusClass(Integer responseStatusClass) {
        if (responseStatusClass == null) {
            return null;
        }
        if (responseStatusClass < 1 || responseStatusClass > 5) {
            throw new BusinessException(400, "invalid responseStatusClass", HttpStatus.BAD_REQUEST);
        }
        return responseStatusClass;
    }

    private List<Map<String, Object>> filterLoginRows(List<Map<String, Object>> rows, String username,
                                                      Boolean success, LocalDateTime startTime,
                                                      LocalDateTime endTime) {
        return rows.stream()
                .filter(row -> matchesContains(row.get("username"), username))
                .filter(row -> success == null || success.equals(toBoolean(row.get("success"))))
                .filter(row -> matchesTime(row.get("createdAt"), startTime, endTime))
                .toList();
    }

    private List<Map<String, Object>> filterOperationRows(List<Map<String, Object>> rows, String username,
                                                          String moduleName, Integer responseStatus,
                                                          Integer responseStatusMin, Integer responseStatusMax,
                                                          String requestPath, LocalDateTime startTime,
                                                          LocalDateTime endTime) {
        return rows.stream()
                .filter(row -> matchesContains(row.get("username"), username))
                .filter(row -> moduleName == null || moduleName.equals(row.get("moduleName")))
                .filter(row -> responseStatus == null || responseStatus.equals(toInteger(row.get("responseStatus"))))
                .filter(row -> responseStatusMin == null || compareInteger(row.get("responseStatus"), responseStatusMin) >= 0)
                .filter(row -> responseStatusMax == null || compareInteger(row.get("responseStatus"), responseStatusMax) <= 0)
                .filter(row -> matchesContains(row.get("requestPath"), requestPath))
                .filter(row -> matchesTime(row.get("createdAt"), startTime, endTime))
                .toList();
    }

    private boolean matchesContains(Object value, String filter) {
        if (filter == null) {
            return true;
        }
        return value != null && value.toString().contains(filter);
    }

    private boolean matchesTime(Object value, LocalDateTime startTime, LocalDateTime endTime) {
        if (startTime == null && endTime == null) {
            return true;
        }
        if (!(value instanceof LocalDateTime createdAt)) {
            return false;
        }
        return (startTime == null || !createdAt.isBefore(startTime))
                && (endTime == null || !createdAt.isAfter(endTime));
    }

    private <T> List<T> pageRows(List<T> rows, int limit, int offset) {
        return rows.stream().skip(offset).limit(limit).toList();
    }

    private String stringValue(Object value) {
        return value == null ? null : value.toString();
    }

    private String safeString(Object value) {
        return value == null ? "" : value.toString();
    }

    private Long toLongOrNull(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private Integer toInteger(Object value) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null || value.toString().isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(value.toString());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private int compareInteger(Object value, Integer baseline) {
        Integer left = toInteger(value);
        if (left == null) {
            return -1;
        }
        return Integer.compare(left, baseline);
    }

    private Boolean toBoolean(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        if (value == null) {
            return null;
        }
        return Boolean.parseBoolean(value.toString());
    }

    private List<Map<String, Object>> readList(DbList db, MockList mock) {
        try {
            List<Map<String, Object>> rows = db.get();
            if (rows != null && !rows.isEmpty()) {
                return rows;
            }
        } catch (RuntimeException ex) {
            throw ex;
        }
        if (mockDataStore.mockEnabled()) {
            return mock.get();
        }
        return List.of();
    }

    private int normalizePage(int page) {
        return Math.max(page, 1);
    }

    private int normalizePageSize(int pageSize) {
        if (pageSize <= 0) {
            return 20;
        }
        return Math.min(pageSize, 100);
    }

    @FunctionalInterface
    private interface DbList {
        List<Map<String, Object>> get();
    }

    @FunctionalInterface
    private interface MockList {
        List<Map<String, Object>> get();
    }
}
