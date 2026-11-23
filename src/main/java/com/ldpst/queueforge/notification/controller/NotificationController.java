package com.ldpst.queueforge.notification.controller;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.ldpst.queueforge.account.model.AccountSession;
import com.ldpst.queueforge.notification.model.PreferenceRequest;
import com.ldpst.queueforge.notification.model.PreferenceView;
import com.ldpst.queueforge.notification.model.TelegramBindingView;
import com.ldpst.queueforge.notification.model.TelegramLinkView;
import com.ldpst.queueforge.notification.service.NotificationService;

@RestController
public class NotificationController {
    private final NotificationService notifications;

    public NotificationController(NotificationService notifications) {
        this.notifications = notifications;
    }

    @GetMapping("/api/v1/notifications/preferences")
    public List<PreferenceView> preferences(Authentication authentication,
                                             @RequestParam(required = false) UUID organizationId) {
        return notifications.preferences(actor(authentication), organizationId);
    }

    @PutMapping("/api/v1/notifications/preferences/{channel}")
    public PreferenceView save(Authentication authentication, @PathVariable String channel,
                               @RequestBody PreferenceRequest request) {
        return notifications.save(actor(authentication), channel, request);
    }

    @DeleteMapping("/api/v1/notifications/preferences/{channel}")
    public ResponseEntity<Void> delete(Authentication authentication, @PathVariable String channel,
                                        @RequestParam(required = false) UUID organizationId) {
        notifications.delete(actor(authentication), channel, organizationId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/api/v1/notifications/telegram")
    public TelegramBindingView telegram(Authentication authentication) {
        return notifications.telegram(actor(authentication));
    }

    @PostMapping("/api/v1/notifications/telegram/link")
    public TelegramLinkView link(Authentication authentication) {
        return notifications.link(actor(authentication));
    }

    @DeleteMapping("/api/v1/notifications/telegram")
    public ResponseEntity<Void> unlink(Authentication authentication) {
        notifications.unlink(actor(authentication));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/v1/integrations/telegram/webhook")
    public ResponseEntity<?> webhook(@RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false)
                                     String secret, @RequestBody Map<String, Object> update) {
        if (!notifications.validWebhookSecret(secret)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var reply = notifications.webhook(update);
        return reply == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(Map.of(
                "method", "sendMessage", "chat_id", reply.chatId(), "text", reply.text()));
    }

    @ExceptionHandler(NotificationService.Failure.class)
    public ProblemDetail failure(NotificationService.Failure error) {
        HttpStatus status = switch (error.kind()) {
            case BAD_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
            case RATE_LIMIT -> HttpStatus.TOO_MANY_REQUESTS;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        };
        return ProblemDetail.forStatusAndDetail(status, error.getMessage());
    }

    private UUID actor(Authentication authentication) {
        return ((AccountSession) authentication.getPrincipal()).id();
    }
}
