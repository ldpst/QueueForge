package com.ldpst.queueforge.ticket.service;

import java.time.Instant;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "queueforge.expiration.enabled", havingValue = "true", matchIfMissing = true)
public class TicketExpirationSchedule {
    private final TicketExpirationService expiration;

    public TicketExpirationSchedule(TicketExpirationService expiration) {
        this.expiration = expiration;
    }

    @Scheduled(initialDelayString = "${QUEUE_EXPIRATION_INITIAL_DELAY_MS:10000}",
               fixedDelayString = "${QUEUE_EXPIRATION_DELAY_MS:60000}")
    public void sweep() {
        expiration.sweep(Instant.now());
    }
}
