package com.ldpst.queueforge.analytics.model;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.ldpst.queueforge.common.PageResult;

public record OrganizationAnalyticsView(UUID organizationId, Instant from, Instant to,
                                        StatusCounts tickets, long distinctClients,
                                        BigDecimal cancellationShare, BigDecimal skipShare,
                                        BigDecimal averageWaitSeconds, BigDecimal medianWaitSeconds,
                                        BigDecimal averageServiceSeconds, BigDecimal medianServiceSeconds,
                                        PageResult<EntityCount> branches,
                                        PageResult<EntityCount> services,
                                        PageResult<LocalCount> peakDays,
                                        PageResult<LocalCount> peakHours,
                                        PageResult<WindowLoadView> windows) { }
