package com.ldpst.queueforge.system.controller;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.system.model.AuditEntry;
import com.ldpst.queueforge.system.service.AuditService;
import com.ldpst.queueforge.system.service.SystemService;

@RestController
public class AuditController {
    private final AuditService service;

    public AuditController(AuditService service) { this.service = service; }

    @GetMapping("/api/v1/system/audit")
    public PageResult<AuditEntry> system(@RequestParam(required = false) Instant from,
                                         @RequestParam(required = false) Instant to,
                                         @RequestParam(required = false) UUID actorId,
                                         @RequestParam(required = false) UUID organizationId,
                                         @RequestParam(required = false) UUID branchId,
                                         @RequestParam(required = false) String action,
                                         @RequestParam(required = false) String entityType,
                                         @RequestParam(defaultValue = "0") int page,
                                         @RequestParam(defaultValue = "20") int size,
                                         Authentication authentication) {
        return service.system(actor(authentication), from, to, actorId, organizationId,
                branchId, action, entityType, page, size);
    }

    @GetMapping("/api/v1/admin/organizations/{organizationId}/audit")
    public PageResult<AuditEntry> organization(@PathVariable UUID organizationId,
                                               @RequestParam(required = false) Instant from,
                                               @RequestParam(required = false) Instant to,
                                               @RequestParam(required = false) UUID actorId,
                                               @RequestParam(required = false) UUID branchId,
                                               @RequestParam(required = false) String action,
                                               @RequestParam(required = false) String entityType,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size,
                                               Authentication authentication) {
        return service.organization(actor(authentication), organizationId, from, to,
                actorId, branchId, action, entityType, page, size);
    }

    @ExceptionHandler(AuditService.NotFound.class)
    ProblemDetail missing() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Audit scope not found");
    }

    @ExceptionHandler(SystemService.Problem.class)
    ProblemDetail forbidden() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN, "System administrator required");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid period, filter, page or size");
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
