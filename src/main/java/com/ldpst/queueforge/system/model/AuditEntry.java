package com.ldpst.queueforge.system.model;

import java.time.Instant;
import java.util.UUID;

public record AuditEntry(UUID id, UUID actorId, UUID organizationId, UUID branchId,
                         String action, String entityType, UUID entityId,
                         String payload, String oldData, String newData, Instant createdAt) { }
