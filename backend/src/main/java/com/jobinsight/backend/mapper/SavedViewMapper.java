package com.jobinsight.backend.mapper;

import com.jobinsight.backend.model.SavedViewRecord;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Options;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

public interface SavedViewMapper {
    @Select("""
            SELECT view_id AS viewId,
                   user_id AS userId,
                   view_name AS viewName,
                   page_key AS pageKey,
                   filters_json AS filtersJson,
                   chart_config_json AS chartConfigJson,
                   created_at AS createdAt,
                   updated_at AS updatedAt
            FROM user_saved_view
            WHERE user_id = #{userId}
            ORDER BY updated_at DESC
            """)
    List<Map<String, Object>> listByUser(@Param("userId") Long userId);

    @Insert("""
            INSERT INTO user_saved_view (user_id, view_name, page_key, filters_json, chart_config_json)
            VALUES (#{userId}, #{viewName}, #{pageKey}, #{filtersJson}, #{chartConfigJson})
            """)
    @Options(useGeneratedKeys = true, keyProperty = "viewId")
    int insert(SavedViewRecord record);
}
