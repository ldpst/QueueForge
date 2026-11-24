package com.ldpst.queueforge.system.controller;

import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.system.model.StatusRequest;
import com.ldpst.queueforge.system.model.SystemOrganizationView;
import com.ldpst.queueforge.system.model.SystemMetricsView;
import com.ldpst.queueforge.system.model.SystemUserView;
import com.ldpst.queueforge.system.service.SystemService;

@RestController
public class SystemController {
    private final SystemService service;

    public SystemController(SystemService service) { this.service = service; }

    @GetMapping("/api/v1/system/users")
    public PageResult<SystemUserView> users(@RequestParam(required = false) String status,
                                            @RequestParam(required = false) String q,
                                            @RequestParam(defaultValue = "0") int page,
                                            @RequestParam(defaultValue = "20") int size,
                                            Authentication authentication) {
        return service.users(actor(authentication), status, q, page, size);
    }

    @GetMapping("/api/v1/system/metrics")
    public SystemMetricsView metrics(Authentication authentication) {
        return service.metrics(actor(authentication));
    }

    @PutMapping("/api/v1/system/users/{id}/status")
    public SystemUserView userStatus(@PathVariable UUID id, @Valid @RequestBody StatusRequest request,
                                     Authentication authentication) {
        return service.userStatus(actor(authentication), id, request.status());
    }

    @GetMapping("/api/v1/system/organizations")
    public PageResult<SystemOrganizationView> organizations(@RequestParam(required = false) String status,
                                                             @RequestParam(required = false) String q,
                                                             @RequestParam(defaultValue = "0") int page,
                                                             @RequestParam(defaultValue = "20") int size,
                                                             Authentication authentication) {
        return service.organizations(actor(authentication), status, q, page, size);
    }

    @PutMapping("/api/v1/system/organizations/{id}/status")
    public SystemOrganizationView organizationStatus(@PathVariable UUID id,
                                                      @Valid @RequestBody StatusRequest request,
                                                      Authentication authentication) {
        return service.organizationStatus(actor(authentication), id, request.status());
    }

    @ExceptionHandler(SystemService.Problem.class)
    ProblemDetail problem(SystemService.Problem problem) {
        return switch (problem.kind()) {
            case FORBIDDEN -> ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "System administrator required");
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Resource not found");
            case BAD_STATUS -> ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid status");
            case SELF_CHANGE -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Own status cannot be changed");
            case LAST_ADMIN -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "Last active system administrator");
        };
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid search, page or size");
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
