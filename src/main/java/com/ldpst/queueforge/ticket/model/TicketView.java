package com.ldpst.queueforge.ticket.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record TicketView(UUID id, UUID branchId, UUID serviceId, UUID operatorWindowId,
                         LocalDate businessDate, String ticketNumber, String status,
                         Instant createdAt, Instant calledAt, Instant serviceStartedAt,
                         Instant completedAt, Instant skippedAt, Instant cancelledAt, Instant expiredAt) {
    public static TicketView from(StoredTicket ticket) {
        return new TicketView(ticket.id(), ticket.branchId(), ticket.serviceId(), ticket.operatorWindowId(),
                ticket.businessDate(), ticket.ticketNumber(), ticket.status(), ticket.createdAt(),
                ticket.calledAt(), ticket.serviceStartedAt(), ticket.completedAt(), ticket.skippedAt(),
                ticket.cancelledAt(), ticket.expiredAt());
    }

    public static TicketView issued(StoredTicket ticket) {
        return new TicketView(ticket.id(), ticket.branchId(), ticket.serviceId(), null,
                ticket.businessDate(), ticket.ticketNumber(), "WAITING", ticket.createdAt(),
                null, null, null, null, null, null);
    }
}
