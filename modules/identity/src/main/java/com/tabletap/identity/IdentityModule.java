package com.tabletap.identity;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.persistence.ModuleSchema;

/** Identity module: Staff accounts, invitations, roles, diner OTP, JWT issuance (JWKS). */
@Configuration(proxyBeanMethods = false)
public class IdentityModule {

    public static final String SCHEMA = "identity";

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema identitySchema() {
        return new ModuleSchema(SCHEMA);
    }
}
