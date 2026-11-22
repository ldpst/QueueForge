package com.ldpst.queueforge.ticket.service;

import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.ldpst.queueforge.ticket.repository.QueueCommandRepository;
import com.ldpst.queueforge.ticket.repository.TicketExpirationRepository;

@Service
public class TicketExpirationService {
    private static final Logger log = LoggerFactory.getLogger(TicketExpirationService.class);
    private final TicketExpirationRepository repository;
    private final QueueCommandRepository commands;
    private final TransactionTemplate transactions;

    public TicketExpirationService(TicketExpirationRepository repository, QueueCommandRepository commands,
                                   TransactionTemplate transactions) {
        this.repository = repository;
        this.commands = commands;
        this.transactions = transactions;
    }

    public int sweep(Instant now) {
        int expired = 0;
        for (int batch = 0; batch < 10; batch++) {
            var candidates = repository.candidates(now, 100);
            int progressed = 0;
            for (UUID id : candidates) {
                try {
                    if (Boolean.TRUE.equals(transactions.execute(status -> expireOne(id, now)))) {
                        expired++;
                        progressed++;
                    }
                } catch (RuntimeException error) {
                    log.warn("Could not expire ticket {}: {}", id, error.getClass().getSimpleName());
                }
            }
            if (candidates.size() < 100 || progressed == 0) break;
        }
        return expired;
    }

    private boolean expireOne(UUID ticketId, Instant now) {
        if (!repository.lockExpired(ticketId, now)) return false;
        commands.transitionTicket(ticketId, "EXPIRED", "Business day ended", null, now);
        return true;
    }
}
