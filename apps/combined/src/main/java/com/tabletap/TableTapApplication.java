package com.tabletap;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * Combined mode: every module in one process. Scans {@code com.tabletap}, so it picks up the common
 * configuration, each module's configuration and the in-memory platform implementations.
 */
// No in-memory user with a generated password: staff authentication comes from the identity module.
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class TableTapApplication {

    public static void main(String[] args) {
        SpringApplication.run(TableTapApplication.class, args);
    }
}
