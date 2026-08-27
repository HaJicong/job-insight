package com.jobinsight.backend;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "app.jwt.secret=test-jwt-secret-for-job-insight-backend-123456",
        "app.mock.enabled=true",
        "app.mock.on-database-error=false",
        "app.mock.admin-password=admin-test-password",
        "app.mock.analyst-password=analyst-test-password",
        "app.upload.avatar-dir=target/test-avatars",
        "app.llm.enabled=false",
        "app.llm.model=test-model"
})
@AutoConfigureMockMvc
class BackendSecurityIntegrationTest {
    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void protectedApiRejectsMissingToken() throws Exception {
        mockMvc.perform(get("/api/overview"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(401));
    }

    @Test
    void loginThenReadOverviewAndSkills() throws Exception {
        String token = login("admin", "admin-test-password");

        mockMvc.perform(get("/api/overview").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.totalRows").value(550))
                .andExpect(jsonPath("$.data.aiRelatedCount").value(140))
                .andExpect(jsonPath("$.data.llmRelatedCount").value(51));

        mockMvc.perform(get("/api/jobs/skills?limit=5").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].skill").value("Python"))
                .andExpect(jsonPath("$.data[1].skill").value("PLC"))
                .andExpect(jsonPath("$.data[2].skill").value("C"))
                .andExpect(jsonPath("$.data[3].skill").value("C++"))
                .andExpect(jsonPath("$.data[4].skill").value("JavaScript"));
    }

    @Test
    void publicRegisterCreatesViewerSession() throws Exception {
        String response = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "self.viewer",
                                  "password": "viewer-register-password",
                                  "displayName": "Self Viewer",
                                  "email": "self.viewer@example.local"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.user.username").value("self.viewer"))
                .andExpect(jsonPath("$.data.user.displayName").value("Self Viewer"))
                .andExpect(jsonPath("$.data.user.roles[0]").value("viewer"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        String token = objectMapper.readTree(response).at("/data/token").asText();

        mockMvc.perform(get("/api/auth/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("self.viewer"))
                .andExpect(jsonPath("$.data.roles[0]").value("viewer"));

        mockMvc.perform(get("/api/users").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        login("self.viewer", "viewer-register-password");
    }

    @Test
    void registeredUserCanChangeAndResetPassword() throws Exception {
        String username = "password.viewer";
        String token = register(username, "viewer-original-password");

        mockMvc.perform(post("/api/auth/change-password")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "currentPassword": "viewer-original-password",
                                  "newPassword": "viewer-changed-password"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"viewer-original-password\"}"))
                .andExpect(status().isUnauthorized());

        login(username, "viewer-changed-password");

        String forgotResponse = mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"" + username + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(true))
                .andExpect(jsonPath("$.data.resetToken").isNotEmpty())
                .andExpect(jsonPath("$.data.expiresAt").exists())
                .andReturn()
                .getResponse()
                .getContentAsString();
        String resetToken = objectMapper.readTree(forgotResponse).at("/data/resetToken").asText();

        mockMvc.perform(post("/api/auth/forgot-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identifier\":\"missing.viewer\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accepted").value(false))
                .andExpect(jsonPath("$.data.resetToken").doesNotExist())
                .andExpect(jsonPath("$.data.expiresAt").doesNotExist());

        mockMvc.perform(get("/api/auth/me").header("Authorization", bearer(resetToken)))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/reset-password")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resetToken\":\"" + resetToken + "\",\"newPassword\":\"viewer-reset-password\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0));

        login(username, "viewer-reset-password");
    }

    @Test
    void registeredUserCanUpdateProfileAndUploadAvatar() throws Exception {
        String token = register("profile.viewer", "viewer-profile-password");

        String profileResponse = mockMvc.perform(put("/api/auth/profile")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "profile.viewer.renamed",
                                  "displayName": "Profile Viewer",
                                  "email": "profile.viewer@example.local"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.token").isNotEmpty())
                .andExpect(jsonPath("$.data.user.username").value("profile.viewer.renamed"))
                .andExpect(jsonPath("$.data.user.displayName").value("Profile Viewer"))
                .andExpect(jsonPath("$.data.user.email").value("profile.viewer@example.local"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        token = objectMapper.readTree(profileResponse).at("/data/token").asText();

        MockMultipartFile avatar = new MockMultipartFile(
                "file",
                "avatar.png",
                "image/png",
                new byte[]{(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'}
        );

        mockMvc.perform(multipart("/api/auth/avatar")
                        .file(avatar)
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.avatarUrl").value(containsString("/uploads/avatars/")));

        mockMvc.perform(get("/api/auth/me").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.username").value("profile.viewer.renamed"))
                .andExpect(jsonPath("$.data.displayName").value("Profile Viewer"))
                .andExpect(jsonPath("$.data.email").value("profile.viewer@example.local"))
                .andExpect(jsonPath("$.data.avatarUrl").value(containsString("/uploads/avatars/")));
    }

    @Test
    void analystCannotReadAdminApis() throws Exception {
        String token = login("analyst", "analyst-test-password");

        mockMvc.perform(get("/api/users").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));

        mockMvc.perform(get("/api/logs/login").header("Authorization", bearer(token)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(403));
    }

    @Test
    void adminCanCreateAndDisableUser() throws Exception {
        String token = login("admin", "admin-test-password");

        String response = mockMvc.perform(post("/api/users")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "viewer.demo",
                                  "password": "viewer-test-password",
                                  "displayName": "Viewer Demo"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.username").value("viewer.demo"))
                .andExpect(jsonPath("$.data.status").value("active"))
                .andExpect(jsonPath("$.data.roles[0]").value("viewer"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = objectMapper.readTree(response);
        long userId = root.at("/data/userId").asLong();

        mockMvc.perform(put("/api/users/" + userId)
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "username": "viewer.edited",
                                  "displayName": "Viewer Edited",
                                  "email": "viewer.edited@example.local",
                                  "status": "active",
                                  "roles": ["analyst"]
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId))
                .andExpect(jsonPath("$.data.username").value("viewer.edited"))
                .andExpect(jsonPath("$.data.displayName").value("Viewer Edited"))
                .andExpect(jsonPath("$.data.email").value("viewer.edited@example.local"))
                .andExpect(jsonPath("$.data.status").value("active"))
                .andExpect(jsonPath("$.data.roles[0]").value("analyst"));

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/users/" + userId + "/status")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"disabled\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.userId").value(userId))
                .andExpect(jsonPath("$.data.status").value("disabled"));
    }

    @Test
    void v2AnalysisApisReturnContractShapes() throws Exception {
        String token = login("admin", "admin-test-password");

        mockMvc.perform(get("/api/data-quality/summary").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.totalRows").value(550))
                .andExpect(jsonPath("$.data.duplicateCount").value(0))
                .andExpect(jsonPath("$.data.salaryParseSuccessRate").value(0.7964));

        mockMvc.perform(get("/api/jobs/details?page=1&pageSize=2&keyword=AI")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(2))
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.records[0].jobId").value("job-001"))
                .andExpect(jsonPath("$.data.records[0].skills[0]").value("Python"))
                .andExpect(jsonPath("$.data.records[0].isAiRelated").value(true));

        mockMvc.perform(get("/api/jobs/salary-distribution").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].salaryBucket").value("0-10k"))
                .andExpect(jsonPath("$.data[0].bucketOrder").value(1))
                .andExpect(jsonPath("$.data[0].freshGraduateFriendlyCount").value(20));

        mockMvc.perform(get("/api/jobs/skill-cooccurrence?limit=2").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].skillA").value("Python"))
                .andExpect(jsonPath("$.data[0].skillB").value("机器学习"));

        mockMvc.perform(post("/api/compare")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"dimension\":\"city\",\"items\":[\"北京\",\"深圳\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].item").value("北京"))
                .andExpect(jsonPath("$.data[0].jobCount").value(95));
    }

    @Test
    void agentSupportsV2FixedIntents() throws Exception {
        String token = login("admin", "admin-test-password");

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"你好\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("small_talk"))
                .andExpect(jsonPath("$.data.dataAvailable").value(false))
                .andExpect(jsonPath("$.data.answer").value(containsString("岗位数据")))
                .andExpect(jsonPath("$.data.answer").value(containsString("北京和深圳")))
                .andExpect(jsonPath("$.data.chartSuggestion").value(""))
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"你能做什么？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("agent_help"))
                .andExpect(jsonPath("$.data.dataAvailable").value(false))
                .andExpect(jsonPath("$.data.answer").value(containsString("城市机会")))
                .andExpect(jsonPath("$.data.answer").value(containsString("薪资区间")))
                .andExpect(jsonPath("$.data.answer").value(containsString("test-model")))
                .andExpect(jsonPath("$.data.chartSuggestion").value(""))
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"你是谁？你的模型是什么？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("agent_help"))
                .andExpect(jsonPath("$.data.dataAvailable").value(false))
                .andExpect(jsonPath("$.data.answer").value(containsString("岗位数据分析助手")))
                .andExpect(jsonPath("$.data.answer").value(containsString("test-model")))
                .andExpect(jsonPath("$.data.chartSuggestion").value(""))
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"帮我总结当前数据的关键结论。\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("overview"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.chartSuggestion").value(""))
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"讲个笑话\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("general_chat"))
                .andExpect(jsonPath("$.data.dataAvailable").value(false))
                .andExpect(jsonPath("$.data.answer").isNotEmpty())
                .andExpect(jsonPath("$.data.citedMetrics").isEmpty())
                .andExpect(jsonPath("$.data.chartSuggestion").value(""))
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"什么是 RAG？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("general_chat"))
                .andExpect(jsonPath("$.data.dataAvailable").value(false))
                .andExpect(jsonPath("$.data.answer").value(containsString("检索增强生成")))
                .andExpect(jsonPath("$.data.citedMetrics").isEmpty())
                .andExpect(jsonPath("$.data.chartTarget").doesNotExist());

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"数据质量怎么样？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("data_quality"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.chartTarget.route").value("/quality"))
                .andExpect(jsonPath("$.data.chartTarget.label").value("查看数据质量"));

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"技能共现有哪些组合？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("skill_cooccurrence"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.chartTarget.route").value("/analysis"))
                .andExpect(jsonPath("$.data.chartTarget.tab").value("skills"));

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"薪资分布图怎么样？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("salary_distribution"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.citedMetrics[0].bucketOrder").value(1))
                .andExpect(jsonPath("$.data.citedMetrics[0].freshGraduateFriendlyCount").value(20))
                .andExpect(jsonPath("$.data.chartTarget.route").value("/analysis"))
                .andExpect(jsonPath("$.data.chartTarget.tab").value("salary"));

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"北京哪个岗位的薪资最高？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("job_detail_search"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.answer").value(containsString("AI 算法工程师")))
                .andExpect(jsonPath("$.data.answer").value(containsString("45")))
                .andExpect(jsonPath("$.data.citedMetrics[0].city").value("北京"))
                .andExpect(jsonPath("$.data.citedMetrics[0].salaryMax").value(45000))
                .andExpect(jsonPath("$.data.chartTarget.route").value("/jobs"))
                .andExpect(jsonPath("$.data.chartTarget.filters.keyword").value("AI 算法工程师"))
                .andExpect(jsonPath("$.data.chartTarget.filters.city").value("北京"));

        mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"北京的哪个岗位最多？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("job_detail_search"))
                .andExpect(jsonPath("$.data.dataAvailable").value(true))
                .andExpect(jsonPath("$.data.answer").value(containsString("算法工程师")))
                .andExpect(jsonPath("$.data.answer").value(containsString("1")))
                .andExpect(jsonPath("$.data.citedMetrics[0].city").value("北京"))
                .andExpect(jsonPath("$.data.citedMetrics[0].jobCount").value(1))
                .andExpect(jsonPath("$.data.chartTarget.route").value("/jobs"))
                .andExpect(jsonPath("$.data.chartTarget.filters.keyword").value("算法工程师"))
                .andExpect(jsonPath("$.data.chartTarget.filters.city").value("北京"));
    }

    @Test
    void agentMessagesRequireSessionOwner() throws Exception {
        String adminToken = login("admin", "admin-test-password");
        String analystToken = login("analyst", "analyst-test-password");

        String response = mockMvc.perform(post("/api/agent/chat")
                        .header("Authorization", bearer(adminToken))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"大模型岗位常见技能有哪些？\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.intent").value("skill_ranking"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        JsonNode root = objectMapper.readTree(response);
        long sessionId = root.at("/data/sessionId").asLong();

        mockMvc.perform(get("/api/agent/sessions/" + sessionId + "/messages")
                        .header("Authorization", bearer(analystToken)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(containsString("agent session")));
    }

    @Test
    void systemHealthPipelineStagesAndLogFiltersReturnCommercialOpsShape() throws Exception {
        String token = login("admin", "admin-test-password");

        mockMvc.perform(get("/api/system/health").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.mockEnabled").value(true))
                .andExpect(jsonPath("$.data.mockOnDatabaseError").value(false))
                .andExpect(jsonPath("$.data.latestPipelineStatus").value("success"))
                .andExpect(jsonPath("$.data.backendStartedAt").exists())
                .andExpect(jsonPath("$.data.checkedAt").exists());

        mockMvc.perform(get("/api/pipeline/latest").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("success"))
                .andExpect(jsonPath("$.data.observedStageCount").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.expectedStageCount").value(6))
                .andExpect(jsonPath("$.data.warnings[0]").exists())
                .andExpect(jsonPath("$.data.stages[0].stageName").value("clean_jsonl"))
                .andExpect(jsonPath("$.data.stages[0].observed").value(false))
                .andExpect(jsonPath("$.data.stages[4].stageName").value("datax"))
                .andExpect(jsonPath("$.data.stages[4].status").value("success"))
                .andExpect(jsonPath("$.data.stages[5].stageName").value("mariadb"))
                .andExpect(jsonPath("$.data.stages[5].status").value("success"));

        mockMvc.perform(get("/api/pipeline/runs?page=1&pageSize=10").header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.pageSize").value(10))
                .andExpect(jsonPath("$.data.total").value(greaterThanOrEqualTo(1)));

        mockMvc.perform(get("/api/logs/login?page=1&pageSize=10&username=admin&success=true")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.items[0].username").value("admin"))
                .andExpect(jsonPath("$.data.items[0].success").value(true));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"bad-password\"}"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(get("/api/logs/login?page=1&pageSize=10&success=false")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.items[0].success").value(false));

        mockMvc.perform(get("/api/logs/operation?page=1&pageSize=10&moduleName=system&responseStatus=200")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.items[0].moduleName").value("system"))
                .andExpect(jsonPath("$.data.items[0].responseStatus").value(200));

        mockMvc.perform(get("/api/logs/operation?page=1&pageSize=10&responseStatusClass=2")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(greaterThanOrEqualTo(1)))
                .andExpect(jsonPath("$.data.items[0].responseStatus").value(200));
    }

    private String login(String username, String password) throws Exception {
        String response = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).at("/data/token").asText();
    }

    private String register(String username, String password) throws Exception {
        String response = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andReturn()
                .getResponse()
                .getContentAsString();
        return objectMapper.readTree(response).at("/data/token").asText();
    }

    private String bearer(String token) {
        return "Bearer " + token;
    }
}
