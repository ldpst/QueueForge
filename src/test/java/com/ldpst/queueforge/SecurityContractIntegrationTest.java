package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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

@SpringBootTest(properties = "CORS_ALLOWED_ORIGINS=http://localhost:5173,https://queueforge.example")
@AutoConfigureMockMvc
class SecurityContractIntegrationTest {
    private static final String ORIGIN = "http://localhost:5173";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void packagedFrontendRoutesOpenWithoutOpeningApiPaths() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk());
        mvc.perform(get("/login")).andExpect(status().isOk())
                .andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/organizations/00000000-0000-0000-0000-000000000001/branches/"
                + "00000000-0000-0000-0000-000000000002/board"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/app/tickets/00000000-0000-0000-0000-000000000001"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/app/notifications"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/admin/organizations/00000000-0000-0000-0000-000000000001/staff"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/operator/windows/00000000-0000-0000-0000-000000000001"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/admin/organizations/00000000-0000-0000-0000-000000000001/analytics"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/admin/organizations/00000000-0000-0000-0000-000000000001/audit"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/system/users"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/system/metrics"))
                .andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/api/v1/system/metrics")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/not-a-route")).andExpect(status().isUnauthorized());
    }

    @Test
    void allowedPreflightAndCredentialRequestKeepCsrfProtection() throws Exception {
        mvc.perform(options("/api/v1/auth/register")
                .header("Origin", ORIGIN)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-csrf-token"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));

        mvc.perform(options("/api/v1/tickets")
                .header("Origin", ORIGIN)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "content-type,x-csrf-token,idempotency-key"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
                .andExpect(header().string("Access-Control-Allow-Headers",
                        org.hamcrest.Matchers.containsStringIgnoringCase("Idempotency-Key")));

        var csrfResponse = mvc.perform(get("/api/v1/auth/csrf").header("Origin", ORIGIN))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN))
                .andReturn();
        var session = (MockHttpSession) csrfResponse.getRequest().getSession(false);
        String token = JsonPath.read(csrfResponse.getResponse().getContentAsString(), "$.token");
        String email = email();
        mvc.perform(post("/api/v1/auth/register").session(session).header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(registration(email)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/register").session(session).header("Origin", ORIGIN)
                .header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).content(registration(email)))
                .andExpect(status().isCreated())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGIN));
    }

    @Test
    void foreignOriginIsRejectedWithoutPermissiveHeaders() throws Exception {
        mvc.perform(options("/api/v1/auth/login")
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mvc.perform(get("/api/v1/auth/csrf").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void fieldAndJsonErrorsDoNotEchoSubmittedSecrets() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf")).andReturn();
        var session = (MockHttpSession) response.getRequest().getSession(false);
        String token = JsonPath.read(response.getResponse().getContentAsString(), "$.token");
        String invalid = """
                {"email":"bad","password":"secret123","displayName":""}
                """;
        var result = mvc.perform(post("/api/v1/auth/register").session(session)
                .header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).content(invalid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.email").exists())
                .andExpect(jsonPath("$.fieldErrors.password").exists())
                .andExpect(jsonPath("$.fieldErrors.displayName").exists())
                .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("secret123");

        var malformed = mvc.perform(post("/api/v1/auth/login").session(session)
                .header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"x@example.test\",\"password\":\"private-value\","))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Malformed JSON body"))
                .andReturn();
        assertThat(malformed.getResponse().getContentAsString()).doesNotContain("private-value");
        mvc.perform(get("/api/v1/organizations?page=bad"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.page").exists());
    }

    @Test
    void guestClientAndSystemRoleFollowCurrentRouteMatrix() throws Exception {
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/audit")).andExpect(status().isUnauthorized());

        var guestCsrf = mvc.perform(get("/api/v1/auth/csrf")).andReturn();
        mvc.perform(post("/api/v1/auth/logout")
                .session((MockHttpSession) guestCsrf.getRequest().getSession(false))
                .header("X-CSRF-TOKEN", (String) JsonPath.read(
                        guestCsrf.getResponse().getContentAsString(), "$.token")))
                .andExpect(status().isNoContent());

        var response = mvc.perform(get("/api/v1/auth/csrf")).andReturn();
        var session = (MockHttpSession) response.getRequest().getSession(false);
        String token = JsonPath.read(response.getResponse().getContentAsString(), "$.token");
        String email = email();
        mvc.perform(post("/api/v1/auth/register").session(session).header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).content(registration(email)))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/auth/login").session(session).header("X-CSRF-TOKEN", token)
                .contentType(MediaType.APPLICATION_JSON).content(login(email)))
                .andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/audit").session(session)).andExpect(status().isForbidden());

        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select u.id,r.id from users u,roles r where u.email=? and r.code='SYSTEM_ADMIN'
                """, email);
        jdbc.update("update users set auth_version=auth_version+1 where email=?", email);
        mvc.perform(get("/api/v1/auth/me").session(session)).andExpect(status().isUnauthorized());
        var newResponse = mvc.perform(get("/api/v1/auth/csrf")).andReturn();
        var newSession = (MockHttpSession) newResponse.getRequest().getSession(false);
        String newToken = JsonPath.read(newResponse.getResponse().getContentAsString(), "$.token");
        mvc.perform(post("/api/v1/auth/login").session(newSession).header("X-CSRF-TOKEN", newToken)
                .contentType(MediaType.APPLICATION_JSON).content(login(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles").isArray());
        mvc.perform(get("/api/v1/admin/audit").session(newSession)).andExpect(status().isForbidden());
    }

    private String email() {
        return "security-" + UUID.randomUUID() + "@example.test";
    }

    private String registration(String email) {
        return "{\"email\":\"%s\",\"password\":\"a-good-password-123\",\"displayName\":\"Client\"}"
                .formatted(email);
    }

    private String login(String email) {
        return "{\"email\":\"%s\",\"password\":\"a-good-password-123\"}".formatted(email);
    }
}
