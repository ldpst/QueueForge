package com.ldpst.queueforge.notification.service;

import java.util.Map;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.ldpst.queueforge.notification.model.DeliveryTask;

@Component
public class NotificationSender {
    public static class Failure extends RuntimeException {
        private final String code;
        private final boolean retryable;
        public Failure(String code, boolean retryable) {
            this.code = code;
            this.retryable = retryable;
        }
        public String code() { return code; }
        public boolean retryable() { return retryable; }
    }

    private final ObjectProvider<JavaMailSender> mailers;
    private final RestClient telegram;
    private final String telegramToken;
    private final String from;

    public NotificationSender(ObjectProvider<JavaMailSender> mailers,
                              @Value("${TELEGRAM_BOT_TOKEN:}") String telegramToken,
                              @Value("${TELEGRAM_API_BASE:https://api.telegram.org}") String telegramBase,
                              @Value("${MAIL_FROM:no-reply@queueforge.local}") String from) {
        this.mailers = mailers;
        this.telegramToken = telegramToken;
        this.from = from;
        var requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(5000);
        requestFactory.setReadTimeout(5000);
        this.telegram = RestClient.builder().baseUrl(telegramBase).requestFactory(requestFactory).build();
    }

    public String send(DeliveryTask task) {
        return switch (task.channel()) {
            case "EMAIL" -> { email(task.recipient(), message(task)); yield null; }
            case "TELEGRAM" -> telegram(task.recipient(), message(task));
            default -> throw new Failure("UNSUPPORTED_CHANNEL", false);
        };
    }

    private void email(String recipient, String text) {
        var mailer = mailers.getIfAvailable();
        if (mailer == null) throw new Failure("SMTP_NOT_CONFIGURED", true);
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject("QueueForge: изменение очереди");
        message.setText(text);
        try {
            mailer.send(message);
        } catch (MailException error) {
            throw new Failure("SMTP_ERROR", true);
        }
    }

    private String telegram(String recipient, String text) {
        if (telegramToken.isBlank()) throw new Failure("TELEGRAM_NOT_CONFIGURED", true);
        try {
            Map<?, ?> response = telegram.post().uri("/bot" + telegramToken + "/sendMessage")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("chat_id", Long.parseLong(recipient), "text", text))
                    .retrieve().body(Map.class);
            if (response == null || !Boolean.TRUE.equals(response.get("ok"))
                    || !(response.get("result") instanceof Map<?, ?> result)
                    || !(result.get("message_id") instanceof Number id)) {
                throw new Failure("TELEGRAM_RESPONSE", true);
            }
            return id.toString();
        } catch (RestClientResponseException error) {
            int status = error.getStatusCode().value();
            throw new Failure("TELEGRAM_HTTP_" + status, status == 429 || status >= 500);
        } catch (RestClientException error) {
            throw new Failure("TELEGRAM_IO", true);
        } catch (NumberFormatException error) {
            throw new Failure("TELEGRAM_RECIPIENT", false);
        }
    }

    private String message(DeliveryTask task) {
        String number = task.ticketNumber() == null ? "" : task.ticketNumber();
        return switch (task.event()) {
            case "TICKET_ISSUED" -> "Талон " + number + " выдан.";
            case "TICKET_CALLED" -> "Талон " + number + " вызван к окну " + task.windowNumber() + ".";
            case "TICKET_CANCELLED" -> "Талон " + number + " отменён.";
            case "QUEUE_ADVANCED" -> "Талон " + number + ": впереди не более двух ожидающих.";
            default -> throw new Failure("UNSUPPORTED_EVENT", false);
        };
    }
}
