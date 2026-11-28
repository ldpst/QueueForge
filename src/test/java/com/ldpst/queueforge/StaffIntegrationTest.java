package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.ServletException;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@Import(StaffIntegrationTest.MailTestConfig.class)
class StaffIntegrationTest {
    private static final String PASSWORD = "a-good-password-123";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired CapturingMailSender mail;

    @Test
    void administratorGrantsVerifiedOperatorDirectlyAndRevocationRemovesAccess() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        UUID branch = createBranch(owner, org);
        UUID window = createWindow(owner, org, branch);
        var employee = browser();
        String employeeEmail = email();
        UUID employeeId = register(employee, employeeEmail);
        String path = "/api/v1/admin/organizations/" + org + "/operators";
        String body = "{\"email\":\"%s\",\"branchId\":\"%s\"}".formatted(employeeEmail.toUpperCase(java.util.Locale.ROOT), branch);
        browser().post(path, body).andExpect(status().isUnauthorized());
        employee.post(path, body).andExpect(status().isNotFound());
        mvc.perform(post(path).session(owner.session).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        owner.post(path, body).andExpect(status().isForbidden());
        verify(employeeId);
        String membership = JsonPath.read(owner.post(path, body).andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("OPERATOR"))
                .andExpect(jsonPath("$.email").value(employeeEmail))
                .andReturn().getResponse().getContentAsString(), "$.id");
        owner.post(path, body).andExpect(status().isConflict());
        employee.get("/api/v1/auth/me").andExpect(jsonPath("$.roles[1]").value("OPERATOR"));
        String operatorPath = "/api/v1/admin/organizations/" + org + "/branches/" + branch
                + "/windows/" + window + "/operator";
        owner.post(operatorPath, "{\"membershipId\":\"" + membership + "\"}").andExpect(status().isOk());
        employee.get("/api/v1/operator/windows").andExpect(jsonPath("$.total").value(1));
        owner.post("/api/v1/admin/organizations/" + org + "/memberships/" + membership + "/revoke", "{}")
                .andExpect(status().isOk());
        employee.get("/api/v1/operator/windows").andExpect(jsonPath("$.total").value(0));
        assertThat(jdbc.queryForObject("select count(*) from staff_invitations where organization_id=?",
                Integer.class, org)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from audit_logs where organization_id=? and actor_id=? and action='OPERATOR_ACCESS_GRANTED'",
                Integer.class, org, ownerId)).isEqualTo(1);
        owner.post(path, body).andExpect(status().isCreated());
    }

    @Test
    void coAdministratorCanGrantOnlyWithinOwnOrganizationToActiveVerifiedUsers() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        UUID branch = createBranch(owner, org);
        var coAdmin = browser();
        UUID coAdminId = register(coAdmin, email());
        verify(coAdminId);
        jdbc.update("insert into organization_memberships(user_id,organization_id,role_id) select ?,?,id from roles where code='ORG_ADMIN'",
                coAdminId, org);
        var target = browser();
        String targetEmail = email();
        UUID targetId = register(target, targetEmail);
        verify(targetId);
        String path = "/api/v1/admin/organizations/" + org + "/operators";
        String body = "{\"email\":\"%s\",\"branchId\":\"%s\"}".formatted(targetEmail, branch);
        coAdmin.post(path, body.replace(branch.toString(), UUID.randomUUID().toString())).andExpect(status().isNotFound());
        coAdmin.post(path, body.replace(targetEmail, email())).andExpect(status().isNotFound());
        jdbc.update("update users set status='BLOCKED' where id=?", targetId);
        coAdmin.post(path, body).andExpect(status().isForbidden());
        jdbc.update("update users set status='ACTIVE' where id=?", targetId);
        coAdmin.post(path, body).andExpect(status().isCreated());
        coAdmin.post(path.replace(org.toString(), UUID.randomUUID().toString()), body).andExpect(status().isNotFound());
    }

    @Test
    void operatorInvitationRequiresMatchingVerifiedAccountAndRevocationRemovesWindowAccess() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        UUID branch = createBranch(owner, org);
        UUID window = createWindow(owner, org, branch);
        String employeeEmail = email();
        var employee = browser();
        UUID employeeId = register(employee, employeeEmail);

        String invitePath = "/api/v1/admin/organizations/" + org + "/invitations";
        String body = "{\"email\":\"" + employeeEmail.toUpperCase() + "\",\"role\":\"OPERATOR\",\"branchId\":\"" + branch + "\"}";
        browser().post(invitePath, body).andExpect(status().isUnauthorized());
        mvc.perform(post(invitePath)
                .session(owner.session).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        String response = owner.post(invitePath, body).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.email").value(employeeEmail))
                .andReturn().getResponse().getContentAsString();
        UUID invitationId = UUID.fromString(JsonPath.read(response, "$.id"));
        owner.get(invitePath + "?size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(invitationId.toString()));
        owner.get(invitePath + "?page=1&size=1").andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0));
        owner.get(invitePath + "?size=101").andExpect(status().isBadRequest());
        assertThat(response).doesNotContain("token");
        String token = invitationToken(employeeEmail, 1);
        assertThat(jdbc.queryForObject("select token_hash from staff_invitations where id=?", String.class, invitationId))
                .doesNotContain(token);

        owner.post("/api/v1/staff/invitations/accept", tokenBody(token))
                .andExpect(status().isForbidden());
        employee.post("/api/v1/staff/invitations/accept", tokenBody(token))
                .andExpect(status().isForbidden());
        verify(employeeId);
        String accepted = employee.post("/api/v1/staff/invitations/accept", tokenBody(token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("OPERATOR"))
                .andExpect(jsonPath("$.email").value(employeeEmail))
                .andExpect(jsonPath("$.branchId").value(branch.toString()))
                .andReturn().getResponse().getContentAsString();
        UUID membershipId = UUID.fromString(JsonPath.read(accepted, "$.id"));
        employee.post("/api/v1/staff/invitations/accept", tokenBody(token))
                .andExpect(status().isBadRequest());
        employee.get("/api/v1/admin/organizations/" + org)
                .andExpect(status().isNotFound());
        employee.get("/api/v1/auth/me").andExpect(jsonPath("$.roles[1]").value("OPERATOR"));

        String operatorPath = "/api/v1/admin/organizations/" + org + "/branches/" + branch
                + "/windows/" + window + "/operator";
        owner.post(operatorPath, "{\"membershipId\":\"" + membershipId + "\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.userId").value(employeeId.toString()));
        owner.get(operatorPath).andExpect(jsonPath("$.membershipId").value(membershipId.toString()));
        owner.get("/api/v1/admin/organizations/" + org + "/memberships")
                .andExpect(jsonPath("$.items[0].email").value(employeeEmail));
        owner.post("/api/v1/admin/organizations/" + org + "/memberships/" + membershipId + "/revoke", "{}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ENDED"));
        owner.get(operatorPath).andExpect(status().isNotFound());
        owner.post(operatorPath, "{\"membershipId\":\"" + membershipId + "\"}")
                .andExpect(status().isNotFound());
        employee.get("/api/v1/auth/me").andExpect(jsonPath("$.roles.length()").value(1));
        assertThat(jdbc.queryForObject("""
                select count(*) from audit_logs where organization_id=? and actor_id=?
                  and action in ('STAFF_INVITED','WINDOW_OPERATOR_ASSIGNED','STAFF_ACCESS_REVOKED')
                """, Integer.class, org, ownerId)).isEqualTo(3);
        assertThat(jdbc.queryForObject("""
                select count(*) from operator_window_assignments
                where membership_id=? and revoked_at is not null
                """, Integer.class, membershipId)).isEqualTo(1);
    }

    @Test
    void resendRotatesTokenAndCoAdministratorGetsOnlyInvitedOrganization() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        UUID otherOrg = createOrganization(owner);
        String colleagueEmail = email();
        String invitePath = "/api/v1/admin/organizations/" + org + "/invitations";
        String invitationBody = "{\"email\":\"" + colleagueEmail + "\",\"role\":\"ORG_ADMIN\"}";
        String response = owner.post(invitePath, invitationBody).andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        UUID invitationId = UUID.fromString(JsonPath.read(response, "$.id"));
        String oldToken = invitationToken(colleagueEmail, 1);
        owner.post(invitePath, invitationBody).andExpect(status().isConflict())
                .andExpect(jsonPath("$.fieldErrors.email").exists());
        owner.post(invitePath, "{\"email\":\"" + email() + "\",\"role\":\"ORG_ADMIN\",\"branchId\":\"" + UUID.randomUUID() + "\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.fieldErrors.branchId").exists());
        owner.post(invitePath + "/" + invitationId + "/resend", "{}")
                .andExpect(status().isTooManyRequests());
        jdbc.update("update staff_invitations set last_sent_at=now()-interval '2 minutes' where id=?", invitationId);
        owner.post(invitePath + "/" + invitationId + "/resend", "{}")
                .andExpect(status().isAccepted());
        String newToken = invitationToken(colleagueEmail, 2);
        assertThat(newToken).isNotEqualTo(oldToken);

        var colleague = browser();
        UUID colleagueId = register(colleague, colleagueEmail);
        verify(colleagueId);
        colleague.post("/api/v1/staff/invitations/accept", tokenBody(oldToken))
                .andExpect(status().isBadRequest());
        colleague.post("/api/v1/staff/invitations/accept", tokenBody(newToken))
                .andExpect(status().isOk()).andExpect(jsonPath("$.role").value("ORG_ADMIN"));
        colleague.get("/api/v1/admin/organizations/" + org).andExpect(status().isOk());
        colleague.get("/api/v1/admin/organizations/" + otherOrg).andExpect(status().isNotFound());
        colleague.post("/api/v1/admin/organizations/" + org + "/branches",
                "{\"name\":\"Colleague branch\",\"address\":\"A\",\"timezone\":\"UTC\"}")
                .andExpect(status().isCreated());
        owner.get(invitePath).andExpect(jsonPath("$.items[0].status").value("ACCEPTED"));
        owner.get("/api/v1/admin/organizations/" + org + "/memberships")
                .andExpect(jsonPath("$.items.length()").value(2));
        owner.get("/api/v1/admin/organizations/" + org + "/memberships?page=1&size=1")
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items.length()").value(1));
        owner.post("/api/v1/admin/organizations/" + org + "/memberships/"
                + jdbc.queryForObject("select id from organization_memberships where user_id=? and organization_id=? and branch_id is null", UUID.class, ownerId, org)
                + "/revoke", "{}").andExpect(status().isConflict());
    }

    @Test
    void expiredAndRevokedInvitationsAndCrossBranchAssignmentsAreRejected() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        UUID branchA = createBranch(owner, org);
        UUID branchB = UUID.fromString(JsonPath.read(owner.post(
                "/api/v1/admin/organizations/" + org + "/branches",
                "{\"name\":\"Second\",\"address\":\"B\",\"timezone\":\"UTC\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id"));
        UUID windowA = createWindow(owner, org, branchA);
        UUID windowB = createWindow(owner, org, branchB);
        String employeeEmail = email();
        var employee = browser();
        UUID employeeId = register(employee, employeeEmail);
        verify(employeeId);
        String invitePath = "/api/v1/admin/organizations/" + org + "/invitations";
        String inviteBody = "{\"email\":\"" + employeeEmail + "\",\"role\":\"OPERATOR\",\"branchId\":\"" + branchA + "\"}";
        UUID expiredId = UUID.fromString(JsonPath.read(owner.post(invitePath, inviteBody)
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.id"));
        String expiredToken = invitationToken(employeeEmail, 1);
        jdbc.update("""
                update staff_invitations
                set created_at=now()-interval '2 days',expires_at=now()-interval '1 second'
                where id=?
                """, expiredId);
        employee.post("/api/v1/staff/invitations/accept", tokenBody(expiredToken))
                .andExpect(status().isBadRequest());
        owner.post(invitePath + "/" + expiredId + "/revoke", "{}")
                .andExpect(status().isNoContent());
        employee.post("/api/v1/staff/invitations/accept", tokenBody(expiredToken))
                .andExpect(status().isBadRequest());

        owner.post(invitePath, inviteBody).andExpect(status().isAccepted());
        String token = invitationToken(employeeEmail, 2);
        UUID membershipId = UUID.fromString(JsonPath.read(employee.post(
                "/api/v1/staff/invitations/accept", tokenBody(token))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.id"));
        String operatorA = "/api/v1/admin/organizations/" + org + "/branches/" + branchA
                + "/windows/" + windowA + "/operator";
        String operatorB = "/api/v1/admin/organizations/" + org + "/branches/" + branchB
                + "/windows/" + windowB + "/operator";
        owner.post(operatorB, "{\"membershipId\":\"" + membershipId + "\"}")
                .andExpect(status().isNotFound());
        owner.post(operatorA, "{\"membershipId\":\"" + membershipId + "\"}")
                .andExpect(status().isOk());
        UUID secondOperator = register(browser(), email());
        verify(secondOperator);
        UUID secondMembership = jdbc.queryForObject("""
                insert into organization_memberships(user_id,organization_id,branch_id,role_id,status)
                select ?,?,?,id,'ACTIVE' from roles where code='OPERATOR' returning id
                """, UUID.class, secondOperator, org, branchA);
        owner.post(operatorA, "{\"membershipId\":\"" + secondMembership + "\"}")
                .andExpect(status().isConflict());
        owner.delete(operatorA).andExpect(status().isNoContent());
        owner.get(operatorA).andExpect(status().isNotFound());
        owner.post(operatorA, "{\"membershipId\":\"" + secondMembership + "\"}")
                .andExpect(status().isOk());
        assertThatThrownBy(() -> jdbc.update("""
                insert into operator_window_assignments(membership_id,branch_id,operator_window_id)
                values (?,?,?)
                """, membershipId, branchB, windowB)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void auditFailureRollsBackInvitationAndDoesNotSendEmail() throws Exception {
        var owner = browser();
        UUID ownerId = register(owner, email());
        verify(ownerId);
        UUID org = createOrganization(owner);
        String invitedEmail = email();
        jdbc.execute("""
                create function reject_staff_audit_for_test() returns trigger language plpgsql as $$
                begin
                    if new.action='STAFF_INVITED' then
                        raise exception using errcode='23514', message='forced staff audit failure';
                    end if;
                    return new;
                end $$
                """);
        jdbc.execute("""
                create trigger reject_staff_audit_for_test before insert on audit_logs
                for each row execute function reject_staff_audit_for_test()
                """);
        try {
            assertThatThrownBy(() -> owner.post("/api/v1/admin/organizations/" + org + "/invitations",
                    "{\"email\":\"" + invitedEmail + "\",\"role\":\"ORG_ADMIN\"}"))
                    .isInstanceOf(ServletException.class)
                    .hasCauseInstanceOf(DataIntegrityViolationException.class);
        } finally {
            jdbc.execute("drop trigger reject_staff_audit_for_test on audit_logs");
            jdbc.execute("drop function reject_staff_audit_for_test()");
        }
        assertThat(jdbc.queryForObject("select count(*) from staff_invitations where email=?", Integer.class,
                invitedEmail)).isZero();
        assertThat(invitationsFor(invitedEmail)).isEmpty();
    }

    private Browser browser() throws Exception {
        var response = mvc.perform(get("/api/v1/auth/csrf"))
                .andExpect(status().isOk()).andReturn();
        return new Browser((MockHttpSession) response.getRequest().getSession(false),
                JsonPath.read(response.getResponse().getContentAsString(), "$.token"));
    }

    private UUID register(Browser browser, String email) throws Exception {
        String body = browser.post("/api/v1/auth/register", """
                {"email":"%s","password":"%s","displayName":"Staff"}
                """.formatted(email, PASSWORD)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        browser.post("/api/v1/auth/login", """
                {"email":"%s","password":"%s"}
                """.formatted(email, PASSWORD)).andExpect(status().isOk());
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private void verify(UUID userId) {
        jdbc.update("update users set email_verified_at=now() where id=?", userId);
    }

    private UUID createOrganization(Browser browser) throws Exception {
        String body = browser.post("/api/v1/admin/organizations",
                "{\"name\":\"Staff " + UUID.randomUUID() + "\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID createBranch(Browser browser, UUID org) throws Exception {
        String body = browser.post("/api/v1/admin/organizations/" + org + "/branches",
                "{\"name\":\"Branch " + UUID.randomUUID() + "\",\"address\":\"A\",\"timezone\":\"UTC\"}")
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private UUID createWindow(Browser browser, UUID org, UUID branch) throws Exception {
        String body = browser.post("/api/v1/admin/organizations/" + org + "/branches/" + branch + "/windows",
                "{\"number\":1}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private String invitationToken(String email, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (invitationsFor(email).size() < count && System.nanoTime() < deadline) Thread.sleep(20);
        assertThat(invitationsFor(email)).hasSize(count);
        String text = invitationsFor(email).getLast().getText();
        return text.substring(text.indexOf(": ") + 2, text.indexOf('\n'));
    }

    private List<SimpleMailMessage> invitationsFor(String email) {
        return mail.messages.stream().filter(message -> message.getTo() != null
                && message.getTo()[0].equals(email)
                && "QueueForge: приглашение сотрудника".equals(message.getSubject())).toList();
    }

    private String tokenBody(String token) {
        return "{\"token\":\"" + token + "\"}";
    }

    private String email() {
        return "staff-" + UUID.randomUUID() + "@example.test";
    }

    private class Browser {
        private final MockHttpSession session;
        private final String csrf;

        private Browser(MockHttpSession session, String csrf) {
            this.session = session;
            this.csrf = csrf;
        }

        private ResultActions post(String path, String body) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(path)
                    .session(session).header("X-CSRF-TOKEN", csrf)
                    .contentType(MediaType.APPLICATION_JSON).content(body));
        }

        private ResultActions get(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)
                    .session(session));
        }

        private ResultActions delete(String path) throws Exception {
            return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(path)
                    .session(session).header("X-CSRF-TOKEN", csrf));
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

        @Override
        public void send(SimpleMailMessage... messages) {
            this.messages.addAll(List.of(messages));
        }
    }
}
