package com.tabletap.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mock.env.MockEnvironment;

class NotificationConfigurationTest {

    private final NotificationConfiguration configuration = new NotificationConfiguration();

    private static MockEnvironment profiles(String... profiles) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(profiles);
        return environment;
    }

    @Test
    void theConsoleSenderThatLogsCodesIsRefusedOutsideDevelopment() {
        var console = new NotificationProperties(NotificationProperties.Sender.CONSOLE, null, "http://x");
        var noMail = new StaticListableBeanFactory().getBeanProvider(JavaMailSender.class);

        assertThatThrownBy(() -> configuration.emailSender(console, profiles("combined", "prod"), noMail))
                .hasMessageContaining("only allowed with the local or test profile");
        assertThatThrownBy(() -> configuration.emailSender(console, profiles("combined"), noMail))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> configuration.emailSender(console, profiles("combined", "local", "prod"), noMail))
                .isInstanceOf(IllegalStateException.class);
        assertThat(configuration.emailSender(console, profiles("combined", "local"), noMail))
                .isInstanceOf(ConsoleEmailSender.class);
    }

    @Test
    void smtpNeedsAServerAndASenderAddress() {
        var smtp = new NotificationProperties(NotificationProperties.Sender.SMTP, null, "http://x");
        var noMail = new StaticListableBeanFactory().getBeanProvider(JavaMailSender.class);

        assertThatThrownBy(() -> configuration.emailSender(smtp, profiles("prod"), noMail))
                .hasMessageContaining("SPRING_MAIL_HOST");
    }
}
