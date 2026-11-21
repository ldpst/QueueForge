package com.ldpst.queueforge.organization.model;

import java.time.Instant;
import java.util.UUID;

public record StaffInvitationView(UUID id, String email, String role, UUID branchId,
                                  Instant expiresAt, String status) {
}
