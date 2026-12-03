package io.github.jackyyhhjj.followup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = "DEMO_PASSWORD=demo-local")
@AutoConfigureMockMvc
@ActiveProfiles({"local", "demo"})
class WorkflowIntegrationTest {
    private static final String PASSWORD = "demo-local";

    @Autowired MockMvc api;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient jdbc;

    @Test
    void anonymousRequestReturnsJsonAndCorrelationId() throws Exception {
        api.perform(get("/api/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").isString())
                .andExpect(header().exists("X-Request-ID"));
        api.perform(get("/api/me").with(httpBasic("patient1", "invalid")))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.message").isString());
        api.perform(get("/api/me").with(httpBasic("patient1", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("PATIENT"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
    }

    @Test
    void completeWorkflowWritesScopedHistory() throws Exception {
        long id = createTask("完整流程");
        mutate("patient1", id, "submit", 0, "患者示例反馈")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUBMITTED"))
                .andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.patientNote").value("患者示例反馈"))
                .andExpect(jsonPath("$.events[1].action").value("SUBMITTED"));

        mutate("doctor1", id, "complete", 1, "医生核对并归档")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.doctorNote").value("医生核对并归档"));

        details("admin", id).andExpect(status().isOk())
                .andExpect(jsonPath("$.events.length()").value(3))
                .andExpect(jsonPath("$.events[0].action").value("CREATED"))
                .andExpect(jsonPath("$.events[1].action").value("SUBMITTED"))
                .andExpect(jsonPath("$.events[2].action").value("COMPLETED"))
                .andExpect(jsonPath("$.events[2].actorName").isString())
                .andExpect(jsonPath("$.events[2].createdAt").isString());
    }

    @Test
    void listsAndDetailsEnforceOwnership() throws Exception {
        long id = createTask("记录范围");
        api.perform(get("/api/follow-ups").with(httpBasic("patient1", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].patientId", everyItem(is(1))));
        api.perform(get("/api/follow-ups").with(httpBasic("doctor2", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].patientId", everyItem(is(2))));
        api.perform(get("/api/follow-ups").with(httpBasic("admin", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].patientId", hasItems(1, 2)));
        api.perform(get("/api/patients").with(httpBasic("doctor1", PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[*].id", everyItem(is(1))));
        details("patient2", id).andExpect(status().isNotFound());
        details("doctor2", id).andExpect(status().isNotFound());
        mutate("patient2", id, "submit", 0, "无权提交").andExpect(status().isNotFound());
        mutate("doctor2", id, "complete", 0, "无权结案").andExpect(status().isNotFound());
        create("doctor2", 1, "无权预约").andExpect(status().isNotFound());
    }

    @Test
    void roleBoundariesRejectAdministrativeAndPatientWrites() throws Exception {
        long id = createTask("角色边界");
        create("patient1", 1, "只读").andExpect(status().isForbidden());
        mutate("admin", id, "submit", 0, "只读").andExpect(status().isForbidden());
        mutate("admin", id, "complete", 0, "只读").andExpect(status().isForbidden());
        api.perform(get("/api/patients").with(httpBasic("patient1", PASSWORD)))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message").isString());
    }

    @Test
    void rejectsMalformedInputBeforeChangingState() throws Exception {
        long id = createTask("数据校验");
        create("doctor1", 1, "  ").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").isString());
        mutate("patient1", id, "submit", 0, " ").andExpect(status().isBadRequest());
        mutate("patient1", id, "submit", -1, "无效版本").andExpect(status().isBadRequest());
        api.perform(post("/api/follow-ups/{id}/submit", id)
                        .with(httpBasic("patient1", PASSWORD))
                        .contentType(MediaType.TEXT_PLAIN).content("raw"))
                .andExpect(status().isUnsupportedMediaType());
        details("patient1", id).andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.events.length()").value(1));
    }

    @Test
    void staleOrRepeatedRequestsLeaveOneAuditEventPerTransition() throws Exception {
        long id = createTask("版本冲突");
        mutate("doctor1", id, "complete", 0, "尝试提前结案").andExpect(status().isConflict());
        mutate("patient1", id, "submit", 9, "陈旧的版本号").andExpect(status().isConflict());
        mutate("patient1", id, "submit", 0, "第一份反馈").andExpect(status().isOk());
        mutate("patient1", id, "submit", 0, "重复提交").andExpect(status().isConflict());
        details("doctor1", id).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.patientNote").value("第一份反馈"))
                .andExpect(jsonPath("$.events.length()").value(2));
    }

    @Test
    void concurrentSubmissionsAllowOneWinner() throws Exception {
        long id = createTask("并发提交");
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(() -> submitAfter(start, id, "并发反馈甲"));
            var second = workers.submit(() -> submitAfter(start, id, "并发反馈乙"));
            start.countDown();
            assertThat(java.util.List.of(first.get(12, TimeUnit.SECONDS), second.get(12, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        details("admin", id).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.events.length()").value(2));
    }

    @Test
    void databaseAuditFailureRollsBackTheStateChange() throws Exception {
        long id = createTask("审计回滚");
        jdbc.sql("""
                INSERT INTO follow_up_audit (follow_up_id, actor_id, action)
                VALUES (:id, 1, 'SUBMITTED')
                """).param("id", id).update();

        mutate("patient1", id, "submit", 0, "验证写入失败后回滚")
                .andExpect(status().isInternalServerError()).andExpect(jsonPath("$.message").isString());
        details("patient1", id).andExpect(jsonPath("$.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.patientNote").isEmpty());
    }

    private ResultActions create(String username, long patientId, String topic) throws Exception {
        return api.perform(post("/api/follow-ups").with(httpBasic(username, PASSWORD))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("patientId", patientId, "topic", topic,
                        "dueDate", LocalDate.of(2027, 1, 15).toString()))));
    }

    private long createTask(String topic) throws Exception {
        byte[] body = create("doctor1", 1, topic).andExpect(status().isCreated())
                .andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.events[0].action").value("CREATED"))
                .andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).get("id").asLong();
    }

    private ResultActions details(String username, long id) throws Exception {
        return api.perform(get("/api/follow-ups/{id}", id).with(httpBasic(username, PASSWORD)));
    }

    private ResultActions mutate(String username, long id, String action, int version, String note) throws Exception {
        return api.perform(post("/api/follow-ups/{id}/{action}", id, action).with(httpBasic(username, PASSWORD))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("note", note, "version", version))));
    }

    private int submitAfter(CountDownLatch start, long id, String note) throws Exception {
        if (!start.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("Concurrent requests did not start");
        }
        return mutate("patient1", id, "submit", 0, note).andReturn().getResponse().getStatus();
    }
}
