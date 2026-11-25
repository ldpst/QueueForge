package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import com.ldpst.queueforge.organization.service.ConfigurationService;
import com.ldpst.queueforge.ticket.model.TicketIssueRequest;
import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.StoredOperationException;
import com.ldpst.queueforge.ticket.service.ClientTicketService;
import com.ldpst.queueforge.ticket.service.OperatorTicketService;
import com.ldpst.queueforge.ticket.service.TicketExpirationService;

@SpringBootTest
@AutoConfigureMockMvc
class OperatorTicketIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ClientTicketService clients;
    @Autowired OperatorTicketService operators;
    @Autowired QueueCommandRepository commands;
    @Autowired TicketExpirationService expiration;
    @Autowired ConfigurationService configuration;
    @Autowired TransactionTemplate transactions;

    @Test
    void assignedWindowListRestoresActiveTicketAndHidesRevokedScope() throws Exception {
        mvc.perform(get("/api/v1/operator/windows")).andExpect(status().isUnauthorized());
        var queue = queue("Europe/Moscow");
        var otherQueue = queue("UTC");
        var operator = account();
        var outsider = account();
        var client = account();
        assign(queue, operator.id());
        assign(otherQueue, outsider.id());
        operator.get("/api/v1/operator/windows?size=1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(queue.window().toString()))
                .andExpect(jsonPath("$.items[0].organizationId").value(queue.organization().toString()))
                .andExpect(jsonPath("$.items[0].branchTimezone").value("Europe/Moscow"))
                .andExpect(jsonPath("$.items[0].serviceIds[0]").value(queue.service().toString()));
        outsider.get("/api/v1/operator/windows")
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(otherQueue.window().toString()));
        operator.get("/api/v1/operator/windows?size=101").andExpect(status().isBadRequest());
        jdbc.update("update queue_services set is_active=false where id=?", queue.service());
        operator.get("/api/v1/operator/windows")
                .andExpect(jsonPath("$.items[0].serviceIds.length()").value(0));
        jdbc.update("update queue_services set is_active=true where id=?", queue.service());
        operator.put("/api/v1/operator/windows/" + queue.window() + "/status", "{\"status\":\"OPEN\"}")
                .andExpect(status().isOk());
        UUID ticket = clients.issue(client.id(), new TicketIssueRequest(queue.branch(), queue.service()),
                "operator-discovery-" + UUID.randomUUID()).id();
        operator.post("/api/v1/operator/windows/" + queue.window() + "/call", "{}")
                .andExpect(status().isOk());
        operator.get("/api/v1/operator/windows")
                .andExpect(jsonPath("$.items[0].currentTicketId").value(ticket.toString()))
                .andExpect(jsonPath("$.items[0].currentTicketStatus").value("CALLED"));
        jdbc.update("update branches set status='DISABLED' where id=?", queue.branch());
        operator.get("/api/v1/operator/windows").andExpect(jsonPath("$.total").value(0));
        jdbc.update("update branches set status='ACTIVE' where id=?", queue.branch());
        jdbc.update("update operator_window_assignments set revoked_at=now() where operator_window_id=?",
                queue.window());
        operator.get("/api/v1/operator/windows").andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void assignedOperatorRunsFullWindowAndTicketCycle() throws Exception {
        var queue = queue("Europe/Moscow");
        var operator = account();
        var outsider = account();
        var client = account();
        var administrator = account();
        assign(queue, operator.id());
        jdbc.update("""
                insert into organization_memberships(user_id,organization_id,role_id,status)
                select ?,?,id,'ACTIVE' from roles where code='ORG_ADMIN'
                """, administrator.id(), queue.organization());
        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select ?,id from roles where code='OPERATOR' on conflict do nothing
                """, outsider.id());
        String root = "/api/v1/operator/windows/" + queue.window();
        operator.post(root + "/call", "{}").andExpect(status().isConflict());
        outsider.put(root + "/status", "{\"status\":\"OPEN\"}")
                .andExpect(status().isNotFound());
        browser().post(root + "/call", "{}").andExpect(status().isUnauthorized());
        operator.put(root + "/status", "{\"status\":\"OPEN\",\"reason\":\"Shift\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("OPEN"));
        operator.post(root + "/call", "{}").andExpect(status().isNoContent());
        operator.post(root + "/call?serviceId=" + UUID.randomUUID(), "{}")
                .andExpect(status().isNotFound());

        UUID ticket = clients.issue(client.id(), new TicketIssueRequest(queue.branch(), queue.service()),
                "operator-full").id();
        operator.post(root + "/call", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ticket.toString()))
                .andExpect(jsonPath("$.status").value("CALLED"))
                .andExpect(jsonPath("$.clientProfileId").doesNotExist());
        operator.put(root + "/status", "{\"status\":\"PAUSED\"}")
                .andExpect(status().isConflict());
        assertThatThrownBy(() -> configuration.setWindowStatus(administrator.id(), queue.organization(),
                queue.branch(), queue.window(), "CLOSED", null))
                .isInstanceOfSatisfying(ConfigurationService.Problem.class,
                        error -> assertThat(error.kind()).isEqualTo(ConfigurationService.ProblemKind.ACTIVE_TICKET));
        operator.post(root + "/call", "{}").andExpect(status().isConflict());
        String ticketRoot = root + "/tickets/" + ticket;
        operator.post(ticketRoot + "/complete", "{}").andExpect(status().isConflict());
        outsider.post(ticketRoot + "/start", "{}").andExpect(status().isNotFound());
        operator.post(ticketRoot + "/start", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("IN_SERVICE"));
        operator.post(ticketRoot + "/skip", "{\"reason\":\"Absent\"}")
                .andExpect(status().isConflict());
        operator.post(ticketRoot + "/complete", "{}").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
        operator.post(ticketRoot + "/complete", "{}").andExpect(status().isConflict());
        operator.put(root + "/status", "{\"status\":\"CLOSED\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLOSED"));
        assertThat(jdbc.queryForList("""
                select coalesce(old_status,'<start>') || '->' || new_status
                from ticket_status_history where ticket_id=?
                """, String.class, ticket)).containsExactlyInAnyOrder("<start>->WAITING", "WAITING->CALLED",
                "CALLED->IN_SERVICE", "IN_SERVICE->COMPLETED");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?",
                Integer.class, ticket)).isEqualTo(4);
        assertThat(jdbc.queryForObject("""
                select count(*) from ticket_status_history where ticket_id=? and changed_by=?
                """, Integer.class, ticket, operator.id())).isEqualTo(2);
        assertThat(jdbc.queryForObject("""
                select count(*) from window_status_intervals
                where operator_window_id=? and changed_by_membership_id is not null
                """, Integer.class, queue.window())).isEqualTo(2);
    }

    @Test
    void skipAndRevocationRejectForeignOrFormerOperator() throws Exception {
        var queue = queue("Europe/Moscow");
        var other = queue("Europe/Moscow");
        var operator = account();
        var client = account();
        UUID membership = assign(queue, operator.id());
        String root = "/api/v1/operator/windows/" + queue.window();
        operator.put(root + "/status", "{\"status\":\"OPEN\"}").andExpect(status().isOk());
        UUID ticket = clients.issue(client.id(), new TicketIssueRequest(queue.branch(), queue.service()),
                "operator-skip").id();
        operator.post(root + "/call?serviceId=" + queue.service(), "{}")
                .andExpect(status().isOk());
        operator.post("/api/v1/operator/windows/" + other.window() + "/tickets/" + ticket + "/skip", "{}")
                .andExpect(status().isNotFound());
        operator.post(root + "/tickets/" + ticket + "/skip", "{\"reason\":\"Absent\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SKIPPED"));
        operator.post(root + "/tickets/" + ticket + "/skip", "{}")
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("""
                select reason from ticket_status_history where ticket_id=? and new_status='SKIPPED'
                """, String.class, ticket)).isEqualTo("Absent");
        jdbc.update("update organization_memberships set status='ENDED',valid_to=now() where id=?", membership);
        operator.post(root + "/call", "{}").andExpect(status().isNotFound());
        operator.put(root + "/status", "{\"status\":\"CLOSED\"}")
                .andExpect(status().isNotFound());
    }

    @Test
    void localDayBlocksOldCallsAndExpirationRechecksState() {
        var pacific = queue("Pacific/Kiritimati");
        var western = queue("America/Los_Angeles");
        Instant beforePacificMidnight = Instant.parse("2026-11-22T09:00:00Z");
        Instant afterPacificMidnight = Instant.parse("2026-11-22T11:00:00Z");
        jdbc.update("update operator_windows set status='OPEN',updated_at=now() where id=?", pacific.window());
        UUID oldPacific = transactions.execute(status -> commands.issueTicket(
                pacific.branch(), pacific.service(), 0, null, beforePacificMidnight).id());
        UUID sameWesternDay = transactions.execute(status -> commands.issueTicket(
                western.branch(), western.service(), 0, null, beforePacificMidnight).id());
        assertThatThrownBy(() -> transactions.execute(status -> commands.callNextTicket(
                pacific.window(), null, afterPacificMidnight)))
                .isInstanceOfSatisfying(StoredOperationException.class,
                        error -> assertThat(error.kind()).isEqualTo(StoredOperationException.Kind.EMPTY_QUEUE));
        UUID currentPacific = transactions.execute(status -> commands.issueTicket(
                pacific.branch(), pacific.service(), 0, null, afterPacificMidnight).id());
        UUID called = transactions.execute(status -> commands.callNextTicket(
                pacific.window(), null, afterPacificMidnight.plusSeconds(1)).id());
        assertThat(called).isEqualTo(currentPacific);
        assertThat(expiration.sweep(afterPacificMidnight.plusSeconds(2))).isGreaterThanOrEqualTo(1);
        assertThat(expiration.sweep(afterPacificMidnight.plusSeconds(2))).isZero();
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, oldPacific))
                .isEqualTo("EXPIRED");
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, currentPacific))
                .isEqualTo("CALLED");
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, sameWesternDay))
                .isEqualTo("WAITING");
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?",
                Integer.class, oldPacific)).isEqualTo(2);
    }

    @Test
    void cancellationAndServiceStartRaceProducesOneLegalTransition() throws Exception {
        var queue = queue("Europe/Moscow");
        var operator = account();
        var client = account();
        assign(queue, operator.id());
        operators.status(operator.id(), queue.window(), "OPEN", null);
        UUID ticket = clients.issue(client.id(), new TicketIssueRequest(queue.branch(), queue.service()),
                "cancel-start-race").id();
        operators.call(operator.id(), queue.window(), null);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var cancel = pool.submit(() -> {
                start.await();
                try {
                    return clients.cancel(client.id(), ticket).status();
                } catch (ClientTicketService.Problem error) {
                    assertThat(error.kind()).isEqualTo(ClientTicketService.ProblemKind.CONFLICT);
                    return "CONFLICT";
                }
            });
            var serve = pool.submit(() -> {
                start.await();
                try {
                    return operators.start(operator.id(), queue.window(), ticket).status();
                } catch (OperatorTicketService.Problem error) {
                    assertThat(error.kind()).isEqualTo(OperatorTicketService.ProblemKind.INVALID_STATE);
                    return "CONFLICT";
                }
            });
            start.countDown();
            assertThat(java.util.List.of(cancel.get(20, TimeUnit.SECONDS), serve.get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder("CONFLICT",
                            jdbc.queryForObject("select status from tickets where id=?", String.class, ticket));
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select count(*) from ticket_status_history where ticket_id=?",
                Integer.class, ticket)).isEqualTo(3);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?",
                Integer.class, ticket)).isEqualTo(3);
    }

    @Test
    void cancellationAndExpirationRaceProducesOneTerminalEvent() throws Exception {
        var queue = queue("Pacific/Kiritimati");
        var client = account();
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?",
                UUID.class, client.id());
        UUID ticket = transactions.execute(status -> commands.issueTicket(queue.branch(), queue.service(),
                0, profile, Instant.now().minusSeconds(172800)).id());
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var cancel = pool.submit(() -> {
                start.await();
                try {
                    clients.cancel(client.id(), ticket);
                } catch (ClientTicketService.Problem error) {
                    assertThat(error.kind()).isEqualTo(ClientTicketService.ProblemKind.CONFLICT);
                }
                return null;
            });
            var expire = pool.submit(() -> {
                start.await();
                expiration.sweep(Instant.now());
                return null;
            });
            start.countDown();
            cancel.get(20, TimeUnit.SECONDS);
            expire.get(20, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.queryForObject("select status from tickets where id=?", String.class, ticket))
                .isIn("CANCELLED", "EXPIRED");
        assertThat(jdbc.queryForObject("select count(*) from ticket_status_history where ticket_id=?",
                Integer.class, ticket)).isEqualTo(2);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id=?",
                Integer.class, ticket)).isEqualTo(2);
    }

    private Queue queue(String timezone) {
        UUID organization = UUID.randomUUID(), branch = UUID.randomUUID();
        UUID service = UUID.randomUUID(), window = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())",
                organization, "Operator " + organization);
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,'Branch','Address',?,'ACTIVE',now(),now())
                """, branch, organization, timezone);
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
        return new Queue(organization, branch, service, window);
    }

    private UUID assign(Queue queue, UUID userId) {
        UUID membership = jdbc.queryForObject("""
                insert into organization_memberships(user_id,organization_id,branch_id,role_id,status)
                select ?,?,?,id,'ACTIVE' from roles where code='OPERATOR' returning id
                """, UUID.class, userId, queue.organization(), queue.branch());
        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select ?,id from roles where code='OPERATOR' on conflict do nothing
                """, userId);
        jdbc.update("""
                insert into operator_window_assignments(membership_id,branch_id,operator_window_id)
                values (?,?,?)
                """, membership, queue.branch(), queue.window());
        return membership;
    }

    private Account account() throws Exception {
        var browser = browser();
        String email = "operator-" + UUID.randomUUID() + "@example.test";
        String registration = "{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD
                + "\",\"displayName\":\"Person\"}";
        String response = browser.post("/api/v1/auth/register", registration)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"" + PASSWORD + "\"}")
                .andExpect(status().isOk());
        return new Account(UUID.fromString(JsonPath.read(response, "$.id")), browser);
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private record Queue(UUID organization, UUID branch, UUID service, UUID window) { }

    private record Account(UUID id, Browser browser) {
        org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
            return browser.get(path);
        }
        org.springframework.test.web.servlet.ResultActions post(String path, String body) throws Exception {
            return browser.post(path, body);
        }
        org.springframework.test.web.servlet.ResultActions put(String path, String body) throws Exception {
            return browser.put(path, body);
        }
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

        private org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .session(session));
        }

        private org.springframework.test.web.servlet.ResultActions put(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }
    }
}
