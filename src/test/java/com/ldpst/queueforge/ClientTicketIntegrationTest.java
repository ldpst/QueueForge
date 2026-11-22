package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

import com.ldpst.queueforge.ticket.model.TicketIssueRequest;
import com.ldpst.queueforge.ticket.service.ClientTicketService;

@SpringBootTest
@AutoConfigureMockMvc
class ClientTicketIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ClientTicketService tickets;

    @Test
    void issueReplayOwnerReadAndCancellationUseStoredRoutines() throws Exception {
        var queue = queue();
        var owner = client();
        var stranger = client();
        var guest = browser();
        String body = body(queue.branch(), queue.service(), "\"priority\":100,\"clientProfileId\":\""
                + jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, stranger.id())
                + "\"");
        guest.issue(body, "guest").andExpect(status().isUnauthorized());
        owner.issue(body, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.Idempotency-Key").exists());
        String response = owner.issue(body, "first").andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("WAITING"))
                .andExpect(jsonPath("$.clientProfileId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(response, "$.id"));
        assertThat(jdbc.queryForObject("select priority from tickets where id=?", Integer.class, id)).isZero();
        assertThat(jdbc.queryForObject("""
                select cp.user_id from tickets t join client_profiles cp on cp.id=t.client_profile_id
                where t.id=?
                """, UUID.class, id)).isEqualTo(owner.id());
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, owner.id());
        assertThatThrownBy(() -> jdbc.update("""
                insert into tickets(branch_id,service_id,client_profile_id,business_date,ticket_number,
                                    sequence_number,status,priority,created_at)
                values (?,?,?,(now() at time zone 'Pacific/Kiritimati')::date,'Q-999',999,'WAITING',0,now())
                """, queue.branch(), queue.service(), profile)).isInstanceOf(DuplicateKeyException.class);
        owner.issue(body, "first").andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()));
        owner.issue(body(queue.branch(), queue.service(), ""), "second")
                .andExpect(status().isConflict());
        owner.issue(body(UUID.randomUUID(), queue.service(), ""), "first")
                .andExpect(status().isConflict());
        stranger.get(id).andExpect(status().isNotFound());
        stranger.cancel(id).andExpect(status().isNotFound());
        owner.get(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));

        owner.cancel(id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        owner.cancel(id).andExpect(status().isConflict());
        owner.issue(body, "first").andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("WAITING"));
        owner.get(id).andExpect(jsonPath("$.status").value("CANCELLED"));
        owner.issue(body(queue.branch(), queue.service(), ""), "second")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.ticketNumber").value("Q-002"));
        assertThat(jdbc.queryForObject("select count(*) from ticket_status_history where ticket_id=?",
                Integer.class, id)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?",
                Integer.class, id)).isEqualTo(2);
    }

    @Test
    void unavailableOrInactiveQueueAndInvalidInputDoNotIssue() throws Exception {
        var queue = queue();
        var owner = client();
        String body = body(queue.branch(), queue.service(), "");
        jdbc.update("update operator_windows set status='CLOSED',updated_at=now() where id=?", queue.window());
        owner.issue(body, "closed").andExpect(status().isConflict());
        jdbc.update("update operator_windows set status='OPEN',updated_at=now() where id=?", queue.window());
        jdbc.update("update queue_services set is_active=false where id=?", queue.service());
        owner.issue(body, "disabled-service").andExpect(status().isNotFound());
        jdbc.update("update queue_services set is_active=true where id=?", queue.service());
        jdbc.update("update organizations set status='DISABLED' where id=?", queue.organization());
        owner.issue(body, "disabled-org").andExpect(status().isNotFound());
        jdbc.update("update organizations set status='ACTIVE' where id=?", queue.organization());
        owner.issue("{\"branchId\":\"" + queue.branch() + "\"}", "missing-service")
                .andExpect(status().isBadRequest());
        owner.issue(body, "bad key with spaces").andExpect(status().isBadRequest());
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?",
                Integer.class, queue.branch())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_issue_requests where user_id=?",
                Integer.class, owner.id())).isZero();
    }

    @Test
    void differentKeysRaceForOneActiveTicket() throws Exception {
        var queue = queue();
        var owner = client();
        var request = new TicketIssueRequest(queue.branch(), queue.service());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> issueAfter(start, owner.id(), request, "race-1"));
            var second = pool.submit(() -> issueAfter(start, owner.id(), request, "race-2"));
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS) + second.get(20, TimeUnit.SECONDS))
                    .isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?",
                Integer.class, queue.branch())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select count(*) from ticket_issue_requests where user_id=?",
                Integer.class, owner.id())).isEqualTo(1);
        assertThat(jdbc.queryForObject("select last_number from ticket_number_counters where branch_id=?",
                Integer.class, queue.branch())).isEqualTo(1);
    }

    @Test
    void sameKeyRaceReturnsOneOriginalTicket() throws Exception {
        var queue = queue();
        var owner = client();
        var request = new TicketIssueRequest(queue.branch(), queue.service());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var first = pool.submit(() -> {
                start.await();
                return tickets.issue(owner.id(), request, "same-key").id();
            });
            var second = pool.submit(() -> {
                start.await();
                return tickets.issue(owner.id(), request, "same-key").id();
            });
            start.countDown();
            assertThat(first.get(20, TimeUnit.SECONDS)).isEqualTo(second.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?", Integer.class,
                queue.branch())).isEqualTo(1);
    }

    @Test
    void failedEventInsertRollsBackTicketCounterAndRequestKey() throws Exception {
        var queue = queue();
        var owner = client();
        var request = new TicketIssueRequest(queue.branch(), queue.service());
        jdbc.execute("""
                create function reject_ticket_event_p41() returns trigger language plpgsql as $$
                begin
                    if new.event_type='TICKET_ISSUED' then
                        raise exception using errcode='23514', message='forced event failure';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger reject_ticket_event_p41 before insert on outbox_events
                for each row execute function reject_ticket_event_p41()
                """);
        try {
            assertThatThrownBy(() -> tickets.issue(owner.id(), request, "rollback"))
                    .isInstanceOf(RuntimeException.class);
        } finally {
            jdbc.execute("drop trigger reject_ticket_event_p41 on outbox_events");
            jdbc.execute("drop function reject_ticket_event_p41()");
        }
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id=?", Integer.class,
                queue.branch())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_number_counters where branch_id=?",
                Integer.class, queue.branch())).isZero();
        assertThat(jdbc.queryForObject("select count(*) from ticket_issue_requests where user_id=?",
                Integer.class, owner.id())).isZero();
        assertThat(tickets.issue(owner.id(), request, "rollback").ticketNumber()).isEqualTo("Q-001");
    }

    private int issueAfter(CountDownLatch start, UUID user, TicketIssueRequest request, String key) throws Exception {
        start.await();
        try {
            tickets.issue(user, request, key);
            return 1;
        } catch (ClientTicketService.Problem conflict) {
            assertThat(conflict.kind()).isEqualTo(ClientTicketService.ProblemKind.CONFLICT);
            return 0;
        }
    }

    private Queue queue() {
        UUID organization = UUID.randomUUID(), branch = UUID.randomUUID();
        UUID service = UUID.randomUUID(), window = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())",
                organization, "Ticket " + organization);
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,'Branch','Address','Pacific/Kiritimati','ACTIVE',now(),now())
                """, branch, organization);
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,is_active,created_at,updated_at)
                values (?,?,'Q','Queue',true,now(),now())
                """, service, branch);
        jdbc.update("""
                insert into operator_windows(id,branch_id,number,status,created_at,updated_at)
                values (?,?,1,'CLOSED',now(),now())
                """, window, branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                window, service);
        jdbc.update("update operator_windows set status='OPEN',updated_at=now() where id=?", window);
        return new Queue(organization, branch, service, window);
    }

    private Client client() throws Exception {
        var browser = browser();
        String email = "ticket-" + UUID.randomUUID() + "@example.test";
        String registration = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Client\"}";
        String response = browser.post("/api/v1/auth/register", registration, null)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"" + PASSWORD + "\"}", null)
                .andExpect(status().isOk());
        return new Client(UUID.fromString(JsonPath.read(response, "$.id")), browser);
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private String body(UUID branch, UUID service, String extra) {
        return "{\"branchId\":\"" + branch + "\",\"serviceId\":\"" + service + "\""
                + (extra.isEmpty() ? "" : "," + extra) + "}";
    }

    private record Queue(UUID organization, UUID branch, UUID service, UUID window) { }

    private record Client(UUID id, Browser browser) {
        org.springframework.test.web.servlet.ResultActions issue(String body, String key) throws Exception {
            return browser.post("/api/v1/tickets", body, key);
        }
        org.springframework.test.web.servlet.ResultActions get(UUID ticket) throws Exception {
            return browser.getTicket(ticket);
        }
        org.springframework.test.web.servlet.ResultActions cancel(UUID ticket) throws Exception {
            return browser.post("/api/v1/tickets/" + ticket + "/cancel", "{}", null);
        }
    }

    private class Browser {
        private final MockHttpSession session;
        private final String token;

        private Browser(MockHttpSession session, String token) {
            this.session = session;
            this.token = token;
        }

        private org.springframework.test.web.servlet.ResultActions post(String path, String body, String key)
                throws Exception {
            var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body);
            if (key != null) request.header("Idempotency-Key", key);
            return mvc.perform(request);
        }

        private org.springframework.test.web.servlet.ResultActions issue(String body, String key) throws Exception {
            return post("/api/v1/tickets", body, key);
        }

        private org.springframework.test.web.servlet.ResultActions getTicket(UUID ticket) throws Exception {
            return mvc.perform(get("/api/v1/tickets/" + ticket).session(session));
        }
    }
}
