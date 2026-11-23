package com.ldpst.queueforge.analytics.model;

import java.math.BigDecimal;
import java.time.Instant;

import com.ldpst.queueforge.common.PageResult;

public record ClientAnalyticsView(Instant from, Instant to, StatusCounts tickets,
                                  BigDecimal cancellationShare, BigDecimal skipShare,
                                  BigDecimal averageWaitSeconds, BigDecimal averageServiceSeconds,
                                  PageResult<EntityCount> organizations,
                                  PageResult<EntityCount> branches,
                                  PageResult<EntityCount> services,
                                  PageResult<LocalCount> visitsByDay) { }
