package com.tabletap.notification;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.persistence.ModuleSchema;

/** Notification module: Sends emails (OTP, staff invitations) through a pluggable sender. */
@Configuration(proxyBeanMethods = false)
public class NotificationModule {

    public static final String SCHEMA = "notification";
    public static final ModuleSchema SCHEMA_REF = new ModuleSchema(SCHEMA);

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema notificationSchema() {
        return SCHEMA_REF;
    }
}
