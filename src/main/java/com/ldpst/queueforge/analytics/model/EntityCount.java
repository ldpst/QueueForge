package com.ldpst.queueforge.analytics.model;

import java.util.UUID;

public record EntityCount(UUID id, String name, UUID branchId, String branchTimezone, long count) { }
