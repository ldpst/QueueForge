package com.ldpst.queueforge.catalog.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

import com.ldpst.queueforge.catalog.model.OrganizationPage;
import com.ldpst.queueforge.catalog.model.OrganizationSummary;
import com.ldpst.queueforge.catalog.model.BranchSummary;
import com.ldpst.queueforge.catalog.model.ServiceSummary;
import com.ldpst.queueforge.catalog.model.QueueSnapshot;
import com.ldpst.queueforge.catalog.repository.OrganizationCatalogRepository;
import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.common.WaitEstimate;

@Service
public class OrganizationCatalogService {
    public static class NotFound extends RuntimeException {
    }

    private final OrganizationCatalogRepository repository;

    public OrganizationCatalogService(OrganizationCatalogRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public OrganizationPage list(String query, int page, int size) {
        String search = search(query);
        var bounds = PageBounds.of(page, size);
        return new OrganizationPage(repository.findActive(search, bounds.size(), bounds.offset()),
                page, size, repository.countActive(search));
    }

    @Transactional(readOnly = true)
    public OrganizationSummary organization(UUID organizationId) {
        var organization = repository.findActive(organizationId);
        if (organization == null) throw new NotFound();
        return organization;
    }

    @Transactional(readOnly = true)
    public PageResult<BranchSummary> branches(UUID organizationId, String query, int page, int size) {
        organization(organizationId);
        String search = search(query);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.branches(organizationId, search, bounds.size(), bounds.offset()),
                page, size, repository.countBranches(organizationId, search));
    }

    @Transactional(readOnly = true)
    public BranchSummary branch(UUID organizationId, UUID branchId) {
        var branch = repository.branch(organizationId, branchId);
        if (branch == null) throw new NotFound();
        return branch;
    }

    @Transactional(readOnly = true)
    public PageResult<ServiceSummary> services(UUID organizationId, UUID branchId,
                                               String query, int page, int size) {
        branch(organizationId, branchId);
        String search = search(query);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.services(branchId, search, bounds.size(), bounds.offset()),
                page, size, repository.countServices(branchId, search));
    }

    @Transactional(readOnly = true)
    public ServiceSummary service(UUID organizationId, UUID branchId, UUID serviceId) {
        branch(organizationId, branchId);
        var service = repository.service(branchId, serviceId);
        if (service == null) throw new NotFound();
        return service;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public QueueSnapshot queue(UUID organizationId, UUID branchId, UUID serviceId) {
        var queue = repository.queue(organizationId, branchId, serviceId);
        if (queue == null) throw new NotFound();
        var capacity = repository.queueCapacity(branchId, serviceId);
        var wait = WaitEstimate.forPosition(queue.waiting() + 1, capacity.openWindows(),
                capacity.freeWindows(), capacity.durationMinutes());
        return new QueueSnapshot(queue.branchId(), queue.serviceId(), queue.businessDate(),
                queue.waiting(), queue.called(), queue.inService(), queue.lastCalledTicketNumber(),
                queue.asOf(), wait.minutes(), wait.unavailableReason());
    }

    private String search(String query) {
        String search = query == null ? "" : query.trim();
        if (search.length() > 100) throw new IllegalArgumentException("Invalid catalog query");
        return search;
    }
}
