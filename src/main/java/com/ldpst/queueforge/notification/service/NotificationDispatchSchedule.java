package com.ldpst.queueforge.notification.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "queueforge.notifications.enabled", havingValue = "true", matchIfMissing = true)
public class NotificationDispatchSchedule {
    private static final Logger log = LoggerFactory.getLogger(NotificationDispatchSchedule.class);
    private final NotificationWorkService work;
    private final NotificationDispatchService delivery;

    public NotificationDispatchSchedule(NotificationWorkService work, NotificationDispatchService delivery) {
        this.work = work;
        this.delivery = delivery;
    }

    @Scheduled(initialDelayString = "${NOTIFICATION_INITIAL_DELAY_MS:10000}",
               fixedDelayString = "${NOTIFICATION_DELAY_MS:2000}")
    public void sweep() {
        try {
            for (int i = 0; i < 50 && work.processOne(); i++) { }
            for (int i = 0; i < 50 && delivery.recoverOne(); i++) { }
            for (int i = 0; i < 50 && delivery.dispatchOne(); i++) { }
        } catch (NotificationWorkService.FailedEvent error) {
            work.defer(error.eventId());
            log.warn("Notification event deferred after materialization failure");
        } catch (RuntimeException error) {
            log.warn("Notification sweep failed: {}", error.getClass().getSimpleName());
        }
    }
}
