package com.ldpst.queueforge.ticket.model;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;

public record TicketIssueRequest(@NotNull UUID branchId, @NotNull UUID serviceId) { }
