package com.ldpst.queueforge.organization.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.ldpst.queueforge.account.repository.AccountRepository;
import com.ldpst.queueforge.account.service.AccountMailer;
import com.ldpst.queueforge.organization.model.StaffInvitationRequest;
import com.ldpst.queueforge.organization.model.OperatorAccessRequest;
import com.ldpst.queueforge.organization.model.StaffInvitationView;
import com.ldpst.queueforge.organization.model.StaffMembershipView;
import com.ldpst.queueforge.organization.model.WindowOperatorView;
import com.ldpst.queueforge.organization.model.AssignedWindowView;
import com.ldpst.queueforge.organization.repository.ConfigurationRepository;
import com.ldpst.queueforge.organization.repository.OrganizationRepository;
import com.ldpst.queueforge.organization.repository.StaffRepository;
import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;

@Service
public class StaffService {
    public enum ProblemKind {
        NOT_FOUND, INVALID_INVITATION, WRONG_ACCOUNT, INVALID_SCOPE, DUPLICATE, COOLDOWN,
        MAIL_UNAVAILABLE, SELF_REVOKE, WINDOW_OCCUPIED, INACTIVE_BRANCH
    }

    public static class Problem extends RuntimeException {
        private final ProblemKind kind;
        private final String field;

        public Problem(ProblemKind kind, String field) {
            this.kind = kind;
            this.field = field;
        }

        public ProblemKind kind() { return kind; }
        public String field() { return field; }
    }

    private static final Logger log = LoggerFactory.getLogger(StaffService.class);
    private static final SecureRandom RANDOM = new SecureRandom();
    private final StaffRepository staff;
    private final OrganizationRepository organizations;
    private final ConfigurationRepository configuration;
    private final AccountRepository accounts;
    private final AccountMailer mailer;

    public StaffService(StaffRepository staff, OrganizationRepository organizations,
                        ConfigurationRepository configuration, AccountRepository accounts, AccountMailer mailer) {
        this.staff = staff;
        this.organizations = organizations;
        this.configuration = configuration;
        this.accounts = accounts;
        this.mailer = mailer;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<AssignedWindowView> assignedWindows(UUID actor, int page, int size) {
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(staff.assignedWindows(actor, bounds.size(), bounds.offset()),
                page, size, staff.countAssignedWindows(actor));
    }

    @Transactional
    public StaffMembershipView addOperator(UUID actor, UUID organizationId, OperatorAccessRequest request) {
        requireWrite(actor, organizationId);
        var branch = configuration.branch(organizationId, request.branchId());
        if (branch == null) throw problem(ProblemKind.NOT_FOUND);
        if (!"ACTIVE".equals(branch.status())) throw problem(ProblemKind.INACTIVE_BRANCH);
        var account = accounts.findByEmail(request.email().trim().toLowerCase(Locale.ROOT));
        if (account == null || !accounts.lockAccount(account.id())) throw problem(ProblemKind.NOT_FOUND);
        account = accounts.findById(account.id());
        if (!"ACTIVE".equals(account.status()) || !account.emailVerified()) {
            throw problem(ProblemKind.WRONG_ACCOUNT);
        }
        if (staff.hasOperatorAccess(account.id(), organizationId, request.branchId())) {
            throw problem(ProblemKind.DUPLICATE);
        }
        UUID membershipId = staff.createOperator(account.id(), organizationId, request.branchId());
        staff.grantRole(account.id(), "OPERATOR");
        configuration.audit(actor, organizationId, request.branchId(),
                "OPERATOR_ACCESS_GRANTED", "ORGANIZATION_MEMBERSHIP", membershipId);
        return staff.membership(organizationId, membershipId, false);
    }

    @Transactional
    public StaffInvitationView invite(UUID actor, UUID organizationId, StaffInvitationRequest request) {
        requireWrite(actor, organizationId);
        if (!mailer.configured()) throw problem(ProblemKind.MAIL_UNAVAILABLE);
        validateRoleScope(organizationId, request.role(), request.branchId());
        String email = request.email().trim().toLowerCase(Locale.ROOT);
        String token = token();
        UUID id;
        try {
            id = staff.createInvitation(actor, organizationId, request.branchId(),
                    email, request.role(), hash(token));
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(ProblemKind.DUPLICATE, "email");
        }
        configuration.audit(actor, organizationId, request.branchId(),
                "STAFF_INVITED", "STAFF_INVITATION", id);
        sendAfterCommit(email, token);
        return staff.invitation(organizationId, id, false).view();
    }

    @Transactional(readOnly = true)
    public PageResult<StaffInvitationView> invitations(UUID actor, UUID organizationId, int page, int size) {
        requireRead(actor, organizationId);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(staff.invitations(organizationId, bounds.size(), bounds.offset()),
                page, size, staff.countInvitations(organizationId));
    }

    @Transactional
    public StaffInvitationView resend(UUID actor, UUID organizationId, UUID invitationId) {
        requireWrite(actor, organizationId);
        if (!mailer.configured()) throw problem(ProblemKind.MAIL_UNAVAILABLE);
        var invitation = requireInvitation(organizationId, invitationId);
        if (invitation.acceptedAt() != null || invitation.revokedAt() != null) {
            throw problem(ProblemKind.INVALID_INVITATION);
        }
        if (invitation.lastSentAt().plus(Duration.ofMinutes(1)).isAfter(Instant.now())) {
            throw problem(ProblemKind.COOLDOWN);
        }
        String token = token();
        staff.rotateInvitation(invitationId, hash(token));
        configuration.audit(actor, organizationId, invitation.branchId(),
                "STAFF_INVITATION_RESENT", "STAFF_INVITATION", invitationId);
        sendAfterCommit(invitation.email(), token);
        return staff.invitation(organizationId, invitationId, false).view();
    }

    @Transactional
    public void cancelInvitation(UUID actor, UUID organizationId, UUID invitationId) {
        requireWrite(actor, organizationId);
        var invitation = requireInvitation(organizationId, invitationId);
        if (invitation.acceptedAt() != null || invitation.revokedAt() != null) {
            throw problem(ProblemKind.INVALID_INVITATION);
        }
        staff.revokeInvitation(invitationId);
        configuration.audit(actor, organizationId, invitation.branchId(),
                "STAFF_INVITATION_REVOKED", "STAFF_INVITATION", invitationId);
    }

    @Transactional
    public StaffMembershipView accept(UUID actor, String token) {
        var invitation = staff.invitationByHash(hash(token));
        if (invitation == null || invitation.acceptedAt() != null || invitation.revokedAt() != null
                || !invitation.expiresAt().isAfter(Instant.now())) {
            throw problem(ProblemKind.INVALID_INVITATION);
        }
        if (!accounts.lockAccount(actor)) throw problem(ProblemKind.WRONG_ACCOUNT);
        var account = accounts.findById(actor);
        if (account == null || !"ACTIVE".equals(account.status()) || !account.emailVerified()
                || !account.email().equalsIgnoreCase(invitation.email())) {
            throw problem(ProblemKind.WRONG_ACCOUNT);
        }
        UUID membershipId;
        try {
            membershipId = staff.createMembership(actor, invitation);
        } catch (DuplicateKeyException duplicate) {
            throw problem(ProblemKind.DUPLICATE);
        }
        staff.grantRole(actor, invitation.role());
        staff.acceptInvitation(invitation.id(), actor);
        configuration.audit(actor, invitation.organizationId(), invitation.branchId(),
                "STAFF_INVITATION_ACCEPTED", "ORGANIZATION_MEMBERSHIP", membershipId);
        return staff.membership(invitation.organizationId(), membershipId, false);
    }

    @Transactional(readOnly = true)
    public PageResult<StaffMembershipView> memberships(UUID actor, UUID organizationId, int page, int size) {
        requireRead(actor, organizationId);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(staff.memberships(organizationId, bounds.size(), bounds.offset()),
                page, size, staff.countMemberships(organizationId));
    }

    @Transactional
    public StaffMembershipView revokeMembership(UUID actor, UUID organizationId, UUID membershipId) {
        requireWrite(actor, organizationId);
        var membership = staff.membership(organizationId, membershipId, true);
        if (membership == null) throw problem(ProblemKind.NOT_FOUND);
        if (membership.userId().equals(actor)) throw problem(ProblemKind.SELF_REVOKE);
        if (!membership.status().equals("ACTIVE")) throw problem(ProblemKind.NOT_FOUND);
        staff.endMembership(membershipId);
        if (membership.role() != null) staff.removeUnusedRole(membership.userId(), membership.role());
        configuration.audit(actor, organizationId, membership.branchId(),
                "STAFF_ACCESS_REVOKED", "ORGANIZATION_MEMBERSHIP", membershipId);
        return staff.membership(organizationId, membershipId, false);
    }

    @Transactional(readOnly = true)
    public WindowOperatorView operator(UUID actor, UUID organizationId, UUID branchId, UUID windowId) {
        requireRead(actor, organizationId);
        requireWindow(organizationId, branchId, windowId);
        var assignment = staff.activeAssignment(windowId);
        if (assignment == null) throw problem(ProblemKind.NOT_FOUND);
        return assignment;
    }

    @Transactional
    public WindowOperatorView assign(UUID actor, UUID organizationId, UUID branchId,
                                     UUID windowId, UUID membershipId) {
        requireWrite(actor, organizationId);
        var branch = requireWindow(organizationId, branchId, windowId);
        if (!"ACTIVE".equals(branch.status())) throw problem(ProblemKind.INACTIVE_BRANCH);
        if (!staff.eligibleOperator(organizationId, branchId, membershipId)) {
            throw problem(ProblemKind.NOT_FOUND);
        }
        var existing = staff.activeAssignment(windowId);
        if (existing != null) {
            if (existing.membershipId().equals(membershipId)) return existing;
            throw problem(ProblemKind.WINDOW_OCCUPIED);
        }
        UUID assignmentId;
        try {
            assignmentId = staff.assignWindow(membershipId, branchId, windowId, actor);
        } catch (DuplicateKeyException duplicate) {
            throw problem(ProblemKind.WINDOW_OCCUPIED);
        }
        configuration.audit(actor, organizationId, branchId,
                "WINDOW_OPERATOR_ASSIGNED", "OPERATOR_WINDOW_ASSIGNMENT", assignmentId);
        return staff.activeAssignment(windowId);
    }

    @Transactional
    public void unassign(UUID actor, UUID organizationId, UUID branchId, UUID windowId) {
        requireWrite(actor, organizationId);
        requireWindow(organizationId, branchId, windowId);
        var assignment = staff.activeAssignment(windowId);
        if (assignment == null) throw problem(ProblemKind.NOT_FOUND);
        staff.revokeAssignment(assignment.id(), actor);
        configuration.audit(actor, organizationId, branchId,
                "WINDOW_OPERATOR_REVOKED", "OPERATOR_WINDOW_ASSIGNMENT", assignment.id());
    }

    private void requireRead(UUID actor, UUID organizationId) {
        if (organizations.findForAdministrator(actor, organizationId) == null) throw problem(ProblemKind.NOT_FOUND);
    }

    private void requireWrite(UUID actor, UUID organizationId) {
        if (organizations.lockEditable(actor, organizationId) == null) throw problem(ProblemKind.NOT_FOUND);
    }

    private StaffRepository.Invitation requireInvitation(UUID organizationId, UUID invitationId) {
        var invitation = staff.invitation(organizationId, invitationId, true);
        if (invitation == null) throw problem(ProblemKind.NOT_FOUND);
        return invitation;
    }

    private void validateRoleScope(UUID organizationId, String role, UUID branchId) {
        if ((role.equals("ORG_ADMIN") && branchId != null)
                || (role.equals("OPERATOR") && branchId == null)) {
            throw new Problem(ProblemKind.INVALID_SCOPE, "branchId");
        }
        if (branchId != null && configuration.branch(organizationId, branchId) == null) {
            throw problem(ProblemKind.NOT_FOUND);
        }
    }

    private com.ldpst.queueforge.organization.model.BranchView requireWindow(
            UUID organizationId, UUID branchId, UUID windowId) {
        var branch = configuration.branch(organizationId, branchId);
        if (branch == null || configuration.window(branchId, windowId) == null) {
            throw problem(ProblemKind.NOT_FOUND);
        }
        return branch;
    }

    private void sendAfterCommit(String email, String token) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                try {
                    mailer.send(email, "INVITE_STAFF", token);
                } catch (TaskRejectedException rejected) {
                    log.warn("Staff invitation email queue is full");
                }
            }
        });
    }

    private String token() {
        byte[] random = new byte[32];
        RANDOM.nextBytes(random);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(random);
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private Problem problem(ProblemKind kind) { return new Problem(kind, null); }
}
