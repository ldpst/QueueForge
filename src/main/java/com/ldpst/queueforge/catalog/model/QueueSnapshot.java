package com.ldpst.queueforge.catalog.model;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record QueueSnapshot(UUID branchId, UUID serviceId, LocalDate businessDate,
                            long waiting, long called, long inService,
                            String lastCalledTicketNumber, Instant asOf,
                            Long estimatedWaitMinutes, String estimateUnavailableReason) {
}
