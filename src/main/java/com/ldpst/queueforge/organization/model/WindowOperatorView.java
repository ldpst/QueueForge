package com.ldpst.queueforge.organization.model;

import java.time.Instant;
import java.util.UUID;

public record WindowOperatorView(UUID id, UUID membershipId, UUID userId, UUID branchId,
                                 UUID windowId, Instant assignedAt) {
}
