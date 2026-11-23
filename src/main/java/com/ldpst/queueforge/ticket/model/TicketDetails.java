package com.ldpst.queueforge.ticket.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record TicketDetails(UUID id, UUID branchId, UUID serviceId, UUID operatorWindowId,
                            LocalDate businessDate, String ticketNumber, String status,
                            Instant createdAt, Instant calledAt, Instant serviceStartedAt,
                            Instant completedAt, Instant skippedAt, Instant cancelledAt, Instant expiredAt,
                            UUID organizationId, String organizationName, String branchName,
                            String serviceName, String branchTimezone, Integer windowNumber,
                            Integer queuePosition, Long estimatedWaitMinutes, String estimateUnavailableReason) {
    public TicketDetails withEstimate(Integer position, Long minutes, String reason) {
        return new TicketDetails(id, branchId, serviceId, operatorWindowId, businessDate,
                ticketNumber, status, createdAt, calledAt, serviceStartedAt, completedAt,
                skippedAt, cancelledAt, expiredAt, organizationId, organizationName,
                branchName, serviceName, branchTimezone, windowNumber, position, minutes, reason);
    }
}
