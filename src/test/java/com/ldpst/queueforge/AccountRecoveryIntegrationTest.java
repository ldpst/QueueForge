package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@Import(AccountRecoveryIntegrationTest.MailTestConfig.class)
class AccountRecoveryIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";
    private static final String NEW_PASSWORD = "a-new-password-456";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired CapturingMailSender mail;

    @BeforeEach
    void clearMail() {
        mail.messages.clear();
        mail.failNext.set(false);
    }

    @Test
    void shortConfirmationCodeIsAccountScopedAndRateLimited() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        browser.post("/api/v1/auth/register", registration(email)).andExpect(status().isCreated());
        await(() -> mail.messages.size() == 1);
        String code = lastToken();
        String wrong = code.equals("000000") ? "000001" : "000000";
        browser.post("/api/v1/auth/email/confirm", confirmationBody(uniqueEmail(), code))
                .andExpect(status().isBadRequest());
        for (int attempt = 0; attempt < 4; attempt++) {
            browser.post("/api/v1/auth/email/confirm", confirmationBody(email, wrong))
                    .andExpect(status().isBadRequest());
        }
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, wrong))
                .andExpect(status().isTooManyRequests());
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, code))
                .andExpect(status().isTooManyRequests());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select email_verified_at is null from users where email=?",
                Boolean.class, email)).isTrue();
        String key = digest("confirm-email:" + email);
        jdbc.update("update login_rate_limits set locked_until=now()-interval '1 second' where email_key=?", key);
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email.toUpperCase(java.util.Locale.ROOT), code))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from login_rate_limits where email_key=?",
                Integer.class, key)).isZero();
    }

    @Test
    void equalCodesWithLeadingZerosCanBelongToDifferentAccounts() throws Exception {
        var browser = browser();
        for (int index = 0; index < 2; index++) {
            String email = uniqueEmail();
            String id = JsonPath.read(browser.post("/api/v1/auth/register", registration(email))
                    .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
            UUID tokenId = jdbc.queryForObject("select id from account_tokens where user_id=? and consumed_at is null",
                    UUID.class, UUID.fromString(id));
            jdbc.update("update account_tokens set token_hash=? where id=?", digest(id + ":" + tokenId + ":000042"), tokenId);
            browser.post("/api/v1/auth/email/confirm", confirmationBody(email, "000042"))
                    .andExpect(status().isNoContent());
        }
    }

    private String digest(String value) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    @Test
    void registrationSendsHashedSingleUseConfirmationToken() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        String id = JsonPath.read(browser.post("/api/v1/auth/register", registration(email))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.emailVerified").value(false))
                .andExpect(jsonPath("$.token").doesNotExist())
                .andReturn().getResponse().getContentAsString(), "$.id");
        await(() -> mail.messages.size() == 1);
        assertThat(mail.messages).hasSize(1);
        assertThat(mail.messages.getFirst().getTo()).containsExactly(email);
        String token = lastToken();
        assertThat(token).matches("[0-9]{6}");
        assertThat(jdbc.queryForObject("select token_hash from account_tokens where user_id=?", String.class,
                UUID.fromString(id)).trim()).doesNotContain(token).hasSize(64);
        browser.post("/api/v1/auth/password/reset", reset(token, NEW_PASSWORD))
                .andExpect(status().isBadRequest());

        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, token))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select email_verified_at is not null from users where id=?", Boolean.class,
                UUID.fromString(id))).isTrue();
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, token))
                .andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/auth/me").session(browser.session))
                .andExpect(jsonPath("$.emailVerified").value(true));
    }

    @Test
    void expiredAndReplacedConfirmationTokensAreRejected() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        browser.post("/api/v1/auth/register", registration(email)).andExpect(status().isCreated());
        await(() -> mail.messages.size() == 1);
        String oldToken = lastToken();
        jdbc.update("""
                update account_tokens set expires_at=now()-interval '1 second',
                    created_at=now()-interval '2 minutes'
                where purpose='VERIFY_EMAIL' and consumed_at is null
                  and user_id=(select id from users where email=?)
                """, email);
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, oldToken)).andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, "unknown-token"))
                .andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/email/confirmation/request", "{}")
                .andExpect(status().isUnauthorized());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        browser.post("/api/v1/auth/email/confirmation/request", "{}")
                .andExpect(status().isAccepted());
        await(() -> mail.messages.size() == 2);
        assertThat(mail.messages).hasSize(2);
        String newToken = lastToken();
        assertThat(newToken).isNotEqualTo(oldToken);
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, oldToken)).andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/email/confirm", confirmationBody(email, newToken)).andExpect(status().isNoContent());
    }

    @Test
    void resetHidesAccountExistenceAndRevokesExistingSessions() throws Exception {
        String email = uniqueEmail();
        var first = browser();
        var second = browser();
        first.post("/api/v1/auth/register", registration(email)).andExpect(status().isCreated());
        await(() -> mail.messages.size() == 1);
        first.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        second.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        int before = mail.messages.size();
        String knownResponse = first.post("/api/v1/auth/password/forgot", emailBody(email))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        String unknownResponse = first.post("/api/v1/auth/password/forgot", emailBody(uniqueEmail()))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
        assertThat(knownResponse).isEqualTo(unknownResponse);
        await(() -> mail.messages.size() == before + 1);
        assertThat(mail.messages).hasSize(before + 1);
        String token = lastToken();
        first.post("/api/v1/auth/password/reset", reset(token, NEW_PASSWORD))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select password_hash from users where email=?", String.class, email))
                .startsWith("$2").doesNotContain(NEW_PASSWORD);
        mvc.perform(get("/api/v1/auth/me").session(first.session)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/me").session(second.session)).andExpect(status().isUnauthorized());
        var fresh = browser();
        fresh.post("/api/v1/auth/password/reset", reset(token, PASSWORD))
                .andExpect(status().isBadRequest());
        fresh.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isUnauthorized());
        fresh.post("/api/v1/auth/login", login(email, NEW_PASSWORD)).andExpect(status().isOk());
    }

    @Test
    void invalidResetDoesNotChangePasswordAndCooldownPreventsMailFlood() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        browser.post("/api/v1/auth/register", registration(email)).andExpect(status().isCreated());
        await(() -> mail.messages.size() == 1);
        browser.post("/api/v1/auth/password/forgot", emailBody(email)).andExpect(status().isAccepted());
        await(() -> mail.messages.size() == 2);
        String token = lastToken();
        int before = mail.messages.size();
        browser.post("/api/v1/auth/password/forgot", emailBody(email)).andExpect(status().isAccepted());
        assertThat(mail.messages).hasSize(before);
        browser.post("/api/v1/auth/password/reset", reset(token, "short"))
                .andExpect(status().isBadRequest());
        jdbc.update("""
                update account_tokens set expires_at=now()-interval '1 second',
                    created_at=now()-interval '1 hour'
                where purpose='RESET_PASSWORD' and user_id=(select id from users where email=?)
                """, email);
        browser.post("/api/v1/auth/password/reset", reset(token, NEW_PASSWORD))
                .andExpect(status().isBadRequest());
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
    }

    @Test
    void smtpFailureKeepsAccountAndAllowsLaterConfirmationRequest() throws Exception {
        var browser = browser();
        String email = uniqueEmail();
        mail.failNext.set(true);
        browser.post("/api/v1/auth/register", registration(email)).andExpect(status().isCreated());
        await(() -> !mail.failNext.get());
        assertThat(mail.messages).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from users where email=?", Integer.class, email))
                .isEqualTo(1);
        browser.post("/api/v1/auth/login", login(email, PASSWORD)).andExpect(status().isOk());
        jdbc.update("""
                update account_tokens set created_at=now()-interval '2 minutes'
                where purpose='VERIFY_EMAIL' and user_id=(select id from users where email=?)
                """, email);
        browser.post("/api/v1/auth/email/confirmation/request", "{}")
                .andExpect(status().isAccepted());
        await(() -> mail.messages.size() == 1);
        assertThat(mail.messages).hasSize(1);
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private String lastToken() {
        String body = mail.messages.getLast().getText();
        return body.substring(body.indexOf(": ") + 2, body.indexOf('\n'));
    }

    private void await(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(condition.getAsBoolean()).isTrue();
    }

    private String registration(String email) {
        return """
                {"email":"%s","password":"%s","displayName":"Client"}
                """.formatted(email, PASSWORD);
    }

    private String login(String email, String password) {
        return """
                {"email":"%s","password":"%s"}
                """.formatted(email, password);
    }

    private String emailBody(String email) {
        return "{\"email\":\"%s\"}".formatted(email);
    }

    private String confirmationBody(String email, String token) {
        return "{\"email\":\"%s\",\"token\":\"%s\"}".formatted(email, token);
    }

    private String reset(String token, String password) {
        return "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, password);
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
                    .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body));
        }
    }

    @TestConfiguration
    static class MailTestConfig {
        @Bean
        CapturingMailSender capturingMailSender() {
            return new CapturingMailSender();
        }
    }

    static class CapturingMailSender extends JavaMailSenderImpl {
        final List<SimpleMailMessage> messages = new CopyOnWriteArrayList<>();
        final AtomicBoolean failNext = new AtomicBoolean();

        @Override
        public void send(SimpleMailMessage... messages) {
            if (failNext.getAndSet(false)) throw new MailSendException("local SMTP test failure");
            this.messages.addAll(List.of(messages));
        }
    }
}
