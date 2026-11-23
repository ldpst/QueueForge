package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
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
import org.springframework.transaction.support.TransactionTemplate;

import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;

@SpringBootTest
@AutoConfigureMockMvc
class AnalyticsIntegrationTest {
    private static final Instant START = Instant.parse("2026-10-17T00:00:00Z");
    private static final Instant END = Instant.parse("2026-10-19T00:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired QueueCommandRepository commands;
    @Autowired TransactionTemplate transactions;

    @Test
    void clientAndOrganizationMetricsUseStoredFunctionsAndLocalBuckets() throws Exception {
        var admin = account();
        var client = account();
        var other = account();
        var stranger = account();
        var fixture = fixture(admin, client, other);
        String period = period(START, END);
        String clientPath = "/api/v1/analytics/me" + period;
        String orgPath = "/api/v1/admin/organizations/" + fixture.organization + "/analytics" + period;

        browser().get(clientPath).andExpect(status().isUnauthorized());
        client.get(clientPath).andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets.total").value(5))
                .andExpect(jsonPath("$.tickets.completed").value(2))
                .andExpect(jsonPath("$.tickets.skipped").value(1))
                .andExpect(jsonPath("$.tickets.cancelled").value(1))
                .andExpect(jsonPath("$.tickets.inService").value(1))
                .andExpect(jsonPath("$.averageWaitSeconds").value(465))
                .andExpect(jsonPath("$.averageServiceSeconds").value(2250))
                .andExpect(jsonPath("$.cancellationShare").value(0.2))
                .andExpect(jsonPath("$.skipShare").value(0.2))
                .andExpect(jsonPath("$.organizations.total").value(1))
                .andExpect(jsonPath("$.branches.total").value(1))
                .andExpect(jsonPath("$.services.total").value(1))
                .andExpect(jsonPath("$.visitsByDay.items[0].date").value("2026-10-17"));
        other.get(clientPath).andExpect(jsonPath("$.tickets.total").value(1))
                .andExpect(jsonPath("$.visitsByDay.items[0].date").value("2026-10-18"))
                .andExpect(jsonPath("$.visitsByDay.items[0].branchTimezone").value("Pacific/Kiritimati"));
        stranger.get(clientPath).andExpect(jsonPath("$.tickets.total").value(0))
                .andExpect(jsonPath("$.averageWaitSeconds").doesNotExist())
                .andExpect(jsonPath("$.cancellationShare").doesNotExist())
                .andExpect(jsonPath("$.services.total").value(0));
        client.get(clientPath + "&size=0").andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/analytics/me").session(client.browser.session)
                .param("from", "2026-10-17T03:00:00+03:00")
                .param("to", "2026-10-19T03:00:00+03:00"))
                .andExpect(jsonPath("$.tickets.total").value(5));
        client.get("/api/v1/analytics/me" + period(END, START)).andExpect(status().isBadRequest());
        client.get("/api/v1/analytics/me" + period(START, START.plusSeconds(367L * 86400)))
                .andExpect(status().isBadRequest());

        admin.get(orgPath).andExpect(status().isOk())
                .andExpect(jsonPath("$.tickets.total").value(6))
                .andExpect(jsonPath("$.tickets.completed").value(3))
                .andExpect(jsonPath("$.tickets.skipped").value(1))
                .andExpect(jsonPath("$.tickets.cancelled").value(1))
                .andExpect(jsonPath("$.distinctClients").value(2))
                .andExpect(jsonPath("$.averageWaitSeconds").value(432))
                .andExpect(jsonPath("$.medianWaitSeconds").value(600))
                .andExpect(jsonPath("$.averageServiceSeconds").value(1900))
                .andExpect(jsonPath("$.medianServiceSeconds").value(1200))
                .andExpect(jsonPath("$.cancellationShare").value(0.1667))
                .andExpect(jsonPath("$.branches.total").value(2))
                .andExpect(jsonPath("$.services.total").value(2))
                .andExpect(jsonPath("$.peakDays.items[0].count").value(5))
                .andExpect(jsonPath("$.peakDays.items[1].date").value("2026-10-18"))
                .andExpect(jsonPath("$.peakHours.total").value(4))
                .andExpect(jsonPath("$.windows.total").value(2));
        stranger.get(orgPath).andExpect(status().isNotFound());
        admin.get(orgPath + "&branchId=" + UUID.randomUUID()).andExpect(status().isNotFound());
        admin.get(orgPath + "&serviceId=" + UUID.randomUUID()).andExpect(status().isNotFound());
        admin.get(orgPath + "&windowId=" + UUID.randomUUID()).andExpect(status().isNotFound());
        admin.get(orgPath + "&serviceId=" + fixture.secondService + "&windowId=" + fixture.firstWindow)
                .andExpect(status().isNotFound());
        admin.get(orgPath + "&branchId=" + fixture.secondBranch + "&serviceId=" + fixture.secondService)
                .andExpect(jsonPath("$.tickets.total").value(1))
                .andExpect(jsonPath("$.averageServiceSeconds").value(1200))
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(1200));
        admin.get(orgPath + "&serviceId=" + fixture.secondService)
                .andExpect(jsonPath("$.tickets.total").value(1))
                .andExpect(jsonPath("$.windows.total").value(1));
        admin.get(orgPath + "&size=1").andExpect(jsonPath("$.services.total").value(2))
                .andExpect(jsonPath("$.services.items.length()").value(1));
        admin.get(orgPath + "&page=1&size=1").andExpect(jsonPath("$.services.items.length()").value(1));

        String loadPath = "/api/v1/admin/organizations/" + fixture.organization + "/analytics"
                + period(START, START.plusSeconds(4 * 3600)) + "&branchId=" + fixture.firstBranch
                + "&windowId=" + fixture.firstWindow;
        admin.get(loadPath).andExpect(jsonPath("$.tickets.total").value(4))
                .andExpect(jsonPath("$.windows.items[0].openSeconds").value(10800))
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(5100))
                .andExpect(jsonPath("$.windows.items[0].utilization").value(0.4722));
        admin.get(loadPath + "&serviceId=" + fixture.firstService)
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(5100));
        admin.get("/api/v1/admin/organizations/" + fixture.organization + "/analytics"
                + period(START, START.plusSeconds(720 * 60)))
                .andExpect(jsonPath("$.tickets.total").value(5));
        admin.get("/api/v1/admin/organizations/" + fixture.organization + "/analytics"
                + period(START.minusSeconds(86400), START.minusSeconds(82800))
                + "&branchId=" + fixture.firstBranch)
                .andExpect(jsonPath("$.tickets.total").value(0))
                .andExpect(jsonPath("$.averageWaitSeconds").doesNotExist())
                .andExpect(jsonPath("$.windows.items[0].openSeconds").value(0))
                .andExpect(jsonPath("$.windows.items[0].utilization").doesNotExist());
        assertThat(jdbc.queryForObject("""
                select open_seconds from window_load(?,now()-interval '1 hour',now()+interval '1 hour')
                where operator_window_id=?
                """, java.math.BigDecimal.class, fixture.firstBranch, fixture.firstWindow))
                .isEqualByComparingTo("3600.00");
        assertThat(jdbc.queryForObject("select count(*) from tickets where branch_id in (?,?)", Long.class,
                fixture.firstBranch, fixture.secondBranch)).isEqualTo(6);
        jdbc.update("update organization_memberships set status='ENDED' where user_id=? and organization_id=?",
                admin.id, fixture.organization);
        admin.get(orgPath).andExpect(status().isNotFound());
    }

    @Test
    void serviceFilterCountsOnlyItsBusyTimeOnSharedWindow() throws Exception {
        var admin = account();
        var client = account();
        var other = account();
        var fixture = fixture(admin, client, other);
        UUID sharedService = UUID.randomUUID();
        service(fixture.firstBranch, sharedService, "C");
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                fixture.firstWindow, sharedService);
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, client.id);
        UUID ongoing = jdbc.queryForObject("""
                select id from tickets where client_profile_id=? and status='IN_SERVICE'
                """, UUID.class, profile);
        transactions.executeWithoutResult(tx -> {
            commands.transitionTicket(ongoing, "COMPLETED", null, null, START.plusSeconds(250 * 60));
            serve(fixture.firstBranch, sharedService, fixture.firstWindow, profile,
                    260, 265, 270, 280, "COMPLETED");
        });
        String path = "/api/v1/admin/organizations/" + fixture.organization + "/analytics"
                + period(START.plusSeconds(240 * 60), START.plusSeconds(300 * 60))
                + "&branchId=" + fixture.firstBranch + "&windowId=" + fixture.firstWindow;
        admin.get(path).andExpect(jsonPath("$.windows.items[0].openSeconds").value(3600))
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(1200));
        admin.get(path + "&serviceId=" + fixture.firstService)
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(600))
                .andExpect(jsonPath("$.windows.items[0].utilization").value(0.1667));
        admin.get(path + "&serviceId=" + sharedService)
                .andExpect(jsonPath("$.tickets.total").value(1))
                .andExpect(jsonPath("$.windows.items[0].busySeconds").value(600));
    }

    private Fixture fixture(Account admin, Account client, Account other) {
        UUID org = UUID.randomUUID(), firstBranch = UUID.randomUUID(), secondBranch = UUID.randomUUID();
        UUID firstService = UUID.randomUUID(), secondService = UUID.randomUUID();
        UUID firstWindow = UUID.randomUUID(), secondWindow = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,status,created_at,updated_at) values (?,?,'ACTIVE',now(),now())",
                org, "Analytics " + org);
        jdbc.update("""
                insert into organization_memberships(user_id,organization_id,role_id,status)
                select ?,?,id,'ACTIVE' from roles where code='ORG_ADMIN'
                """, admin.id, org);
        branch(org, firstBranch, "Europe/Moscow");
        branch(org, secondBranch, "Pacific/Kiritimati");
        service(firstBranch, firstService, "A");
        service(secondBranch, secondService, "B");
        window(firstBranch, firstService, firstWindow, START);
        window(secondBranch, secondService, secondWindow, START.plusSeconds(11 * 3600));
        UUID profile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, client.id);
        UUID otherProfile = jdbc.queryForObject("select id from client_profiles where user_id=?", UUID.class, other.id);
        transactions.executeWithoutResult(tx -> {
            serve(firstBranch, firstService, firstWindow, profile,
                    10, 20, 30, 90, "COMPLETED");
            serve(firstBranch, firstService, firstWindow, profile,
                    100, 110, -1, 115, "SKIPPED");
            UUID cancelled = commands.issueTicket(firstBranch, firstService, 0, profile,
                    START.plusSeconds(118 * 60)).id();
            commands.setOperatorWindowStatus(firstWindow, "PAUSED", null, null,
                    START.plusSeconds(120 * 60));
            commands.cancelClientTicket(cancelled, client.id, START.plusSeconds(140 * 60));
            commands.setOperatorWindowStatus(firstWindow, "OPEN", null, null,
                    START.plusSeconds(180 * 60));
            serve(firstBranch, firstService, firstWindow, profile,
                    190, 200, 210, 225, "COMPLETED");
            serve(firstBranch, firstService, firstWindow, profile,
                    226, 227, 230, -1, "IN_SERVICE");
            serve(secondBranch, secondService, secondWindow, otherProfile,
                    720, 725, 730, 750, "COMPLETED");
        });
        return new Fixture(org, firstBranch, secondBranch, firstService, secondService,
                firstWindow, secondWindow);
    }

    private void serve(UUID branch, UUID service, UUID window, UUID profile,
                       int issueMinute, int callMinute, int startMinute, int finishMinute, String outcome) {
        UUID ticket = commands.issueTicket(branch, service, 0, profile,
                START.plusSeconds(issueMinute * 60L)).id();
        commands.callNextTicket(window, service, START.plusSeconds(callMinute * 60L));
        if (outcome.equals("SKIPPED")) {
            commands.transitionTicket(ticket, "SKIPPED", null, null, START.plusSeconds(finishMinute * 60L));
        } else {
            commands.transitionTicket(ticket, "IN_SERVICE", null, null,
                    START.plusSeconds(startMinute * 60L));
            if (outcome.equals("COMPLETED")) {
                commands.transitionTicket(ticket, "COMPLETED", null, null,
                        START.plusSeconds(finishMinute * 60L));
            }
        }
    }

    private void branch(UUID org, UUID branch, String timezone) {
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,?,'Address',?,'ACTIVE',now(),now())
                """, branch, org, "Branch " + branch, timezone);
    }

    private void service(UUID branch, UUID service, String code) {
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,is_active,created_at,updated_at)
                values (?,?,?,? ,true,now(),now())
                """, service, branch, code, "Service " + code);
    }

    private void window(UUID branch, UUID service, UUID window, Instant openedAt) {
        jdbc.update("""
                insert into operator_windows(id,branch_id,number,status,created_at,updated_at)
                values (?,?,1,'OPEN',?,?)
                """, window, branch, java.sql.Timestamp.from(openedAt), java.sql.Timestamp.from(openedAt));
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,created_at) values (?,?,now())",
                window, service);
    }

    private String period(Instant from, Instant to) {
        return "?from=" + from + "&to=" + to;
    }

    private Account account() throws Exception {
        var browser = browser();
        String email = "analytics-" + UUID.randomUUID() + "@example.test";
        String response = browser.post("/api/v1/auth/register", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\",\"displayName\":\"User\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", "{\"email\":\"" + email
                + "\",\"password\":\"test-password-123\"}").andExpect(status().isOk());
        return new Account(UUID.fromString(JsonPath.read(response, "$.id")), browser);
    }

    private Browser browser() throws Exception {
        var result = mvc.perform(get("/api/v1/auth/csrf")).andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) result.getRequest().getSession(false),
                JsonPath.read(result.getResponse().getContentAsString(), "$.token"));
    }

    private record Fixture(UUID organization, UUID firstBranch, UUID secondBranch, UUID firstService,
                           UUID secondService, UUID firstWindow, UUID secondWindow) { }
    private record Account(UUID id, Browser browser) {
        org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
            return browser.get(path);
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
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }
    }
}
