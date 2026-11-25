package com.ldpst.queueforge.organization.service;

import java.util.Objects;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.organization.model.CreateOrganizationRequest;
import com.ldpst.queueforge.organization.model.OrganizationView;
import com.ldpst.queueforge.organization.model.UpdateOrganizationRequest;
import com.ldpst.queueforge.organization.repository.OrganizationRepository;
import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;

@Service
public class OrganizationService {
    public enum ProblemKind { EMAIL_NOT_VERIFIED, DUPLICATE_NAME, NOT_FOUND }

    public static class Problem extends RuntimeException {
        private final ProblemKind kind;

        public Problem(ProblemKind kind) {
            this.kind = kind;
        }

        public ProblemKind kind() {
            return kind;
        }
    }

    private final OrganizationRepository repository;

    public OrganizationService(OrganizationRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public OrganizationView create(UUID userId, CreateOrganizationRequest request) {
        if (!repository.canCreate(userId)) throw new Problem(ProblemKind.EMAIL_NOT_VERIFIED);
        String name = request.name().trim();
        String description = request.description() == null || request.description().isBlank()
                ? null : request.description().trim();
        UUID id;
        try {
            id = repository.insert(name, description);
        } catch (DuplicateKeyException duplicate) {
            throw new Problem(ProblemKind.DUPLICATE_NAME);
        }
        repository.assignAdministrator(userId, id);
        repository.auditCreation(userId, id);
        var created = repository.findForAdministrator(userId, id);
        if (created == null) throw new IllegalStateException("New organization is not readable");
        return created;
    }

    @Transactional(readOnly = true)
    public OrganizationView get(UUID userId, UUID organizationId) {
        var organization = repository.findForAdministrator(userId, organizationId);
        if (organization == null) throw new Problem(ProblemKind.NOT_FOUND);
        return organization;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PageResult<OrganizationView> list(UUID userId, int page, int size) {
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.listForAdministrator(userId, size, bounds.offset()),
                page, size, repository.countForAdministrator(userId));
    }

    @Transactional
    public OrganizationView update(UUID userId, UUID organizationId, UpdateOrganizationRequest request) {
        var previous = repository.lockEditable(userId, organizationId);
        if (previous == null) throw new Problem(ProblemKind.NOT_FOUND);
        String name = request.name().trim();
        String description = request.description() == null || request.description().isBlank()
                ? null : request.description().trim();
        if (!previous.name().equals(name) || !Objects.equals(previous.description(), description)) {
            try {
                repository.updateProfile(organizationId, name, description);
            } catch (DuplicateKeyException duplicate) {
                throw new Problem(ProblemKind.DUPLICATE_NAME);
            }
            repository.auditProfileChange(userId, organizationId, previous, name, description);
        }
        return repository.findForAdministrator(userId, organizationId);
    }
}
