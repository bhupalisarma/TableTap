package com.tabletap.common.persistence;

import java.util.Comparator;
import java.util.List;

import javax.sql.DataSource;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.InitializingBean;

/**
 * Runs Flyway once per module, each in its own schema with its own history table, so modules can be
 * migrated, versioned and later split into separate databases independently. Runs at startup, before
 * JPA starts.
 */
public class ModuleMigrator implements InitializingBean {

    private static final Logger log = LoggerFactory.getLogger(ModuleMigrator.class);

    private final DataSource dataSource;
    private final List<ModuleSchema> schemas;

    public ModuleMigrator(DataSource dataSource, List<ModuleSchema> schemas) {
        this.dataSource = dataSource;
        this.schemas = schemas.stream().sorted(Comparator.comparing(ModuleSchema::name)).toList();
    }

    @Override
    public void afterPropertiesSet() {
        for (ModuleSchema schema : schemas) {
            MigrateResult result = Flyway.configure()
                    .dataSource(dataSource)
                    .schemas(schema.name())
                    .createSchemas(true)
                    .locations(schema.migrationLocation())
                    .validateMigrationNaming(true)
                    .load()
                    .migrate();
            log.info("Schema '{}' migrated: {} migration(s) applied, now at version {}",
                    schema.name(), result.migrationsExecuted,
                    result.targetSchemaVersion == null ? "none" : result.targetSchemaVersion);
        }
    }

    public List<ModuleSchema> schemas() {
        return schemas;
    }
}
