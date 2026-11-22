package com.ldpst.queueforge.organization.service;

import java.time.Instant;
import java.time.ZoneId;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.organization.model.BranchRequest;
import com.ldpst.queueforge.organization.model.BranchView;
import com.ldpst.queueforge.organization.model.QueueServiceRequest;
import com.ldpst.queueforge.organization.model.QueueServiceView;
import com.ldpst.queueforge.organization.model.WindowRequest;
import com.ldpst.queueforge.organization.model.WindowView;
import com.ldpst.queueforge.organization.repository.ConfigurationRepository;
import com.ldpst.queueforge.organization.repository.OrganizationRepository;
import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;
import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.StoredOperationException;

@Service
public class ConfigurationService {
    public enum ProblemKind { NOT_FOUND, INVALID_TIMEZONE, DUPLICATE, INVALID_TRANSITION, INACTIVE_BRANCH, ACTIVE_TICKET }

    public static class Problem extends RuntimeException {
        private final ProblemKind kind;
        private final String field;

        public Problem(ProblemKind kind, String field) {
            this.kind = kind;
            this.field = field;
        }

        public ProblemKind kind() { return kind; }
        public String field() { return field; }
    }

    private final OrganizationRepository organizations;
    private final ConfigurationRepository configuration;
    private final QueueCommandRepository commands;

    public ConfigurationService(OrganizationRepository organizations, ConfigurationRepository configuration,
                                QueueCommandRepository commands) {
        this.organizations = organizations;
        this.configuration = configuration;
        this.commands = commands;
    }

    @Transactional(readOnly = true)
    public PageResult<BranchView> branches(UUID actor, UUID organizationId, int page, int size) {
        requireRead(actor, organizationId);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(configuration.branches(organizationId, bounds.size(), bounds.offset()),
                page, size, configuration.countBranches(organizationId));
    }

    @Transactional(readOnly = true)
    public BranchView branch(UUID actor, UUID organizationId, UUID branchId) {
        requireRead(actor, organizationId);
        return requireBranch(organizationId, branchId);
    }

    @Transactional
    public BranchView createBranch(UUID actor, UUID organizationId, BranchRequest request) {
        requireWrite(actor, organizationId);
        String timezone = timezone(request.timezone());
        UUID id;
        try {
            id = configuration.insertBranch(organizationId, request.name().trim(),
                    request.address().trim(), timezone);
        } catch (DuplicateKeyException exception) {
            throw duplicate("name");
        }
        configuration.audit(actor, organizationId, id, "BRANCH_CREATED", "BRANCH", id);
        return configuration.branch(organizationId, id);
    }

    @Transactional
    public BranchView updateBranch(UUID actor, UUID organizationId, UUID branchId, BranchRequest request) {
        requireWrite(actor, organizationId);
        BranchView before = requireBranch(organizationId, branchId);
        String name = request.name().trim();
        String address = request.address().trim();
        String timezone = timezone(request.timezone());
        if (!before.name().equals(name) || !before.address().equals(address)
                || !before.timezone().equals(timezone)) {
            try {
                configuration.updateBranch(branchId, name, address, timezone);
            } catch (DuplicateKeyException exception) {
                throw duplicate("name");
            }
            configuration.audit(actor, organizationId, branchId, "BRANCH_UPDATED", "BRANCH", branchId);
        }
        return configuration.branch(organizationId, branchId);
    }

    @Transactional
    public BranchView setBranchStatus(UUID actor, UUID organizationId, UUID branchId, String status) {
        requireWrite(actor, organizationId);
        BranchView before = requireBranch(organizationId, branchId);
        if (!before.status().equals(status)) {
            configuration.setBranchStatus(branchId, status);
            configuration.audit(actor, organizationId, branchId, "BRANCH_STATUS_CHANGED", "BRANCH", branchId);
        }
        return configuration.branch(organizationId, branchId);
    }

    @Transactional(readOnly = true)
    public PageResult<QueueServiceView> services(UUID actor, UUID organizationId, UUID branchId,
                                                int page, int size) {
        requireRead(actor, organizationId);
        requireBranch(organizationId, branchId);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(configuration.services(branchId, bounds.size(), bounds.offset()),
                page, size, configuration.countServices(branchId));
    }

    @Transactional(readOnly = true)
    public QueueServiceView service(UUID actor, UUID organizationId, UUID branchId, UUID serviceId) {
        requireRead(actor, organizationId);
        requireBranch(organizationId, branchId);
        return requireService(branchId, serviceId);
    }

    @Transactional
    public QueueServiceView createService(UUID actor, UUID organizationId, UUID branchId,
                                          QueueServiceRequest request) {
        requireWrite(actor, organizationId);
        requireBranch(organizationId, branchId);
        UUID id;
        try {
            id = configuration.insertService(branchId, request.code().toUpperCase(Locale.ROOT),
                    request.name().trim(), clean(request.description()), request.avgServiceTimeMinutes());
        } catch (DuplicateKeyException exception) {
            throw duplicate("code");
        }
        configuration.audit(actor, organizationId, branchId, "SERVICE_CREATED", "SERVICE", id);
        return configuration.service(branchId, id);
    }

    @Transactional
    public QueueServiceView updateService(UUID actor, UUID organizationId, UUID branchId, UUID serviceId,
                                          QueueServiceRequest request) {
        requireWrite(actor, organizationId);
        requireBranch(organizationId, branchId);
        QueueServiceView before = requireService(branchId, serviceId);
        String code = request.code().toUpperCase(Locale.ROOT);
        String name = request.name().trim();
        String description = clean(request.description());
        Integer average = request.avgServiceTimeMinutes();
        if (!before.code().equals(code) || !before.name().equals(name)
                || !Objects.equals(before.description(), description)
                || !Objects.equals(before.avgServiceTimeMinutes(), average)) {
            try {
                configuration.updateService(serviceId, code, name, description, average);
            } catch (DuplicateKeyException exception) {
                throw duplicate("code");
            }
            configuration.audit(actor, organizationId, branchId, "SERVICE_UPDATED", "SERVICE", serviceId);
        }
        return configuration.service(branchId, serviceId);
    }

    @Transactional
    public QueueServiceView setServiceActive(UUID actor, UUID organizationId, UUID branchId,
                                             UUID serviceId, boolean active) {
        requireWrite(actor, organizationId);
        requireBranch(organizationId, branchId);
        QueueServiceView before = requireService(branchId, serviceId);
        if (before.active() != active) {
            configuration.setServiceActive(serviceId, active);
            configuration.audit(actor, organizationId, branchId, "SERVICE_STATUS_CHANGED", "SERVICE", serviceId);
        }
        return configuration.service(branchId, serviceId);
    }

    @Transactional(readOnly = true)
    public PageResult<WindowView> windows(UUID actor, UUID organizationId, UUID branchId,
                                         int page, int size) {
        requireRead(actor, organizationId);
        requireBranch(organizationId, branchId);
        var bounds = PageBounds.of(page, size);
        return new PageResult<>(configuration.windows(branchId, bounds.size(), bounds.offset()),
                page, size, configuration.countWindows(branchId));
    }

    @Transactional(readOnly = true)
    public WindowView window(UUID actor, UUID organizationId, UUID branchId, UUID windowId) {
        requireRead(actor, organizationId);
        requireBranch(organizationId, branchId);
        return requireWindow(branchId, windowId);
    }

    @Transactional
    public WindowView createWindow(UUID actor, UUID organizationId, UUID branchId, WindowRequest request) {
        requireWrite(actor, organizationId);
        requireBranch(organizationId, branchId);
        commands.setActor(actor);
        UUID id;
        try {
            id = configuration.insertWindow(branchId, request.number(), clean(request.name()));
        } catch (DuplicateKeyException exception) {
            throw duplicate("number");
        }
        return configuration.window(branchId, id);
    }

    @Transactional
    public WindowView setWindowStatus(UUID actor, UUID organizationId, UUID branchId,
                                      UUID windowId, String status, String reason) {
        var administrator = requireWrite(actor, organizationId);
        BranchView branch = requireBranch(organizationId, branchId);
        WindowView before = configuration.lockWindow(branchId, windowId);
        if (before == null) throw new Problem(ProblemKind.NOT_FOUND, null);
        if (status.equals("OPEN") && !branch.status().equals("ACTIVE")) {
            throw new Problem(ProblemKind.INACTIVE_BRANCH, null);
        }
        if (!before.status().equals(status)) {
            if (!status.equals("OPEN") && configuration.hasActiveTicket(windowId)) {
                throw new Problem(ProblemKind.ACTIVE_TICKET, null);
            }
            commands.setActor(actor);
            try {
                commands.setOperatorWindowStatus(windowId, status, administrator.membershipId(),
                        clean(reason), Instant.now());
            } catch (StoredOperationException exception) {
                if (exception.kind() == StoredOperationException.Kind.INVALID) {
                    throw new Problem(ProblemKind.INVALID_TRANSITION, null);
                }
                throw exception;
            }
        }
        return configuration.window(branchId, windowId);
    }

    @Transactional(readOnly = true)
    public List<UUID> windowServices(UUID actor, UUID organizationId, UUID branchId, UUID windowId) {
        requireRead(actor, organizationId);
        requireBranch(organizationId, branchId);
        requireWindow(branchId, windowId);
        return configuration.windowServices(windowId);
    }

    @Transactional
    public List<UUID> replaceWindowServices(UUID actor, UUID organizationId, UUID branchId,
                                             UUID windowId, List<UUID> serviceIds) {
        requireWrite(actor, organizationId);
        requireBranch(organizationId, branchId);
        requireWindow(branchId, windowId);
        Set<UUID> unique = new LinkedHashSet<>(serviceIds);
        for (UUID serviceId : unique) requireService(branchId, serviceId);
        if (!Set.copyOf(configuration.windowServices(windowId)).equals(unique)) {
            configuration.replaceWindowServices(windowId, branchId, List.copyOf(unique));
            configuration.audit(actor, organizationId, branchId,
                    "WINDOW_SERVICES_CHANGED", "OPERATOR_WINDOW", windowId);
        }
        return configuration.windowServices(windowId);
    }

    private void requireRead(UUID actor, UUID organizationId) {
        if (organizations.findForAdministrator(actor, organizationId) == null) throw missing();
    }

    private OrganizationRepository.EditableProfile requireWrite(UUID actor, UUID organizationId) {
        var administrator = organizations.lockEditable(actor, organizationId);
        if (administrator == null) throw missing();
        return administrator;
    }

    private BranchView requireBranch(UUID organizationId, UUID branchId) {
        var branch = configuration.branch(organizationId, branchId);
        if (branch == null) throw missing();
        return branch;
    }

    private QueueServiceView requireService(UUID branchId, UUID serviceId) {
        var service = configuration.service(branchId, serviceId);
        if (service == null) throw missing();
        return service;
    }

    private WindowView requireWindow(UUID branchId, UUID windowId) {
        var window = configuration.window(branchId, windowId);
        if (window == null) throw missing();
        return window;
    }

    private String timezone(String value) {
        String timezone = value.trim();
        if (!ZoneId.getAvailableZoneIds().contains(timezone)) {
            throw new Problem(ProblemKind.INVALID_TIMEZONE, "timezone");
        }
        return timezone;
    }

    private String clean(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Problem missing() { return new Problem(ProblemKind.NOT_FOUND, null); }
    private Problem duplicate(String field) { return new Problem(ProblemKind.DUPLICATE, field); }
}
