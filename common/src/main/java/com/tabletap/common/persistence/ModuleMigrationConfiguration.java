package com.tabletap.common.persistence;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryDependsOnPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
public class ModuleMigrationConfiguration {

    @Bean
    ModuleMigrator moduleMigrator(DataSource dataSource, ObjectProvider<ModuleSchema> schemas) {
        return new ModuleMigrator(dataSource, schemas.orderedStream().toList());
    }

    /** JPA validates the schema at startup, so migrations must have run first. */
    @Bean
    static EntityManagerFactoryDependsOnPostProcessor entityManagerFactoryDependsOnModuleMigrator() {
        return new EntityManagerFactoryDependsOnPostProcessor("moduleMigrator");
    }
}
