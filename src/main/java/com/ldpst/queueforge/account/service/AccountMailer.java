package com.ldpst.queueforge.account.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;

@Component
public class AccountMailer {
    private static final Logger log = LoggerFactory.getLogger(AccountMailer.class);

    private final ObjectProvider<JavaMailSender> senders;
    private final String from;

    public AccountMailer(ObjectProvider<JavaMailSender> senders,
                         @Value("${MAIL_FROM:no-reply@queueforge.local}") String from) {
        this.senders = senders;
        this.from = from;
    }

    public boolean configured() {
        return senders.getIfAvailable() != null;
    }

    @Async("accountMailExecutor")
    public void send(String email, String purpose, String token) {
        var sender = senders.getIfAvailable();
        if (sender == null) return;
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(email);
        message.setSubject(switch (purpose) {
            case "VERIFY_EMAIL" -> "QueueForge: подтверждение e-mail";
            case "INVITE_STAFF" -> "QueueForge: приглашение сотрудника";
            default -> "QueueForge: восстановление пароля";
        });
        message.setText((switch (purpose) {
            case "VERIFY_EMAIL" -> "Код подтверждения: ";
            case "INVITE_STAFF" -> "Код приглашения: ";
            default -> "Код сброса пароля: ";
        })
                + token + "\nЕсли вы не запрашивали это письмо, проигнорируйте его.");
        try {
            sender.send(message);
        } catch (MailException error) {
            // A fresh token can be requested after the cooldown; never log the address or token.
            log.warn("Account email delivery failed");
        }
    }
}
