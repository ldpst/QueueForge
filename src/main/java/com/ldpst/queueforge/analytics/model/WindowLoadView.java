package com.ldpst.queueforge.analytics.model;

import java.math.BigDecimal;
import java.util.UUID;

public record WindowLoadView(UUID branchId, String branchTimezone, UUID windowId, int windowNumber,
                             BigDecimal openSeconds, BigDecimal busySeconds, BigDecimal utilization) { }
