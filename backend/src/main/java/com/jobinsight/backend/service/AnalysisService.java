package com.jobinsight.backend.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobinsight.backend.common.BusinessException;
import com.jobinsight.backend.dto.CompareRequest;
import com.jobinsight.backend.mapper.AnalysisMapper;
import com.jobinsight.backend.mock.MockDataStore;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class AnalysisService {
    private final AnalysisMapper analysisMapper;
    private final MockDataStore mockDataStore;
    private final ObjectMapper objectMapper;

    public AnalysisService(AnalysisMapper analysisMapper, MockDataStore mockDataStore, ObjectMapper objectMapper) {
        this.analysisMapper = analysisMapper;
        this.mockDataStore = mockDataStore;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> overview() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.overview();
        }
        return readOne(analysisMapper::latestOverview, mockDataStore::overview);
    }

    public Map<String, Object> dataQualitySummary() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.dataQualitySummary();
        }
        boolean databaseError = false;
        try {
            List<Map<String, Object>> rows = analysisMapper.listDataQualityMetrics();
            if (rows != null && !rows.isEmpty()) {
                return dataQualityFromRows(rows);
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            databaseError = true;
        }
        return canUseMockFallback(databaseError) ? mockDataStore.dataQualitySummary() : Map.of();
    }

    public List<Map<String, Object>> categories() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.categories();
        }
        return readList(analysisMapper::listCategories, mockDataStore::categories);
    }

    public List<Map<String, Object>> cities(int limit) {
        int normalized = normalizeLimit(limit);
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.cities(normalized);
        }
        return readList(() -> analysisMapper.listCities(normalized), () -> mockDataStore.cities(normalized));
    }

    public List<Map<String, Object>> skills(int limit) {
        int normalized = normalizeLimit(limit);
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.skills(normalized);
        }
        return readList(() -> analysisMapper.listSkills(normalized), () -> mockDataStore.skills(normalized));
    }

    public List<Map<String, Object>> education() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.education();
        }
        return readList(analysisMapper::listEducation, mockDataStore::education);
    }

    public List<Map<String, Object>> experience() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.experience();
        }
        return readList(analysisMapper::listExperience, mockDataStore::experience);
    }

    public List<Map<String, Object>> sources() {
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.sources();
        }
        return readList(analysisMapper::listSources, mockDataStore::sources);
    }

    public Map<String, Object> jobDetails(int page, int pageSize, String keyword,
                                          String province, String city, String jobCategory,
                                          String educationLevel, String experienceBucket,
                                          Integer experienceMin, Integer experienceMax,
                                          Integer salaryMin, Integer salaryMax,
                                          Boolean aiRelated, Boolean llmRelated,
                                          Boolean freshGraduateFriendly) {
        int normalizedPage = Math.max(page, 1);
        int normalizedSize = normalizePageSize(pageSize);
        int offset = (normalizedPage - 1) * normalizedSize;
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.jobDetails(normalizedPage, normalizedSize);
        }
        try {
            List<Map<String, Object>> rows = analysisMapper.listJobDetails(blankToNull(keyword), blankToNull(province),
                    blankToNull(city), blankToNull(jobCategory), blankToNull(educationLevel),
                    blankToNull(experienceBucket), nonNegative(experienceMin), nonNegative(experienceMax),
                    nonNegative(salaryMin), nonNegative(salaryMax), aiRelated, llmRelated,
                    freshGraduateFriendly, normalizedSize, offset);
            long total = analysisMapper.countJobDetails(blankToNull(keyword), blankToNull(province),
                    blankToNull(city), blankToNull(jobCategory), blankToNull(educationLevel),
                    blankToNull(experienceBucket), nonNegative(experienceMin), nonNegative(experienceMax),
                    nonNegative(salaryMin), nonNegative(salaryMax), aiRelated, llmRelated,
                    freshGraduateFriendly);
            return page(normalizedPage, normalizedSize, total, normalizeJobDetails(rows));
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            return mockDataStore.jobDetails(normalizedPage, normalizedSize);
        }
    }

    public List<Map<String, Object>> topSalaryJobs(String city, String keyword, int limit) {
        int normalizedLimit = normalizeLimit(limit);
        if (mockDataStore.mockEnabled()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) mockDataStore
                    .jobDetails(1, 100)
                    .getOrDefault("records", List.of());
            return rows.stream()
                    .filter(row -> city == null || city.isBlank() || city.equals(String.valueOf(row.get("city"))))
                    .filter(row -> keyword == null || keyword.isBlank()
                            || containsIgnoreCase(row.get("jobTitle"), keyword)
                            || containsIgnoreCase(row.get("companyName"), keyword)
                            || containsIgnoreCase(row.get("skills"), keyword))
                    .sorted((left, right) -> Long.compare(salaryRank(right), salaryRank(left)))
                    .limit(normalizedLimit)
                    .toList();
        }
        try {
            return normalizeJobDetails(analysisMapper.listTopSalaryJobs(blankToNull(city), blankToNull(keyword), normalizedLimit));
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) mockDataStore
                    .jobDetails(1, 100)
                    .getOrDefault("records", List.of());
            return rows.stream()
                    .filter(row -> city == null || city.isBlank() || city.equals(String.valueOf(row.get("city"))))
                    .sorted((left, right) -> Long.compare(salaryRank(right), salaryRank(left)))
                    .limit(normalizedLimit)
                    .toList();
        }
    }

    public List<Map<String, Object>> topJobTitlesByCity(String city, int limit) {
        int normalizedLimit = normalizeLimit(limit);
        if (mockDataStore.mockEnabled()) {
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) mockDataStore
                    .jobDetails(1, 100)
                    .getOrDefault("records", List.of());
            return aggregateJobTitles(rows, city, normalizedLimit);
        }
        try {
            return analysisMapper.listTopJobTitlesByCity(blankToNull(city), normalizedLimit);
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            @SuppressWarnings("unchecked")
            List<Map<String, Object>> rows = (List<Map<String, Object>>) mockDataStore
                    .jobDetails(1, 100)
                    .getOrDefault("records", List.of());
            return aggregateJobTitles(rows, city, normalizedLimit);
        }
    }

    public List<Map<String, Object>> salaryDistribution() {
        if (mockDataStore.mockEnabled()) {
            return normalizeSalaryDistribution(mockDataStore.salaryDistribution());
        }
        return normalizeSalaryDistribution(readList(analysisMapper::listSalaryDistribution, mockDataStore::salaryDistribution));
    }

    public List<Map<String, Object>> skillCooccurrence(int limit) {
        int normalized = normalizeLimit(limit);
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.skillCooccurrence(normalized);
        }
        return readList(() -> analysisMapper.listSkillCooccurrence(normalized),
                () -> mockDataStore.skillCooccurrence(normalized));
    }

    public List<Map<String, Object>> compare(CompareRequest request) {
        String dimension = request.dimension().trim();
        List<String> items = normalizeItems(request.items());
        if (mockDataStore.mockEnabled()) {
            return mockDataStore.compare(dimension, items);
        }
        try {
            List<Map<String, Object>> rows = switch (dimension) {
                case "city" -> analysisMapper.compareCities(items);
                case "jobCategory" -> analysisMapper.compareCategories(items);
                case "educationLevel" -> analysisMapper.compareEducation(items);
                case "experienceBucket" -> analysisMapper.compareExperience(items);
                default -> throw new BusinessException(400, "invalid compare dimension", HttpStatus.BAD_REQUEST);
            };
            return normalizeCompareRows(rows);
        } catch (BusinessException ex) {
            throw ex;
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            return mockDataStore.compare(dimension, items);
        }
    }

    private Map<String, Object> readOne(DbOne db, MockOne mock) {
        boolean databaseError = false;
        try {
            Map<String, Object> row = db.get();
            if (row != null && !row.isEmpty()) {
                return row;
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            databaseError = true;
        }
        if (canUseMockFallback(databaseError)) {
            return mock.get();
        }
        return Map.of();
    }

    private List<Map<String, Object>> readList(DbList db, MockList mock) {
        boolean databaseError = false;
        try {
            List<Map<String, Object>> rows = db.get();
            if (rows != null && !rows.isEmpty()) {
                return rows;
            }
        } catch (RuntimeException ex) {
            if (!mockDataStore.fallbackEnabled()) {
                throw ex;
            }
            databaseError = true;
        }
        if (canUseMockFallback(databaseError)) {
            return mock.get();
        }
        return List.of();
    }

    private boolean canUseMockFallback(boolean databaseError) {
        return mockDataStore.mockEnabled() || (databaseError && mockDataStore.fallbackEnabled());
    }

    private int normalizeLimit(int limit) {
        if (limit <= 0) {
            return 20;
        }
        return Math.min(limit, 100);
    }

    private int normalizePageSize(int pageSize) {
        if (pageSize <= 0) {
            return 20;
        }
        return Math.min(pageSize, 100);
    }

    private Map<String, Object> dataQualityFromRows(List<Map<String, Object>> rows) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("totalRows", 0L);
        result.put("distinctJobIds", 0L);
        result.put("duplicateCount", 0L);
        result.put("salaryParseSuccessRate", 0.0);
        result.put("cityMissingCount", 0L);
        result.put("educationMissingCount", 0L);
        result.put("experienceMissingCount", 0L);
        result.put("skillsEmptyCount", 0L);
        result.put("aiRelatedCount", 0L);
        result.put("llmRelatedCount", 0L);
        result.put("qualityScore", null);
        Object latestSyncedAt = null;
        for (Map<String, Object> row : rows) {
            String metricName = normalizeMetricName(String.valueOf(row.get("metricName")));
            Object metricValue = row.get("metricValue");
            latestSyncedAt = row.get("syncedAt") == null ? latestSyncedAt : row.get("syncedAt");
            switch (metricName) {
                case "totalrows" -> result.put("totalRows", toLong(metricValue));
                case "distinctjobids" -> result.put("distinctJobIds", toLong(metricValue));
                case "duplicatecount" -> result.put("duplicateCount", toLong(metricValue));
                case "salaryparsesuccessrate" -> result.put("salaryParseSuccessRate", toDouble(metricValue));
                case "citymissingcount" -> result.put("cityMissingCount", toLong(metricValue));
                case "educationmissingcount" -> result.put("educationMissingCount", toLong(metricValue));
                case "experiencemissingcount" -> result.put("experienceMissingCount", toLong(metricValue));
                case "skillsemptycount" -> result.put("skillsEmptyCount", toLong(metricValue));
                case "airelatedcount" -> result.put("aiRelatedCount", toLong(metricValue));
                case "llmrelatedcount" -> result.put("llmRelatedCount", toLong(metricValue));
                case "qualityscore" -> result.put("qualityScore", toDouble(metricValue));
                default -> {
                }
            }
        }
        if (result.get("qualityScore") == null) {
            result.put("qualityScore", calculateQualityScore(result));
        }
        result.put("syncedAt", latestSyncedAt);
        return result;
    }

    private String normalizeMetricName(String value) {
        return value == null ? "" : value.replace("_", "").replace("-", "").trim().toLowerCase(Locale.ROOT);
    }

    private double calculateQualityScore(Map<String, Object> row) {
        long totalRows = Math.max(toLong(row.get("totalRows")), 1L);
        double salaryRate = Math.max(0.0, Math.min(toDouble(row.get("salaryParseSuccessRate")), 1.0));
        long missing = toLong(row.get("cityMissingCount"))
                + toLong(row.get("educationMissingCount"))
                + toLong(row.get("experienceMissingCount"))
                + toLong(row.get("skillsEmptyCount"));
        double completeness = Math.max(0.0, 1.0 - (missing / (totalRows * 4.0)));
        return BigDecimal.valueOf((salaryRate * 0.45 + completeness * 0.55) * 100)
                .setScale(2, java.math.RoundingMode.HALF_UP)
                .doubleValue();
    }

    private List<Map<String, Object>> normalizeJobDetails(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> normalized = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            copy.put("skills", parseSkills(row.get("skills")));
            copy.put("isAiRelated", toBoolean(row.get("isAiRelated")));
            copy.put("isLlmRelated", toBoolean(row.get("isLlmRelated")));
            copy.put("isFreshGraduateFriendly", toBoolean(row.get("isFreshGraduateFriendly")));
            normalized.add(copy);
        }
        return normalized;
    }

    private List<String> parseSkills(Object value) {
        if (value == null || value.toString().isBlank()) {
            return List.of();
        }
        String text = value.toString().trim();
        if (text.startsWith("[") && text.endsWith("]")) {
            try {
                return objectMapper.readValue(text, new TypeReference<List<String>>() {
                        }).stream()
                        .filter(Objects::nonNull)
                        .map(String::trim)
                        .filter(skill -> !skill.isBlank())
                        .toList();
            } catch (Exception ignored) {
                // Fall back to delimiter parsing below.
            }
        }
        return List.of(text.split("[;；,，/、|]")).stream()
                .map(String::trim)
                .filter(skill -> !skill.isBlank())
                .toList();
    }

    private boolean containsIgnoreCase(Object value, String keyword) {
        return value != null && value.toString().toLowerCase(Locale.ROOT).contains(keyword.toLowerCase(Locale.ROOT));
    }

    private List<Map<String, Object>> aggregateJobTitles(List<Map<String, Object>> rows, String city, int limit) {
        Map<String, Map<String, Object>> grouped = new LinkedHashMap<>();
        for (Map<String, Object> row : rows) {
            if (city != null && !city.isBlank() && !city.equals(String.valueOf(row.get("city")))) {
                continue;
            }
            String searchable = String.join(" ",
                    String.valueOf(row.getOrDefault("jobTitle", "")),
                    String.valueOf(row.getOrDefault("companyName", "")),
                    String.valueOf(row.getOrDefault("skills", "")));
            for (Map<String, String> role : jobRoleKeywords()) {
                String roleName = role.get("roleName");
                if (roleName == null || !searchable.contains(roleName)) {
                    continue;
                }
                String key = String.valueOf(row.get("city")) + "\n" + roleName;
                Map<String, Object> target = grouped.computeIfAbsent(key, ignored -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("city", row.get("city"));
                    item.put("jobTitle", roleName);
                    item.put("jobCategory", role.get("jobCategory"));
                    item.put("jobCount", 0L);
                    item.put("salaryRecordCount", 0L);
                    item.put("salaryAvgMean", 0L);
                    item.put("salaryMax", 0L);
                    item.put("aiRelatedCount", 0L);
                    item.put("llmRelatedCount", 0L);
                    item.put("freshGraduateFriendlyCount", 0L);
                    item.put("sampleCompanies", "");
                    return item;
                });
                long count = toLong(target.get("jobCount")) + 1L;
                long salaryRecords = toLong(target.get("salaryRecordCount"));
                long salaryAvgTotal = toLong(target.get("salaryAvgMean")) * salaryRecords;
                long salaryAvg = toLong(row.get("salaryAvg"));
                if (salaryAvg > 0) {
                    salaryRecords += 1L;
                    salaryAvgTotal += salaryAvg;
                    target.put("salaryAvgMean", salaryAvgTotal / salaryRecords);
                    target.put("salaryRecordCount", salaryRecords);
                }
                target.put("jobCount", count);
                target.put("salaryMax", Math.max(toLong(target.get("salaryMax")), toLong(row.get("salaryMax"))));
                target.put("aiRelatedCount", toLong(target.get("aiRelatedCount")) + (toBoolean(row.get("isAiRelated")) ? 1L : 0L));
                target.put("llmRelatedCount", toLong(target.get("llmRelatedCount")) + (toBoolean(row.get("isLlmRelated")) ? 1L : 0L));
                target.put("freshGraduateFriendlyCount", toLong(target.get("freshGraduateFriendlyCount"))
                        + (toBoolean(row.get("isFreshGraduateFriendly")) ? 1L : 0L));
                String companies = String.valueOf(target.getOrDefault("sampleCompanies", ""));
                String company = String.valueOf(row.getOrDefault("companyName", ""));
                if (!company.isBlank() && !companies.contains(company)) {
                    target.put("sampleCompanies", companies.isBlank() ? company : companies + "、" + company);
                }
            }
        }
        return grouped.values().stream()
                .sorted((left, right) -> {
                    int byCount = Long.compare(toLong(right.get("jobCount")), toLong(left.get("jobCount")));
                    if (byCount != 0) {
                        return byCount;
                    }
                    int bySalary = Long.compare(toLong(right.get("salaryAvgMean")), toLong(left.get("salaryAvgMean")));
                    if (bySalary != 0) {
                        return bySalary;
                    }
                    return String.valueOf(left.get("jobTitle")).compareTo(String.valueOf(right.get("jobTitle")));
                })
                .limit(limit)
                .toList();
    }

    private List<Map<String, String>> jobRoleKeywords() {
        return List.of(
                Map.of("roleName", "产品经理", "jobCategory", "product"),
                Map.of("roleName", "电气工程师", "jobCategory", "engineering"),
                Map.of("roleName", "算法工程师", "jobCategory", "ai_algorithm"),
                Map.of("roleName", "前端开发工程师", "jobCategory", "frontend"),
                Map.of("roleName", "软件工程师", "jobCategory", "software_dev"),
                Map.of("roleName", "Java开发工程师", "jobCategory", "software_dev"),
                Map.of("roleName", "Python开发工程师", "jobCategory", "software_dev"),
                Map.of("roleName", "测试工程师", "jobCategory", "software_test"),
                Map.of("roleName", "数据分析师", "jobCategory", "data"),
                Map.of("roleName", "数据开发工程师", "jobCategory", "data"),
                Map.of("roleName", "机器学习工程师", "jobCategory", "ai_algorithm"),
                Map.of("roleName", "运维工程师", "jobCategory", "ops"),
                Map.of("roleName", "嵌入式工程师", "jobCategory", "embedded"),
                Map.of("roleName", "项目经理", "jobCategory", "project")
        );
    }

    private long salaryRank(Map<String, Object> row) {
        long salaryMax = toLong(row.get("salaryMax"));
        long salaryAvg = toLong(row.get("salaryAvg"));
        long salaryMin = toLong(row.get("salaryMin"));
        return Math.max(salaryMax, Math.max(salaryAvg, salaryMin));
    }

    private Map<String, Object> page(int page, int pageSize, long total, List<Map<String, Object>> records) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("page", page);
        row.put("pageSize", pageSize);
        row.put("total", total);
        row.put("records", records);
        return row;
    }

    private List<String> normalizeItems(List<String> items) {
        List<String> normalized = items == null ? List.of() : items.stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(item -> !item.isBlank())
                .distinct()
                .limit(6)
                .toList();
        if (normalized.isEmpty()) {
            throw new BusinessException(400, "compare items required", HttpStatus.BAD_REQUEST);
        }
        return normalized;
    }

    private List<Map<String, Object>> normalizeCompareRows(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream().map(row -> {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            copy.putIfAbsent("topSkills", List.of());
            return copy;
        }).toList();
    }

    private List<Map<String, Object>> normalizeSalaryDistribution(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        return rows.stream().map(row -> {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            int order = ((Number) copy.getOrDefault("bucketOrder", 0)).intValue();
            if (order <= 0) {
                copy.put("bucketOrder", salaryBucketOrder(String.valueOf(copy.get("salaryBucket"))));
            }
            copy.putIfAbsent("freshGraduateFriendlyCount", 0L);
            return copy;
        }).sorted((left, right) -> Integer.compare(
                ((Number) left.getOrDefault("bucketOrder", 0)).intValue(),
                ((Number) right.getOrDefault("bucketOrder", 0)).intValue()))
                .toList();
    }

    private int salaryBucketOrder(String bucket) {
        if (bucket == null) {
            return 99;
        }
        String normalized = bucket.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "0-10k", "0_10k" -> 1;
            case "10-20k", "10_20k" -> 2;
            case "20-30k", "20_30k" -> 3;
            case "30-50k", "30_50k" -> 4;
            case "50k+", "50k_plus" -> 5;
            case "unknown", "未知" -> 99;
            default -> 50;
        };
    }

    private Integer nonNegative(Integer value) {
        return value == null ? null : Math.max(value, 0);
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private long toLong(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value == null || value.toString().isBlank()) {
            return 0L;
        }
        try {
            return new BigDecimal(value.toString()).longValue();
        } catch (NumberFormatException ex) {
            return 0L;
        }
    }

    private double toDouble(Object value) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null || value.toString().isBlank()) {
            return 0.0;
        }
        try {
            return Double.parseDouble(value.toString());
        } catch (NumberFormatException ex) {
            return 0.0;
        }
    }

    private boolean toBoolean(Object value) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value instanceof Number number) {
            return number.intValue() != 0;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    @FunctionalInterface
    private interface DbOne {
        Map<String, Object> get();
    }

    @FunctionalInterface
    private interface MockOne {
        Map<String, Object> get();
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
