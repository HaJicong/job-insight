package com.jobcompass.web;

import com.jobcompass.common.ApiException;
import com.jobcompass.common.ApiResponse;
import com.jobcompass.security.AuthUser;
import com.jobcompass.service.AdminService;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

/** 契约 §2.7 S7 标签治理中心（管理员，拦截器与控制器双重校验角色）。 */
@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    private static AuthUser requireAdmin() {
        AuthUser u = AuthUser.current();
        if (!u.admin()) {
            throw ApiException.forbidden("需要管理员权限");
        }
        return u;
    }

    private static String me() {
        return requireAdmin().username();
    }

    @GetMapping("/review/rounds")
    public ApiResponse<List<Map<String, Object>>> rounds() {
        requireAdmin();
        return ApiResponse.ok(admin.rounds());
    }

    public record RoundReq(String name, Integer sampleSize) {
    }

    @PostMapping("/review/rounds")
    public ApiResponse<Map<String, Object>> createRound(@RequestBody RoundReq req) {
        String operator = me();
        return ApiResponse.ok(admin.createRound(req.name(), req.sampleSize(), operator));
    }

    @GetMapping("/review/next")
    public ApiResponse<Map<String, Object>> next(@RequestParam String roundId) {
        requireAdmin();
        return ApiResponse.ok(admin.next(roundId));
    }

    public record RecordsReq(String roundId, String jobId, List<AdminService.ReviewItem> items) {
    }

    @PostMapping("/review/records")
    public ApiResponse<Map<String, Object>> records(@RequestBody RecordsReq req) {
        String operator = me();
        return ApiResponse.ok(admin.saveRecords(req.roundId(), req.jobId(), req.items(), operator));
    }

    @GetMapping("/skills/candidates")
    public ApiResponse<List<Map<String, Object>>> candidates(@RequestParam(required = false) String source,
                                                            @RequestParam(required = false) String status) {
        requireAdmin();
        return ApiResponse.ok(admin.candidates(source, status));
    }

    @PostMapping("/skills/candidates/decide")
    public ApiResponse<Map<String, Object>> decide(@RequestBody AdminService.Decision d) {
        String operator = me();
        return ApiResponse.ok(admin.decide(d, operator));
    }

    @GetMapping("/skills/alias")
    public ApiResponse<List<Map<String, Object>>> aliases(@RequestParam(required = false) String status) {
        requireAdmin();
        return ApiResponse.ok(admin.aliases(status));
    }

    public record AliasReq(String text, String skillId, String action, String reason) {
    }

    @PostMapping("/skills/alias")
    public ApiResponse<Map<String, Object>> addAlias(@RequestBody AliasReq req) {
        String operator = me();
        return ApiResponse.ok(admin.addAlias(req.text(), req.skillId(), req.action(), req.reason(), operator));
    }

    public record AliasDecideReq(String action) {
    }

    /** 契约外补充：审批 pending 的别名申请。 */
    @PostMapping("/skills/alias/{id}/decide")
    public ApiResponse<Map<String, Object>> decideAlias(@PathVariable long id, @RequestBody AliasDecideReq req) {
        String operator = me();
        return ApiResponse.ok(admin.decideAlias(id, req.action(), operator));
    }

    @GetMapping("/llm/eval")
    public ApiResponse<List<Map<String, Object>>> eval() {
        requireAdmin();
        return ApiResponse.ok(admin.llmEval());
    }

    @GetMapping("/quality")
    public ApiResponse<Map<String, Object>> quality() {
        requireAdmin();
        return ApiResponse.ok(admin.quality());
    }

    @GetMapping("/pipeline")
    public ApiResponse<Map<String, Object>> pipeline(@RequestParam(required = false) Integer days) {
        requireAdmin();
        return ApiResponse.ok(admin.pipeline(days));
    }

    @GetMapping("/review/export")
    public ResponseEntity<byte[]> export() {
        requireAdmin();
        String name = "review_export_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")) + ".zip";
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + name + "\"")
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(admin.exportZip());
    }
}
