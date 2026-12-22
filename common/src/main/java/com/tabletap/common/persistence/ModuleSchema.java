package com.tabletap.common.persistence;

import java.util.regex.Pattern;

/**
 * Declares that a module owns a database schema of this name, with migrations under
 * {@code classpath:db/migration/<name>}. Each module declares exactly one, as a Spring bean. In
 * combined mode all schemas live in one database; in microservices mode each service's database holds
 * only its own.
 */
public record ModuleSchema(String name) {

    private static final Pattern VALID = Pattern.compile("[a-z][a-z_]*");

    public ModuleSchema {
        if (name == null || !VALID.matcher(name).matches()) {
            throw new IllegalArgumentException("Invalid module schema name: " + name);
        }
    }

    public String migrationLocation() {
        return "classpath:db/migration/" + name;
    }
}
