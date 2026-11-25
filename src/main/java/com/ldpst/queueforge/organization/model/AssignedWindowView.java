package com.ldpst.queueforge.organization.model;

import java.util.List;
import java.util.UUID;

public record AssignedWindowView(UUID id, int number, String name, String status,
                                 UUID organizationId, String organizationName,
                                 UUID branchId, String branchName, String branchTimezone,
                                 List<UUID> serviceIds,
                                 UUID currentTicketId, String currentTicketNumber,
                                 String currentTicketStatus) { }
