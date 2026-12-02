package com.thanh.workhub.platform.mail;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.util.Assert;

@Configuration
public class MailConfig {

    @Bean
    public EmailSender emailSender(
            @Value("${app.mail.enabled}") boolean enabled,
            @Value("${app.mail.log-only:false}") boolean logOnly,
            @Value("${app.mail.provider}") String provider,
            @Value("${app.mail.resend-api-key}") String resendApiKey,
            @Value("${app.mail.from}") String from,
            @Value("${app.mail.from-name}") String fromName,
            @Value("${spring.mail.password:}") String password,
            ObjectProvider<JavaMailSender> mailSender) {
        if (!enabled) return new DisabledEmailSender(logOnly);
        Assert.hasText(from, "Cấu hình MAIL_FROM khi MAIL_ENABLED=true");
        return switch (provider) {
            case "resend" -> {
                Assert.hasText(resendApiKey, "Cấu hình RESEND_API_KEY khi MAIL_PROVIDER=resend");
                yield new ResendEmailSender(resendApiKey, from, fromName);
            }
            case "smtp" -> {
                Assert.hasText(password, "Cấu hình MAIL_PASSWORD khi MAIL_PROVIDER=smtp");
                yield new SmtpEmailSender(mailSender.getObject(), from, fromName);
            }
            default -> throw new IllegalArgumentException("MAIL_PROVIDER phải là smtp hoặc resend");
        };
    }
}
