package com.ldpst.queueforge.organization.controller;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.organization.model.AcceptInvitationRequest;
import com.ldpst.queueforge.organization.model.OperatorAccessRequest;
import com.ldpst.queueforge.organization.model.StaffInvitationRequest;
import com.ldpst.queueforge.organization.model.StaffInvitationView;
import com.ldpst.queueforge.organization.model.StaffMembershipView;
import com.ldpst.queueforge.organization.model.WindowOperatorRequest;
import com.ldpst.queueforge.organization.model.WindowOperatorView;
import com.ldpst.queueforge.organization.model.AssignedWindowView;
import com.ldpst.queueforge.organization.service.StaffService;
import com.ldpst.queueforge.common.PageResult;

@RestController
public class StaffController {
    private final StaffService staff;

    public StaffController(StaffService staff) {
        this.staff = staff;
    }

    @GetMapping("/api/v1/operator/windows")
    public PageResult<AssignedWindowView> assignedWindows(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            Authentication authentication) {
        return staff.assignedWindows(actor(authentication), page, size);
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/invitations")
    public ResponseEntity<StaffInvitationView> invite(@PathVariable UUID organizationId,
                                                       @Valid @RequestBody StaffInvitationRequest request,
                                                       Authentication authentication) {
        return ResponseEntity.accepted().body(staff.invite(actor(authentication), organizationId, request));
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/operators")
    public ResponseEntity<StaffMembershipView> addOperator(@PathVariable UUID organizationId,
                                                          @Valid @RequestBody OperatorAccessRequest request,
                                                          Authentication authentication) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(staff.addOperator(actor(authentication), organizationId, request));
    }

    @GetMapping("/api/v1/admin/organizations/{organizationId}/invitations")
    public PageResult<StaffInvitationView> invitations(@PathVariable UUID organizationId,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "20") int size,
                                                       Authentication authentication) {
        return staff.invitations(actor(authentication), organizationId, page, size);
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/invitations/{invitationId}/resend")
    public ResponseEntity<StaffInvitationView> resend(@PathVariable UUID organizationId,
                                                       @PathVariable UUID invitationId,
                                                       Authentication authentication) {
        return ResponseEntity.accepted().body(staff.resend(actor(authentication), organizationId, invitationId));
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/invitations/{invitationId}/revoke")
    public ResponseEntity<Void> cancel(@PathVariable UUID organizationId, @PathVariable UUID invitationId,
                                       Authentication authentication) {
        staff.cancelInvitation(actor(authentication), organizationId, invitationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/staff/invitations/accept")
    public StaffMembershipView accept(@Valid @RequestBody AcceptInvitationRequest request,
                                      Authentication authentication) {
        return staff.accept(actor(authentication), request.token());
    }

    @GetMapping("/api/v1/admin/organizations/{organizationId}/memberships")
    public PageResult<StaffMembershipView> memberships(@PathVariable UUID organizationId,
                                                       @RequestParam(defaultValue = "0") int page,
                                                       @RequestParam(defaultValue = "20") int size,
                                                       Authentication authentication) {
        return staff.memberships(actor(authentication), organizationId, page, size);
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/memberships/{membershipId}/revoke")
    public StaffMembershipView revokeMembership(@PathVariable UUID organizationId,
                                                 @PathVariable UUID membershipId,
                                                 Authentication authentication) {
        return staff.revokeMembership(actor(authentication), organizationId, membershipId);
    }

    @GetMapping("/api/v1/admin/organizations/{organizationId}/branches/{branchId}/windows/{windowId}/operator")
    public WindowOperatorView operator(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                       @PathVariable UUID windowId, Authentication authentication) {
        return staff.operator(actor(authentication), organizationId, branchId, windowId);
    }

    @PostMapping("/api/v1/admin/organizations/{organizationId}/branches/{branchId}/windows/{windowId}/operator")
    public WindowOperatorView assign(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                     @PathVariable UUID windowId, @Valid @RequestBody WindowOperatorRequest request,
                                     Authentication authentication) {
        return staff.assign(actor(authentication), organizationId, branchId, windowId, request.membershipId());
    }

    @DeleteMapping("/api/v1/admin/organizations/{organizationId}/branches/{branchId}/windows/{windowId}/operator")
    public ResponseEntity<Void> unassign(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                         @PathVariable UUID windowId, Authentication authentication) {
        staff.unassign(actor(authentication), organizationId, branchId, windowId);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(StaffService.Problem.class)
    public ProblemDetail staffProblem(StaffService.Problem problem) {
        return switch (problem.kind()) {
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Staff item not found");
            case INVALID_INVITATION -> ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST,
                    "Invalid or expired invitation");
            case WRONG_ACCOUNT -> ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                    "An active account with a verified email is required");
            case INVALID_SCOPE -> fieldProblem(HttpStatus.BAD_REQUEST, "Invalid role or branch scope", "branchId");
            case DUPLICATE -> problem.field() == null
                    ? ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Membership already exists")
                    : fieldProblem(HttpStatus.CONFLICT, "Pending invitation already exists", problem.field());
            case COOLDOWN -> ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS,
                    "Invitation can be resent after one minute");
            case MAIL_UNAVAILABLE -> ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
                    "Email delivery is not configured");
            case SELF_REVOKE -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "An administrator cannot revoke their own membership");
            case WINDOW_OCCUPIED -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Window already has an operator");
            case INACTIVE_BRANCH -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Branch is disabled");
        };
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidPage() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid page or size");
    }

    private ProblemDetail fieldProblem(HttpStatus status, String message, String field) {
        var detail = ProblemDetail.forStatusAndDetail(status, message);
        detail.setProperty("fieldErrors", Map.of(field, message));
        return detail;
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
