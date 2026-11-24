package com.ldpst.queueforge.system.model;

import java.time.Instant;
import java.util.UUID;

public record SystemOrganizationView(UUID id, String name, String status, Instant createdAt) { }
