package com.jobcompass.web;

import com.jobcompass.common.ApiResponse;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.BookmarkService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** 学生意向岗位备选池与投递状态（/api/career/** 均由 AuthInterceptor 强制 JWT 登录校验）。 */
@RestController
@RequestMapping("/api/career/bookmarks")
public class BookmarkController {
    private final BookmarkService bookmarks;

    public BookmarkController(BookmarkService bookmarks) {
        this.bookmarks = bookmarks;
    }

    @GetMapping
    public ApiResponse<Map<String, Object>> list(@RequestParam(required = false) String status) {
        return ApiResponse.ok(bookmarks.list(AuthUser.current().id(), status));
    }

    @PostMapping
    public ApiResponse<Map<String, Object>> save(@RequestBody BookmarkService.BookmarkReq req) {
        return ApiResponse.ok(bookmarks.save(AuthUser.current().id(), req));
    }

    @PutMapping
    public ApiResponse<Map<String, Object>> update(@RequestBody BookmarkService.BookmarkReq req) {
        return ApiResponse.ok(bookmarks.update(AuthUser.current().id(), req));
    }

    @DeleteMapping
    public ApiResponse<Map<String, Object>> delete(@RequestParam String jobId) {
        return ApiResponse.ok(bookmarks.delete(AuthUser.current().id(), jobId));
    }
}
