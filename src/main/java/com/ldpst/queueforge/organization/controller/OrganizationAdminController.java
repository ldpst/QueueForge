package com.ldpst.queueforge.organization.controller;

import java.net.URI;
import java.util.Map;
import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.organization.model.CreateOrganizationRequest;
import com.ldpst.queueforge.organization.model.OrganizationView;
import com.ldpst.queueforge.organization.model.UpdateOrganizationRequest;
import com.ldpst.queueforge.organization.service.OrganizationService;
import com.ldpst.queueforge.common.PageResult;

@RestController
@RequestMapping("/api/v1/admin/organizations")
public class OrganizationAdminController {
    private final OrganizationService organizations;

    public OrganizationAdminController(OrganizationService organizations) {
        this.organizations = organizations;
    }

    @PostMapping
    public ResponseEntity<OrganizationView> create(@Valid @RequestBody CreateOrganizationRequest request,
                                                   Authentication authentication) {
        UUID userId = ((AccountSession) authentication.getPrincipal()).id();
        var created = organizations.create(userId, request);
        return ResponseEntity.created(URI.create("/api/v1/admin/organizations/" + created.id())).body(created);
    }

    @GetMapping
    public PageResult<OrganizationView> list(@RequestParam(defaultValue = "0") int page,
                                             @RequestParam(defaultValue = "20") int size,
                                             Authentication authentication) {
        UUID userId = ((AccountSession) authentication.getPrincipal()).id();
        return organizations.list(userId, page, size);
    }

    @GetMapping("/{id}")
    public OrganizationView get(@PathVariable UUID id, Authentication authentication) {
        UUID userId = ((AccountSession) authentication.getPrincipal()).id();
        return organizations.get(userId, id);
    }

    @PutMapping("/{id}")
    public OrganizationView update(@PathVariable UUID id, @Valid @RequestBody UpdateOrganizationRequest request,
                                   Authentication authentication) {
        UUID userId = ((AccountSession) authentication.getPrincipal()).id();
        return organizations.update(userId, id, request);
    }

    @ExceptionHandler(OrganizationService.Problem.class)
    public ProblemDetail organizationProblem(OrganizationService.Problem problem) {
        return switch (problem.kind()) {
            case EMAIL_NOT_VERIFIED -> ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
                    "A verified client account is required");
            case DUPLICATE_NAME -> {
                var detail = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                        "Organization name is already registered");
                detail.setProperty("fieldErrors", Map.of("name", "Already registered"));
                yield detail;
            }
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND,
                    "Organization not found");
        };
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalidPage() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid page or size");
    }
}
