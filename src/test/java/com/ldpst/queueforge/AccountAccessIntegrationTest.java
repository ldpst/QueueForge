package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

@SpringBootTest
@AutoConfigureMockMvc
class AccountAccessIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void registerLoginMeLogoutAndCaseInsensitiveUniqueness() throws Exception {
        String email = uniqueEmail();
        var browser = browser();
        String registeredId = JsonPath.read(browser.post("/api/v1/auth/register", registration(email.toUpperCase(), PASSWORD))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roles[0]").value("CLIENT"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("select email from users where id=?", String.class, UUID.fromString(registeredId)))
                .isEqualTo(email);
        assertThat(jdbc.queryForObject("select password_hash from users where id=?", String.class, UUID.fromString(registeredId)))
                .startsWith("$2").isNotEqualTo(PASSWORD);
        assertThat(jdbc.queryForObject("select count(*) from client_profiles where user_id=?", Integer.class,
                UUID.fromString(registeredId))).isEqualTo(1);
        browser.post("/api/v1/auth/register", registration(email, PASSWORD))
                .andExpect(status().isConflict());

        String beforeLogin = browser.session.getId();
        browser.post("/api/v1/auth/login", login(email, PASSWORD))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(registeredId));
        assertThat(browser.session.getId()).isNotEqualTo(beforeLogin);
        mvc.perform(get("/api/v1/auth/me").session(browser.session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(registeredId));
        assertThat(jdbc.queryForObject("select last_login_at is not null from users where id=?", Boolean.class,
                UUID.fromString(registeredId))).isTrue();
        browser.post("/api/v1/auth/logout", "{}")
                .andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/auth/me").session(browser.session))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void twoSessionsAreIsolatedAndAccountBlockOrVersionChangeRevokesAccess() throws Exception {
        var first = browser();
        var second = browser();
        String firstId = JsonPath.read(first.post("/api/v1/auth/register", registration(uniqueEmail(), PASSWORD))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String secondEmail = uniqueEmail();
        String secondId = JsonPath.read(second.post("/api/v1/auth/register", registration(secondEmail, PASSWORD))
                .andReturn().getResponse().getContentAsString(), "$.id");
        String firstEmail = jdbc.queryForObject("select email from users where id=?", String.class, UUID.fromString(firstId));
        first.post("/api/v1/auth/login", login(firstEmail, PASSWORD)).andExpect(status().isOk());
        second.post("/api/v1/auth/login", login(secondEmail, PASSWORD)).andExpect(status().isOk());

        mvc.perform(get("/api/v1/auth/me").session(first.session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(firstId));
        mvc.perform(get("/api/v1/auth/me").session(second.session))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(secondId));

        jdbc.update("update users set status='BLOCKED' where id=?", UUID.fromString(firstId));
        mvc.perform(get("/api/v1/auth/me").session(first.session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(second.session)).andExpect(status().isOk());

        jdbc.update("update users set auth_version=auth_version+1 where id=?", UUID.fromString(secondId));
        mvc.perform(get("/api/v1/auth/me").session(second.session)).andExpect(status().isUnauthorized());
    }

    @Test
    void csrfAndDefaultDenyProtectUnsafeEndpoints() throws Exception {
        String email = uniqueEmail();
        mvc.perform(options("/api/v1/auth/login")
                .header("Origin", "https://foreign.example")
                .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registration(email, PASSWORD))).andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from users where email=?", Integer.class, email)).isZero();
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/organizations")).andExpect(status().isOk());
        var browser = browser();
        browser.post("/api/v1/organizations", "{}").andExpect(status().isUnauthorized());
        browser.post("/api/v1/auth/register", registration(email, PASSWORD)).andExpect(status().isCreated());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        browser.post("/api/v1/organizations", "{}").andExpect(status().isForbidden());
    }

    @Test
    void wrongPasswordRateLimitAlsoAppliesToUnknownAccounts() throws Exception {
        String email = uniqueEmail();
        var browser = browser();
        browser.post("/api/v1/auth/register", registration(email, PASSWORD)).andExpect(status().isCreated());
        for (int i = 0; i < 4; i++) {
            browser.post("/api/v1/auth/login", login(email, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
        browser.post("/api/v1/auth/login", login(email, "wrong-password"))
                .andExpect(status().isTooManyRequests());
        browser.post("/api/v1/auth/login", login(email, PASSWORD))
                .andExpect(status().isTooManyRequests());

        String unknown = uniqueEmail();
        for (int i = 0; i < 4; i++) {
            browser.post("/api/v1/auth/login", login(unknown, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
        browser.post("/api/v1/auth/login", login(unknown, "wrong-password"))
                .andExpect(status().isTooManyRequests());
        assertThat(jdbc.queryForObject("select count(*) from login_rate_limits where locked_until > now()", Integer.class))
                .isGreaterThanOrEqualTo(2);
    }

    @Test
    void invalidInputAndRoleInjectionDoNotCreatePrivilege() throws Exception {
        var browser = browser();
        browser.post("/api/v1/auth/register", registration(uniqueEmail(), "short"))
                .andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/register", registration(uniqueEmail(), "я".repeat(40)))
                .andExpect(status().isBadRequest());
        String email = uniqueEmail();
        browser.post("/api/v1/auth/register", """
                {"email":"%s","password":"%s","displayName":"Client","roles":["SYSTEM_ADMIN"]}
                """.formatted(email, PASSWORD)).andExpect(status().isCreated());
        assertThat(jdbc.queryForList("""
                select r.code from user_roles ur join roles r on r.id=ur.role_id
                join users u on u.id=ur.user_id where u.email=?
                """, String.class, email)).containsExactly("CLIENT");
    }

    @Test
    void profileValidationIdentifiesSemanticFieldErrors() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        browser.post("/api/v1/auth/register", registration(email, PASSWORD)).andExpect(status().isCreated());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());

        browser.put("/api/v1/auth/profile", """
                {"displayName":"Client","language":"ru","timezone":"Mars/Olympus"}
                """).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.timezone").value("Invalid timezone"));
        browser.put("/api/v1/auth/profile", """
                {"displayName":"Client","language":"invalid-language","timezone":"UTC"}
                """).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.language").value("Invalid language"));
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private String registration(String email, String password) {
        return """
                {"email":"%s","password":"%s","displayName":"Client"}
                """.formatted(email, password);
    }

    private String login(String email, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }

    private String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@example.test";
    }

    private class Browser {
        private final MockHttpSession session;
        private final String token;

        private Browser(MockHttpSession session, String token) {
            this.session = session;
            this.token = token;
        }

        private org.springframework.test.web.servlet.ResultActions post(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }

        private org.springframework.test.web.servlet.ResultActions put(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }
    }
}
