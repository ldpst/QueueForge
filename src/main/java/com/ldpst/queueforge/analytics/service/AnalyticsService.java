package com.ldpst.queueforge.analytics.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.analytics.model.ClientAnalyticsView;
import com.ldpst.queueforge.analytics.model.EntityCount;
import com.ldpst.queueforge.analytics.model.LocalCount;
import com.ldpst.queueforge.analytics.model.OrganizationAnalyticsView;
import com.ldpst.queueforge.analytics.model.StatusCounts;
import com.ldpst.queueforge.analytics.model.WindowLoadView;
import com.ldpst.queueforge.analytics.repository.ClientAnalyticsRepository;
import com.ldpst.queueforge.analytics.repository.OrganizationAnalyticsRepository;
import com.ldpst.queueforge.analytics.repository.OrganizationAnalyticsRepository.Filter;
import com.ldpst.queueforge.common.PageBounds;
import com.ldpst.queueforge.common.PageResult;

@Service
public class AnalyticsService {
    public static class NotFound extends RuntimeException { }

    private final ClientAnalyticsRepository clients;
    private final OrganizationAnalyticsRepository organizations;

    public AnalyticsService(ClientAnalyticsRepository clients, OrganizationAnalyticsRepository organizations) {
        this.clients = clients;
        this.organizations = organizations;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ClientAnalyticsView client(UUID actor, Instant from, Instant to, int page, int size) {
        period(from, to);
        var bounds = PageBounds.of(page, size);
        UUID profile = clients.profile(actor);
        var base = clients.base(profile, from, to);
        var other = clients.otherStatuses(profile, from, to);
        var counts = new StatusCounts(base.total(), other.waiting(), other.called(), other.inService(),
                base.completed(), other.skipped(), base.cancelled(), other.expired());
        return new ClientAnalyticsView(from, to, counts,
                share(counts.cancelled(), counts.total()), share(counts.skipped(), counts.total()),
                base.averageWait(), base.averageService(),
                clientDimension(profile, from, to, ClientAnalyticsRepository.Dimension.ORGANIZATION, bounds),
                clientDimension(profile, from, to, ClientAnalyticsRepository.Dimension.BRANCH, bounds),
                clientDimension(profile, from, to, ClientAnalyticsRepository.Dimension.SERVICE, bounds),
                new PageResult<>(clients.days(profile, from, to, size, bounds.offset()),
                        page, size, clients.countDays(profile, from, to)));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OrganizationAnalyticsView organization(UUID actor, UUID organizationId, Instant from, Instant to,
                                                  UUID branchId, UUID serviceId, UUID windowId,
                                                  int page, int size) {
        period(from, to);
        var bounds = PageBounds.of(page, size);
        if (!organizations.administrator(actor, organizationId)) throw new NotFound();
        var filter = filter(organizationId, branchId, serviceId, windowId);
        var base = organizations.base(organizationId, from, to, filter);
        var other = organizations.otherMetrics(organizationId, from, to, filter);
        var counts = base.counts();
        return new OrganizationAnalyticsView(organizationId, from, to, counts, other.distinctClients(),
                share(counts.cancelled(), counts.total()), share(counts.skipped(), counts.total()),
                base.averageWait(), other.medianWait(), base.averageService(), other.medianService(),
                organizationDimension(organizationId, from, to, filter,
                        OrganizationAnalyticsRepository.Dimension.BRANCH, bounds),
                organizationDimension(organizationId, from, to, filter,
                        OrganizationAnalyticsRepository.Dimension.SERVICE, bounds),
                peaks(organizationId, from, to, filter, false, bounds),
                peaks(organizationId, from, to, filter, true, bounds),
                new PageResult<WindowLoadView>(organizations.windows(organizationId, from, to, filter,
                        size, bounds.offset()), page, size, organizations.countWindows(organizationId, filter)));
    }

    private Filter filter(UUID organizationId, UUID branchId, UUID serviceId, UUID windowId) {
        UUID effectiveBranch = branchId;
        if (branchId != null && !organizations.branchBelongs(organizationId, branchId)) throw new NotFound();
        if (serviceId != null) {
            UUID serviceBranch = organizations.serviceBranch(organizationId, serviceId);
            if (serviceBranch == null || (effectiveBranch != null && !effectiveBranch.equals(serviceBranch))) {
                throw new NotFound();
            }
            effectiveBranch = serviceBranch;
        }
        if (windowId != null) {
            UUID windowBranch = organizations.windowBranch(organizationId, windowId);
            if (windowBranch == null || (effectiveBranch != null && !effectiveBranch.equals(windowBranch))) {
                throw new NotFound();
            }
            effectiveBranch = windowBranch;
        }
        return new Filter(effectiveBranch, serviceId, windowId);
    }

    private PageResult<EntityCount> clientDimension(UUID profile, Instant from, Instant to,
                                                     ClientAnalyticsRepository.Dimension dimension,
                                                     PageBounds bounds) {
        return new PageResult<>(clients.dimension(profile, from, to, dimension, bounds.size(), bounds.offset()),
                bounds.page(), bounds.size(), clients.countDimension(profile, from, to, dimension));
    }

    private PageResult<EntityCount> organizationDimension(UUID organizationId, Instant from, Instant to,
                                                           Filter filter,
                                                           OrganizationAnalyticsRepository.Dimension dimension,
                                                           PageBounds bounds) {
        return new PageResult<>(organizations.dimension(organizationId, from, to, filter, dimension,
                bounds.size(), bounds.offset()), bounds.page(), bounds.size(),
                organizations.countDimension(organizationId, from, to, filter, dimension));
    }

    private PageResult<LocalCount> peaks(UUID organizationId, Instant from, Instant to, Filter filter,
                                         boolean hourly, PageBounds bounds) {
        return new PageResult<>(organizations.peaks(organizationId, from, to, filter, hourly,
                bounds.size(), bounds.offset()), bounds.page(), bounds.size(),
                organizations.countPeaks(organizationId, from, to, filter, hourly));
    }

    private void period(Instant from, Instant to) {
        if (from == null || to == null || !from.isBefore(to)
                || Duration.between(from, to).compareTo(Duration.ofDays(366)) > 0) {
            throw new IllegalArgumentException("Period must be [from,to) and at most 366 days");
        }
    }

    private BigDecimal share(long part, long total) {
        return total == 0 ? null : BigDecimal.valueOf(part).divide(BigDecimal.valueOf(total),
                4, RoundingMode.HALF_UP);
    }
}
