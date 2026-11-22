package com.ldpst.queueforge.ticket.model;

import jakarta.validation.constraints.Size;

public record TicketSkipRequest(@Size(max = 500) String reason) { }
