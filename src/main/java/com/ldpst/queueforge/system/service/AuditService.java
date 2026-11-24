package com.ldpst.queueforge.system.service;

import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.organization.repository.OrganizationRepository;
import com.ldpst.queueforge.system.model.AuditEntry;
import com.ldpst.queueforge.system.repository.AuditRepository;
import com.ldpst.queueforge.system.repository.AuditRepository.Filter;

@Service
public class AuditService {
    public static class NotFound extends RuntimeException { }

    private final AuditRepository repository;
    private final SystemService system;
    private final OrganizationRepository organizations;

    public AuditService(AuditRepository repository, SystemService system,
                        OrganizationRepository organizations) {
        this.repository = repository;
        this.system = system;
        this.organizations = organizations;
    }

    @Transactional(readOnly = true)
    public PageResult<AuditEntry> system(UUID actor, Instant from, Instant to, UUID actorId,
                                         UUID organizationId, UUID branchId, String action,
                                         String entityType, int page, int size) {
        system.requireSystem(actor);
        return read(new Filter(from, to, actorId, organizationId, branchId, action, entityType), page, size);
    }

    @Transactional(readOnly = true)
    public PageResult<AuditEntry> organization(UUID actor, UUID organizationId, Instant from,
                                               Instant to, UUID actorId, UUID branchId,
                                               String action, String entityType, int page, int size) {
        if (organizations.findForAdministrator(actor, organizationId) == null) throw new NotFound();
        return read(new Filter(from, to, actorId, organizationId, branchId, action, entityType), page, size);
    }

    private PageResult<AuditEntry> read(Filter filter, int page, int size) {
        if (filter.from() != null && filter.to() != null && !filter.from().isBefore(filter.to()))
            throw new IllegalArgumentException("Invalid period");
        if (filter.action() != null && filter.action().length() > 128
                || filter.entityType() != null && filter.entityType().length() > 128)
            throw new IllegalArgumentException("Invalid audit filter");
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.entries(filter, size, bounds.offset()), page, size,
                repository.count(filter));
    }
}
