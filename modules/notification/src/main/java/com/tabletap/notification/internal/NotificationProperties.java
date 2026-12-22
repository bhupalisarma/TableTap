package com.tabletap.notification.internal;

import jakarta.validation.constraints.NotNull;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Notification settings ({@code tabletap.notification.*}).
 *
 * @param sender          {@code smtp}, or {@code console} for local development
 * @param from            sender address (required for SMTP)
 * @param frontendBaseUrl base URL of the web app, used to build invitation links
 */
@Validated
@ConfigurationProperties("tabletap.notification")
public record NotificationProperties(@NotNull Sender sender, String from, String frontendBaseUrl) {

    public enum Sender { SMTP, CONSOLE }
}
