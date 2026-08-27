package com.jobinsight.backend.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

public interface AnalysisMapper {
    @Select("""
            SELECT total_rows AS totalRows,
                   distinct_job_ids AS distinctJobIds,
                   salary_record_count AS salaryRecordCount,
                   ai_related_count AS aiRelatedCount,
                   llm_related_count AS llmRelatedCount,
                   fresh_graduate_friendly_count AS freshGraduateFriendlyCount,
                   column_count AS columnCount,
                   input_path AS inputPath,
                   output_path AS outputPath,
                   synced_at AS syncedAt
            FROM analysis_run_summary
            ORDER BY synced_at DESC
            LIMIT 1
            """)
    Map<String, Object> latestOverview();

    @Select("""
            SELECT job_category AS jobCategory,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   salary_avg_min AS salaryAvgMin,
                   salary_avg_max AS salaryAvgMax,
                   ai_related_count AS aiRelatedCount,
                   llm_related_count AS llmRelatedCount,
                   fresh_graduate_friendly_count AS freshGraduateFriendlyCount,
                   synced_at AS syncedAt
            FROM analysis_job_category_summary
            ORDER BY job_count DESC, job_category ASC
            """)
    List<Map<String, Object>> listCategories();

    @Select("""
            SELECT province,
                   city,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   salary_avg_min AS salaryAvgMin,
                   salary_avg_max AS salaryAvgMax,
                   synced_at AS syncedAt
            FROM analysis_city_salary_summary
            ORDER BY job_count DESC, salary_avg_mean DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listCities(@Param("limit") int limit);

    @Select("""
            SELECT skill,
                   skill_count AS skillCount,
                   synced_at AS syncedAt
            FROM analysis_skill_frequency
            ORDER BY skill_count DESC, skill ASC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listSkills(@Param("limit") int limit);

    @Select("""
            SELECT education_level AS educationLevel,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   salary_avg_min AS salaryAvgMin,
                   salary_avg_max AS salaryAvgMax,
                   synced_at AS syncedAt
            FROM analysis_education_summary
            ORDER BY job_count DESC, education_level ASC
            """)
    List<Map<String, Object>> listEducation();

    @Select("""
            SELECT experience_bucket AS experienceBucket,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   salary_avg_min AS salaryAvgMin,
                   salary_avg_max AS salaryAvgMax,
                   synced_at AS syncedAt
            FROM analysis_experience_summary
            ORDER BY job_count DESC, experience_bucket ASC
            """)
    List<Map<String, Object>> listExperience();

    @Select("""
            SELECT source,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   salary_avg_min AS salaryAvgMin,
                   salary_avg_max AS salaryAvgMax,
                   synced_at AS syncedAt
            FROM analysis_source_summary
            ORDER BY job_count DESC, source ASC
            """)
    List<Map<String, Object>> listSources();

    @Select("""
            SELECT metric_name AS metricName,
                   metric_value AS metricValue,
                   metric_text AS metricText,
                   synced_at AS syncedAt
            FROM analysis_data_quality_summary
            """)
    List<Map<String, Object>> listDataQualityMetrics();

    @Select("""
            <script>
            SELECT job_id AS jobId,
                   source,
                   source_job_id AS sourceJobId,
                   job_url AS jobUrl,
                   job_title AS jobTitle,
                   job_category AS jobCategory,
                   company_name AS companyName,
                   province,
                   city,
                   district,
                   salary_text AS salaryText,
                   salary_min AS salaryMin,
                   salary_max AS salaryMax,
                   salary_avg AS salaryAvg,
                   experience_text AS experienceText,
                   experience_min AS experienceMin,
                   experience_max AS experienceMax,
                   education_level AS educationLevel,
                   company_size AS companySize,
                   industry,
                   skills,
                   description_cleaned AS descriptionCleaned,
                   responsibility_text AS responsibilityText,
                   requirement_text AS requirementText,
                   is_ai_related AS isAiRelated,
                   is_llm_related AS isLlmRelated,
                   is_fresh_graduate_friendly AS isFreshGraduateFriendly,
                   posted_date AS postedDate,
                   crawl_date AS crawlDate
            FROM clean_jobs
            <where>
                <if test="keyword != null and keyword != ''">
                    AND (job_title LIKE CONCAT('%', #{keyword}, '%')
                         OR company_name LIKE CONCAT('%', #{keyword}, '%')
                         OR skills LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="province != null and province != ''">
                    AND province = #{province}
                </if>
                <if test="city != null and city != ''">
                    AND city = #{city}
                </if>
                <if test="jobCategory != null and jobCategory != ''">
                    AND job_category = #{jobCategory}
                </if>
                <if test="educationLevel != null and educationLevel != ''">
                    AND education_level = #{educationLevel}
                </if>
                <if test="experienceBucket != null and experienceBucket != ''">
                    AND experience_text LIKE CONCAT('%', #{experienceBucket}, '%')
                </if>
                <if test="experienceMin != null">
                    AND (experience_max IS NULL OR experience_max &gt;= #{experienceMin})
                </if>
                <if test="experienceMax != null">
                    AND (experience_min IS NULL OR experience_min &lt;= #{experienceMax})
                </if>
                <if test="salaryMin != null">
                    AND (salary_avg IS NULL OR salary_avg &gt;= #{salaryMin})
                </if>
                <if test="salaryMax != null">
                    AND (salary_avg IS NULL OR salary_avg &lt;= #{salaryMax})
                </if>
                <if test="aiRelated != null">
                    AND is_ai_related = #{aiRelated}
                </if>
                <if test="llmRelated != null">
                    AND is_llm_related = #{llmRelated}
                </if>
                <if test="freshGraduateFriendly != null">
                    AND is_fresh_graduate_friendly = #{freshGraduateFriendly}
                </if>
            </where>
            ORDER BY COALESCE(crawl_date, '1970-01-01') DESC, job_id ASC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Map<String, Object>> listJobDetails(@Param("keyword") String keyword,
                                             @Param("province") String province,
                                             @Param("city") String city,
                                             @Param("jobCategory") String jobCategory,
                                             @Param("educationLevel") String educationLevel,
                                             @Param("experienceBucket") String experienceBucket,
                                             @Param("experienceMin") Integer experienceMin,
                                             @Param("experienceMax") Integer experienceMax,
                                             @Param("salaryMin") Integer salaryMin,
                                             @Param("salaryMax") Integer salaryMax,
                                             @Param("aiRelated") Boolean aiRelated,
                                             @Param("llmRelated") Boolean llmRelated,
                                             @Param("freshGraduateFriendly") Boolean freshGraduateFriendly,
                                             @Param("limit") int limit,
                                             @Param("offset") int offset);

    @Select("""
            <script>
            SELECT job_id AS jobId,
                   source,
                   source_job_id AS sourceJobId,
                   job_url AS jobUrl,
                   job_title AS jobTitle,
                   job_category AS jobCategory,
                   company_name AS companyName,
                   province,
                   city,
                   district,
                   salary_text AS salaryText,
                   salary_min AS salaryMin,
                   salary_max AS salaryMax,
                   salary_avg AS salaryAvg,
                   experience_text AS experienceText,
                   experience_min AS experienceMin,
                   experience_max AS experienceMax,
                   education_level AS educationLevel,
                   company_size AS companySize,
                   industry,
                   skills,
                   description_cleaned AS descriptionCleaned,
                   responsibility_text AS responsibilityText,
                   requirement_text AS requirementText,
                   is_ai_related AS isAiRelated,
                   is_llm_related AS isLlmRelated,
                   is_fresh_graduate_friendly AS isFreshGraduateFriendly,
                   posted_date AS postedDate,
                   crawl_date AS crawlDate
            FROM clean_jobs
            <where>
                AND (salary_max IS NOT NULL OR salary_avg IS NOT NULL OR salary_min IS NOT NULL)
                <if test="city != null and city != ''">
                    AND city = #{city}
                </if>
                <if test="keyword != null and keyword != ''">
                    AND (job_title LIKE CONCAT('%', #{keyword}, '%')
                         OR company_name LIKE CONCAT('%', #{keyword}, '%')
                         OR skills LIKE CONCAT('%', #{keyword}, '%'))
                </if>
            </where>
            ORDER BY COALESCE(salary_max, salary_avg, salary_min, 0) DESC,
                     COALESCE(salary_avg, salary_min, 0) DESC,
                     COALESCE(salary_min, 0) DESC,
                     job_id ASC
            LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> listTopSalaryJobs(@Param("city") String city,
                                                @Param("keyword") String keyword,
                                                @Param("limit") int limit);

    @Select("""
            <script>
            SELECT COALESCE(j.city, #{city}) AS city,
                   role.role_name AS jobTitle,
                   role.job_category AS jobCategory,
                   COUNT(*) AS jobCount,
                   SUM(CASE WHEN j.salary_avg IS NOT NULL THEN 1 ELSE 0 END) AS salaryRecordCount,
                   AVG(j.salary_avg) AS salaryAvgMean,
                   MAX(j.salary_max) AS salaryMax,
                   SUM(j.is_ai_related) AS aiRelatedCount,
                   SUM(j.is_llm_related) AS llmRelatedCount,
                   SUM(j.is_fresh_graduate_friendly) AS freshGraduateFriendlyCount,
                   GROUP_CONCAT(DISTINCT j.company_name ORDER BY j.company_name SEPARATOR '、') AS sampleCompanies
            FROM clean_jobs j
            JOIN (
                SELECT '产品经理' AS role_name, 'product' AS job_category
                UNION ALL SELECT '电气工程师', 'engineering'
                UNION ALL SELECT '算法工程师', 'ai_algorithm'
                UNION ALL SELECT '前端开发工程师', 'frontend'
                UNION ALL SELECT '软件工程师', 'software_dev'
                UNION ALL SELECT 'Java开发工程师', 'software_dev'
                UNION ALL SELECT 'Python开发工程师', 'software_dev'
                UNION ALL SELECT '测试工程师', 'software_test'
                UNION ALL SELECT '数据分析师', 'data'
                UNION ALL SELECT '数据开发工程师', 'data'
                UNION ALL SELECT '机器学习工程师', 'ai_algorithm'
                UNION ALL SELECT '运维工程师', 'ops'
                UNION ALL SELECT '嵌入式工程师', 'embedded'
                UNION ALL SELECT '项目经理', 'project'
            ) role ON (j.job_title LIKE CONCAT('%', role.role_name, '%')
                       OR j.company_name LIKE CONCAT('%', role.role_name, '%')
                       OR j.skills LIKE CONCAT('%', role.role_name, '%'))
            <where>
                j.job_title IS NOT NULL
                AND j.job_title != ''
                <if test="city != null and city != ''">
                    AND j.city = #{city}
                </if>
            </where>
            GROUP BY COALESCE(j.city, #{city}), role.role_name, role.job_category
            ORDER BY jobCount DESC,
                     salaryAvgMean DESC,
                     role.role_name ASC
            LIMIT #{limit}
            </script>
            """)
    List<Map<String, Object>> listTopJobTitlesByCity(@Param("city") String city,
                                                     @Param("limit") int limit);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM clean_jobs
            <where>
                <if test="keyword != null and keyword != ''">
                    AND (job_title LIKE CONCAT('%', #{keyword}, '%')
                         OR company_name LIKE CONCAT('%', #{keyword}, '%')
                         OR skills LIKE CONCAT('%', #{keyword}, '%'))
                </if>
                <if test="province != null and province != ''">AND province = #{province}</if>
                <if test="city != null and city != ''">AND city = #{city}</if>
                <if test="jobCategory != null and jobCategory != ''">AND job_category = #{jobCategory}</if>
                <if test="educationLevel != null and educationLevel != ''">AND education_level = #{educationLevel}</if>
                <if test="experienceBucket != null and experienceBucket != ''">AND experience_text LIKE CONCAT('%', #{experienceBucket}, '%')</if>
                <if test="experienceMin != null">AND (experience_max IS NULL OR experience_max &gt;= #{experienceMin})</if>
                <if test="experienceMax != null">AND (experience_min IS NULL OR experience_min &lt;= #{experienceMax})</if>
                <if test="salaryMin != null">AND (salary_avg IS NULL OR salary_avg &gt;= #{salaryMin})</if>
                <if test="salaryMax != null">AND (salary_avg IS NULL OR salary_avg &lt;= #{salaryMax})</if>
                <if test="aiRelated != null">AND is_ai_related = #{aiRelated}</if>
                <if test="llmRelated != null">AND is_llm_related = #{llmRelated}</if>
                <if test="freshGraduateFriendly != null">AND is_fresh_graduate_friendly = #{freshGraduateFriendly}</if>
            </where>
            </script>
            """)
    long countJobDetails(@Param("keyword") String keyword,
                         @Param("province") String province,
                         @Param("city") String city,
                         @Param("jobCategory") String jobCategory,
                         @Param("educationLevel") String educationLevel,
                         @Param("experienceBucket") String experienceBucket,
                         @Param("experienceMin") Integer experienceMin,
                         @Param("experienceMax") Integer experienceMax,
                         @Param("salaryMin") Integer salaryMin,
                         @Param("salaryMax") Integer salaryMax,
                         @Param("aiRelated") Boolean aiRelated,
                         @Param("llmRelated") Boolean llmRelated,
                         @Param("freshGraduateFriendly") Boolean freshGraduateFriendly);

    @Select("""
            SELECT d.salary_bucket AS salaryBucket,
                   CASE
                       WHEN d.bucket_order IS NOT NULL AND d.bucket_order > 0 THEN d.bucket_order
                       WHEN d.salary_bucket = '0-10k' THEN 1
                       WHEN d.salary_bucket = '10-20k' THEN 2
                       WHEN d.salary_bucket = '20-30k' THEN 3
                       WHEN d.salary_bucket = '30-50k' THEN 4
                       WHEN d.salary_bucket = '50k+' THEN 5
                       WHEN d.salary_bucket = 'unknown' THEN 99
                       ELSE 50
                   END AS bucketOrder,
                   d.job_count AS jobCount,
                   d.ai_related_count AS aiRelatedCount,
                   d.llm_related_count AS llmRelatedCount,
                   CASE
                       WHEN d.fresh_graduate_friendly_count IS NULL
                            OR (d.fresh_graduate_friendly_count = 0
                                AND COALESCE(fresh.fresh_graduate_friendly_count, 0) > 0)
                           THEN COALESCE(fresh.fresh_graduate_friendly_count, 0)
                       ELSE d.fresh_graduate_friendly_count
                   END AS freshGraduateFriendlyCount,
                   d.synced_at AS syncedAt
            FROM analysis_salary_distribution d
            LEFT JOIN (
                SELECT bucket.salary_bucket,
                       SUM(bucket.is_fresh_graduate_friendly) AS fresh_graduate_friendly_count
                FROM (
                    SELECT CASE
                               WHEN salary_avg IS NULL THEN 'unknown'
                               WHEN salary_avg < 10000 THEN '0-10k'
                               WHEN salary_avg < 20000 THEN '10-20k'
                               WHEN salary_avg < 30000 THEN '20-30k'
                               WHEN salary_avg < 50000 THEN '30-50k'
                               ELSE '50k+'
                           END AS salary_bucket,
                           is_fresh_graduate_friendly
                    FROM clean_jobs
                ) bucket
                GROUP BY bucket.salary_bucket
            ) fresh ON fresh.salary_bucket COLLATE utf8mb4_unicode_ci = d.salary_bucket COLLATE utf8mb4_unicode_ci
            ORDER BY bucketOrder ASC, d.salary_bucket ASC
            """)
    List<Map<String, Object>> listSalaryDistribution();

    @Select("""
            SELECT skill_a AS skillA,
                   skill_b AS skillB,
                   pair_count AS pairCount,
                   synced_at AS syncedAt
            FROM analysis_skill_cooccurrence
            ORDER BY pair_count DESC, skill_a ASC, skill_b ASC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listSkillCooccurrence(@Param("limit") int limit);

    @Select("""
            <script>
            SELECT s.city AS item,
                   s.job_count AS jobCount,
                   s.salary_record_count AS salaryRecordCount,
                   s.salary_avg_mean AS salaryAvgMean,
                   s.salary_avg_median AS salaryAvgMedian,
                   COALESCE(a.ai_related_count, 0) AS aiRelatedCount,
                   COALESCE(a.llm_related_count, 0) AS llmRelatedCount,
                   COALESCE(a.fresh_graduate_friendly_count, 0) AS freshGraduateFriendlyCount
            FROM analysis_city_salary_summary s
            LEFT JOIN (
                SELECT city,
                       SUM(is_ai_related) AS ai_related_count,
                       SUM(is_llm_related) AS llm_related_count,
                       SUM(is_fresh_graduate_friendly) AS fresh_graduate_friendly_count
                FROM clean_jobs
                GROUP BY city
            ) a ON a.city COLLATE utf8mb4_unicode_ci = s.city COLLATE utf8mb4_unicode_ci
            WHERE s.city IN
            <foreach item="item" collection="items" open="(" separator="," close=")">
                #{item}
            </foreach>
            ORDER BY s.job_count DESC, s.city ASC
            </script>
            """)
    List<Map<String, Object>> compareCities(@Param("items") List<String> items);

    @Select("""
            <script>
            SELECT job_category AS item,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   ai_related_count AS aiRelatedCount,
                   llm_related_count AS llmRelatedCount,
                   fresh_graduate_friendly_count AS freshGraduateFriendlyCount
            FROM analysis_job_category_summary
            WHERE job_category IN
            <foreach item="item" collection="items" open="(" separator="," close=")">
                #{item}
            </foreach>
            ORDER BY job_count DESC, job_category ASC
            </script>
            """)
    List<Map<String, Object>> compareCategories(@Param("items") List<String> items);

    @Select("""
            <script>
            SELECT s.education_level AS item,
                   s.job_count AS jobCount,
                   s.salary_record_count AS salaryRecordCount,
                   s.salary_avg_mean AS salaryAvgMean,
                   s.salary_avg_median AS salaryAvgMedian,
                   COALESCE(a.ai_related_count, 0) AS aiRelatedCount,
                   COALESCE(a.llm_related_count, 0) AS llmRelatedCount,
                   COALESCE(a.fresh_graduate_friendly_count, 0) AS freshGraduateFriendlyCount
            FROM analysis_education_summary s
            LEFT JOIN (
                SELECT education_level,
                       SUM(is_ai_related) AS ai_related_count,
                       SUM(is_llm_related) AS llm_related_count,
                       SUM(is_fresh_graduate_friendly) AS fresh_graduate_friendly_count
                FROM clean_jobs
                GROUP BY education_level
            ) a ON a.education_level COLLATE utf8mb4_unicode_ci = s.education_level COLLATE utf8mb4_unicode_ci
            WHERE s.education_level IN
            <foreach item="item" collection="items" open="(" separator="," close=")">
                #{item}
            </foreach>
            ORDER BY s.job_count DESC, s.education_level ASC
            </script>
            """)
    List<Map<String, Object>> compareEducation(@Param("items") List<String> items);

    @Select("""
            <script>
            SELECT experience_bucket AS item,
                   job_count AS jobCount,
                   salary_record_count AS salaryRecordCount,
                   salary_avg_mean AS salaryAvgMean,
                   salary_avg_median AS salaryAvgMedian,
                   0 AS aiRelatedCount,
                   0 AS llmRelatedCount,
                   0 AS freshGraduateFriendlyCount
            FROM analysis_experience_summary
            WHERE experience_bucket IN
            <foreach item="item" collection="items" open="(" separator="," close=")">
                #{item}
            </foreach>
            ORDER BY job_count DESC, experience_bucket ASC
            </script>
            """)
    List<Map<String, Object>> compareExperience(@Param("items") List<String> items);
}
