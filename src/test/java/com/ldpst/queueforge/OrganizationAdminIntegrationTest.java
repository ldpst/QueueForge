package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import jakarta.servlet.ServletException;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class OrganizationAdminIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void administratorListsOnlyCurrentOrganizationsWithStablePages() throws Exception {
        mvc.perform(get("/api/v1/admin/organizations")).andExpect(status().isUnauthorized());
        var owner = browser();
        var outsider = browser();
        UUID ownerId = registerAndLogin(owner, email());
        UUID outsiderId = registerAndLogin(outsider, email());
        verifyUser(ownerId);
        verifyUser(outsiderId);
        String marker = UUID.randomUUID().toString();
        UUID first = create(owner, "A " + marker);
        UUID second = create(owner, "Z " + marker);
        create(outsider, "Other " + marker);
        owner.get("/api/v1/admin/organizations?size=1")
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].id").value(first.toString()))
                .andExpect(jsonPath("$.items[0].ready").value(false));
        owner.get("/api/v1/admin/organizations?page=1&size=1")
                .andExpect(jsonPath("$.items[0].id").value(second.toString()));
        outsider.get("/api/v1/admin/organizations")
                .andExpect(jsonPath("$.total").value(1));
        owner.get("/api/v1/admin/organizations?size=0").andExpect(status().isBadRequest());
        jdbc.update("update organizations set status='DISABLED' where id=?", second);
        owner.get("/api/v1/admin/organizations?page=1&size=1")
                .andExpect(jsonPath("$.items[0].status").value("DISABLED"));
        jdbc.update("update organization_memberships set status='SUSPENDED' where user_id=? and organization_id=?",
                ownerId, first);
        owner.get("/api/v1/admin/organizations").andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(second.toString()));
        jdbc.update("""
                update organization_memberships
                set valid_from=now()-interval '2 days',valid_to=now()-interval '1 day'
                where user_id=? and organization_id=?
                """,
                ownerId, second);
        owner.get("/api/v1/admin/organizations").andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void onlyVerifiedClientCreatesOrganizationMembershipAndAuditAtomically() throws Exception {
        mvc.perform(get("/api/v1/admin/organizations/" + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        var browser = browser();
        browser.post("/api/v1/admin/organizations", organization("Guest " + UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
        String email = email();
        UUID userId = registerAndLogin(browser, email);
        String name = "Org " + UUID.randomUUID();
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(
                "/api/v1/admin/organizations").session(browser.session)
                .contentType(MediaType.APPLICATION_JSON).content(organization(name)))
                .andExpect(status().isForbidden());
        browser.post("/api/v1/admin/organizations", organization(name))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("select count(*) from organizations where name=?", Integer.class, name))
                .isZero();

        verifyUser(userId);
        String body = browser.post("/api/v1/admin/organizations", organization(name))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ready").value(false))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        UUID organizationId = UUID.fromString(JsonPath.read(body, "$.id"));
        assertThat(jdbc.queryForObject("""
                select r.code from organization_memberships m join roles r on r.id=m.role_id
                where m.organization_id=? and m.user_id=?
                """, String.class, organizationId, userId)).isEqualTo("ORG_ADMIN");
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where action='ORGANIZATION_CREATED'
                  and actor_id=? and organization_id=? and entity_id=?
                """, Integer.class, userId, organizationId, organizationId)).isEqualTo(1);
        browser.get(organizationId).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name));
        mvc.perform(get("/api/v1/auth/me").session(browser.session))
                .andExpect(jsonPath("$.roles[1]").value("ORG_ADMIN"));

        jdbc.update("""
                delete from user_roles where user_id=?
                  and role_id=(select id from roles where code='CLIENT')
                """, userId);
        browser.post("/api/v1/admin/organizations", organization("Another " + UUID.randomUUID()))
                .andExpect(status().isForbidden());
        browser.get(organizationId).andExpect(status().isOk());

        jdbc.update("update users set status='BLOCKED' where id=?", userId);
        browser.get(organizationId).andExpect(status().isUnauthorized());
    }

    @Test
    void globalRoleOrOperatorMembershipDoesNotGrantAnotherOrganizationsAdminRights() throws Exception {
        var first = browser();
        var second = browser();
        UUID firstUser = registerAndLogin(first, email());
        UUID secondUser = registerAndLogin(second, email());
        verifyUser(firstUser);
        verifyUser(secondUser);
        UUID firstOrg = create(first, "First " + UUID.randomUUID());
        UUID secondOrg = create(second, "Second " + UUID.randomUUID());
        first.get(firstOrg).andExpect(status().isOk());
        first.get(secondOrg).andExpect(status().isNotFound());
        second.get(firstOrg).andExpect(status().isNotFound());

        jdbc.update("""
                insert into user_roles(user_id,role_id)
                select ?,id from roles where code='OPERATOR'
                on conflict do nothing
                """, firstUser);
        jdbc.update("""
                insert into organization_memberships(user_id,organization_id,role_id,status)
                values (?,?,null,'ACTIVE')
                """, firstUser, secondOrg);
        first.get(secondOrg).andExpect(status().isNotFound());
        jdbc.update("""
                update organization_memberships set role_id=(select id from roles where code='OPERATOR')
                where user_id=? and organization_id=?
                """, firstUser, secondOrg);
        first.get(secondOrg).andExpect(status().isNotFound());

        jdbc.update("""
                update organization_memberships set status='SUSPENDED'
                where user_id=? and organization_id=?
                """, firstUser, firstOrg);
        first.get(firstOrg).andExpect(status().isNotFound());
        jdbc.update("""
                update organization_memberships
                set status='ACTIVE', valid_from=now()-interval '2 days',
                    valid_to=now()-interval '1 day'
                where user_id=? and organization_id=?
                """, firstUser, firstOrg);
        first.get(firstOrg).andExpect(status().isNotFound());
    }

    @Test
    void duplicateAndInvalidNameAreRejectedAndReadinessIsComputed() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        browser.post("/api/v1/admin/organizations", "{\"name\":\"\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.name").exists());
        String name = "Ready " + UUID.randomUUID();
        UUID orgId = create(browser, "  " + name + "  ");
        browser.post("/api/v1/admin/organizations", organization(name.toLowerCase()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.fieldErrors.name").exists());
        assertThat(jdbc.queryForObject("select count(*) from organizations where id=?", Integer.class, orgId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where action='ORGANIZATION_CREATED' and actor_id=?
                """, Integer.class, userId)).isEqualTo(1);
        browser.get(orgId).andExpect(jsonPath("$.ready").value(false));

        UUID branch = jdbc.queryForObject("""
                insert into branches(organization_id,name,address,timezone,status,created_at,updated_at)
                values (?,'Main','Example street','Europe/Moscow','ACTIVE',now(),now()) returning id
                """, UUID.class, orgId);
        UUID service = jdbc.queryForObject("""
                insert into queue_services(branch_id,code,name,is_active,created_at,updated_at)
                values (?,'SVC','Service',true,now(),now()) returning id
                """, UUID.class, branch);
        UUID window = jdbc.queryForObject("""
                insert into operator_windows(branch_id,number,name,status,created_at,updated_at)
                values (?,1,'One','CLOSED',now(),now()) returning id
                """, UUID.class, branch);
        browser.get(orgId).andExpect(jsonPath("$.ready").value(false));
        jdbc.update("""
                insert into operator_window_services(operator_window_id,service_id,branch_id)
                values (?,?,?)
                """, window, service, branch);
        browser.get(orgId).andExpect(jsonPath("$.ready").value(true));
        jdbc.update("update branches set status='DISABLED' where id=?", branch);
        browser.get(orgId).andExpect(jsonPath("$.ready").value(false));
    }

    @Test
    void membershipFailureRollsBackOrganizationRoleAndAudit() throws Exception {
        var browser = browser();
        String email = email();
        UUID userId = registerAndLogin(browser, email);
        verifyUser(userId);
        String name = "Rollback " + UUID.randomUUID();
        jdbc.execute("""
                create function reject_membership_for_test() returns trigger language plpgsql as $$
                begin
                    raise exception using errcode='23514', message='forced membership failure';
                end $$
                """);
        jdbc.execute("""
                create trigger reject_membership_for_test before insert on organization_memberships
                for each row execute function reject_membership_for_test()
                """);
        try {
            assertThatThrownBy(() -> browser.post("/api/v1/admin/organizations", organization(name)))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("drop trigger reject_membership_for_test on organization_memberships");
            jdbc.execute("drop function reject_membership_for_test()");
        }
        assertThat(jdbc.queryForObject("select count(*) from organizations where name=?", Integer.class, name))
                .isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where actor_id=? and action='ORGANIZATION_CREATED'
                """, Integer.class, userId)).isZero();
        assertThat(jdbc.queryForObject("""
                select count(*) from user_roles ur join roles r on r.id=ur.role_id
                where ur.user_id=? and r.code='ORG_ADMIN'
                """, Integer.class, userId)).isZero();
    }

    @Test
    void administratorUpdatesOwnProfileWithOneScopedAuditRecord() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        UUID organizationId = create(browser, "Original " + UUID.randomUUID());
        String name = "Renamed " + UUID.randomUUID();

        browser.put(organizationId, organization("  " + name + "  "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.description").value("Demo"))
                .andExpect(jsonPath("$.ready").value(false));
        browser.get(organizationId).andExpect(jsonPath("$.name").value(name));
        browser.put(organizationId, organization(name)).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where actor_id=? and organization_id=?
                  and entity_id=? and action='ORGANIZATION_PROFILE_UPDATED'
                  and old_data->>'description'='Demo' and new_data->>'name'=?
                """, Integer.class, userId, organizationId, organizationId, name)).isEqualTo(1);

        browser.put(organizationId, "{\"name\":\"" + name + "\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.description").doesNotExist());
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where actor_id=? and organization_id=?
                  and action='ORGANIZATION_PROFILE_UPDATED'
                """, Integer.class, userId, organizationId)).isEqualTo(2);
    }

    @Test
    void profileUpdateRejectsForeignRevokedDisabledAndInvalidChanges() throws Exception {
        var first = browser();
        var second = browser();
        UUID firstUser = registerAndLogin(first, email());
        UUID secondUser = registerAndLogin(second, email());
        verifyUser(firstUser);
        verifyUser(secondUser);
        UUID firstOrg = create(first, "Own " + UUID.randomUUID());
        UUID secondOrg = create(second, "Foreign " + UUID.randomUUID());

        browser().put(firstOrg, organization("Guest"))
                .andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/v1/admin/organizations/" + firstOrg).session(first.session)
                .contentType(MediaType.APPLICATION_JSON).content(organization("No csrf")))
                .andExpect(status().isForbidden());
        first.put(secondOrg, organization("Stolen"))
                .andExpect(status().isNotFound());
        first.put(firstOrg, "{\"name\":\"   \"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.name").exists());
        first.put(firstOrg, organization("Edited " + secondOrg))
                .andExpect(status().isOk());
        first.put(firstOrg, organization(jdbc.queryForObject(
                "select name from organizations where id=?", String.class, secondOrg).toLowerCase()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.fieldErrors.name").exists());

        jdbc.update("update organization_memberships set status='SUSPENDED' where user_id=? and organization_id=?",
                firstUser, firstOrg);
        first.put(firstOrg, organization("Revoked"))
                .andExpect(status().isNotFound());
        jdbc.update("update organization_memberships set status='ACTIVE' where user_id=? and organization_id=?",
                firstUser, firstOrg);
        jdbc.update("update organizations set status='DISABLED' where id=?", firstOrg);
        first.put(firstOrg, organization("Disabled"))
                .andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select name from organizations where id=?", String.class, secondOrg))
                .startsWith("Foreign ");
        assertThat(jdbc.queryForObject("select name from organizations where id=?", String.class, firstOrg))
                .isEqualTo("Edited " + secondOrg);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where organization_id=?
                  and action='ORGANIZATION_PROFILE_UPDATED'
                """, Integer.class, firstOrg)).isEqualTo(1);
    }

    @Test
    void failedAuditRollsBackProfileUpdate() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        UUID organizationId = create(browser, "Rollback profile " + UUID.randomUUID());
        String original = jdbc.queryForObject("select name from organizations where id=?", String.class, organizationId);
        jdbc.execute("""
                create function reject_profile_audit_for_test() returns trigger language plpgsql as $$
                begin
                    if new.action='ORGANIZATION_PROFILE_UPDATED' then
                        raise exception using errcode='23514', message='forced audit failure';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger reject_profile_audit_for_test before insert on audit_logs
                for each row execute function reject_profile_audit_for_test()
                """);
        try {
            assertThatThrownBy(() -> browser.put(organizationId, organization("Changed")))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("drop trigger reject_profile_audit_for_test on audit_logs");
            jdbc.execute("drop function reject_profile_audit_for_test()");
        }
        assertThat(jdbc.queryForObject("select name from organizations where id=?", String.class, organizationId))
                .isEqualTo(original);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where organization_id=?
                  and action='ORGANIZATION_PROFILE_UPDATED'
                """, Integer.class, organizationId)).isZero();
    }

    @Test
    void administratorConfiguresBranchServiceWindowAndStoredStatusProcedure() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        UUID organizationId = create(browser, "Configured " + UUID.randomUUID());
        String root = "/api/v1/admin/organizations/" + organizationId + "/branches";
        String branchBody = """
                {"name":"Main","address":"First street","timezone":"Europe/Moscow"}
                """;
        String branchResponse = browser.post(root, branchBody)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("ACTIVE"))
                .andReturn().getResponse().getContentAsString();
        UUID branchId = UUID.fromString(JsonPath.read(branchResponse, "$.id"));
        String branchPath = root + "/" + branchId;
        browser.get(root).andExpect(jsonPath("$.items[0].id").value(branchId.toString()));
        browser.put(branchPath, """
                {"name":"Main desk","address":"Second street","timezone":"Europe/Moscow"}
                """).andExpect(jsonPath("$.name").value("Main desk"));
        browser.get(branchPath).andExpect(jsonPath("$.address").value("Second street"));

        String serviceBody = """
                {"code":"pay","name":"Payments","description":"Bills","avgServiceTimeMinutes":15}
                """;
        String serviceResponse = browser.post(branchPath + "/services", serviceBody)
                .andExpect(status().isCreated()).andExpect(jsonPath("$.code").value("PAY"))
                .andReturn().getResponse().getContentAsString();
        UUID serviceId = UUID.fromString(JsonPath.read(serviceResponse, "$.id"));
        String servicePath = branchPath + "/services/" + serviceId;
        browser.get(branchPath + "/services").andExpect(jsonPath("$.items[0].id").value(serviceId.toString()));
        browser.put(servicePath, """
                {"code":"pay","name":"Payments updated","avgServiceTimeMinutes":20}
                """).andExpect(jsonPath("$.avgServiceTimeMinutes").value(20));
        browser.get(servicePath).andExpect(jsonPath("$.name").value("Payments updated"));

        String windowResponse = browser.post(branchPath + "/windows", "{\"number\":1,\"name\":\"Desk 1\"}")
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("CLOSED"))
                .andReturn().getResponse().getContentAsString();
        UUID windowId = UUID.fromString(JsonPath.read(windowResponse, "$.id"));
        String windowPath = branchPath + "/windows/" + windowId;
        browser.get(branchPath + "/windows").andExpect(jsonPath("$.items[0].id").value(windowId.toString()));
        browser.get(windowPath).andExpect(jsonPath("$.number").value(1));
        browser.get(organizationId).andExpect(jsonPath("$.ready").value(false));
        browser.put(windowPath + "/services", "{\"serviceIds\":[\"" + serviceId + "\"]}")
                .andExpect(status().isOk()).andExpect(jsonPath("$[0]").value(serviceId.toString()));
        browser.get(windowPath + "/services").andExpect(jsonPath("$[0]").value(serviceId.toString()));
        browser.get(organizationId).andExpect(jsonPath("$.ready").value(true));

        browser.put(windowPath + "/status", "{\"status\":\"OPEN\",\"reason\":\"Start\"}")
                .andExpect(jsonPath("$.status").value("OPEN"));
        browser.put(windowPath + "/status", "{\"status\":\"PAUSED\"}")
                .andExpect(jsonPath("$.status").value("PAUSED"));
        browser.put(windowPath + "/status", "{\"status\":\"CLOSED\"}")
                .andExpect(jsonPath("$.status").value("CLOSED"));
        assertThat(jdbc.queryForObject("""
                select count(*) from window_status_intervals where operator_window_id=?
                """, Integer.class, windowId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where actor_id=? and organization_id=? and branch_id=?
                  and entity_type='operator_windows' and entity_id=?
                """, Integer.class, userId, organizationId, branchId, windowId)).isEqualTo(4);
        assertThat(jdbc.queryForObject("""
                select count(*) from window_status_intervals i
                join organization_memberships m on m.id=i.changed_by_membership_id
                where i.operator_window_id=? and m.user_id=?
                """, Integer.class, windowId, userId)).isEqualTo(3);

        browser.put(servicePath + "/active", "{\"active\":false}")
                .andExpect(jsonPath("$.active").value(false));
        browser.get(organizationId).andExpect(jsonPath("$.ready").value(false));
        browser.put(servicePath + "/active", "{\"active\":true}")
                .andExpect(jsonPath("$.active").value(true));
        browser.put(branchPath + "/status", "{\"status\":\"DISABLED\"}")
                .andExpect(jsonPath("$.status").value("DISABLED"));
        browser.get(organizationId).andExpect(jsonPath("$.ready").value(false));
        browser.put(windowPath + "/status", "{\"status\":\"OPEN\"}")
                .andExpect(status().isConflict());
        browser.put(branchPath + "/status", "{\"status\":\"ACTIVE\"}")
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        browser.get(organizationId).andExpect(jsonPath("$.ready").value(true));
    }

    @Test
    void configurationRejectsForeignScopeDuplicatesAndInvalidValues() throws Exception {
        var first = browser();
        var second = browser();
        UUID firstUser = registerAndLogin(first, email());
        UUID secondUser = registerAndLogin(second, email());
        verifyUser(firstUser);
        verifyUser(secondUser);
        UUID firstOrg = create(first, "Cfg A " + UUID.randomUUID());
        UUID secondOrg = create(second, "Cfg B " + UUID.randomUUID());
        String firstRoot = "/api/v1/admin/organizations/" + firstOrg + "/branches";
        String secondRoot = "/api/v1/admin/organizations/" + secondOrg + "/branches";
        String branchBody = "{\"name\":\"Main\",\"address\":\"A\",\"timezone\":\"Europe/Moscow\"}";
        UUID firstBranch = UUID.fromString(JsonPath.read(first.post(firstRoot, branchBody)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        UUID secondBranch = UUID.fromString(JsonPath.read(second.post(secondRoot, branchBody)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        String firstPath = firstRoot + "/" + firstBranch;
        String secondPath = secondRoot + "/" + secondBranch;

        browser().get(firstRoot).andExpect(status().isUnauthorized());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(firstRoot)
                .session(first.session).contentType(MediaType.APPLICATION_JSON).content(branchBody))
                .andExpect(status().isForbidden());
        first.get(secondRoot).andExpect(status().isNotFound());
        first.put(secondPath, branchBody).andExpect(status().isNotFound());
        first.post(firstRoot, "{\"name\":\"main\",\"address\":\"B\",\"timezone\":\"UTC\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.fieldErrors.name").exists());
        first.post(firstRoot, "{\"name\":\"Bad\",\"address\":\"A\",\"timezone\":\"Mars/Base\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.timezone").exists());
        first.post(firstRoot, "{\"name\":\"Bad\",\"address\":\"\",\"timezone\":\"UTC\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.address").exists());

        String serviceBody = "{\"code\":\"PAY\",\"name\":\"Payments\"}";
        UUID firstService = UUID.fromString(JsonPath.read(first.post(firstPath + "/services", serviceBody)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        UUID secondService = UUID.fromString(JsonPath.read(second.post(secondPath + "/services", serviceBody)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        first.post(firstPath + "/services", "{\"code\":\"pay\",\"name\":\"Duplicate\"}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.fieldErrors.code").exists());
        first.post(firstPath + "/services", "{\"code\":\"BAD\",\"name\":\"Bad\",\"avgServiceTimeMinutes\":0}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.avgServiceTimeMinutes").exists());
        first.put(firstPath + "/services/" + secondService + "/active", "{\"active\":false}")
                .andExpect(status().isNotFound());

        UUID window = UUID.fromString(JsonPath.read(first.post(firstPath + "/windows", "{\"number\":1}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        String windowPath = firstPath + "/windows/" + window;
        first.post(firstPath + "/windows", "{\"number\":1}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.fieldErrors.number").exists());
        first.put(windowPath + "/services", "{\"serviceIds\":[\"" + secondService + "\"]}")
                .andExpect(status().isNotFound());
        first.get(windowPath + "/services").andExpect(jsonPath("$").isEmpty());
        first.put(windowPath + "/services", "{\"serviceIds\":[\"" + firstService + "\",\"" + firstService + "\"]}")
                .andExpect(jsonPath("$.length()").value(1));
        first.put(windowPath + "/status", "{\"status\":\"PAUSED\"}")
                .andExpect(status().isConflict());

        jdbc.update("update organization_memberships set status='SUSPENDED' where user_id=? and organization_id=?",
                firstUser, firstOrg);
        first.get(firstRoot).andExpect(status().isNotFound());
        first.post(firstRoot, branchBody).andExpect(status().isNotFound());
        jdbc.update("update organization_memberships set status='ACTIVE' where user_id=? and organization_id=?",
                firstUser, firstOrg);
        jdbc.update("update organizations set status='DISABLED' where id=?", firstOrg);
        first.post(firstRoot, branchBody).andExpect(status().isNotFound());
        assertThat(jdbc.queryForObject("select count(*) from branches where organization_id=?", Integer.class, firstOrg))
                .isEqualTo(1);
    }

    @Test
    void configurationListsUseStableBoundedPages() throws Exception {
        var browser = browser();
        UUID owner = registerAndLogin(browser, email());
        verifyUser(owner);
        UUID organization = create(browser, "Paged " + UUID.randomUUID());
        String branches = "/api/v1/admin/organizations/" + organization + "/branches";
        for (String name : new String[] {"C", "A", "B"}) {
            browser.post(branches, "{\"name\":\"" + name
                    + "\",\"address\":\"Street\",\"timezone\":\"UTC\"}")
                    .andExpect(status().isCreated());
        }
        browser.get(branches + "?size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].name").value("A"));
        browser.get(branches + "?page=1&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.items[0].name").value("B"));
        browser.get(branches + "?page=3&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        browser.get(branches + "?size=101").andExpect(status().isBadRequest());
        browser.get(branches + "?page=2147483647&size=100").andExpect(status().isBadRequest());

        UUID branch = jdbc.queryForObject("select id from branches where organization_id=? and name='A'",
                UUID.class, organization);
        String root = branches + "/" + branch;
        for (String name : new String[] {"C", "A", "B"}) {
            browser.post(root + "/services", "{\"code\":\"" + name
                    + "\",\"name\":\"" + name + "\"}").andExpect(status().isCreated());
        }
        browser.get(root + "/services?page=1&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].name").value("B"));
        for (int number : new int[] {3, 1, 2}) {
            browser.post(root + "/windows", "{\"number\":" + number + "}")
                    .andExpect(status().isCreated());
        }
        browser.get(root + "/windows?page=1&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[0].number").value(2));
    }

    @Test
    void failedConfigurationAuditRollsBackBranchCreation() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        UUID organizationId = create(browser, "Audit branch " + UUID.randomUUID());
        String name = "Rollback branch " + UUID.randomUUID();
        jdbc.execute("""
                create function reject_branch_audit_for_test() returns trigger language plpgsql as $$
                begin
                    if new.action='BRANCH_CREATED' then
                        raise exception using errcode='23514', message='forced branch audit failure';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger reject_branch_audit_for_test before insert on audit_logs
                for each row execute function reject_branch_audit_for_test()
                """);
        try {
            String body = "{\"name\":\"" + name + "\",\"address\":\"A\",\"timezone\":\"UTC\"}";
            assertThatThrownBy(() -> browser.post(
                    "/api/v1/admin/organizations/" + organizationId + "/branches", body))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("drop trigger reject_branch_audit_for_test on audit_logs");
            jdbc.execute("drop function reject_branch_audit_for_test()");
        }
        assertThat(jdbc.queryForObject("select count(*) from branches where name=?", Integer.class, name))
                .isZero();
    }

    @Test
    void staffInvitationNeedsConfiguredMailDelivery() throws Exception {
        var browser = browser();
        UUID userId = registerAndLogin(browser, email());
        verifyUser(userId);
        UUID organizationId = create(browser, "No mail " + UUID.randomUUID());
        String invitedEmail = email();
        browser.post("/api/v1/admin/organizations/" + organizationId + "/invitations",
                "{\"email\":\"" + invitedEmail + "\",\"role\":\"ORG_ADMIN\"}")
                .andExpect(status().isServiceUnavailable());
        assertThat(jdbc.queryForObject("select count(*) from staff_invitations where email=?", Integer.class,
                invitedEmail)).isZero();
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private UUID registerAndLogin(Browser browser, String email) throws Exception {
        String body = browser.post("/api/v1/auth/register", """
                {"email":"%s","password":"%s","displayName":"Owner"}
                """.formatted(email, PASSWORD)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", """
                {"email":"%s","password":"%s"}
                """.formatted(email, PASSWORD)).andExpect(status().isOk());
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private void verifyUser(UUID userId) {
        jdbc.update("update users set email_verified_at=now() where id=?", userId);
    }

    private UUID create(Browser browser, String name) throws Exception {
        String body = browser.post("/api/v1/admin/organizations", organization(name))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private String organization(String name) {
        return "{\"name\":\"%s\",\"description\":\"Demo\"}".formatted(name);
    }

    private String email() {
        return "owner-" + UUID.randomUUID() + "@example.test";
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

        private org.springframework.test.web.servlet.ResultActions get(UUID organizationId) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(
                    "/api/v1/admin/organizations/" + organizationId).session(session));
        }

        private org.springframework.test.web.servlet.ResultActions put(UUID organizationId, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                    "/api/v1/admin/organizations/" + organizationId)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }

        private org.springframework.test.web.servlet.ResultActions put(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(path)
                    .session(session).header("X-CSRF-TOKEN", token)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }

        private org.springframework.test.web.servlet.ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .session(session));
        }
    }
}
