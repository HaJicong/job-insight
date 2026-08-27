package com.jobinsight.backend.mapper;

import com.jobinsight.backend.model.AgentMessageRecord;
import com.jobinsight.backend.model.AgentSessionRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;
import java.util.Map;

public interface AgentMapper {
    @Insert("""
            INSERT INTO agent_chat_session (user_id, title, intent_summary)
            VALUES (#{userId}, #{title}, #{intentSummary})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "sessionId")
    int insertSession(AgentSessionRecord session);

    @Update("""
            UPDATE agent_chat_session
            SET intent_summary = #{intentSummary},
                updated_at = CURRENT_TIMESTAMP
            WHERE session_id = #{sessionId}
              AND user_id = #{userId}
            """)
    int touchSession(@Param("sessionId") Long sessionId,
                     @Param("userId") Long userId,
                     @Param("intentSummary") String intentSummary);

    @Insert("""
            INSERT INTO agent_chat_message
              (session_id, user_id, role, content, intent, data_available, metrics_json)
            VALUES
              (#{sessionId}, #{userId}, #{role}, #{content}, #{intent}, #{dataAvailable}, #{metricsJson})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "messageId")
    int insertMessage(AgentMessageRecord message);

    @Select("""
            SELECT session_id AS sessionId,
                   user_id AS userId,
                   title,
                   intent_summary AS intentSummary,
                   created_at AS createdAt,
                   updated_at AS updatedAt
            FROM agent_chat_session
            WHERE user_id = #{userId}
            ORDER BY updated_at DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> listSessions(@Param("userId") Long userId, @Param("limit") int limit);

    @Select("""
            SELECT COUNT(1)
            FROM agent_chat_session
            WHERE session_id = #{sessionId}
              AND user_id = #{userId}
            """)
    int countSessionByUser(@Param("sessionId") Long sessionId, @Param("userId") Long userId);

    @Select("""
            SELECT message_id AS messageId,
                   session_id AS sessionId,
                   user_id AS userId,
                   role,
                   content,
                   intent,
                   data_available AS dataAvailable,
                   metrics_json AS metricsJson,
                   created_at AS createdAt
            FROM agent_chat_message
            WHERE session_id = #{sessionId}
              AND user_id = #{userId}
            ORDER BY created_at ASC, message_id ASC
            """)
    List<Map<String, Object>> listMessages(@Param("sessionId") Long sessionId, @Param("userId") Long userId);
}
