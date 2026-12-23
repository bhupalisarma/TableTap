package com.tabletap.identity;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;

import com.tabletap.common.persistence.ModuleSchema;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.persistence.outbox.OutboxRelay;

/** Identity module: staff accounts, invitations, roles, diner OTP, JWT issuance (JWKS). */
@Configuration(proxyBeanMethods = false)
public class IdentityModule {

    public static final String SCHEMA = "identity";
    public static final ModuleSchema SCHEMA_REF = new ModuleSchema(SCHEMA);

    /** This module's tables live only in the {@value #SCHEMA} schema; no other module may read them. */
    @Bean
    ModuleSchema identitySchema() {
        return SCHEMA_REF;
    }

    @Bean
    ModuleOutbox identityOutbox(OutboxRelay relay, JdbcTemplate jdbc) {
        return relay.outboxFor(SCHEMA, jdbc);
    }
}
