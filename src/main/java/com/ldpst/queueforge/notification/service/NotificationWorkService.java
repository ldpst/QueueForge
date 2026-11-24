package com.ldpst.queueforge.notification.service;

import java.time.Instant;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.ldpst.queueforge.notification.repository.DeliveryRepository;

@Service
public class NotificationWorkService {
    public static class FailedEvent extends RuntimeException {
        private final UUID eventId;
        public FailedEvent(UUID eventId, Throwable cause) { super(cause); this.eventId = eventId; }
        public UUID eventId() { return eventId; }
    }
    private static final Set<String> EVENTS = Set.of("TICKET_ISSUED", "TICKET_CALLED",
            "TICKET_CANCELLED", "QUEUE_ADVANCED");
    private final DeliveryRepository repository;

    public NotificationWorkService(DeliveryRepository repository) { this.repository = repository; }

    @Transactional
    public boolean processOne() {
        var event = repository.lockEvent();
        if (event == null) return false;
        try {
            boolean fresh = event.createdAt().plus(Duration.ofHours(24)).isAfter(Instant.now());
            if (fresh && event.branchId() != null) {
                boolean current = switch (event.type()) {
                    case "TICKET_ISSUED", "QUEUE_ADVANCED" -> "WAITING".equals(event.ticketStatus());
                    case "TICKET_CALLED" -> "CALLED".equals(event.ticketStatus());
                    case "TICKET_CANCELLED" -> "CANCELLED".equals(event.ticketStatus());
                    default -> false;
                };
                if (current && EVENTS.contains(event.type())) repository.materialize(event.id());
                if (event.serviceId() != null && (event.type().equals("TICKET_ISSUED")
                        || event.type().equals("TICKET_CALLED"))) {
                    repository.createAdvanced(event.branchId(), event.serviceId());
                }
            }
            repository.publish(event.id());
            return true;
        } catch (RuntimeException error) {
            throw new FailedEvent(event.id(), error);
        }
    }

    @Transactional
    public void defer(UUID eventId) {
        repository.deferEvent(eventId);
    }
}
