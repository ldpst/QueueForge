package com.ldpst.queueforge.system.model;

public record SystemMetricsView(long readyOutbox, long oldestReadyOutboxSeconds,
                                long pendingNotifications, long failedNotifications,
                                long failedDeliveryAttemptsLastHour, long waitingTickets) { }
