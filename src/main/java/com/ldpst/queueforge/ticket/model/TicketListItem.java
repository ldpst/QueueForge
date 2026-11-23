package com.ldpst.queueforge.ticket.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record TicketListItem(UUID id, String ticketNumber, String status, LocalDate businessDate,
                             Instant createdAt, UUID organizationId, String organizationName,
                             UUID branchId, String branchName, UUID serviceId, String serviceName,
                             String branchTimezone) {
}
