package com.ldpst.queueforge.system.model;

import java.time.Instant;
import java.util.UUID;

public record SystemUserView(UUID id, String email, String displayName, String status,
                             boolean emailVerified, Instant createdAt) { }
