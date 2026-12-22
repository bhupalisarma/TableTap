package com.tabletap.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * SQL side of hard rule 6: a module's migrations live in a folder named after its own schema and never
 * reference another module's schema.
 */
class MigrationBoundaryTest {

    private static final Pattern LOCATION = Pattern.compile("db/migration/([^/]+)/[^/]+\\.sql$");

    @Test
    void productionMigrationsOnlyTouchTheirOwnSchema() throws IOException {
        Resource[] migrations = new PathMatchingResourcePatternResolver().getResources("classpath*:db/migration/**/*.sql");
        List<String> problems = new ArrayList<>();
        for (Resource migration : migrations) {
            String url = migration.getURL().toString();
            Matcher location = LOCATION.matcher(url);
            if (!location.find() || !ModuleRules.MODULES.contains(location.group(1))) {
                problems.add(url + " is not under db/migration/<module>/");
                continue;
            }
            String sql = migration.getContentAsString(StandardCharsets.UTF_8);
            crossSchemaReferences(location.group(1), sql).forEach(ref -> problems.add(url + " references " + ref));
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void detectorFindsReferencesToOtherSchemas() {
        assertThat(crossSchemaReferences("ordering", "select * from catalog.menu_items")).containsExactly("catalog.");
        assertThat(crossSchemaReferences("ordering", "UPDATE \"Catalog\" . menu_items SET x = 1")).hasSize(1);
        assertThat(crossSchemaReferences("ordering", "references identity.staff_users(id)")).hasSize(1);
    }

    @Test
    void detectorAllowsOwnSchemaAndUnqualifiedNames() {
        assertThat(crossSchemaReferences("ordering", "create table ordering.orders (id uuid); select * from orders"))
                .isEmpty();
        assertThat(crossSchemaReferences("catalog", "create table menu_items (catalog_id uuid, notification_sent boolean)"))
                .isEmpty();
    }

    static List<String> crossSchemaReferences(String ownModule, String sql) {
        List<String> found = new ArrayList<>();
        for (String other : ModuleRules.MODULES) {
            if (other.equals(ownModule)) {
                continue;
            }
            Matcher m = Pattern.compile("(?i)(?<![a-z0-9_])\"?" + other + "\"?\\s*\\.").matcher(sql);
            while (m.find()) {
                found.add(other + ".");
            }
        }
        return found;
    }
}
