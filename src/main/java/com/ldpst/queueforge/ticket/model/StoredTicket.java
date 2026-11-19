package com.ldpst.queueforge.ticket.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record StoredTicket(
        UUID id, UUID branchId, UUID serviceId, UUID clientProfileId, UUID operatorWindowId,
        LocalDate businessDate, String ticketNumber, int sequenceNumber, String status, int priority,
        Instant createdAt, Instant calledAt, Instant serviceStartedAt, Instant completedAt,
        Instant skippedAt, Instant cancelledAt, Instant expiredAt) {
}
