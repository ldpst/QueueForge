package com.ldpst.queueforge.analytics.controller;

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
import com.ldpst.queueforge.analytics.model.ClientAnalyticsView;
import com.ldpst.queueforge.analytics.model.OrganizationAnalyticsView;
import com.ldpst.queueforge.analytics.service.AnalyticsService;

@RestController
public class AnalyticsController {
    private final AnalyticsService analytics;

    public AnalyticsController(AnalyticsService analytics) {
        this.analytics = analytics;
    }

    @GetMapping("/api/v1/analytics/me")
    public ClientAnalyticsView client(@RequestParam Instant from, @RequestParam Instant to,
                                      @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size,
                                      Authentication authentication) {
        return analytics.client(actor(authentication), from, to, page, size);
    }

    @GetMapping("/api/v1/admin/organizations/{organizationId}/analytics")
    public OrganizationAnalyticsView organization(@PathVariable UUID organizationId,
                                                  @RequestParam Instant from, @RequestParam Instant to,
                                                  @RequestParam(required = false) UUID branchId,
                                                  @RequestParam(required = false) UUID serviceId,
                                                  @RequestParam(required = false) UUID windowId,
                                                  @RequestParam(defaultValue = "0") int page,
                                                  @RequestParam(defaultValue = "20") int size,
                                                  Authentication authentication) {
        return analytics.organization(actor(authentication), organizationId, from, to,
                branchId, serviceId, windowId, page, size);
    }

    @ExceptionHandler(AnalyticsService.NotFound.class)
    ProblemDetail missing() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Analytics scope not found");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    ProblemDetail invalid() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid period, page or size");
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
