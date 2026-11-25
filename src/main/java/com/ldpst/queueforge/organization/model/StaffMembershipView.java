package com.ldpst.queueforge.organization.model;

import java.time.Instant;
import java.util.UUID;

public record StaffMembershipView(UUID id, UUID userId, UUID organizationId, UUID branchId,
                                  String role, String status, Instant validFrom, Instant validTo,
                                  String email, String displayName) {
}
