package com.ldpst.queueforge.system.service;

import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.system.model.SystemOrganizationView;
import com.ldpst.queueforge.system.model.SystemMetricsView;
import com.ldpst.queueforge.system.model.SystemUserView;
import com.ldpst.queueforge.system.repository.SystemRepository;

@Service
public class SystemService {
    public enum ProblemKind { FORBIDDEN, NOT_FOUND, BAD_STATUS, SELF_CHANGE, LAST_ADMIN }
    public static class Problem extends RuntimeException {
        private final ProblemKind kind;
        public Problem(ProblemKind kind) { this.kind = kind; }
        public ProblemKind kind() { return kind; }
    }

    private final SystemRepository repository;

    public SystemService(SystemRepository repository) { this.repository = repository; }

    @Transactional(readOnly = true)
    public PageResult<SystemUserView> users(UUID actor, String status, String q, int page, int size) {
        requireSystem(actor);
        if (status != null) userStatus(status);
        String search = search(q);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.users(status, search, size, bounds.offset()), page, size,
                repository.countUsers(status, search));
    }

    @Transactional(readOnly = true)
    public PageResult<SystemOrganizationView> organizations(UUID actor, String status, String q, int page, int size) {
        requireSystem(actor);
        if (status != null) organizationStatus(status);
        String search = search(q);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(repository.organizations(status, search, size, bounds.offset()), page, size,
                repository.countOrganizations(status, search));
    }

    @Transactional
    public SystemUserView userStatus(UUID actor, UUID targetId, String status) {
        requireSystem(actor);
        userStatus(status);
        if (actor.equals(targetId)) throw new Problem(ProblemKind.SELF_CHANGE);
        repository.lockSystemAdministrators();
        requireSystem(actor);
        var target = repository.lockUser(targetId);
        if (target == null) throw new Problem(ProblemKind.NOT_FOUND);
        if (!target.status().equals(status)) {
            if (target.systemAdmin() && target.status().equals("ACTIVE")
                    && repository.activeSystemAdministrators() <= 1) {
                throw new Problem(ProblemKind.LAST_ADMIN);
            }
            repository.setUserStatus(targetId, status);
            repository.auditStatus(actor, null, "USER_STATUS_CHANGED", "USER", targetId,
                    target.status(), status);
        }
        return repository.user(targetId);
    }

    @Transactional
    public SystemOrganizationView organizationStatus(UUID actor, UUID targetId, String status) {
        requireSystem(actor);
        organizationStatus(status);
        var target = repository.lockOrganization(targetId);
        if (target == null) throw new Problem(ProblemKind.NOT_FOUND);
        requireSystem(actor);
        if (!target.status().equals(status)) {
            repository.setOrganizationStatus(targetId, status);
            repository.auditStatus(actor, targetId, "ORGANIZATION_STATUS_CHANGED", "ORGANIZATION",
                    targetId, target.status(), status);
        }
        return repository.organization(targetId);
    }

    public void requireSystem(UUID actor) {
        if (!repository.systemAdministrator(actor)) throw new Problem(ProblemKind.FORBIDDEN);
    }

    @Transactional(readOnly = true)
    public SystemMetricsView metrics(UUID actor) {
        requireSystem(actor);
        return repository.metrics();
    }

    private void userStatus(String status) {
        if (!Set.of("ACTIVE", "BLOCKED", "DISABLED").contains(status))
            throw new Problem(ProblemKind.BAD_STATUS);
    }

    private void organizationStatus(String status) {
        if (!Set.of("ACTIVE", "DISABLED").contains(status))
            throw new Problem(ProblemKind.BAD_STATUS);
    }

    private String search(String q) {
        if (q == null) return "";
        String value = q.trim().toLowerCase(Locale.ROOT);
        if (value.length() > 100) throw new IllegalArgumentException("Search query is too long");
        return value;
    }
}
