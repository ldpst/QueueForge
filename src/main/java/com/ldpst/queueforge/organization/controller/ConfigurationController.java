package com.ldpst.queueforge.organization.controller;

import java.net.URI;
import java.util.List;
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
import com.ldpst.queueforge.organization.model.BranchRequest;
import com.ldpst.queueforge.organization.model.BranchStatusRequest;
import com.ldpst.queueforge.organization.model.BranchView;
import com.ldpst.queueforge.organization.model.QueueServiceRequest;
import com.ldpst.queueforge.organization.model.QueueServiceView;
import com.ldpst.queueforge.organization.model.ServiceStatusRequest;
import com.ldpst.queueforge.organization.model.WindowRequest;
import com.ldpst.queueforge.organization.model.WindowServicesRequest;
import com.ldpst.queueforge.organization.model.WindowStatusRequest;
import com.ldpst.queueforge.organization.model.WindowView;
import com.ldpst.queueforge.organization.service.ConfigurationService;
import com.ldpst.queueforge.common.PageResult;

@RestController
@RequestMapping("/api/v1/admin/organizations/{organizationId}/branches")
public class ConfigurationController {
    private final ConfigurationService configuration;

    public ConfigurationController(ConfigurationService configuration) {
        this.configuration = configuration;
    }

    @GetMapping
    public PageResult<BranchView> branches(@PathVariable UUID organizationId,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "20") int size,
                                           Authentication authentication) {
        return configuration.branches(actor(authentication), organizationId, page, size);
    }

    @PostMapping
    public ResponseEntity<BranchView> createBranch(@PathVariable UUID organizationId,
                                                    @Valid @RequestBody BranchRequest request,
                                                    Authentication authentication) {
        var branch = configuration.createBranch(actor(authentication), organizationId, request);
        return ResponseEntity.created(URI.create("/api/v1/admin/organizations/" + organizationId
                + "/branches/" + branch.id())).body(branch);
    }

    @GetMapping("/{branchId}")
    public BranchView branch(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                             Authentication authentication) {
        return configuration.branch(actor(authentication), organizationId, branchId);
    }

    @PutMapping("/{branchId}")
    public BranchView updateBranch(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                   @Valid @RequestBody BranchRequest request, Authentication authentication) {
        return configuration.updateBranch(actor(authentication), organizationId, branchId, request);
    }

    @PutMapping("/{branchId}/status")
    public BranchView branchStatus(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                   @Valid @RequestBody BranchStatusRequest request, Authentication authentication) {
        return configuration.setBranchStatus(actor(authentication), organizationId, branchId, request.status());
    }

    @GetMapping("/{branchId}/services")
    public PageResult<QueueServiceView> services(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size,
                                                  Authentication authentication) {
        return configuration.services(actor(authentication), organizationId, branchId, page, size);
    }

    @PostMapping("/{branchId}/services")
    public ResponseEntity<QueueServiceView> createService(@PathVariable UUID organizationId,
                                                           @PathVariable UUID branchId,
                                                           @Valid @RequestBody QueueServiceRequest request,
                                                           Authentication authentication) {
        var service = configuration.createService(actor(authentication), organizationId, branchId, request);
        return ResponseEntity.created(URI.create("/api/v1/admin/organizations/" + organizationId
                + "/branches/" + branchId + "/services/" + service.id())).body(service);
    }

    @GetMapping("/{branchId}/services/{serviceId}")
    public QueueServiceView service(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                    @PathVariable UUID serviceId, Authentication authentication) {
        return configuration.service(actor(authentication), organizationId, branchId, serviceId);
    }

    @PutMapping("/{branchId}/services/{serviceId}")
    public QueueServiceView updateService(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                          @PathVariable UUID serviceId,
                                          @Valid @RequestBody QueueServiceRequest request,
                                          Authentication authentication) {
        return configuration.updateService(actor(authentication), organizationId, branchId, serviceId, request);
    }

    @PutMapping("/{branchId}/services/{serviceId}/active")
    public QueueServiceView serviceStatus(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                          @PathVariable UUID serviceId,
                                          @Valid @RequestBody ServiceStatusRequest request,
                                          Authentication authentication) {
        return configuration.setServiceActive(actor(authentication), organizationId, branchId,
                serviceId, request.active());
    }

    @GetMapping("/{branchId}/windows")
    public PageResult<WindowView> windows(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                          @RequestParam(defaultValue = "0") int page,
                                          @RequestParam(defaultValue = "20") int size,
                                          Authentication authentication) {
        return configuration.windows(actor(authentication), organizationId, branchId, page, size);
    }

    @PostMapping("/{branchId}/windows")
    public ResponseEntity<WindowView> createWindow(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                                    @Valid @RequestBody WindowRequest request,
                                                    Authentication authentication) {
        var window = configuration.createWindow(actor(authentication), organizationId, branchId, request);
        return ResponseEntity.created(URI.create("/api/v1/admin/organizations/" + organizationId
                + "/branches/" + branchId + "/windows/" + window.id())).body(window);
    }

    @GetMapping("/{branchId}/windows/{windowId}")
    public WindowView window(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                             @PathVariable UUID windowId, Authentication authentication) {
        return configuration.window(actor(authentication), organizationId, branchId, windowId);
    }

    @PutMapping("/{branchId}/windows/{windowId}/status")
    public WindowView windowStatus(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                   @PathVariable UUID windowId, @Valid @RequestBody WindowStatusRequest request,
                                   Authentication authentication) {
        return configuration.setWindowStatus(actor(authentication), organizationId, branchId,
                windowId, request.status(), request.reason());
    }

    @GetMapping("/{branchId}/windows/{windowId}/services")
    public List<UUID> windowServices(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                     @PathVariable UUID windowId, Authentication authentication) {
        return configuration.windowServices(actor(authentication), organizationId, branchId, windowId);
    }

    @PutMapping("/{branchId}/windows/{windowId}/services")
    public List<UUID> replaceWindowServices(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                             @PathVariable UUID windowId,
                                             @Valid @RequestBody WindowServicesRequest request,
                                             Authentication authentication) {
        return configuration.replaceWindowServices(actor(authentication), organizationId, branchId,
                windowId, request.serviceIds());
    }

    @ExceptionHandler(ConfigurationService.Problem.class)
    public ProblemDetail configurationProblem(ConfigurationService.Problem problem) {
        return switch (problem.kind()) {
            case NOT_FOUND -> ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Configuration item not found");
            case INVALID_TIMEZONE -> fieldProblem(HttpStatus.BAD_REQUEST, "Invalid timezone", "timezone");
            case DUPLICATE -> fieldProblem(HttpStatus.CONFLICT, "Value is already in use", problem.field());
            case INVALID_TRANSITION -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Invalid window status transition");
            case INACTIVE_BRANCH -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Branch is disabled");
            case ACTIVE_TICKET -> ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                    "Window has an active ticket");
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
