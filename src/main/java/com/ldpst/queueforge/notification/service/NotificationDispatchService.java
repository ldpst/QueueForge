package com.ldpst.queueforge.notification.service;

import org.springframework.stereotype.Service;

import com.ldpst.queueforge.notification.repository.DeliveryRepository;

@Service
public class NotificationDispatchService {
    private final DeliveryRepository repository;
    private final NotificationSender sender;

    public NotificationDispatchService(DeliveryRepository repository, NotificationSender sender) {
        this.repository = repository;
        this.sender = sender;
    }

    public boolean recoverOne() { return repository.recoverExpired(); }

    public boolean dispatchOne() {
        var task = repository.claim();
        if (task == null) return false;
        if (!repository.eligible(task)) {
            repository.finish(task, "CANCELLED", "NOT_ELIGIBLE", null, 0);
            return true;
        }
        try {
            String providerId = sender.send(task);
            repository.finish(task, "SENT", null, providerId, 0);
        } catch (NotificationSender.Failure failure) {
            boolean retry = failure.retryable() && task.attemptNo() < 3;
            repository.finish(task, retry ? "RETRY" : "FAILED", failure.code(), null,
                    retry ? (task.attemptNo() == 1 ? 60 : 300) : 0);
        }
        return true;
    }
}
