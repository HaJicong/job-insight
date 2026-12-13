package com.jobcompass;

import com.jobcompass.security.JwtService;
import com.jobcompass.service.AdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "jc.db-host=127.0.0.1",
        "jc.db-port=1",
        "jc.jwt-secret=integration-test-jwt-secret-key-at-least-32-bytes!",
        "jc.internal-token=integration-test-internal-token",
        "jc.demo-login=false",
        "spring.task.scheduling.enabled=false"
})
@AutoConfigureMockMvc
class BackendSecurityIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JwtService jwt;

    @Autowired
    private AdminService adminService;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Test
    void springContextAndTransactionTemplateWireCleanly() {
        assertNotNull(adminService);
        assertNotNull(transactionTemplate);
    }

    @Test
    void realDispatcherServletBlocksAdminAndInternalPathBypasses() throws Exception {
        String studentJwt = jwt.issue(2L, "stu", "student");

        mvc.perform(get(URI.create("/api/admin;x=1/review/rounds")).header("Authorization", "Bearer " + studentJwt))
                .andExpect(status().isBadRequest());

        mvc.perform(get(URI.create("/api/%61dmin/review/rounds")).header("Authorization", "Bearer " + studentJwt))
                .andExpect(status().isForbidden());

        mvc.perform(post(URI.create("/api/internal;x=1/cache/refresh")).header("Authorization", "Bearer " + studentJwt))
                .andExpect(status().isBadRequest());

        mvc.perform(post(URI.create("/api/%69nternal/cache/refresh")).header("Authorization", "Bearer " + studentJwt))
                .andExpect(status().isForbidden());
    }

    @Test
    void agentValidateEndpointBlocksBacktickAndZeroParenBypasses() throws Exception {
        String studentJwt = jwt.issue(2L, "stu", "student");

        mvc.perform(post("/api/agent/validate")
                        .header("Authorization", "Bearer " + studentJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sql\":\"SELECT `version`() FROM v_q_job LIMIT 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ok").value(false));

        mvc.perform(post("/api/agent/validate")
                        .header("Authorization", "Bearer " + studentJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sql\":\"SELECT current_user FROM v_q_job LIMIT 1\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ok").value(false));

        mvc.perform(post("/api/agent/validate")
                        .header("Authorization", "Bearer " + studentJwt)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sql\":\"SELECT city AS `城市`, COUNT(*) AS `岗位数` FROM v_q_job GROUP BY city LIMIT 10\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.ok").value(true));
    }
}
