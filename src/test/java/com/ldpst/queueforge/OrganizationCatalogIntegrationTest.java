package com.ldpst.queueforge;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import java.time.LocalDate;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class OrganizationCatalogIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void publicCatalogReturnsOnlyActiveOrganizationsInStablePages() throws Exception {
        String prefix = "Catalog " + UUID.randomUUID().toString().substring(0, 8);
        insert(prefix + " Alpha", "ACTIVE");
        insert(prefix + " Beta", "ACTIVE");
        insert(prefix + " Hidden", "DISABLED");

        mvc.perform(get("/api/v1/organizations").param("q", prefix).param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].name").value(prefix + " Alpha"))
                .andExpect(jsonPath("$.items[0].id").isNotEmpty())
                .andExpect(jsonPath("$.items[0].status").doesNotExist());

        mvc.perform(get("/api/v1/organizations").param("q", prefix.toLowerCase()).param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value(prefix + " Beta"));

        mvc.perform(get("/api/v1/organizations").param("q", prefix).param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void searchTreatsWildcardsAsTextAndRejectsBadBounds() throws Exception {
        String marker = UUID.randomUUID().toString().substring(0, 8);
        insert("Catalog %_ " + marker, "ACTIVE");
        insert("Catalog other " + marker, "ACTIVE");

        mvc.perform(get("/api/v1/organizations").param("q", "%_ " + marker))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Catalog %_ " + marker));

        mvc.perform(get("/api/v1/organizations").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("size", "101"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("page", "2147483647").param("size", "100"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/organizations").param("q", "a".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publicHierarchyHidesInactiveAndForeignItemsAndPaginates() throws Exception {
        String marker = UUID.randomUUID().toString().substring(0, 8);
        UUID organization = insert("Catalog hierarchy " + marker, "ACTIVE");
        UUID foreignOrganization = insert("Catalog foreign " + marker, "ACTIVE");
        UUID disabledOrganization = insert("Catalog disabled " + marker, "DISABLED");
        UUID alpha = branch(organization, "Alpha %_ " + marker, "ACTIVE", "Europe/Moscow");
        UUID beta = branch(organization, "Beta " + marker, "ACTIVE", "Europe/Moscow");
        UUID hidden = branch(organization, "Hidden " + marker, "DISABLED", "Europe/Moscow");
        UUID foreign = branch(foreignOrganization, "Foreign " + marker, "ACTIVE", "Europe/Moscow");
        UUID disabledParent = branch(disabledOrganization, "Parent " + marker, "ACTIVE", "Europe/Moscow");
        UUID firstService = service(alpha, "A", "Alpha %_ " + marker, true);
        UUID secondService = service(alpha, "B", "Beta " + marker, true);
        UUID hiddenService = service(alpha, "H", "Hidden " + marker, false);
        UUID foreignService = service(foreign, "F", "Foreign " + marker, true);
        String root = "/api/v1/organizations/" + organization;
        String branches = root + "/branches";
        String services = branches + "/" + alpha + "/services";

        mvc.perform(get(root)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Catalog hierarchy " + marker));
        mvc.perform(get(branches).param("q", marker).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value(alpha.toString()))
                .andExpect(jsonPath("$.items[0].status").doesNotExist());
        mvc.perform(get(branches).param("q", marker).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(beta.toString()));
        mvc.perform(get(branches).param("q", "%_ " + marker))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get(services).param("q", marker).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value(firstService.toString()))
                .andExpect(jsonPath("$.items[0].isActive").doesNotExist());
        mvc.perform(get(services).param("q", marker).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(secondService.toString()));
        mvc.perform(get(services + "/" + firstService)).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("A"));

        for (String path : new String[] {
                "/api/v1/organizations/" + disabledOrganization,
                "/api/v1/organizations/" + disabledOrganization + "/branches",
                branches + "/" + hidden, branches + "/" + foreign,
                "/api/v1/organizations/" + disabledOrganization + "/branches/" + disabledParent,
                services + "/" + hiddenService, services + "/" + foreignService,
                branches + "/" + hidden + "/services"
        }) mvc.perform(get(path)).andExpect(status().isNotFound());
        mvc.perform(get(branches).param("size", "0")).andExpect(status().isBadRequest());
        mvc.perform(get(services).param("page", "-1")).andExpect(status().isBadRequest());
    }

    @Test
    void queueSnapshotUsesBranchDayAndExcludesCompletedAndOldTickets() throws Exception {
        UUID organization = insert("Queue " + UUID.randomUUID(), "ACTIVE");
        UUID branch = branch(organization, "International", "ACTIVE", "Pacific/Kiritimati");
        UUID service = service(branch, "Q", "Queue service", true);
        UUID calledWindow = window(branch, 1);
        UUID serviceWindow = window(branch, 2);
        UUID completedWindow = window(branch, 3);
        LocalDate today = jdbc.queryForObject(
                "select (now() at time zone 'Pacific/Kiritimati')::date", LocalDate.class);
        ticket(branch, service, today, 1);
        UUID called = ticket(branch, service, today, 2);
        UUID inService = ticket(branch, service, today, 3);
        UUID completed = ticket(branch, service, today, 4);
        ticket(branch, service, today.minusDays(1), 5);
        jdbc.update("update tickets set status='CALLED',operator_window_id=?,called_at=now() where id=?",
                calledWindow, called);
        jdbc.update("update tickets set status='CALLED',operator_window_id=?,called_at=now() where id=?",
                serviceWindow, inService);
        jdbc.update("update tickets set status='IN_SERVICE',service_started_at=now() where id=?", inService);
        jdbc.update("update tickets set status='CALLED',operator_window_id=?,called_at=now() where id=?",
                completedWindow, completed);
        jdbc.update("update tickets set status='IN_SERVICE',service_started_at=now() where id=?", completed);
        jdbc.update("update tickets set status='COMPLETED',completed_at=now() where id=?", completed);
        String path = "/api/v1/organizations/" + organization + "/branches/" + branch
                + "/services/" + service + "/queue";

        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.businessDate").value(today.toString()))
                .andExpect(jsonPath("$.waiting").value(1))
                .andExpect(jsonPath("$.called").value(1))
                .andExpect(jsonPath("$.inService").value(1))
                .andExpect(jsonPath("$.lastCalledTicketNumber").value("Q-004"))
                .andExpect(jsonPath("$.estimateUnavailableReason").value("NO_OPEN_WINDOW"))
                .andExpect(jsonPath("$.asOf").isNotEmpty())
                .andExpect(jsonPath("$.clientProfileId").doesNotExist());
        jdbc.update("update queue_services set avg_service_time_minutes=7 where id=?", service);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,branch_id) values (?,?,?)",
                calledWindow, service, branch);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,branch_id) values (?,?,?)",
                completedWindow, service, branch);
        jdbc.update("update operator_windows set status='OPEN' where id=?", calledWindow);
        mvc.perform(get(path)).andExpect(jsonPath("$.estimatedWaitMinutes").value(14))
                .andExpect(jsonPath("$.estimateUnavailableReason").value(org.hamcrest.Matchers.nullValue()));
        jdbc.update("update operator_windows set status='OPEN' where id=?", completedWindow);
        mvc.perform(get(path)).andExpect(jsonPath("$.estimatedWaitMinutes").value(4));
        jdbc.update("update queue_services set is_active=false where id=?", service);
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    void preliminaryEstimateExplainsMissingDurationAndEmptyQueue() throws Exception {
        UUID organization = insert("Estimate " + UUID.randomUUID(), "ACTIVE");
        UUID branch = branch(organization, "Main", "ACTIVE", "Europe/Moscow");
        UUID service = service(branch, "E", "Estimate", true);
        UUID window = window(branch, 1);
        jdbc.update("insert into operator_window_services(operator_window_id,service_id,branch_id) values (?,?,?)",
                window, service, branch);
        jdbc.update("update operator_windows set status='OPEN' where id=?", window);
        String path = "/api/v1/organizations/" + organization + "/branches/" + branch
                + "/services/" + service + "/queue";
        mvc.perform(get(path)).andExpect(status().isOk())
                .andExpect(jsonPath("$.waiting").value(0))
                .andExpect(jsonPath("$.estimateUnavailableReason").value("NO_DURATION_DATA"));
        jdbc.update("update queue_services set avg_service_time_minutes=6 where id=?", service);
        mvc.perform(get(path)).andExpect(jsonPath("$.estimatedWaitMinutes").value(0))
                .andExpect(jsonPath("$.estimateUnavailableReason").value(org.hamcrest.Matchers.nullValue()));
        LocalDate today = jdbc.queryForObject("select (now() at time zone 'Europe/Moscow')::date", LocalDate.class);
        ticket(branch, service, today, 1);
        ticket(branch, service, today, 2);
        mvc.perform(get(path)).andExpect(jsonPath("$.waiting").value(2))
                .andExpect(jsonPath("$.estimatedWaitMinutes").value(12));
    }

    private UUID insert(String name, String state) {
        UUID id = UUID.randomUUID();
        jdbc.update("insert into organizations(id,name,description,status,created_at,updated_at) values (?,?,? ,?,now(),now())",
                id, name, "Catalog entry", state);
        return id;
    }

    private UUID branch(UUID organizationId, String name, String status, String timezone) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into branches(id,organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,?,?,'Test address',?,?,now(),now())
                """, id, organizationId, name, timezone, status);
        return id;
    }

    private UUID service(UUID branchId, String code, String name, boolean active) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into queue_services(id,branch_id,code,name,is_active,created_at,updated_at)
                values (?,?,?,?,?,now(),now())
                """, id, branchId, code, name, active);
        return id;
    }

    private UUID ticket(UUID branchId, UUID serviceId, LocalDate date, int sequence) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into tickets(id,branch_id,service_id,business_date,ticket_number,
                                    sequence_number,status,priority,created_at)
                values (?,?,?,?,?,?,'WAITING',0,now()-interval '1 hour')
                """, id, branchId, serviceId, date, "Q-%03d".formatted(sequence), sequence);
        return id;
    }

    private UUID window(UUID branchId, int number) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                insert into operator_windows(id,branch_id,number,status,created_at,updated_at)
                values (?,?,?,'CLOSED',now(),now())
                """, id, branchId, number);
        return id;
    }
}
