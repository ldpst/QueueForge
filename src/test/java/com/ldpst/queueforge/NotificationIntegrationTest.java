package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import com.ldpst.queueforge.notification.service.NotificationService;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "TELEGRAM_BOT_USERNAME=QueueForgeTestBot",
        "TELEGRAM_WEBHOOK_SECRET=test_webhook_secret_123"
})
class NotificationIntegrationTest {
    private static final String PREF = "/api/v1/notifications/preferences";
    private static final String WEBHOOK = "/api/v1/integrations/telegram/webhook";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired NotificationService notifications;

    @Test
    void preferencesHaveExplicitScopeAndChannelReadiness() throws Exception {
        var client = account();
        var other = account();
        UUID organization = UUID.randomUUID();
        jdbc.update("""
                insert into organizations(id,name,status,created_at,updated_at)
                values (?,?,'ACTIVE',now(),now())
                """, organization, "Notification " + organization);

        client.get("/api/v1/auth/profile")
                .andExpect(jsonPath("$.language").value("ru"))
                .andExpect(jsonPath("$.timezone").value("Europe/Moscow"))
                .andExpect(jsonPath("$.emailVerified").value(false));
        client.put("/api/v1/auth/profile", """
                {"displayName":" New Name ","language":"en-US","timezone":"Asia/Tokyo"}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("New Name"))
                .andExpect(jsonPath("$.timezone").value("Asia/Tokyo"));
        client.get("/api/v1/auth/me").andExpect(jsonPath("$.displayName").value("New Name"));
        other.get("/api/v1/auth/profile").andExpect(jsonPath("$.timezone").value("Europe/Moscow"));
        client.put("/api/v1/auth/profile", """
                {"displayName":"Bad","language":"en-US","timezone":"Invalid/Zone"}
                """).andExpect(status().isBadRequest());
        client.put("/api/v1/auth/profile", """
                {"displayName":"Bad","language":"invalid","timezone":"Asia/Tokyo"}
                """).andExpect(status().isBadRequest());
        client.get("/api/v1/auth/profile").andExpect(jsonPath("$.displayName").value("New Name"));

        mvc.perform(get(PREF)).andExpect(status().isUnauthorized());
        client.get(PREF).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].channel").value("EMAIL"))
                .andExpect(jsonPath("$[0].source").value("DEFAULT"))
                .andExpect(jsonPath("$[0].enabled").value(false))
                .andExpect(jsonPath("$[0].ready").value(false))
                .andExpect(jsonPath("$[1].ready").value(false));
        client.put(PREF + "/EMAIL", """
                {"enabled":true,"events":["TICKET_ISSUED","TICKET_CALLED"]}
                """).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("GLOBAL"))
                .andExpect(jsonPath("$.ready").value(false));
        client.get(PREF + "?organizationId=" + organization)
                .andExpect(jsonPath("$[0].source").value("GLOBAL"))
                .andExpect(jsonPath("$[0].events.length()").value(2));
        client.put(PREF + "/EMAIL", """
                {"organizationId":"%s","enabled":false,"events":["TICKET_CALLED"]}
                """.formatted(organization)).andExpect(status().isOk())
                .andExpect(jsonPath("$.source").value("ORGANIZATION"))
                .andExpect(jsonPath("$.enabled").value(false));
        client.get(PREF).andExpect(jsonPath("$[0].enabled").value(true));
        other.get(PREF + "?organizationId=" + organization)
                .andExpect(jsonPath("$[0].source").value("DEFAULT"));
        jdbc.update("update users set email_verified_at=now() where id=?", client.id);
        client.get(PREF).andExpect(jsonPath("$[0].ready").value(true));
        client.delete(PREF + "/EMAIL?organizationId=" + organization).andExpect(status().isNoContent());
        client.get(PREF + "?organizationId=" + organization)
                .andExpect(jsonPath("$[0].source").value("GLOBAL"))
                .andExpect(jsonPath("$[0].enabled").value(true));
        client.delete(PREF + "/EMAIL").andExpect(status().isNoContent());
        client.get(PREF).andExpect(jsonPath("$[0].source").value("DEFAULT"));

        client.put(PREF + "/SMS", "{\"enabled\":true,\"events\":[\"TICKET_CALLED\"]}")
                .andExpect(status().isBadRequest());
        client.put(PREF + "/EMAIL", "{\"enabled\":true,\"events\":[\"UNKNOWN\"]}")
                .andExpect(status().isBadRequest());
        client.put(PREF + "/EMAIL", "{\"enabled\":true,\"events\":[\"TICKET_CALLED\",\"TICKET_CALLED\"]}")
                .andExpect(status().isBadRequest());
        client.put(PREF + "/EMAIL", "{\"enabled\":true,\"events\":[]}")
                .andExpect(status().isBadRequest());
        client.put(PREF + "/EMAIL", "{\"enabled\":true,\"events\":[\"TICKET_CALLED\"],\"organizationId\":\""
                + UUID.randomUUID() + "\"}").andExpect(status().isNotFound());
        client.put(PREF + "/EMAIL", "{\"enabled\":true,\"events\":[\"TICKET_CALLED\"]}")
                .andExpect(status().isOk());
        assertThat(jdbc.queryForObject("select count(*) from notification_preferences where client_profile_id=(select id from client_profiles where user_id=?)", Integer.class, client.id))
                .isEqualTo(1);
    }

    @Test
    void telegramLinkIsHashedSingleUsePrivateAndRevocable() throws Exception {
        var client = account();
        var other = account();
        long firstChat = ThreadLocalRandom.current().nextLong(10_000_000_000L, 20_000_000_000L);
        long secondChat = firstChat + 1;
        long expiredChat = firstChat + 2;
        client.get("/api/v1/notifications/telegram").andExpect(jsonPath("$.linked").value(false));
        String url = JsonPath.read(client.post("/api/v1/notifications/telegram/link", "{}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.url");
        String token = url.substring(url.indexOf("?start=") + 7);
        assertThat(url).startsWith("https://t.me/QueueForgeTestBot?start=");
        assertThat(token).hasSize(43);
        assertThat(jdbc.queryForObject("select token_hash from account_tokens where user_id=? and purpose='LINK_TELEGRAM'", String.class, client.id).trim())
                .hasSize(64).doesNotContain(token);
        client.post("/api/v1/notifications/telegram/link", "{}").andExpect(status().isTooManyRequests());
        webhook(null, update(firstChat, token, "private", firstChat)).andExpect(status().isUnauthorized());
        webhook("wrong", update(firstChat, token, "private", firstChat)).andExpect(status().isUnauthorized());
        webhook("test_webhook_secret_123", update(firstChat, token, "group", firstChat))
                .andExpect(status().isNoContent());
        webhook("test_webhook_secret_123", update(firstChat, token, "private", secondChat))
                .andExpect(status().isNoContent());
        webhook("test_webhook_secret_123", update(firstChat, "invalid", "private", firstChat))
                .andExpect(status().isNoContent());
        webhook("test_webhook_secret_123", update(firstChat, token, "private", firstChat))
                .andExpect(status().isOk()).andExpect(jsonPath("$.method").value("sendMessage"))
                .andExpect(jsonPath("$.chat_id").value(firstChat));
        client.get("/api/v1/notifications/telegram")
                .andExpect(jsonPath("$.linked").value(true))
                .andExpect(jsonPath("$.username").value("test_user"))
                .andExpect(jsonPath("$.chatId").doesNotExist());
        client.put(PREF + "/TELEGRAM", "{\"enabled\":true,\"events\":[\"QUEUE_ADVANCED\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(true));
        webhook("test_webhook_secret_123", update(firstChat, token, "private", firstChat))
                .andExpect(status().isNoContent());

        String otherUrl = JsonPath.read(other.post("/api/v1/notifications/telegram/link", "{}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.url");
        String otherToken = otherUrl.substring(otherUrl.indexOf("?start=") + 7);
        webhook("test_webhook_secret_123", update(firstChat, otherToken, "private", firstChat))
                .andExpect(status().isNoContent());
        other.get("/api/v1/notifications/telegram").andExpect(jsonPath("$.linked").value(false));
        webhook("test_webhook_secret_123", update(secondChat, otherToken, "private", secondChat))
                .andExpect(status().isOk());
        client.delete("/api/v1/notifications/telegram").andExpect(status().isNoContent());
        client.get("/api/v1/notifications/telegram").andExpect(jsonPath("$.linked").value(false));
        client.get(PREF).andExpect(jsonPath("$[1].ready").value(false));
        assertThat(jdbc.queryForObject("select count(*) from telegram_bindings where telegram_chat_id=?", Integer.class, firstChat))
                .isZero();

        String nextUrl = JsonPath.read(client.post("/api/v1/notifications/telegram/link", "{}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.url");
        String expired = nextUrl.substring(nextUrl.indexOf("?start=") + 7);
        jdbc.update("update account_tokens set created_at=now()-interval '2 minutes', expires_at=now()-interval '1 second' where user_id=? and purpose='LINK_TELEGRAM' and consumed_at is null", client.id);
        webhook("test_webhook_secret_123", update(expiredChat, expired, "private", expiredChat))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from telegram_bindings where telegram_chat_id=?", Integer.class, expiredChat))
                .isZero();
        client.delete("/api/v1/notifications/telegram").andExpect(status().isNoContent());
        webhook("test_webhook_secret_123", update(expiredChat, expired, "private", expiredChat))
                .andExpect(status().isNoContent());
        String pendingUrl = JsonPath.read(client.post("/api/v1/notifications/telegram/link", "{}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.url");
        String pending = pendingUrl.substring(pendingUrl.indexOf("?start=") + 7);
        client.delete("/api/v1/notifications/telegram").andExpect(status().isNoContent());
        webhook("test_webhook_secret_123", update(expiredChat, pending, "private", expiredChat))
                .andExpect(status().isNoContent());
        assertThat(jdbc.queryForObject("select count(*) from telegram_bindings where client_profile_id=(select id from client_profiles where user_id=?)", Integer.class, client.id))
                .isZero();
    }

    @Test
    void simultaneousWebhookCallsConsumeTokenOnlyOnce() throws Exception {
        var client = account();
        long chatId = ThreadLocalRandom.current().nextLong(20_000_000_000L, 30_000_000_000L);
        String url = JsonPath.read(client.post("/api/v1/notifications/telegram/link", "{}")
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.url");
        String token = url.substring(url.indexOf("?start=") + 7);
        var update = Map.<String, Object>of("message", Map.of(
                "chat", Map.of("id", chatId, "type", "private"),
                "from", Map.of("id", chatId), "text", "/start " + token));
        var gate = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> { gate.await(); return notifications.webhook(update); });
            var second = executor.submit(() -> { gate.await(); return notifications.webhook(update); });
            gate.countDown();
            long successes = (first.get(10, TimeUnit.SECONDS) == null ? 0 : 1)
                    + (second.get(10, TimeUnit.SECONDS) == null ? 0 : 1);
            assertThat(successes).isEqualTo(1);
        }
        assertThat(jdbc.queryForObject("select count(*) from telegram_bindings where client_profile_id=(select id from client_profiles where user_id=?)", Integer.class, client.id))
                .isEqualTo(1);
    }

    private ResultActions webhook(String secret, String body) throws Exception {
        var request = post(WEBHOOK).contentType(MediaType.APPLICATION_JSON).content(body);
        if (secret != null) request.header("X-Telegram-Bot-Api-Secret-Token", secret);
        return mvc.perform(request);
    }

    private String update(long chatId, String token, String type, long sender) {
        return """
                {"message":{"chat":{"id":%d,"type":"%s"},"from":{"id":%d,"username":"test_user"},"text":"/start %s"}}
                """.formatted(chatId, type, sender, token);
    }

    private Account account() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        var browser = new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
        String email = "notification-" + UUID.randomUUID() + "@example.test";
        String body = browser.post("/api/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\",\"displayName\":\"Client\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\"}").andExpect(status().isOk());
        return new Account(UUID.fromString(JsonPath.read(body, "$.id")), browser);
    }

    private record Account(UUID id, Browser browser) {
        ResultActions get(String path) throws Exception { return browser.get(path); }
        ResultActions put(String path, String body) throws Exception { return browser.put(path, body); }
        ResultActions post(String path, String body) throws Exception { return browser.post(path, body); }
        ResultActions delete(String path) throws Exception { return browser.delete(path); }
    }

    private class Browser {
        final MockHttpSession session;
        final String csrf;
        Browser(MockHttpSession session, String csrf) { this.session = session; this.csrf = csrf; }
        ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).session(session));
        }
        ResultActions put(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                    .session(session).header("X-CSRF-TOKEN", csrf).contentType(MediaType.APPLICATION_JSON).content(body));
        }
        ResultActions post(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", csrf).contentType(MediaType.APPLICATION_JSON).content(body));
        }
        ResultActions delete(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path)
                    .session(session).header("X-CSRF-TOKEN", csrf));
        }
    }
}
