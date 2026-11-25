package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class SystemAdministrationIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void systemRoleControlsStatusAndRevokesLiveSessions() throws Exception {
        var admin = account();
        var second = account();
        var target = account();
        mvc.perform(get("/api/v1/system/users")).andExpect(status().isUnauthorized());
        admin.get("/api/v1/system/users").andExpect(status().isForbidden());
        admin.put("/api/v1/system/users/" + target.id + "/status", "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isForbidden());
        grantSystem(admin.id);
        grantSystem(second.id);
        admin.get("/api/v1/system/users?size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1));
        admin.get("/api/v1/system/users?status=ACTIVE&q=unfindable-" + UUID.randomUUID())
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        admin.get("/api/v1/system/users?size=0").andExpect(status().isBadRequest());
        admin.put("/api/v1/system/users/" + admin.id + "/status", "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isConflict());
        admin.put("/api/v1/system/users/" + target.id + "/status", "{\"status\":\"UNKNOWN\"}")
                .andExpect(status().isBadRequest());
        admin.put("/api/v1/system/users/" + target.id + "/status", "{\"status\":\"BLOCKED\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("BLOCKED"));
        target.get("/api/v1/auth/me").andExpect(status().isUnauthorized());
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where entity_id=? and action='USER_STATUS_CHANGED'",
                Integer.class, target.id)).isEqualTo(1);
        admin.put("/api/v1/system/users/" + second.id + "/status", "{\"status\":\"DISABLED\"}")
                .andExpect(status().isOk());
        second.get("/api/v1/system/audit").andExpect(status().isUnauthorized());
        admin.put("/api/v1/system/users/" + second.id + "/status", "{\"status\":\"ACTIVE\"}")
                .andExpect(status().isOk());
    }

    @Test
    void organizationAuditIsScopedAndStatusStopsCommands() throws Exception {
        var system = account();
        var owner = account();
        var outsider = account();
        grantSystem(system.id);
        jdbc.update("update users set email_verified_at=now() where id=?", owner.id);
        String organizationJson = owner.post("/api/v1/admin/organizations",
                "{\"name\":\"P9 " + UUID.randomUUID() + "\",\"description\":\"Test\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID organization = UUID.fromString(JsonPath.read(organizationJson, "$.id"));
        String scoped = "/api/v1/admin/organizations/" + organization + "/audit";
        owner.get(scoped).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        outsider.get(scoped).andExpect(status().isNotFound());
        system.get(scoped).andExpect(status().isNotFound());
        owner.get("/api/v1/system/audit").andExpect(status().isForbidden());
        system.get("/api/v1/system/audit?organizationId=" + organization + "&size=1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        system.get("/api/v1/system/audit?organizationId=" + organization
                + "&from=2020-01-01T00:00:00Z&to=2100-01-01T00:00:00Z")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        system.put("/api/v1/system/organizations/" + organization + "/status",
                "{\"status\":\"DISABLED\"}").andExpect(status().isOk());
        owner.put("/api/v1/admin/organizations/" + organization,
                "{\"name\":\"Disabled\",\"description\":\"No\"}")
                .andExpect(status().isNotFound());
        owner.get(scoped).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2));
        system.get("/api/v1/system/audit?organizationId=" + organization + "&action=ORGANIZATION_STATUS_CHANGED")
                .andExpect(jsonPath("$.total").value(1));
        system.get("/api/v1/system/audit?from=2026-01-02T00:00:00Z&to=2026-01-01T00:00:00Z")
                .andExpect(status().isBadRequest());
        jdbc.update("delete from user_roles where user_id=? and role_id=(select id from roles where code='SYSTEM_ADMIN')",
                system.id);
        system.get("/api/v1/system/audit").andExpect(status().isForbidden());
    }

    @Test
    void profileAndChannelAuditOmitCredentialsAndArePaginated() throws Exception {
        var system = account();
        var client = account();
        grantSystem(system.id);
        client.put("/api/v1/auth/profile",
                "{\"displayName\":\"New\",\"language\":\"en\",\"timezone\":\"UTC\"}")
                .andExpect(status().isOk());
        client.put("/api/v1/notifications/preferences/EMAIL",
                "{\"enabled\":true,\"events\":[\"TICKET_CALLED\"]}")
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where actor_id=? and action='CLIENT_PROFILE_UPDATED'",
                Integer.class, client.id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where actor_id=? and action='NOTIFICATION_PREFERENCE_SAVED'",
                Integer.class, client.id)).isEqualTo(1);
        jdbc.update("""
                insert into audit_logs(actor_id,action,entity_type,entity_id,payload,new_data,created_at)
                values (?,'SECRET_TEST','USER',?,
                    jsonb_build_object('token_hash','sensitive','channel','EMAIL'),
                    jsonb_build_object('email','private@example.test','status','ACTIVE'),now())
                """, client.id, client.id);
        String response = system.get("/api/v1/system/audit?action=SECRET_TEST&actorId=" + client.id + "&size=1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andReturn().getResponse().getContentAsString();
        assertThat(response).contains("EMAIL", "ACTIVE").doesNotContain("sensitive", "private@example.test");
    }

    @Test
    void operationalMetricsAndRequestIdsAreProtected() throws Exception {
        mvc.perform(get("/actuator/health").header("X-Request-ID", "p10-check"))
                .andExpect(status().isOk()).andExpect(header().string("X-Request-ID", "p10-check"));
        mvc.perform(get("/api/v1/system/metrics")).andExpect(status().isUnauthorized());
        var account = account();
        account.get("/api/v1/system/metrics").andExpect(status().isForbidden());
        grantSystem(account.id);
        account.get("/api/v1/system/metrics").andExpect(status().isOk())
                .andExpect(jsonPath("$.readyOutbox").isNumber())
                .andExpect(jsonPath("$.oldestReadyOutboxSeconds").isNumber())
                .andExpect(jsonPath("$.waitingTickets").isNumber());
        mvc.perform(get("/actuator/health").header("X-Request-ID", "x".repeat(65)))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Request-ID", org.hamcrest.Matchers.matchesPattern(
                        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")));
    }

    @Test
    void openApiDocumentsCurrentRoutesAndCookieAuthentication() throws Exception {
        String document = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<java.util.Map<String, Object>>read(document, "$.paths")).hasSizeGreaterThanOrEqualTo(58);
        assertThat(JsonPath.<java.util.Map<String, Object>>read(document,
                "$.paths['/api/v1/tickets'].post")).isNotNull();
        assertThat(JsonPath.<java.util.Map<String, Object>>read(document,
                "$.paths['/api/v1/system/metrics'].get")).isNotNull();
        assertThat(JsonPath.<java.util.Map<String, Object>>read(document,
                "$.paths['/api/v1/auth/logout'].post.responses['204']")).isNotNull();
        assertThat(JsonPath.<String>read(document, "$.components.securitySchemes.sessionCookie.name"))
                .isEqualTo("JSESSIONID");
    }

    private void grantSystem(UUID id) {
        jdbc.update("insert into user_roles(user_id,role_id) select ?,id from roles where code='SYSTEM_ADMIN'", id);
    }

    private Account account() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        var session = (MockHttpSession) response.getRequest().getSession(false);
        String csrf = JsonPath.read(response.getResponse().getContentAsString(), "$.token");
        String email = "system-" + UUID.randomUUID() + "@example.test";
        var account = new Account(null, session, csrf);
        String body = account.post("/api/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\",\"displayName\":\"Test\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        account.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\"}").andExpect(status().isOk());
        return new Account(UUID.fromString(JsonPath.read(body, "$.id")), session, csrf);
    }

    private class Account {
        final UUID id;
        final MockHttpSession session;
        final String csrf;
        Account(UUID id, MockHttpSession session, String csrf) {
            this.id = id;
            this.session = session;
            this.csrf = csrf;
        }
        ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).session(session));
        }
        ResultActions post(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }
        ResultActions put(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                    .session(session).header("X-CSRF-TOKEN", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }
    }

}
