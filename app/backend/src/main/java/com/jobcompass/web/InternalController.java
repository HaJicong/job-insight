package com.jobcompass.web;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.common.Rows;
import com.jobcompass.index.IndexService;
import com.jobcompass.index.Snapshot;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 内部接口（X-Internal-Token 由拦截器校验）：回流完成后立即重载内存索引。 */
@RestController
public class InternalController {
    private final IndexService index;

    public InternalController(IndexService index) {
        this.index = index;
    }

    @PostMapping("/api/internal/cache/refresh")
    public ApiResponse<Map<String, Object>> refresh() {
        Snapshot s;
        try {
            s = index.reload();
        } catch (Exception e) {
            throw ApiException.unavailable("重载失败：数据库不可用");
        }
        return ApiResponse.ok(Map.of("reloadedAt", Rows.iso(s.loadedAt), "jobs", s.jobs.size(), "skills", s.dict.skills.size()));
    }
}
