package com.ldpst.queueforge;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mail.javamail.JavaMailSenderImpl;

@SpringBootTest(properties = {"spring.mail.host=127.0.0.1", "MAIL_FROM=sender@queueforge.test"})
class MailConfigurationIntegrationTest {
    @Autowired JavaMailSenderImpl mail;

    @Test
    void smtpGreetingAndMessageIdUseConfiguredNamesWithoutHostLookup() throws Exception {
        assertThat(mail.getJavaMailProperties().getProperty("mail.smtp.localhost")).isEqualTo("localhost");
        assertThat(mail.getJavaMailProperties().getProperty("mail.from")).isEqualTo("sender@queueforge.test");
        var message = mail.createMimeMessage();
        message.setText("test");
        message.saveChanges();
        assertThat(message.getMessageID()).endsWith("@queueforge.test>");
    }
}
