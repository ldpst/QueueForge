package com.ldpst.queueforge.catalog.controller;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.ldpst.queueforge.catalog.model.OrganizationPage;
import com.ldpst.queueforge.catalog.service.OrganizationCatalogService;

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
