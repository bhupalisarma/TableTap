package com.tabletap.service.notification;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.AutoConfigurationPackage;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * The notification service (microservices mode). Scans {@code com.tabletap}: only the modules on this service's
 * classpath (see its pom) are found, so the same module code runs here and in the combined app. The
 * auto-configuration package is {@code com.tabletap} too, so the modules' JPA entities and repositories are found.
 * Run with the profiles {@code microservices,local} (or {@code microservices,prod}).
 */
@AutoConfigurationPackage(basePackages = "com.tabletap")
@SpringBootApplication(scanBasePackages = "com.tabletap", exclude = UserDetailsServiceAutoConfiguration.class)
public class NotificationServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(NotificationServiceApplication.class, args);
    }
}
