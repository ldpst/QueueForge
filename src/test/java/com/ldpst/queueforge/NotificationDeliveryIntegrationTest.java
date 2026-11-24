package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;

import com.ldpst.queueforge.notification.repository.DeliveryRepository;
import com.ldpst.queueforge.notification.service.NotificationDispatchService;
import com.ldpst.queueforge.notification.service.NotificationWorkService;
import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;

@SpringBootTest
@Import(NotificationDeliveryIntegrationTest.MailConfig.class)
class NotificationDeliveryIntegrationTest {
    private static final AtomicInteger TELEGRAM_STATUS = new AtomicInteger(200);
    private static final List<String> TELEGRAM_BODIES = new CopyOnWriteArrayList<>();
    private static final HttpServer TELEGRAM = startTelegram();

    @Autowired JdbcTemplate jdbc;
    @Autowired QueueCommandRepository commands;
    @Autowired TransactionTemplate transactions;
    @Autowired NotificationWorkService work;
    @Autowired NotificationDispatchService delivery;
    @Autowired DeliveryRepository repository;
    @Autowired CapturingMailSender mail;

    @DynamicPropertySource
    static void telegramProperties(DynamicPropertyRegistry properties) {
        properties.add("TELEGRAM_BOT_TOKEN", () -> "fake-token");
        properties.add("TELEGRAM_API_BASE", () -> "http://127.0.0.1:" + TELEGRAM.getAddress().getPort());
    }

    @AfterAll static void stopTelegram() { TELEGRAM.stop(0); }

    @BeforeEach void reset() {
        jdbc.update("""
                update notifications set status='CANCELLED'
                where organization_id in (select id from organizations where name like 'Delivery %')
                  and status in ('PENDING','SENDING')
                """);
        jdbc.update("""
                update outbox_events set status='PUBLISHED',published_at=now()
                where organization_id in (select id from organizations where name like 'Delivery %')
                  and status in ('NEW','FAILED')
                """);
        mail.messages.clear();
        mail.inTransaction.clear();
        mail.failures.set(0);
        TELEGRAM_BODIES.clear();
        TELEGRAM_STATUS.set(200);
    }

    @Test
    void committedOutboxCreatesOneTaskPerReadyChannelAndSendsOutsideTicketTransaction() {
        var fixture = fixture(true, true);
        UUID ticket = issue(fixture);
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=?", Integer.class, ticket))
                .isZero();
        drainOutbox();
        assertThat(jdbc.queryForList("select template_code || ':' || channel from notifications where ticket_id=? order by template_code,channel", String.class, ticket))
                .containsExactly("QUEUE_ADVANCED:EMAIL", "QUEUE_ADVANCED:TELEGRAM",
                        "TICKET_ISSUED:EMAIL", "TICKET_ISSUED:TELEGRAM");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and event_type='QUEUE_ADVANCED'", Integer.class, ticket))
                .isEqualTo(1);
        jdbc.update("update outbox_events set status='NEW',published_at=null where aggregate_id=?", ticket);
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=?", Integer.class, ticket))
                .isEqualTo(4);
        drainDeliveries();
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=? and status='SENT'", Integer.class, ticket))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("select count(*) from notification_attempts a join notifications n on n.id=a.notification_id where n.ticket_id=? and a.outcome='SENT'", Integer.class, ticket))
                .isEqualTo(4);
        assertThat(mail.messages).hasSize(2);
        assertThat(mail.inTransaction).containsExactly(false, false);
        assertThat(TELEGRAM_BODIES).hasSize(2).allSatisfy(body ->
                assertThat(body).contains("chat_id").contains("text"));
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and status='PUBLISHED'", Integer.class, ticket))
                .isEqualTo(2);
    }

    @Test
    void overrideAndContactReadinessFilterTasksAndChangesAreRechecked() {
        var fixture = fixture(false, false);
        UUID ticket = issue(fixture);
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=?", Integer.class, ticket))
                .isZero();
        jdbc.update("update users set email_verified_at=now() where id=?", fixture.user());
        jdbc.update("""
                insert into telegram_bindings(client_profile_id,telegram_chat_id,verification_status,verified_at)
                values (?,?,'VERIFIED',now())
                """, fixture.profile(), fixture.chatId());
        jdbc.update("""
                insert into notification_preferences(client_profile_id,organization_id,channel,enabled,events)
                values (?,?,'EMAIL',false,array['TICKET_CALLED']::varchar[])
                """, fixture.profile(), fixture.organization());
        call(fixture);
        drainOutbox();
        assertThat(jdbc.queryForList("select channel from notifications where ticket_id=? and template_code='TICKET_CALLED'", String.class, ticket))
                .containsExactly("TELEGRAM");
        jdbc.update("delete from telegram_bindings where client_profile_id=?", fixture.profile());
        drainDeliveries();
        assertThat(jdbc.queryForObject("select status from notifications where ticket_id=? and template_code='TICKET_CALLED'", String.class, ticket))
                .isEqualTo("CANCELLED");
        assertThat(TELEGRAM_BODIES).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from notification_attempts a join notifications n on n.id=a.notification_id where n.ticket_id=? and a.outcome='CANCELLED'", Integer.class, ticket))
                .isPositive();
    }

    @Test
    void retriesAreBoundedAndEveryAttemptIsRecorded() {
        var fixture = fixture(true, true);
        UUID ticket = issue(fixture);
        drainOutbox();
        jdbc.update("update notifications set status='CANCELLED' where ticket_id=? and template_code='QUEUE_ADVANCED'", ticket);
        TELEGRAM_STATUS.set(503);
        mail.failures.set(3);
        drainDeliveries();
        assertThat(jdbc.queryForObject("select status from notifications where ticket_id=? and template_code='TICKET_ISSUED' and channel='EMAIL'", String.class, ticket))
                .isEqualTo("PENDING");
        assertThat(jdbc.queryForObject("select count(*) from notification_attempts a join notifications n on n.id=a.notification_id where n.ticket_id=? and a.outcome='RETRY'", Integer.class, ticket))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select min(next_attempt_at)>now() from notifications where ticket_id=? and status='PENDING'", Boolean.class, ticket))
                .isTrue();
        for (int attempt = 2; attempt <= 3; attempt++) {
            jdbc.update("update notifications set next_attempt_at=now()-interval '1 second' where ticket_id=? and status='PENDING'", ticket);
            drainDeliveries();
        }
        assertThat(jdbc.queryForList("select status from notifications where ticket_id=? and template_code='TICKET_ISSUED' order by channel", String.class, ticket))
                .containsExactly("FAILED", "FAILED");
        assertThat(jdbc.queryForObject("select count(*) from notification_attempts a join notifications n on n.id=a.notification_id where n.ticket_id=? and a.outcome='FAILED'", Integer.class, ticket))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, ticket))
                .isEqualTo("WAITING");
        assertThat(TELEGRAM_BODIES).hasSize(3);
    }

    @Test
    void expiredLeaseIsRecordedThenRetriedAndQueueAdvanceIsOncePerTicket() {
        var fixture = fixture(true, false);
        UUID ticket = issue(fixture);
        drainOutbox();
        jdbc.update("update notifications set status='CANCELLED' where ticket_id=? and template_code='QUEUE_ADVANCED'", ticket);
        var claimed = repository.claim();
        assertThat(claimed).isNotNull();
        jdbc.update("update notifications set lease_until=now()-interval '1 second' where id=?", claimed.id());
        assertThat(delivery.recoverOne()).isTrue();
        assertThat(jdbc.queryForObject("select outcome from notification_attempts where notification_id=?", String.class, claimed.id()))
                .isEqualTo("RETRY");
        jdbc.update("update notifications set next_attempt_at=now()-interval '1 second' where id=?", claimed.id());
        assertThat(delivery.dispatchOne()).isTrue();
        assertThat(jdbc.queryForList("select outcome from notification_attempts where notification_id=? order by attempt_no", String.class, claimed.id()))
                .containsExactly("RETRY", "SENT");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and event_type='QUEUE_ADVANCED'", Integer.class, ticket))
                .isEqualTo(1);
    }

    @Test
    void cancellationEventSurvivesOldTaskCancellationAndPermanentTelegramError() {
        var fixture = fixture(true, true);
        UUID ticket = issue(fixture);
        drainOutbox();
        transactions.executeWithoutResult(status -> commands.cancelClientTicket(ticket, fixture.user(), Instant.now()));
        drainOutbox();
        TELEGRAM_STATUS.set(400);
        drainDeliveries();
        assertThat(jdbc.queryForList("select status from notifications where ticket_id=? and template_code='TICKET_CANCELLED' order by channel", String.class, ticket))
                .containsExactly("SENT", "FAILED");
        assertThat(jdbc.queryForObject("select attempt_count from notifications where ticket_id=? and template_code='TICKET_CANCELLED' and channel='TELEGRAM'", Integer.class, ticket))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=? and template_code in ('TICKET_ISSUED','QUEUE_ADVANCED') and status='CANCELLED'", Integer.class, ticket))
                .isEqualTo(4);
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, ticket))
                .isEqualTo("CANCELLED");
    }

    @Test
    void fourthTicketGetsOneAdvanceOnlyAfterFirstCall() {
        var fixture = fixture(true, false);
        Instant issuedAt = Instant.now().minusSeconds(10);
        for (int i=0;i<3;i++) {
            issue(fixture, issuedAt.plusSeconds(i));
            if (i<2) fixture = anotherClient(fixture);
        }
        var fourth = anotherClient(fixture);
        UUID fourthTicket = issue(fourth, issuedAt.plusSeconds(3));
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and event_type='QUEUE_ADVANCED'", Integer.class, fourthTicket))
                .isZero();
        call(fixture);
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and event_type='QUEUE_ADVANCED'", Integer.class, fourthTicket))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=? and template_code='QUEUE_ADVANCED' and channel='EMAIL'", Integer.class, fourthTicket))
                .isEqualTo(1);
        jdbc.update("update outbox_events set status='NEW',published_at=null where branch_id=? and event_type='TICKET_CALLED'", fourth.branch());
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=? and event_type='QUEUE_ADVANCED'", Integer.class, fourthTicket))
                .isEqualTo(1);
    }

    @Test
    void availableAndScheduledTimesAreRespected() {
        var fixture = fixture(true, false);
        UUID ticket = issue(fixture);
        jdbc.update("update outbox_events set available_at=now()+interval '1 day' where aggregate_id=?", ticket);
        drainOutbox();
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=?", Integer.class, ticket))
                .isZero();
        jdbc.update("update outbox_events set available_at=now()-interval '1 second' where aggregate_id=?", ticket);
        drainOutbox();
        jdbc.update("update notifications set status='CANCELLED' where ticket_id=? and template_code='QUEUE_ADVANCED'", ticket);
        jdbc.update("update notifications set scheduled_at=now()+interval '1 day' where ticket_id=? and template_code='TICKET_ISSUED'", ticket);
        assertThat(delivery.dispatchOne()).isFalse();
        jdbc.update("update notifications set scheduled_at=now()-interval '1 second' where ticket_id=? and template_code='TICKET_ISSUED'", ticket);
        assertThat(delivery.dispatchOne()).isTrue();
        assertThat(jdbc.queryForObject("select status from notifications where ticket_id=? and template_code='TICKET_ISSUED'", String.class, ticket))
                .isEqualTo("SENT");
    }

    @Test
    void failedMaterializationRollsBackAndOutboxIsRetried() {
        drainOutbox();
        var fixture = fixture(true, false);
        UUID ticket = issue(fixture);
        UUID event = jdbc.queryForObject("select id from outbox_events where aggregate_id=? and event_type='TICKET_ISSUED'", UUID.class, ticket);
        jdbc.execute("""
                create function p8_reject_notification() returns trigger language plpgsql as $$
                begin raise exception 'forced failure' using errcode='23514'; end $$
                """);
        jdbc.execute("""
                create trigger p8_reject_notification before insert on notifications
                for each row execute function p8_reject_notification()
                """);
        try {
            assertThatThrownBy(work::processOne)
                    .isInstanceOf(NotificationWorkService.FailedEvent.class);
            assertThat(jdbc.queryForObject("select status from outbox_events where id=?", String.class, event))
                    .isEqualTo("NEW");
            assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=?", Integer.class, ticket))
                    .isZero();
            work.defer(event);
            assertThat(jdbc.queryForObject("select status||':'||retry_count from outbox_events where id=?", String.class, event))
                    .isEqualTo("FAILED:1");
            assertThat(jdbc.queryForObject("select available_at>now() from outbox_events where id=?", Boolean.class, event))
                    .isTrue();
        } finally {
            jdbc.execute("drop trigger p8_reject_notification on notifications");
            jdbc.execute("drop function p8_reject_notification()");
        }
        jdbc.update("update outbox_events set available_at=now()-interval '1 second' where id=?", event);
        drainOutbox();
        assertThat(jdbc.queryForObject("select status from outbox_events where id=?", String.class, event))
                .isEqualTo("PUBLISHED");
        assertThat(jdbc.queryForObject("select count(*) from notifications where ticket_id=? and template_code='TICKET_ISSUED'", Integer.class, ticket))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, ticket))
                .isEqualTo("WAITING");
    }

    private Fixture fixture(boolean verifiedEmail, boolean telegram) {
        UUID org=UUID.randomUUID(), branch=UUID.randomUUID(), service=UUID.randomUUID();
        UUID window=UUID.randomUUID(), user=UUID.randomUUID(), profile=UUID.randomUUID();
        long chatId = Math.abs(UUID.randomUUID().getMostSignificantBits() % 1_000_000_000_000L) + 1;
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())",
                org, "Delivery " + org);
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,?,'Address','Europe/Moscow','ACTIVE',now(),now())
                """, branch, org, "Branch " + branch);
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,is_active,created_at,updated_at)
                values (?,?,'P8','Service',true,now(),now())
                """, service, branch);
        jdbc.update("""
                insert into operator_windows(id,branch_id,number,status,created_at,updated_at)
                values (?,?,1,'OPEN',now(),now())
                """, window, branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                window, service);
        jdbc.update("""
                insert into users(id,email,display_name,email_verified_at)
                values (?,?,?,case when ? then now() else null end)
                """, user, "delivery-" + user + "@example.test", "Client", verifiedEmail);
        jdbc.update("insert into client_profiles(id,user_id,full_name) values (?,?,'Client')", profile, user);
        for (String channel : List.of("EMAIL", "TELEGRAM")) {
            jdbc.update("""
                    insert into notification_preferences(client_profile_id,channel,enabled,events)
                    values (?,?,true,array['TICKET_ISSUED','TICKET_CALLED','TICKET_CANCELLED','QUEUE_ADVANCED']::varchar[])
                    """, profile, channel);
        }
        if (telegram) jdbc.update("""
                insert into telegram_bindings(client_profile_id,telegram_chat_id,verification_status,verified_at)
                values (?,?,'VERIFIED',now())
                """, profile, chatId);
        return new Fixture(org,branch,service,window,user,profile,chatId);
    }

    private UUID issue(Fixture fixture) {
        return issue(fixture, Instant.now());
    }

    private UUID issue(Fixture fixture, Instant at) {
        return transactions.execute(status -> commands.issueTicket(fixture.branch(), fixture.service(),
                0, fixture.profile(), at).id());
    }

    private Fixture anotherClient(Fixture base) {
        UUID user=UUID.randomUUID(), profile=UUID.randomUUID();
        jdbc.update("insert into users(id,email,display_name,email_verified_at) values (?,?,?,now())",
                user, "delivery-" + user + "@example.test", "Client");
        jdbc.update("insert into client_profiles(id,user_id,full_name) values (?,?,'Client')", profile, user);
        jdbc.update("""
                insert into notification_preferences(client_profile_id,channel,enabled,events)
                values (?,'EMAIL',true,array['TICKET_ISSUED','TICKET_CALLED','TICKET_CANCELLED','QUEUE_ADVANCED']::varchar[])
                """, profile);
        return new Fixture(base.organization(),base.branch(),base.service(),base.window(),user,profile,0);
    }

    private void call(Fixture fixture) {
        transactions.executeWithoutResult(status -> commands.callNextTicket(fixture.window(), fixture.service(), Instant.now()));
    }

    private void drainOutbox() { for (int i=0;i<1000 && work.processOne();i++) { } }
    private void drainDeliveries() { for (int i=0;i<1000 && delivery.dispatchOne();i++) { } }

    private record Fixture(UUID organization, UUID branch, UUID service, UUID window,
                           UUID user, UUID profile, long chatId) { }

    private static HttpServer startTelegram() {
        try {
            var server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
            server.createContext("/botfake-token/sendMessage", exchange -> {
                TELEGRAM_BODIES.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                int status = TELEGRAM_STATUS.get();
                byte[] body = (status == 200 ? "{\"ok\":true,\"result\":{\"message_id\":123}}"
                        : "{\"ok\":false}").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(status, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException error) { throw new IllegalStateException(error); }
    }

    @TestConfiguration static class MailConfig {
        @Bean CapturingMailSender capturingMailSender() { return new CapturingMailSender(); }
    }

    static class CapturingMailSender extends JavaMailSenderImpl {
        final List<SimpleMailMessage> messages = new CopyOnWriteArrayList<>();
        final List<Boolean> inTransaction = new CopyOnWriteArrayList<>();
        final AtomicInteger failures = new AtomicInteger();
        @Override public void send(SimpleMailMessage... messages) {
            inTransaction.add(TransactionSynchronizationManager.isActualTransactionActive());
            if (failures.getAndUpdate(value -> Math.max(0,value-1)) > 0)
                throw new MailSendException("local SMTP failure");
            this.messages.addAll(List.of(messages));
        }
    }
}
