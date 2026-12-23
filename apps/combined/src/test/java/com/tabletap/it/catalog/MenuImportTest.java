package com.tabletap.it.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.tabletap.it.support.ApiTestBase;
import com.tabletap.it.support.TestApi;

import tools.jackson.databind.JsonNode;

/**
 * Bulk menu import from CSV over HTTP: every validation rule, the preview, all or nothing, re-import without
 * duplicates, roles, limits and tenant isolation.
 */
class MenuImportTest extends ApiTestBase {

    private static final String PREVIEW = "/api/v1/menu/import/preview";
    private static final String IMPORT = "/api/v1/menu/import";
    private static final String HEADER = "section,name,description,price,veg,available,stock\n";
    /** A valid file: 2 sections, 4 dishes. */
    private static final String MENU = HEADER
            + "Starters,Paneer Tikka,Charcoal-grilled cottage cheese,249.50,yes,yes,\n"
            + "Starters,Chicken 65,\"Spicy, deep-fried chicken\",280,no,yes,20\n"
            + "Mains,Dal Makhani,\"Black lentils, slow-cooked\",220,yes,yes,\n"
            + "Mains,Butter Chicken,,350,no,no,5\n";

    private Staff owner;

    @BeforeEach
    void setUp() {
        owner = signUpOwner();
    }

    // ---- the happy path ----

    @Test
    void aValidFileIsPreviewedThenImported() {
        TestApi.Response preview = preview(owner, MENU);

        assertThat(preview.status()).isEqualTo(200);
        assertThat(preview.body().get("valid").asBoolean()).isTrue();
        assertThat(preview.body().get("errors")).isEmpty();
        assertSummary(preview.body().get("summary"), 4, 4, 0, 0);
        assertThat(texts(preview.body().get("summary").get("sectionsToCreate"))).containsExactly("Starters", "Mains");
        assertThat(menuItems(owner)).as("a preview saves nothing").isEmpty();

        TestApi.Response imported = importCsv(owner, MENU);

        assertThat(imported.status()).as(imported.body().toString()).isEqualTo(200);
        assertSummary(imported.body(), 4, 4, 0, 0);
        JsonNode menu = api.get("/api/v1/menu", owner.accessToken()).body();
        assertThat(menu.get("categories")).extracting(c -> c.get("name").asString()).containsExactly("Starters", "Mains");
        JsonNode tikka = item(owner, "Paneer Tikka");
        assertThat(tikka.get("pricePaise").asLong()).isEqualTo(24_950);
        assertThat(tikka.get("veg").asBoolean()).isTrue();
        assertThat(tikka.get("stock").isNull()).as("empty stock: not tracked").isTrue();
        assertThat(item(owner, "Chicken 65").get("description").asString()).isEqualTo("Spicy, deep-fried chicken");
        assertThat(item(owner, "Chicken 65").get("stock").asInt()).isEqualTo(20);
        JsonNode butterChicken = item(owner, "Butter Chicken");
        assertThat(butterChicken.get("available").asBoolean()).isFalse();
        assertThat(butterChicken.get("veg").asBoolean()).isFalse();
        assertThat(butterChicken.get("description").isNull()).isTrue();
    }

    @Test
    void thePreviewReturnsEveryRowInFileOrderWithItsValuesAndAction() {
        TestApi.Response preview = preview(owner, MENU);

        JsonNode rows = preview.body().get("rows");
        assertThat(rows).hasSize(4);
        assertThat(rows).extracting(r -> r.get("row").asInt()).containsExactly(2, 3, 4, 5);
        JsonNode tikka = rows.get(0);
        assertThat(tikka.get("section").asString()).isEqualTo("Starters");
        assertThat(tikka.get("name").asString()).isEqualTo("Paneer Tikka");
        assertThat(tikka.get("description").asString()).isEqualTo("Charcoal-grilled cottage cheese");
        assertThat(tikka.get("pricePaise").asLong()).isEqualTo(24_950);
        assertThat(tikka.get("veg").asBoolean()).isTrue();
        assertThat(tikka.get("available").asBoolean()).isTrue();
        assertThat(tikka.get("stock").isNull()).as("empty: not tracked").isTrue();
        assertThat(tikka.get("action").asString()).isEqualTo("CREATE");
        assertThat(tikka.get("errors")).isEmpty();
        JsonNode butterChicken = rows.get(3);
        assertThat(butterChicken.get("description").isNull()).isTrue();
        assertThat(butterChicken.get("veg").asBoolean()).isFalse();
        assertThat(butterChicken.get("available").asBoolean()).isFalse();
        assertThat(butterChicken.get("stock").asInt()).isEqualTo(5);
    }

    @Test
    void previewRowsSayWhetherEachDishWouldBeCreatedUpdatedOrLeftUnchanged() {
        assertThat(importCsv(owner, MENU).status()).isEqualTo(200);
        String next = HEADER
                + "Starters,Paneer Tikka,Charcoal-grilled cottage cheese,249.50,yes,yes,\n"
                + "Mains,Dal Makhani,\"Black lentils, slow-cooked\",240,yes,yes,\n"
                + "Desserts,Kulfi,,90,yes,yes,\n";

        JsonNode rows = preview(owner, next).body().get("rows");

        assertThat(rows).extracting(r -> r.get("name").asString() + ":" + r.get("action").asString())
                .containsExactly("Paneer Tikka:UNCHANGED", "Dal Makhani:UPDATE", "Kulfi:CREATE");
    }

    @Test
    void rowsWithErrorsStillAppearWithTheirErrorsAndTheValuesThatCouldBeRead() {
        String csv = HEADER
                + "Starters,Paneer Tikka,,249.50,yes,yes,\n"
                + "Starters,Samosa,,₹40,maybe,yes,\n"
                + "Starters,too,few\n"
                + "Mains,Paneer Tikka,,100,yes,yes,\n";

        TestApi.Response preview = preview(owner, csv);

        assertThat(preview.body().get("valid").asBoolean()).isFalse();
        assertThat(errors(preview)).as("the existing list is unchanged")
                .containsExactly("3:price:INVALID_PRICE", "3:veg:INVALID_YES_NO", "4:-:WRONG_FIELD_COUNT",
                        "5:name:DUPLICATE_DISH");
        JsonNode rows = preview.body().get("rows");
        assertThat(rows).extracting(r -> r.get("row").asInt()).containsExactly(2, 3, 4, 5);
        assertThat(rows.get(0).get("action").asString()).isEqualTo("CREATE");
        JsonNode samosa = rows.get(1);
        assertThat(samosa.get("action").isNull()).isTrue();
        assertThat(samosa.get("name").asString()).isEqualTo("Samosa");
        assertThat(samosa.get("pricePaise").isNull()).as("not readable").isTrue();
        assertThat(samosa.get("veg").isNull()).isTrue();
        assertThat(samosa.get("available").asBoolean()).isTrue();
        assertThat(samosa.get("errors")).extracting(e -> e.get("code").asString())
                .containsExactly("INVALID_PRICE", "INVALID_YES_NO");
        assertThat(rows.get(2).get("name").isNull()).as("a row with the wrong field count has no values").isTrue();
        assertThat(rows.get(2).get("errors")).extracting(e -> e.get("code").asString())
                .containsExactly("WRONG_FIELD_COUNT");
        assertThat(rows.get(3).get("errors")).extracting(e -> e.get("code").asString())
                .containsExactly("DUPLICATE_DISH");
    }

    @Test
    void aDishInAnotherSectionShowsItsErrorOnItsRow() {
        assertThat(importCsv(owner, MENU).status()).isEqualTo(200);

        JsonNode rows = preview(owner, HEADER + "Mains,Paneer Tikka,,249.50,yes,yes,\n").body().get("rows");

        assertThat(rows.get(0).get("action").isNull()).isTrue();
        assertThat(rows.get(0).get("errors")).extracting(e -> e.get("code").asString())
                .containsExactly("NAME_IN_OTHER_SECTION");
    }

    @Test
    void existingSectionsAreReusedAndOnlyMissingOnesCreated() {
        createCategory(owner, "Mains");

        TestApi.Response imported = importCsv(owner, MENU);

        assertThat(texts(imported.body().get("sectionsToCreate"))).containsExactly("Starters");
        assertThat(api.get("/api/v1/menu", owner.accessToken()).body().get("categories"))
                .extracting(c -> c.get("name").asString()).containsExactlyInAnyOrder("Mains", "Starters");
    }

    // ---- every validation rule ----

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            section missing        | ,Soup,,120,yes,yes,                     | section     | REQUIRED
            name missing           | Soups,,,120,yes,yes,                    | name        | REQUIRED
            name too long          | Soups,NAME81,,120,yes,yes,              | name        | TOO_LONG
            section too long       | NAME81,Soup,,120,yes,yes,               | section     | TOO_LONG
            description too long   | Soups,Soup,DESC501,120,yes,yes,         | description | TOO_LONG
            price missing          | Soups,Soup,,,yes,yes,                   | price       | REQUIRED
            price with rupee sign  | Soups,Soup,,₹120,yes,yes,               | price       | INVALID_PRICE
            price with 3 decimals  | Soups,Soup,,12.345,yes,yes,             | price       | INVALID_PRICE
            negative price         | Soups,Soup,,-5,yes,yes,                 | price       | INVALID_PRICE
            price not a number     | Soups,Soup,,abc,yes,yes,                | price       | INVALID_PRICE
            price with a comma     | Soups,Soup,,"1,200",yes,yes,            | price       | INVALID_PRICE
            zero price             | Soups,Soup,,0.00,yes,yes,               | price       | PRICE_OUT_OF_RANGE
            price too high         | Soups,Soup,,100000.01,yes,yes,          | price       | PRICE_OUT_OF_RANGE
            veg missing            | Soups,Soup,,120,,yes,                   | veg         | REQUIRED
            veg not yes or no      | Soups,Soup,,120,maybe,yes,              | veg         | INVALID_YES_NO
            available not yes/no   | Soups,Soup,,120,yes,true,               | available   | INVALID_YES_NO
            negative stock         | Soups,Soup,,120,yes,yes,-1              | stock       | INVALID_STOCK
            fractional stock       | Soups,Soup,,120,yes,yes,2.5             | stock       | INVALID_STOCK
            stock too high         | Soups,Soup,,120,yes,yes,100001          | stock       | INVALID_STOCK
            too few fields         | Soups,Soup,,120,yes                     | -           | WRONG_FIELD_COUNT
            too many fields        | Soups,Soup,,120,yes,yes,,extra          | -           | WRONG_FIELD_COUNT
            """)
    void eachBadFieldIsReportedWithItsRowAndColumn(String rule, String badRow, String column, String code) {
        String row = badRow.replace("NAME81", "x".repeat(81)).replace("DESC501", "d".repeat(501));
        String file = HEADER + "Soups,Tomato Shorba,,110,yes,yes,\n" + row + "\n";

        TestApi.Response preview = preview(owner, file);

        assertThat(preview.body().get("valid").asBoolean()).as(rule).isFalse();
        assertThat(preview.body().get("errors")).as(rule).singleElement().satisfies(e -> {
            assertThat(e.get("row").asInt()).isEqualTo(3);
            assertThat(e.get("code").asString()).isEqualTo(code);
            if ("-".equals(column)) {
                assertThat(e.get("column").isNull()).isTrue();
            } else {
                assertThat(e.get("column").asString()).isEqualTo(column);
            }
            assertThat(e.get("message").asString()).isNotBlank();
        });
    }

    @Test
    void aNameWithALineBreakIsRefusedButADescriptionMayHaveOne() {
        String file = HEADER + "Soups,\"Tomato\nShorba\",,110,yes,yes,\n"
                + "Soups,Rasam,\"Peppery\ntamarind broth\",90,yes,yes,\n";

        assertThat(errors(preview(owner, file))).containsExactly("2:name:INVALID_TEXT");
    }

    @Test
    void duplicateDishesInTheFileAreReportedOnTheLaterRow() {
        String file = HEADER + "Soups,Tomato Shorba,,110,yes,yes,\n"
                + "Soups,Rasam,,90,yes,yes,\n"
                + "Mains,tomato shorba,,120,yes,yes,\n";

        TestApi.Response preview = preview(owner, file);

        assertThat(errors(preview)).containsExactly("4:name:DUPLICATE_DISH");
        assertThat(preview.body().get("errors").get(0).get("message").asString()).contains("row 2");
    }

    @Test
    void aDishAlreadyInAnotherSectionIsAnError() {
        createItem(owner, createCategory(owner, "Breads"), "Butter Naan", 6_000, null);

        TestApi.Response preview = preview(owner, HEADER + "Mains,butter naan,,60,yes,yes,\n");

        assertThat(errors(preview)).containsExactly("2:name:NAME_IN_OTHER_SECTION");
        assertThat(preview.body().get("errors").get(0).get("message").asString()).contains("Breads");
    }

    @Test
    void headerProblemsAreReportedOnRowOne() {
        assertThat(errors(preview(owner, "section,name,price,veg,available\nSoups,Rasam,90,yes,yes\n")))
                .containsExactly("1:description:MISSING_COLUMN");
        assertThat(errors(preview(owner, "section,name,description,price,veg,available,spice\nS,N,,1,yes,yes,hot\n")))
                .containsExactly("1:spice:UNKNOWN_COLUMN");
        assertThat(errors(preview(owner, "section,name,name,description,price,veg,available\nS,N,N,,1,yes,yes\n")))
                .containsExactly("1:name:DUPLICATE_COLUMN");
    }

    @Test
    void columnsMayComeInAnyOrderAndStockIsOptional() {
        String file = "Price,Name,Section,Available,Veg,Description\n90,Rasam,Soups,yes,yes,Peppery broth\n";

        assertThat(preview(owner, file).body().get("valid").asBoolean()).isTrue();
        assertThat(importCsv(owner, file).status()).isEqualTo(200);
        assertThat(item(owner, "Rasam").get("pricePaise").asLong()).isEqualTo(9_000);
    }

    @Test
    void fileLevelProblems() {
        assertThat(errors(preview(owner, ""))).containsExactly("0:-:FILE_EMPTY");
        assertThat(errors(preview(owner, HEADER))).containsExactly("0:-:NO_DISHES");
        assertThat(errors(preview(owner, HEADER + "Soups,\"Rasam,,90,yes,yes,\n"))).containsExactly("2:-:MALFORMED_CSV");
        byte[] latin1 = (HEADER + "Soups,Café Soup,,90,yes,yes,\n").getBytes(StandardCharsets.ISO_8859_1);
        assertThat(errors(api.postBytes(PREVIEW, latin1, "text/csv", owner.accessToken()))).containsExactly("0:-:NOT_UTF8");
    }

    @Test
    void aFileWithManyErrorsListsEveryOneWithItsRow() {
        String file = HEADER
                + "Soups,Rasam,,90,yes,yes,\n"
                + "\n"                                   // row 3: blank lines are skipped but still counted
                + "Soups,,,abc,maybe,yes,\n"             // row 4: three errors
                + "Soups,\"Shorba\",\"Tomato,\nginger\",-1,yes,yes,x\n" // row 5 (two lines): two errors
                + "Soups,Rasam,,95,yes,yes,\n";          // row 6: duplicate of row 2

        assertThat(errors(preview(owner, file))).containsExactly("4:name:REQUIRED", "4:price:INVALID_PRICE",
                "4:veg:INVALID_YES_NO", "5:price:INVALID_PRICE", "5:stock:INVALID_STOCK", "6:name:DUPLICATE_DISH");
    }

    // ---- limits and access ----

    @Test
    void tooManyRowsIsRefused() {
        StringBuilder file = new StringBuilder(HEADER);
        for (int i = 1; i <= 501; i++) {
            file.append("Mains,Dish ").append(i).append(",,100,yes,yes,\n");
        }

        assertThat(errors(preview(owner, file.toString()))).containsExactly("0:-:TOO_MANY_ROWS");
        assertThat(importCsv(owner, file.toString()).error()).isEqualTo("MENU_IMPORT_INVALID");
    }

    @Test
    void aFileOverTheSizeLimitIsRefusedUnread() {
        byte[] big = new byte[262_145];
        java.util.Arrays.fill(big, (byte) 'a');

        TestApi.Response response = api.postBytes(PREVIEW, big, "text/csv", owner.accessToken());

        assertThat(response.status()).isEqualTo(413);
        assertThat(response.error()).isEqualTo("PAYLOAD_TOO_LARGE");
    }

    @Test
    void onlyTheOwnerCanImport() {
        Staff kitchen = inviteAndAccept(owner, "KITCHEN");
        Staff waiter = inviteAndAccept(owner, "WAITER");
        String diner = seatDiner(createTable(owner, "T1"));

        for (String token : List.of(kitchen.accessToken(), waiter.accessToken(), diner)) {
            assertThat(api.postBytes(PREVIEW, bytes(MENU), "text/csv", token).status()).isEqualTo(403);
            assertThat(api.postBytes(IMPORT, bytes(MENU), "text/csv", token).status()).isEqualTo(403);
        }
        assertThat(api.postBytes(IMPORT, bytes(MENU), "text/csv", null).status()).isEqualTo(401);
        assertThat(menuItems(owner)).isEmpty();
    }

    @Test
    void previewsAndImportsAreRateLimitedPerRestaurant() {
        String small = HEADER + "Soups,Rasam,,90,yes,yes,\n";
        for (int i = 0; i < 30; i++) {
            assertThat(preview(owner, small).status()).as("request %d", i + 1).isEqualTo(200);
        }

        TestApi.Response limited = importCsv(owner, small);

        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
        assertThat(preview(signUpOwner(), small).status()).as("another restaurant has its own limit").isEqualTo(200);
    }

    // ---- all or nothing ----

    @Test
    void nothingIsSavedWhileAnyRowHasAnError() {
        String file = MENU + "Desserts,Gulab Jamun,,abc,yes,yes,\n";

        TestApi.Response response = importCsv(owner, file);

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.error()).isEqualTo("MENU_IMPORT_INVALID");
        assertThat(response.body().get("details").get("errors")).singleElement()
                .satisfies(e -> assertThat(e.get("row").asInt()).isEqualTo(6));
        assertThat(menuItems(owner)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from catalog.menu_categories where restaurant_id = ?",
                Integer.class, owner.restaurantId().value())).as("no section was created either").isZero();
    }

    @Test
    void aFailureWhileSavingRollsBackTheWholeImport() {
        createItem(owner, createCategory(owner, "Mains"), "Dal Makhani", 20_000, null);
        String poison = "Poison " + UUID.randomUUID();
        // Validation cannot see this: the database refuses one dish only when it is written, after sections
        // and earlier dishes were already written in the same transaction.
        jdbc.execute("""
                create function catalog.refuse_poison() returns trigger language plpgsql as $$
                begin
                  if new.name like 'Poison %' then raise exception 'refused by test trigger'; end if;
                  return new;
                end $$""");
        jdbc.execute("create trigger refuse_poison before insert on catalog.menu_items "
                + "for each row execute function catalog.refuse_poison()");
        try {
            String file = MENU.replace("Dal Makhani,\"Black lentils, slow-cooked\",220", "Dal Makhani,Updated,999")
                    + "Desserts," + poison + ",,100,yes,yes,\n";

            TestApi.Response response = importCsv(owner, file);

            assertThat(response.status()).isGreaterThanOrEqualTo(400);
        } finally {
            jdbc.execute("drop trigger refuse_poison on catalog.menu_items");
            jdbc.execute("drop function catalog.refuse_poison()");
        }
        assertThat(menuItems(owner)).extracting(i -> i.get("name").asString()).containsExactly("Dal Makhani");
        assertThat(item(owner, "Dal Makhani").get("pricePaise").asLong()).as("the update was rolled back too")
                .isEqualTo(20_000);
        assertThat(api.get("/api/v1/menu", owner.accessToken()).body().get("categories"))
                .extracting(c -> c.get("name").asString()).containsExactly("Mains");
    }

    // ---- re-import ----

    @Test
    void importingTheSameFileAgainChangesNothing() {
        importCsv(owner, MENU);
        List<String> idsBefore = menuItems(owner).stream().map(i -> i.get("id").asString()).sorted().toList();

        TestApi.Response again = importCsv(owner, MENU);

        assertSummary(again.body(), 4, 0, 0, 4);
        assertThat(again.body().get("sectionsToCreate")).isEmpty();
        assertThat(menuItems(owner).stream().map(i -> i.get("id").asString()).sorted().toList()).isEqualTo(idsBefore);
        assertThat(api.get("/api/v1/menu", owner.accessToken()).body().get("categories")).hasSize(2);
    }

    @Test
    void reImportingUpdatesMatchedDishesInPlaceAndAddsNewOnes() {
        importCsv(owner, MENU);
        String tikkaId = item(owner, "Paneer Tikka").get("id").asString();
        String changed = MENU.replace("Starters,Paneer Tikka,Charcoal-grilled cottage cheese,249.50,yes,yes,",
                        "starters,PANEER TIKKA,Now with mint chutney,260,yes,no,")
                + "Desserts,Gulab Jamun,,120,yes,yes,10\n";

        TestApi.Response preview = preview(owner, changed);
        assertSummary(preview.body().get("summary"), 5, 1, 1, 3);
        TestApi.Response imported = importCsv(owner, changed);

        assertSummary(imported.body(), 5, 1, 1, 3);
        JsonNode tikka = item(owner, "PANEER TIKKA");
        assertThat(tikka.get("id").asString()).as("matched by section and name, ignoring case").isEqualTo(tikkaId);
        assertThat(tikka.get("pricePaise").asLong()).isEqualTo(26_000);
        assertThat(tikka.get("description").asString()).isEqualTo("Now with mint chutney");
        assertThat(tikka.get("available").asBoolean()).isFalse();
        assertThat(menuItems(owner)).hasSize(5);
    }

    @Test
    void withoutAStockColumnExistingStockIsKept() {
        importCsv(owner, MENU);

        String noStock = "section,name,description,price,veg,available\n"
                + "Starters,Chicken 65,\"Spicy, deep-fried chicken\",300,no,yes\n";
        assertThat(importCsv(owner, noStock).status()).isEqualTo(200);

        assertThat(item(owner, "Chicken 65").get("stock").asInt()).isEqualTo(20);
        assertThat(item(owner, "Chicken 65").get("pricePaise").asLong()).isEqualTo(30_000);
    }

    // ---- tenant isolation ----

    @Test
    void anImportOnlyEverTouchesTheOwnersRestaurant() {
        Staff other = signUpOwner();
        importCsv(other, MENU);
        JsonNode othersTikka = item(other, "Paneer Tikka");

        TestApi.Response preview = preview(owner, MENU.replace("249.50", "999"));
        assertSummary(preview.body().get("summary"), 4, 4, 0, 0);
        assertThat(importCsv(owner, MENU.replace("249.50", "999")).status()).isEqualTo(200);

        assertThat(item(owner, "Paneer Tikka").get("id").asString()).isNotEqualTo(othersTikka.get("id").asString());
        assertThat(item(owner, "Paneer Tikka").get("pricePaise").asLong()).isEqualTo(99_900);
        assertThat(item(other, "Paneer Tikka")).as("the other restaurant's dish is untouched").isEqualTo(othersTikka);
        assertThat(menuItems(other)).hasSize(4);
    }

    // ---- helpers ----

    private TestApi.Response preview(Staff staff, String csv) {
        return api.postBytes(PREVIEW, bytes(csv), "text/csv", staff.accessToken());
    }

    private TestApi.Response importCsv(Staff staff, String csv) {
        return api.postBytes(IMPORT, bytes(csv), "text/csv", staff.accessToken());
    }

    private static byte[] bytes(String csv) {
        return csv.getBytes(StandardCharsets.UTF_8);
    }

    /** Errors as "row:column:code" ("-" for no column), in the order listed; from a preview or a refusal. */
    private static List<String> errors(TestApi.Response response) {
        JsonNode list = response.body().has("errors") ? response.body().get("errors")
                : response.body().get("details").get("errors");
        List<String> out = new ArrayList<>();
        list.forEach(e -> out.add(e.get("row").asInt() + ":" + (e.get("column").isNull() ? "-" : e.get("column").asString())
                + ":" + e.get("code").asString()));
        return out;
    }

    private static void assertSummary(JsonNode summary, int dishes, int create, int update, int unchanged) {
        assertThat(Map.of("dishes", summary.get("dishes").asInt(), "create", summary.get("dishesToCreate").asInt(),
                "update", summary.get("dishesToUpdate").asInt(), "unchanged", summary.get("dishesUnchanged").asInt()))
                .isEqualTo(Map.of("dishes", dishes, "create", create, "update", update, "unchanged", unchanged));
    }

    private List<JsonNode> menuItems(Staff staff) {
        List<JsonNode> out = new ArrayList<>();
        api.get("/api/v1/menu/items?size=100", staff.accessToken()).body().get("items").forEach(out::add);
        return out;
    }

    private JsonNode item(Staff staff, String name) {
        return menuItems(staff).stream().filter(i -> i.get("name").asString().equals(name)).findFirst().orElseThrow();
    }

    private static List<String> texts(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }
}
