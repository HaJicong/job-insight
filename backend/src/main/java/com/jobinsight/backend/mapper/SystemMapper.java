package com.jobinsight.backend.mapper;

import com.jobinsight.backend.model.OperationLogRecord;
import com.jobinsight.backend.model.UserAccount;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

public interface SystemMapper {
    @Select("""
            SELECT user_id AS userId,
                   username,
                   password_hash AS passwordHash,
                   display_name AS displayName,
                   email,
                   status,
                   last_login_at AS lastLoginAt
            FROM sys_user
            WHERE username = #{username}
            LIMIT 1
            """)
    UserAccount findUserByUsername(@Param("username") String username);

    @Select("""
            SELECT user_id AS userId,
                   username,
                   password_hash AS passwordHash,
                   display_name AS displayName,
                   email,
                   status,
                   last_login_at AS lastLoginAt
            FROM sys_user
            WHERE user_id = #{userId}
            LIMIT 1
            """)
    UserAccount findUserById(@Param("userId") Long userId);

    @Select("""
            SELECT user_id AS userId,
                   username,
                   password_hash AS passwordHash,
                   display_name AS displayName,
                   email,
                   status,
                   last_login_at AS lastLoginAt
            FROM sys_user
            WHERE username = #{identifier} OR email = #{identifier}
            LIMIT 1
            """)
    UserAccount findUserByUsernameOrEmail(@Param("identifier") String identifier);

    @Select("""
            SELECT r.role_code
            FROM sys_role r
            JOIN sys_user_role ur ON ur.role_id = r.role_id
            WHERE ur.user_id = #{userId}
            ORDER BY r.role_code
            """)
    List<String> findRoleCodesByUserId(@Param("userId") Long userId);

    @Update("UPDATE sys_user SET last_login_at = CURRENT_TIMESTAMP WHERE user_id = #{userId}")
    int updateLastLoginAt(@Param("userId") Long userId);

    @Update("UPDATE sys_user SET password_hash = #{passwordHash} WHERE user_id = #{userId}")
    int updatePasswordHash(@Param("userId") Long userId, @Param("passwordHash") String passwordHash);

    @Update("""
            UPDATE sys_user
            SET display_name = #{displayName},
                email = #{email}
            WHERE user_id = #{userId}
            """)
    int updateProfile(@Param("userId") Long userId,
                      @Param("displayName") String displayName,
                      @Param("email") String email);

    @Select("SELECT COUNT(*) FROM sys_user WHERE username = #{username}")
    int countUsersByUsername(@Param("username") String username);

    @Select("SELECT COUNT(*) FROM sys_user WHERE username = #{username} AND user_id <> #{userId}")
    int countUsersByUsernameExcept(@Param("username") String username, @Param("userId") Long userId);

    @Update("""
            UPDATE sys_user
            SET username = #{username},
                display_name = #{displayName},
                email = #{email}
            WHERE user_id = #{userId}
            """)
    int updateAccountProfile(@Param("userId") Long userId,
                             @Param("username") String username,
                             @Param("displayName") String displayName,
                             @Param("email") String email);

    @Insert("""
            INSERT INTO sys_user (username, password_hash, display_name, email, status)
            VALUES (#{username}, #{passwordHash}, #{displayName}, #{email}, #{status})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "userId")
    int insertUser(UserAccount account);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM sys_role
            WHERE role_code IN
            <foreach item="role" collection="roles" open="(" separator="," close=")">
                #{role}
            </foreach>
            </script>
            """)
    int countRolesByCodes(@Param("roles") List<String> roles);

    @Insert("""
            INSERT INTO sys_user_role (user_id, role_id)
            SELECT #{userId}, role_id
            FROM sys_role
            WHERE role_code = #{roleCode}
            """)
    int insertUserRoleByCode(@Param("userId") Long userId, @Param("roleCode") String roleCode);

    @Delete("DELETE FROM sys_user_role WHERE user_id = #{userId}")
    int deleteUserRoles(@Param("userId") Long userId);

    @Update("UPDATE sys_user SET status = #{status} WHERE user_id = #{userId}")
    int updateUserStatus(@Param("userId") Long userId, @Param("status") String status);

    @Select("SELECT 1")
    Integer ping();

    @Select("SELECT COUNT(*) FROM clean_jobs")
    Long countCleanJobs();

    @Select("SELECT COUNT(*) FROM analysis_run_summary")
    Long countAnalysisRunSummary();

    @Select("""
            SELECT u.user_id AS userId,
                   u.username,
                   u.display_name AS displayName,
                   u.email,
                   u.status,
                   u.last_login_at AS lastLoginAt,
                   u.created_at AS createdAt,
                   COALESCE(GROUP_CONCAT(r.role_code ORDER BY r.role_code SEPARATOR ','), '') AS rolesCsv
            FROM sys_user u
            LEFT JOIN sys_user_role ur ON ur.user_id = u.user_id
            LEFT JOIN sys_role r ON r.role_id = ur.role_id
            WHERE u.user_id = #{userId}
            GROUP BY u.user_id, u.username, u.display_name, u.email, u.status, u.last_login_at, u.created_at
            """)
    Map<String, Object> findUserSummaryById(@Param("userId") Long userId);

    @Insert("""
            INSERT INTO sys_login_log (user_id, username, success, ip_address, user_agent, failure_reason)
            VALUES (#{userId}, #{username}, #{success}, #{ipAddress}, #{userAgent}, #{failureReason})
            """)
    int insertLoginLog(@Param("userId") Long userId,
                       @Param("username") String username,
                       @Param("success") boolean success,
                       @Param("ipAddress") String ipAddress,
                       @Param("userAgent") String userAgent,
                       @Param("failureReason") String failureReason);

    @Insert("""
            INSERT INTO sys_operation_log
              (user_id, username, module_name, action_name, http_method, request_path,
               response_status, latency_ms, ip_address, error_message)
            VALUES
              (#{userId}, #{username}, #{moduleName}, #{actionName}, #{httpMethod}, #{requestPath},
               #{responseStatus}, #{latencyMs}, #{ipAddress}, #{errorMessage})
            """)
    int insertOperationLog(OperationLogRecord record);

    @Select("""
            SELECT u.user_id AS userId,
                   u.username,
                   u.display_name AS displayName,
                   u.email,
                   u.status,
                   u.last_login_at AS lastLoginAt,
                   u.created_at AS createdAt,
                   COALESCE(GROUP_CONCAT(r.role_code ORDER BY r.role_code SEPARATOR ','), '') AS rolesCsv
            FROM sys_user u
            LEFT JOIN sys_user_role ur ON ur.user_id = u.user_id
            LEFT JOIN sys_role r ON r.role_id = ur.role_id
            GROUP BY u.user_id, u.username, u.display_name, u.email, u.status, u.last_login_at, u.created_at
            ORDER BY u.user_id
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listUsers(@Param("limit") int limit);

    @Select("""
            SELECT role_id AS roleId,
                   role_code AS roleCode,
                   role_name AS roleName,
                   description,
                   created_at AS createdAt
            FROM sys_role
            ORDER BY role_id
            """)
    List<Map<String, Object>> listRoles();

    @Select("""
            <script>
            SELECT log_id AS logId,
                   user_id AS userId,
                   username,
                   success,
                   ip_address AS ipAddress,
                   user_agent AS userAgent,
                   failure_reason AS failureReason,
                   created_at AS createdAt
            FROM sys_login_log
            <where>
                <if test="username != null and username != ''">
                    AND username LIKE CONCAT('%', #{username}, '%')
                </if>
                <if test="success != null">
                    AND success = #{success}
                </if>
                <if test="startTime != null">
                    AND created_at &gt;= #{startTime}
                </if>
                <if test="endTime != null">
                    AND created_at &lt;= #{endTime}
                </if>
            </where>
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Map<String, Object>> listLoginLogs(@Param("limit") int limit,
                                            @Param("offset") int offset,
                                            @Param("username") String username,
                                            @Param("success") Boolean success,
                                            @Param("startTime") LocalDateTime startTime,
                                            @Param("endTime") LocalDateTime endTime);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM sys_login_log
            <where>
                <if test="username != null and username != ''">
                    AND username LIKE CONCAT('%', #{username}, '%')
                </if>
                <if test="success != null">
                    AND success = #{success}
                </if>
                <if test="startTime != null">
                    AND created_at &gt;= #{startTime}
                </if>
                <if test="endTime != null">
                    AND created_at &lt;= #{endTime}
                </if>
            </where>
            </script>
            """)
    long countLoginLogs(@Param("username") String username,
                        @Param("success") Boolean success,
                        @Param("startTime") LocalDateTime startTime,
                        @Param("endTime") LocalDateTime endTime);

    @Select("""
            <script>
            SELECT log_id AS logId,
                   user_id AS userId,
                   username,
                   module_name AS moduleName,
                   action_name AS actionName,
                   http_method AS httpMethod,
                   request_path AS requestPath,
                   response_status AS responseStatus,
                   latency_ms AS latencyMs,
                   ip_address AS ipAddress,
                   error_message AS errorMessage,
                   created_at AS createdAt
            FROM sys_operation_log
            <where>
                <if test="username != null and username != ''">
                    AND username LIKE CONCAT('%', #{username}, '%')
                </if>
                <if test="moduleName != null and moduleName != ''">
                    AND module_name = #{moduleName}
                </if>
                <if test="responseStatus != null">
                    AND response_status = #{responseStatus}
                </if>
                <if test="responseStatusMin != null">
                    AND response_status &gt;= #{responseStatusMin}
                </if>
                <if test="responseStatusMax != null">
                    AND response_status &lt;= #{responseStatusMax}
                </if>
                <if test="requestPath != null and requestPath != ''">
                    AND request_path LIKE CONCAT('%', #{requestPath}, '%')
                </if>
                <if test="startTime != null">
                    AND created_at &gt;= #{startTime}
                </if>
                <if test="endTime != null">
                    AND created_at &lt;= #{endTime}
                </if>
            </where>
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            </script>
            """)
    List<Map<String, Object>> listOperationLogs(@Param("limit") int limit,
                                                @Param("offset") int offset,
                                                @Param("username") String username,
                                                @Param("moduleName") String moduleName,
                                                @Param("responseStatus") Integer responseStatus,
                                                @Param("responseStatusMin") Integer responseStatusMin,
                                                @Param("responseStatusMax") Integer responseStatusMax,
                                                @Param("requestPath") String requestPath,
                                                @Param("startTime") LocalDateTime startTime,
                                                @Param("endTime") LocalDateTime endTime);

    @Select("""
            <script>
            SELECT COUNT(*)
            FROM sys_operation_log
            <where>
                <if test="username != null and username != ''">
                    AND username LIKE CONCAT('%', #{username}, '%')
                </if>
                <if test="moduleName != null and moduleName != ''">
                    AND module_name = #{moduleName}
                </if>
                <if test="responseStatus != null">
                    AND response_status = #{responseStatus}
                </if>
                <if test="responseStatusMin != null">
                    AND response_status &gt;= #{responseStatusMin}
                </if>
                <if test="responseStatusMax != null">
                    AND response_status &lt;= #{responseStatusMax}
                </if>
                <if test="requestPath != null and requestPath != ''">
                    AND request_path LIKE CONCAT('%', #{requestPath}, '%')
                </if>
                <if test="startTime != null">
                    AND created_at &gt;= #{startTime}
                </if>
                <if test="endTime != null">
                    AND created_at &lt;= #{endTime}
                </if>
            </where>
            </script>
            """)
    long countOperationLogs(@Param("username") String username,
                            @Param("moduleName") String moduleName,
                            @Param("responseStatus") Integer responseStatus,
                            @Param("responseStatusMin") Integer responseStatusMin,
                            @Param("responseStatusMax") Integer responseStatusMax,
                            @Param("requestPath") String requestPath,
                            @Param("startTime") LocalDateTime startTime,
                            @Param("endTime") LocalDateTime endTime);

    @Select("""
            SELECT run_id AS runId,
                   pipeline_name AS pipelineName,
                   stage_name AS stageName,
                   status,
                   input_path AS inputPath,
                   output_path AS outputPath,
                   row_count AS rowCount,
                   message,
                   started_at AS startedAt,
                   finished_at AS finishedAt,
                   created_at AS createdAt
            FROM data_pipeline_run_log
            ORDER BY created_at DESC
            LIMIT #{limit} OFFSET #{offset}
            """)
    List<Map<String, Object>> listPipelineRuns(@Param("limit") int limit, @Param("offset") int offset);

    @Select("SELECT COUNT(*) FROM data_pipeline_run_log")
    long countPipelineRuns();

    @Select("""
            SELECT run_id AS runId,
                   pipeline_name AS pipelineName,
                   stage_name AS stageName,
                   status,
                   input_path AS inputPath,
                   output_path AS outputPath,
                   row_count AS rowCount,
                   message,
                   started_at AS startedAt,
                   finished_at AS finishedAt,
                   created_at AS createdAt
            FROM data_pipeline_run_log
            ORDER BY COALESCE(finished_at, created_at) DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listRecentPipelineRuns(@Param("limit") int limit);

    @Select("""
            SELECT run_id AS runId,
                   pipeline_name AS pipelineName,
                   stage_name AS stageName,
                   status,
                   input_path AS inputPath,
                   output_path AS outputPath,
                   row_count AS rowCount,
                   message,
                   started_at AS startedAt,
                   finished_at AS finishedAt,
                   created_at AS createdAt
            FROM data_pipeline_run_log
            ORDER BY COALESCE(finished_at, created_at) DESC
            LIMIT 1
            """)
    Map<String, Object> latestPipelineRun();
}
