package com.tabletap.notification.internal;

import java.util.Arrays;
import java.util.List;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.javamail.JavaMailSender;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationProperties.class)
public class NotificationConfiguration {

    static final List<String> CONSOLE_ALLOWED_PROFILES = List.of("local", "test");

    @Bean
    EmailSender emailSender(NotificationProperties properties, Environment environment,
            ObjectProvider<JavaMailSender> mailSender) {
        return switch (properties.sender()) {
            case CONSOLE -> consoleSender(environment);
            case SMTP -> {
                JavaMailSender smtp = mailSender.getIfAvailable();
                if (smtp == null) {
                    throw new IllegalStateException("Email sender is smtp but SMTP is not configured: set SPRING_MAIL_HOST "
                            + "(and SPRING_MAIL_PORT, SPRING_MAIL_USERNAME, SPRING_MAIL_PASSWORD)");
                }
                if (properties.from() == null || properties.from().isBlank()) {
                    throw new IllegalStateException("Email sender is smtp but EMAIL_FROM is not set");
                }
                yield new SmtpEmailSender(smtp, properties.from());
            }
        };
    }

    @Bean
    EmailTemplates emailTemplates(NotificationProperties properties) {
        if (properties.frontendBaseUrl() == null || properties.frontendBaseUrl().isBlank()) {
            throw new IllegalStateException("FRONTEND_BASE_URL is not set (needed for invitation links)");
        }
        return new EmailTemplates(properties.frontendBaseUrl());
    }

    /** The console sender logs one-time codes, so it exists only in development profiles. */
    static EmailSender consoleSender(Environment environment) {
        List<String> active = Arrays.asList(environment.getActiveProfiles());
        boolean development = active.stream().anyMatch(CONSOLE_ALLOWED_PROFILES::contains);
        if (!development || active.contains("prod")) {
            throw new IllegalStateException("The console email sender logs one-time codes and is only allowed with the "
                    + "local or test profile (never with prod). Active profiles: " + active);
        }
        return new ConsoleEmailSender();
    }
}
