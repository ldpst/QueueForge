package com.ldpst.queueforge.catalog.controller;

import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.ldpst.queueforge.catalog.model.OrganizationPage;
import com.ldpst.queueforge.catalog.model.OrganizationSummary;
import com.ldpst.queueforge.catalog.model.BranchSummary;
import com.ldpst.queueforge.catalog.model.ServiceSummary;
import com.ldpst.queueforge.catalog.model.QueueSnapshot;
import com.ldpst.queueforge.catalog.service.OrganizationCatalogService;
import com.ldpst.queueforge.common.PageResult;

@RestController
@RequestMapping("/api/v1/organizations")
public class OrganizationCatalogController {
    private final OrganizationCatalogService service;

    public OrganizationCatalogController(OrganizationCatalogService service) {
        this.service = service;
    }

    @GetMapping
    public OrganizationPage list(@RequestParam(required = false) String q,
                                 @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "20") int size) {
        return service.list(q, page, size);
    }

    @GetMapping("/{organizationId}")
    public OrganizationSummary organization(@PathVariable UUID organizationId) {
        return service.organization(organizationId);
    }

    @GetMapping("/{organizationId}/branches")
    public PageResult<BranchSummary> branches(@PathVariable UUID organizationId,
                                              @RequestParam(required = false) String q,
                                              @RequestParam(defaultValue = "0") int page,
                                              @RequestParam(defaultValue = "20") int size) {
        return service.branches(organizationId, q, page, size);
    }

    @GetMapping("/{organizationId}/branches/{branchId}")
    public BranchSummary branch(@PathVariable UUID organizationId, @PathVariable UUID branchId) {
        return service.branch(organizationId, branchId);
    }

    @GetMapping("/{organizationId}/branches/{branchId}/services")
    public PageResult<ServiceSummary> services(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                               @RequestParam(required = false) String q,
                                               @RequestParam(defaultValue = "0") int page,
                                               @RequestParam(defaultValue = "20") int size) {
        return service.services(organizationId, branchId, q, page, size);
    }

    @GetMapping("/{organizationId}/branches/{branchId}/services/{serviceId}")
    public ServiceSummary queueService(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                                       @PathVariable UUID serviceId) {
        return service.service(organizationId, branchId, serviceId);
    }

    @GetMapping("/{organizationId}/branches/{branchId}/services/{serviceId}/queue")
    public QueueSnapshot queue(@PathVariable UUID organizationId, @PathVariable UUID branchId,
                               @PathVariable UUID serviceId) {
        return service.queue(organizationId, branchId, serviceId);
    }

    @ExceptionHandler(OrganizationCatalogService.NotFound.class)
    ProblemDetail missingCatalogItem() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Catalog item not found");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail badCatalogQuery() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid catalog query, page or size");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ProblemDetail badCatalogParameter(MethodArgumentTypeMismatchException error) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid query parameter");
        problem.setProperty("fieldErrors", Map.of(error.getName(), "Invalid value"));
        return problem;
    }
}
