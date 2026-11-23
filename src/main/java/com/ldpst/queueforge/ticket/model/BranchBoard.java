package com.ldpst.queueforge.ticket.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import com.ldpst.queueforge.common.PageResult;

public record BranchBoard(UUID organizationId, UUID branchId, String branchName, String branchTimezone,
                          LocalDate businessDate, Instant asOf,
                          PageResult<ServiceLine> services, PageResult<WindowLine> windows,
                          PageResult<WaitingLine> waitingTickets) {
    public record ServiceLine(UUID serviceId, String code, String name, long waitingCount) { }
    public record WindowLine(UUID windowId, int number, String name, String status,
                             String currentTicketNumber, String currentTicketStatus) { }
    public record WaitingLine(String ticketNumber, UUID serviceId, String serviceName) { }
}
