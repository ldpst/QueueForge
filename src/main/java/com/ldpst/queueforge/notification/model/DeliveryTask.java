package com.ldpst.queueforge.notification.model;

import java.time.Instant;
import java.util.UUID;

public record DeliveryTask(UUID id, UUID leaseToken, int attemptNo, Instant startedAt,
                           String channel, String recipient, String event, String ticketNumber,
                           Integer windowNumber) { }
