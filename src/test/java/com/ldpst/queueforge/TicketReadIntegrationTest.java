package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.service.TicketReadService;

@SpringBootTest
@AutoConfigureMockMvc
class TicketReadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired QueueCommandRepository commands;
    @Autowired TransactionTemplate transactions;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired TicketReadService reads;

    @Test
    void clientListsDetailsEstimateAndPublicBoardFollowQueueTransitions() throws Exception {
        var queue = queue(10);
        var first = client();
        var second = client();
        var guest = browser();
        UUID one = first.issue(queue, "one");
        UUID two = second.issue(queue, "two");

        first.get("/api/v1/tickets/" + one).andExpect(status().isOk())
                .andExpect(jsonPath("$.organizationName").value("Read organization " + queue.org))
                .andExpect(jsonPath("$.branchTimezone").value("Pacific/Kiritimati"))
                .andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(0));
        second.get("/api/v1/tickets/" + two).andExpect(jsonPath("$.queuePosition").value(2))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(10));
        second.get("/api/v1/tickets/" + one).andExpect(status().isNotFound());
        guest.get("/api/v1/tickets").andExpect(status().isUnauthorized());
        first.get("/api/v1/tickets?scope=active&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(one.toString()));
        second.get("/api/v1/tickets?scope=history").andExpect(jsonPath("$.total").value(0));
        second.get("/api/v1/tickets?scope=history&status=WAITING").andExpect(status().isBadRequest());
        second.get("/api/v1/tickets?scope=unknown").andExpect(status().isBadRequest());
        second.get("/api/v1/tickets?scope=active&status=WAITING%27%2C%27CALLED")
                .andExpect(status().isBadRequest());
        second.get("/api/v1/tickets?page=-1").andExpect(status().isBadRequest());
        second.get("/api/v1/tickets?size=101").andExpect(status().isBadRequest());

        String boardPath = "/api/v1/organizations/" + queue.org + "/branches/" + queue.branch + "/board";
        String board = guest.get(boardPath + "?size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.waitingTickets.total").value(2))
                .andExpect(jsonPath("$.waitingTickets.items.length()").value(1))
                .andExpect(jsonPath("$.services.items[0].waitingCount").value(2))
                .andExpect(jsonPath("$.windows.items[0].status").value("OPEN"))
                .andReturn().getResponse().getContentAsString();
        assertThat(board).doesNotContain(first.email, second.email, one.toString(), two.toString(),
                "clientProfileId", "userId");
        guest.get(boardPath + "?size=1&page=1").andExpect(jsonPath("$.waitingTickets.items.length()").value(1));
        guest.get(boardPath + "?size=0").andExpect(status().isBadRequest());

        transactions.executeWithoutResult(tx -> commands.callNextTicket(queue.window, queue.service, Instant.now()));
        guest.get(boardPath).andExpect(jsonPath("$.waitingTickets.total").value(1))
                .andExpect(jsonPath("$.windows.items[0].currentTicketNumber").value("Q-001"))
                .andExpect(jsonPath("$.windows.items[0].currentTicketStatus").value("CALLED"));
        first.get("/api/v1/tickets/" + one).andExpect(jsonPath("$.status").value("CALLED"))
                .andExpect(jsonPath("$.windowNumber").value(1))
                .andExpect(jsonPath("$.estimateUnavailableReason").value("NOT_WAITING"));
        second.get("/api/v1/tickets/" + two).andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(10));

        second.post("/api/v1/tickets/" + two + "/cancel", "{}").andExpect(status().isOk());
        second.get("/api/v1/tickets?scope=history&status=CANCELLED")
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(two.toString()));
        second.get("/api/v1/tickets?scope=active").andExpect(jsonPath("$.total").value(0));
        first.get("/api/v1/tickets?scope=history").andExpect(jsonPath("$.total").value(0));
        guest.get(boardPath).andExpect(jsonPath("$.waitingTickets.total").value(0));
        jdbc.update("update organizations set status='DISABLED' where id=?", queue.org);
        guest.get(boardPath).andExpect(status().isNotFound());
        first.get("/api/v1/tickets/" + one).andExpect(jsonPath("$.status").value("CALLED"));
    }

    @Test
    void unavailableEstimateHasReasonAndHistoryIncludesAllTerminalOutcomes() throws Exception {
        var queue = queue(null);
        var owner = client();
        UUID ticket = owner.issue(queue, "no-duration");
        owner.get("/api/v1/tickets/" + ticket).andExpect(jsonPath("$.queuePosition").value(1))
                .andExpect(jsonPath("$.estimateUnavailableReason").value("NO_DURATION_DATA"))
                .andExpect(jsonPath("$.estimatedWaitMinutes").doesNotExist());
        jdbc.update("update operator_windows set status='CLOSED' where id=?", queue.window);
        owner.get("/api/v1/tickets/" + ticket).andExpect(jsonPath("$.estimateUnavailableReason")
                .value("NO_OPEN_WINDOW"));
        jdbc.update("update queue_services set is_active=false where id=?", queue.service);
        owner.get("/api/v1/tickets/" + ticket).andExpect(jsonPath("$.estimateUnavailableReason")
                .value("QUEUE_INACTIVE"));
        jdbc.update("update queue_services set is_active=true where id=?", queue.service);
        jdbc.update("update organizations set status='DISABLED' where id=?", queue.org);
        owner.get("/api/v1/tickets/" + ticket).andExpect(jsonPath("$.estimateUnavailableReason")
                .value("QUEUE_INACTIVE"));
        jdbc.update("update organizations set status='ACTIVE' where id=?", queue.org);
        owner.post("/api/v1/tickets/" + ticket + "/cancel", "{}").andExpect(status().isOk());
        jdbc.update("update operator_windows set status='OPEN' where id=?", queue.window);
        UUID skipped = owner.issue(queue, "skip");
        transactions.executeWithoutResult(tx -> {
            commands.callNextTicket(queue.window, queue.service, Instant.now());
            commands.transitionTicket(skipped, "SKIPPED", "no show", null, Instant.now());
        });
        UUID completed = owner.issue(queue, "complete");
        transactions.executeWithoutResult(tx -> {
            Instant now = Instant.now();
            commands.callNextTicket(queue.window, queue.service, now);
            commands.transitionTicket(completed, "IN_SERVICE", null, null, now.plusSeconds(1));
            commands.transitionTicket(completed, "COMPLETED", null, null, now.plusSeconds(2));
        });
        var observedFirst = client();
        var observedSecond = client();
        observedFirst.issue(queue, "observed-first");
        UUID observed = observedSecond.issue(queue, "observed-second");
        observedSecond.get("/api/v1/tickets/" + observed)
                .andExpect(jsonPath("$.queuePosition").value(2))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(1));
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, owner.id);
        UUID expired = transactions.execute(tx -> commands.issueTicket(queue.branch, queue.service, 0,
                profile, Instant.now().minusSeconds(172800)).id());
        owner.get("/api/v1/tickets/" + expired)
                .andExpect(jsonPath("$.estimateUnavailableReason").value("OUTSIDE_BUSINESS_DAY"));
        transactions.executeWithoutResult(tx -> commands.transitionTicket(expired, "EXPIRED", null, null, Instant.now()));
        owner.get("/api/v1/tickets?scope=history").andExpect(jsonPath("$.total").value(4));
        for (String terminal : new String[] {"CANCELLED", "SKIPPED", "COMPLETED", "EXPIRED"}) {
            owner.get("/api/v1/tickets?scope=history&status=" + terminal)
                    .andExpect(jsonPath("$.total").value(1))
                    .andExpect(jsonPath("$.items[0].status").value(terminal));
        }
    }

    @Test
    void priorityAndSharedBusyWindowMatchCallOrderAndEta() throws Exception {
        var queue = queue(10);
        var normal = client();
        var priority = client();
        var otherServiceClient = client();
        UUID normalTicket = normal.issue(queue, "normal");
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, priority.id);
        UUID priorityTicket = transactions.execute(tx -> commands.issueTicket(queue.branch, queue.service, 5,
                profile, Instant.now()).id());
        UUID otherService = UUID.randomUUID();
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,avg_service_time_minutes,is_active,created_at,updated_at)
                values (?,?,'B','Another service',10,true,now(),now())
                """, otherService, queue.branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                queue.window, otherService);
        UUID otherTicket = otherServiceClient.issue(new Queue(queue.org, queue.branch, otherService, queue.window), "other");
        normal.get("/api/v1/tickets/" + normalTicket).andExpect(jsonPath("$.queuePosition").value(2))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(10));
        priority.get("/api/v1/tickets/" + priorityTicket).andExpect(jsonPath("$.queuePosition").value(1));
        var boardPath = "/api/v1/organizations/" + queue.org + "/branches/" + queue.branch + "/board";
        browser().get(boardPath).andExpect(jsonPath("$.waitingTickets.items[0].ticketNumber").value("Q-002"));
        UUID called = transactions.execute(tx -> commands.callNextTicket(queue.window, null, Instant.now()).id());
        assertThat(called).isEqualTo(priorityTicket);
        normal.get("/api/v1/tickets/" + normalTicket).andExpect(jsonPath("$.estimatedWaitMinutes").value(10));
        otherServiceClient.get("/api/v1/tickets/" + otherTicket)
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(10));
        transactions.executeWithoutResult(tx -> commands.transitionTicket(priorityTicket, "SKIPPED", null, null,
                Instant.now()));
        otherServiceClient.get("/api/v1/tickets/" + otherTicket)
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(0));
    }

    @Test
    void boardSnapshotStaysConsistentDuringConcurrentIssue() throws Exception {
        var queue = queue(10);
        client().issue(queue, "initial");
        var second = client();
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, second.id);
        var snapshot = new TransactionTemplate(transactionManager);
        snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        var pool = Executors.newSingleThreadExecutor();
        try {
            snapshot.execute(tx -> {
                assertThat(reads.board(queue.org, queue.branch, 0, 20).waitingTickets().total()).isEqualTo(1);
                CompletableFuture.supplyAsync(() -> transactions.execute(other -> commands.issueTicket(
                        queue.branch, queue.service, 0, profile, Instant.now()).id()), pool).join();
                var board = reads.board(queue.org, queue.branch, 0, 20);
                assertThat(board.waitingTickets().total()).isEqualTo(1);
                assertThat(board.services().items().getFirst().waitingCount()).isEqualTo(1);
                return null;
            });
        } finally {
            pool.shutdownNow();
        }
        assertThat(reads.board(queue.org, queue.branch, 0, 20).waitingTickets().total()).isEqualTo(2);
    }

    private Queue queue(Integer duration) {
        UUID org = UUID.randomUUID(), branch = UUID.randomUUID(), service = UUID.randomUUID(), window = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())",
                org, "Read organization " + org);
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,'Read branch','Address','Pacific/Kiritimati','ACTIVE',now(),now())
                """, branch, org);
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,avg_service_time_minutes,is_active,created_at,updated_at)
                values (?,?,'Q','Read service',?,true,now(),now())
                """, service, branch, duration);
        jdbc.update("""
                insert into operator_windows(id,branch_id,number,status,created_at,updated_at)
                values (?,?,1,'OPEN',now(),now())
                """, window, branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                window, service);
        return new Queue(org, branch, service, window);
    }

    private Client client() throws Exception {
        var browser = browser();
        String email = "read-" + UUID.randomUUID() + "@example.test";
        String registration = browser.post("/api/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\",\"displayName\":\"Client\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\"}").andExpect(status().isOk());
        return new Client(browser, email, UUID.fromString(JsonPath.read(registration, "$.id")));
    }

    private Browser browser() throws Exception {
        var result = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) result.getRequest().getSession(false),
                JsonPath.read(result.getResponse().getContentAsString(), "$.token"));
    }

    private record Queue(UUID org, UUID branch, UUID service, UUID window) { }

    private record Client(Browser browser, String email, UUID id) {
        UUID issue(Queue queue, String key) throws Exception {
            String body = "{\"branchId\":\"" + queue.branch + "\",\"serviceId\":\"" + queue.service + "\"}";
            String response = browser.post("/api/v1/tickets", body, key).andExpect(status().isCreated())
                    .andReturn().getResponse().getContentAsString();
            return UUID.fromString(JsonPath.read(response, "$.id"));
        }
        org.springframework.test.web.servlet.ResultActions get(String path) throws Exception { return browser.get(path); }
        org.springframework.test.web.servlet.ResultActions post(String path, String body) throws Exception {
            return browser.post(path, body);
        }
    }

    private class Browser {
        private final MockHttpSession session;
        private final String csrf;
        Browser(MockHttpSession session, String csrf) { this.session = session; this.csrf = csrf; }
        org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .session(session));
        }
        org.springframework.test.web.servlet.ResultActions post(String path, String body) throws Exception {
            return post(path, body, null);
        }
        org.springframework.test.web.servlet.ResultActions post(String path, String body, String key) throws Exception {
            var request = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body);
            if (key != null) request.header("Idempotency-Key", key);
            return mvc.perform(request);
        }
    }
}
