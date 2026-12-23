package com.tabletap.catalog.internal.menu;

import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.catalog.internal.restaurant.MenuVersions;
import com.tabletap.catalog.internal.restaurant.RestaurantService;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.tenant.RestaurantId;

/**
 * Bulk menu import from CSV, for owners: validate everything first, then save the whole file in one
 * transaction or nothing at all.
 * <p>
 * Columns (header row required, any order, names case-insensitive): {@code section, name, description,
 * price, veg, available}, and optionally {@code stock}. Prices are in rupees with at most two decimals and are
 * stored in paise; {@code veg} and {@code available} are {@code yes} or {@code no}; {@code stock} is a whole
 * number, or empty for a dish whose stock is not tracked. Without a {@code stock} column, existing dishes keep
 * their stock and new ones are not tracked.
 * <p>
 * Dishes are matched to the menu by section and name (case-insensitive): a match is updated, anything else is
 * created, sections included. Dishes on the menu but not in the file are left alone. Dish names are unique
 * across a restaurant's menu, so a name already used in another section is an error, not a move. Importing
 * the same file again changes nothing.
 */
@Service
public class MenuImport {

    /** Codes of the errors a preview lists. */
    public static final String NOT_UTF8 = "NOT_UTF8";
    public static final String FILE_EMPTY = "FILE_EMPTY";
    public static final String MALFORMED_CSV = "MALFORMED_CSV";
    public static final String TOO_MANY_ROWS = "TOO_MANY_ROWS";
    public static final String MISSING_COLUMN = "MISSING_COLUMN";
    public static final String UNKNOWN_COLUMN = "UNKNOWN_COLUMN";
    public static final String DUPLICATE_COLUMN = "DUPLICATE_COLUMN";
    public static final String NO_DISHES = "NO_DISHES";
    public static final String WRONG_FIELD_COUNT = "WRONG_FIELD_COUNT";
    public static final String REQUIRED = "REQUIRED";
    public static final String TOO_LONG = "TOO_LONG";
    public static final String INVALID_TEXT = "INVALID_TEXT";
    public static final String INVALID_PRICE = "INVALID_PRICE";
    public static final String PRICE_OUT_OF_RANGE = "PRICE_OUT_OF_RANGE";
    public static final String INVALID_YES_NO = "INVALID_YES_NO";
    public static final String INVALID_STOCK = "INVALID_STOCK";
    public static final String DUPLICATE_DISH = "DUPLICATE_DISH";
    public static final String NAME_IN_OTHER_SECTION = "NAME_IN_OTHER_SECTION";

    static final String SECTION = "section";
    static final String NAME = "name";
    static final String DESCRIPTION = "description";
    static final String PRICE = "price";
    static final String VEG = "veg";
    static final String AVAILABLE = "available";
    static final String STOCK = "stock";
    private static final List<String> REQUIRED_COLUMNS = List.of(SECTION, NAME, DESCRIPTION, PRICE, VEG, AVAILABLE);
    private static final Set<String> ALL_COLUMNS = Set.of(SECTION, NAME, DESCRIPTION, PRICE, VEG, AVAILABLE, STOCK);

    private static final Pattern RUPEES = Pattern.compile("\\d{1,9}(\\.\\d{1,2})?");
    private static final Pattern WHOLE_NUMBER = Pattern.compile("\\d{1,9}");
    /** Control characters; descriptions may still contain line breaks and tabs. */
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final Pattern CONTROL_EXCEPT_LINE_BREAKS = Pattern.compile("[\\p{Cntrl}&&[^\\n\\r\\t]]");

    /**
     * One problem in the file.
     *
     * @param row     the row as a spreadsheet numbers it (1 is the header); 0 for the file as a whole
     * @param column  the column, or null when the whole row or file is concerned
     * @param code    stable, machine-readable code (the constants above)
     * @param message what is wrong and how to fix it
     */
    public record ImportError(int row, String column, String code, String message) {
    }

    /**
     * What the import does (preview) or did (confirm).
     *
     * @param dishes           rows with a dish
     * @param sectionsToCreate sections not on the menu yet, in file order
     */
    public record Summary(int dishes, List<String> sectionsToCreate, int dishesToCreate, int dishesToUpdate,
            int dishesUnchanged) {
    }

    /**
     * @param valid true when there are no errors, so confirming would import the file
     * @param rows  every data row in file order, including rows with errors (DR-038)
     */
    public record Preview(boolean valid, List<ImportError> errors, Summary summary, List<PreviewRow> rows) {
    }

    /** What confirming would do with a row that has no errors. */
    public enum RowAction { CREATE, UPDATE, UNCHANGED }

    /**
     * One data row as read (DR-038). A value that could not be read (missing or invalid: see {@code errors}) is
     * null; description and stock are also null when empty (no description; stock not tracked).
     *
     * @param row    the row's number in the file, as in {@link ImportError#row()} (the header is row 1)
     * @param action null when the row has errors
     * @param errors this row's errors, also listed in {@link Preview#errors()}
     */
    public record PreviewRow(int row, String section, String name, String description, Long pricePaise, Boolean veg,
            Boolean available, Integer stock, RowAction action, List<ImportError> errors) {
    }

    /** A data row as read, valid or not: each value is null if it could not be read. */
    private record Draft(int number, String section, String name, String description, Long pricePaise, Boolean veg,
            Boolean available, Integer stock) {
    }

    /** One valid data row. {@code stock} is null for "not tracked". */
    private record Row(int number, String section, String name, String description, long pricePaise, boolean veg,
            boolean available, Integer stock) {
    }

    /** @param drafts every data row, valid or not, in file order */
    private record Parsed(List<Row> rows, boolean hasStockColumn, List<Draft> drafts) {
    }

    /** What to do for one row: create, or update an existing item (unless nothing changes). */
    private record Step(Row row, MenuItem existing, boolean changes) {
    }

    private record Plan(List<Step> steps, List<String> sectionsToCreate, boolean hasStockColumn) {

        Summary summary() {
            int create = (int) steps.stream().filter(s -> s.existing() == null).count();
            int update = (int) steps.stream().filter(s -> s.existing() != null && s.changes()).count();
            return new Summary(steps.size(), sectionsToCreate, create, update, steps.size() - create - update);
        }
    }

    private final MenuCategoryRepository categories;
    private final MenuItemRepository items;
    private final RestaurantService restaurants;
    private final MenuVersions menuVersions;
    private final AvailabilityChanges availability;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    MenuImport(MenuCategoryRepository categories, MenuItemRepository items, RestaurantService restaurants,
            MenuVersions menuVersions, AvailabilityChanges availability, JdbcTemplate jdbc, Clock clock) {
        this.categories = categories;
        this.items = items;
        this.restaurants = restaurants;
        this.menuVersions = menuVersions;
        this.availability = availability;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Validates the file against the menu as it is now; saves nothing. */
    @Transactional(readOnly = true)
    public Preview preview(RestaurantId restaurantId, byte[] csv, int maxRows) {
        restaurants.requireExists(restaurantId);
        List<ImportError> errors = new ArrayList<>();
        Parsed parsed = parse(csv, maxRows, errors);
        Plan plan = plan(restaurantId, parsed, errors);
        return new Preview(errors.isEmpty(), List.copyOf(errors), plan.summary(), rows(parsed, plan, errors));
    }

    /** Every data row with what confirming would do, or with its errors (DR-038). */
    private static List<PreviewRow> rows(Parsed parsed, Plan plan, List<ImportError> errors) {
        Map<Integer, List<ImportError>> errorsByRow = new HashMap<>();
        for (ImportError error : errors) {
            errorsByRow.computeIfAbsent(error.row(), r -> new ArrayList<>()).add(error);
        }
        Map<Integer, Step> stepsByRow = new HashMap<>();
        plan.steps().forEach(step -> stepsByRow.put(step.row().number(), step));
        return parsed.drafts().stream().map(d -> {
            List<ImportError> rowErrors = List.copyOf(errorsByRow.getOrDefault(d.number(), List.of()));
            Step step = stepsByRow.get(d.number());
            RowAction action = !rowErrors.isEmpty() || step == null ? null
                    : step.existing() == null ? RowAction.CREATE
                    : step.changes() ? RowAction.UPDATE : RowAction.UNCHANGED;
            return new PreviewRow(d.number(), d.section(), d.name(), d.description(), d.pricePaise(), d.veg(),
                    d.available(), d.stock(), action, rowErrors);
        }).toList();
    }

    /**
     * Validates the file again and, only if it has no errors, saves all of it in this one transaction.
     *
     * @throws ApiException {@code MENU_IMPORT_INVALID} (400) with every error in {@code details.errors};
     *                      {@code MENU_CHANGED} (409) if a concurrent edit made a save fail. Nothing is saved.
     */
    @Transactional
    public Summary importMenu(RestaurantId restaurantId, byte[] csv, int maxRows) {
        restaurants.requireExists(restaurantId);
        // Taken first: locks the restaurant's row, so other imports and menu edits of this restaurant wait
        // until this transaction ends, and the menu validated below is the menu written to.
        menuVersions.increment(restaurantId);
        List<ImportError> errors = new ArrayList<>();
        Parsed parsed = parse(csv, maxRows, errors);
        Plan plan = plan(restaurantId, parsed, errors);
        if (!errors.isEmpty()) {
            throw invalid(errors);
        }
        try {
            execute(restaurantId, plan);
        } catch (DataIntegrityViolationException e) {
            throw new ApiException(HttpStatus.CONFLICT, "MENU_CHANGED",
                    "The menu changed while importing, so nothing was imported; preview the file again");
        }
        return plan.summary();
    }

    static ApiException invalid(List<ImportError> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, "MENU_IMPORT_INVALID",
                "The file has " + errors.size() + (errors.size() == 1 ? " error" : " errors")
                        + "; nothing was imported",
                Map.of("errors", List.copyOf(errors)));
    }

    // ---- parsing and row validation (no database) ----

    private static Parsed parse(byte[] bytes, int maxRows, List<ImportError> errors) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException e) {
            errors.add(new ImportError(0, null, NOT_UTF8,
                    "The file is not UTF-8 text; in your spreadsheet, save it as \"CSV UTF-8\""));
            return new Parsed(List.of(), false, List.of());
        }
        if (text.replace("\uFEFF", "").isBlank()) {
            errors.add(new ImportError(0, null, FILE_EMPTY, "The file is empty"));
            return new Parsed(List.of(), false, List.of());
        }
        CsvParser.Result result;
        try {
            result = CsvParser.parse(text, maxRows + 1);
        } catch (CsvParser.MalformedCsvException e) {
            errors.add(new ImportError(e.record(), null, MALFORMED_CSV, e.getMessage()));
            return new Parsed(List.of(), false, List.of());
        }
        if (result.truncated()) {
            errors.add(new ImportError(0, null, TOO_MANY_ROWS,
                    "At most " + maxRows + " rows after the header; split the file"));
            return new Parsed(List.of(), false, List.of());
        }

        Map<String, Integer> columns = header(result.records().getFirst(), errors);
        if (columns == null) {
            return new Parsed(List.of(), false, List.of());
        }
        List<CsvParser.Record> data = result.records().subList(1, result.records().size()).stream()
                .filter(r -> !r.blank()).toList();
        if (data.isEmpty()) {
            errors.add(new ImportError(0, null, NO_DISHES, "The file has a header but no dishes"));
            return new Parsed(List.of(), columns.containsKey(STOCK), List.of());
        }

        List<Row> rows = new ArrayList<>();
        List<Draft> drafts = new ArrayList<>();
        Map<String, Integer> firstRowOfName = new HashMap<>();
        for (CsvParser.Record record : data) {
            if (record.fields().size() != columns.size()) {
                errors.add(new ImportError(record.number(), null, WRONG_FIELD_COUNT, "Expected " + columns.size()
                        + " fields, found " + record.fields().size() + "; quote any field that contains a comma"));
                drafts.add(new Draft(record.number(), null, null, null, null, null, null, null));
                continue;
            }
            int before = errors.size();
            RowReader in = new RowReader(record, columns, errors);
            String section = in.name(SECTION);
            String name = in.name(NAME);
            String description = in.description();
            Long price = in.price();
            Boolean veg = in.yesNo(VEG);
            Boolean available = in.yesNo(AVAILABLE);
            Integer stock = columns.containsKey(STOCK) ? in.stock() : null;
            if (name != null) {
                Integer first = firstRowOfName.putIfAbsent(name.toLowerCase(Locale.ROOT), record.number());
                if (first != null) {
                    errors.add(new ImportError(record.number(), NAME, DUPLICATE_DISH, "\"" + name
                            + "\" is also on row " + first + "; each dish may appear once (names are unique "
                            + "across the menu)"));
                }
            }
            drafts.add(new Draft(record.number(), section, name, description, price, veg, available, stock));
            if (errors.size() == before) {
                rows.add(new Row(record.number(), section, name, description, price, veg, available, stock));
            }
        }
        return new Parsed(rows, columns.containsKey(STOCK), drafts);
    }

    /** @return column name to index, or null (with errors added) if the header is not usable */
    private static Map<String, Integer> header(CsvParser.Record header, List<ImportError> errors) {
        Map<String, Integer> columns = new LinkedHashMap<>();
        int before = errors.size();
        for (int i = 0; i < header.fields().size(); i++) {
            String column = header.fields().get(i).strip().toLowerCase(Locale.ROOT);
            if (!ALL_COLUMNS.contains(column)) {
                errors.add(new ImportError(1, column.isEmpty() ? null : column, UNKNOWN_COLUMN,
                        "Unknown column \"" + header.fields().get(i).strip() + "\"; the columns are " + String.join(
                                ", ", REQUIRED_COLUMNS) + " and optionally stock"));
            } else if (columns.putIfAbsent(column, i) != null) {
                errors.add(new ImportError(1, column, DUPLICATE_COLUMN, "Column \"" + column + "\" appears twice"));
            }
        }
        for (String required : REQUIRED_COLUMNS) {
            if (!columns.containsKey(required)) {
                errors.add(new ImportError(1, required, MISSING_COLUMN, "The header has no \"" + required
                        + "\" column"));
            }
        }
        return errors.size() == before ? columns : null;
    }

    /** Reads and checks one row's fields, adding an error per bad field. */
    private record RowReader(CsvParser.Record record, Map<String, Integer> columns, List<ImportError> errors) {

        private String raw(String column) {
            return record.fields().get(columns.get(column)).strip();
        }

        private void error(String column, String code, String message) {
            errors.add(new ImportError(record.number(), column, code, message));
        }

        /** A section or dish name: required, one line, at most MAX_NAME characters. */
        String name(String column) {
            String value = raw(column);
            if (value.isEmpty()) {
                error(column, REQUIRED, "The " + column + " is missing");
                return null;
            }
            if (CONTROL.matcher(value).find()) {
                error(column, INVALID_TEXT, "The " + column + " must be on one line, without control characters");
                return null;
            }
            if (value.length() > MenuLimits.MAX_NAME) {
                error(column, TOO_LONG, "The " + column + " has " + value.length() + " characters; the most is "
                        + MenuLimits.MAX_NAME);
                return null;
            }
            return value;
        }

        String description() {
            String value = raw(DESCRIPTION);
            if (value.isEmpty()) {
                return null;
            }
            if (CONTROL_EXCEPT_LINE_BREAKS.matcher(value).find()) {
                error(DESCRIPTION, INVALID_TEXT, "The description has control characters");
                return null;
            }
            if (value.length() > MenuLimits.MAX_DESCRIPTION) {
                error(DESCRIPTION, TOO_LONG, "The description has " + value.length() + " characters; the most is "
                        + MenuLimits.MAX_DESCRIPTION);
                return null;
            }
            return value;
        }

        /** Rupees with at most two decimals, returned in paise. */
        Long price() {
            String value = raw(PRICE);
            if (value.isEmpty()) {
                error(PRICE, REQUIRED, "The price is missing");
                return null;
            }
            if (!RUPEES.matcher(value).matches()) {
                error(PRICE, INVALID_PRICE, "\"" + value + "\" is not a price; write rupees as a plain number with "
                        + "at most two decimals, e.g. 250 or 249.50 (no ₹ sign or commas)");
                return null;
            }
            long paise = new BigDecimal(value).movePointRight(2).longValueExact();
            if (paise < 1 || paise > MenuLimits.MAX_PRICE_PAISE) {
                error(PRICE, PRICE_OUT_OF_RANGE, "The price must be more than ₹0 and at most ₹"
                        + MenuLimits.MAX_PRICE_PAISE / 100);
                return null;
            }
            return paise;
        }

        Boolean yesNo(String column) {
            String value = raw(column).toLowerCase(Locale.ROOT);
            return switch (value) {
                case "yes" -> Boolean.TRUE;
                case "no" -> Boolean.FALSE;
                default -> {
                    error(column, value.isEmpty() ? REQUIRED : INVALID_YES_NO,
                            "The " + column + " column must be yes or no" + (value.isEmpty() ? "" : ", not \""
                                    + raw(column) + "\""));
                    yield null;
                }
            };
        }

        /** Empty: not tracked. Otherwise a whole number of portions. */
        Integer stock() {
            String value = raw(STOCK);
            if (value.isEmpty()) {
                return null;
            }
            if (!WHOLE_NUMBER.matcher(value).matches() || Long.parseLong(value) > MenuLimits.MAX_STOCK) {
                error(STOCK, INVALID_STOCK, "The stock must be a whole number from 0 to " + MenuLimits.MAX_STOCK
                        + ", or empty if it is not tracked");
                return null;
            }
            return Integer.valueOf(value);
        }
    }

    // ---- planning against the menu ----

    private Plan plan(RestaurantId restaurantId, Parsed parsed, List<ImportError> errors) {
        Map<String, MenuCategory> sections = new HashMap<>();
        for (MenuCategory category : categories.findLiveOrdered(restaurantId.value())) {
            sections.put(key(category.name()), category);
        }
        Map<UUID, String> sectionNames = new HashMap<>();
        sections.values().forEach(c -> sectionNames.put(c.id(), c.name()));
        Map<String, MenuItem> dishes = new HashMap<>();
        for (MenuItem item : items.findLiveOrdered(restaurantId.value())) {
            dishes.put(key(item.name()), item);
        }

        List<Step> steps = new ArrayList<>();
        Map<String, String> newSections = new LinkedHashMap<>();
        for (Row row : parsed.rows()) {
            MenuCategory section = sections.get(key(row.section()));
            if (section == null) {
                newSections.putIfAbsent(key(row.section()), row.section());
            }
            MenuItem existing = dishes.get(key(row.name()));
            if (existing != null && (section == null || !existing.categoryId().equals(section.id()))) {
                String where = sectionNames.get(existing.categoryId());
                errors.add(new ImportError(row.number(), NAME, NAME_IN_OTHER_SECTION, "\"" + existing.name()
                        + "\" is already on the menu in section \"" + where + "\"; dish names are unique across the "
                        + "menu, so use that section, or rename the dish"));
                continue;
            }
            steps.add(new Step(row, existing, existing != null && changes(existing, row, parsed.hasStockColumn())));
        }
        return new Plan(steps, List.copyOf(newSections.values()), parsed.hasStockColumn());
    }

    private static boolean changes(MenuItem item, Row row, boolean hasStockColumn) {
        return !item.name().equals(row.name())
                || !Objects.equals(item.description(), row.description())
                || item.pricePaise() != row.pricePaise()
                || !Objects.equals(item.veg(), row.veg())
                || item.available() != row.available()
                || hasStockColumn && !Objects.equals(item.stock(), row.stock());
    }

    private static String key(String name) {
        return name.strip().toLowerCase(Locale.ROOT);
    }

    // ---- saving (inside importMenu's transaction) ----

    private void execute(RestaurantId restaurantId, Plan plan) {
        Instant now = clock.instant();
        Map<String, UUID> sectionIds = new HashMap<>();
        int nextSectionPosition = 0;
        for (MenuCategory category : categories.findLiveOrdered(restaurantId.value())) {
            sectionIds.put(key(category.name()), category.id());
            nextSectionPosition = Math.max(nextSectionPosition, category.position() + 1);
        }
        for (String name : plan.sectionsToCreate()) {
            MenuCategory created = categories.saveAndFlush(new MenuCategory(restaurantId, name,
                    Math.min(nextSectionPosition++, MenuLimits.MAX_POSITION), now));
            sectionIds.put(key(name), created.id());
        }

        Map<UUID, Integer> nextItemPosition = new HashMap<>();
        for (MenuItem item : items.findLiveOrdered(restaurantId.value())) {
            nextItemPosition.merge(item.categoryId(), item.position() + 1, Math::max);
        }
        for (Step step : plan.steps()) {
            Row row = step.row();
            UUID sectionId = sectionIds.get(key(row.section()));
            if (step.existing() == null) {
                int position = Math.min(nextItemPosition.merge(sectionId, 1, Integer::sum) - 1, MenuLimits.MAX_POSITION);
                MenuItem created = new MenuItem(restaurantId, sectionId,
                        new MenuItem.Details(row.name(), row.description(), row.pricePaise(), position),
                        row.available(), plan.hasStockColumn() ? row.stock() : null, now);
                created.setVeg(row.veg(), now);
                items.saveAndFlush(created);
            } else if (step.changes()) {
                update(restaurantId, step.existing().id(), row, plan.hasStockColumn(), now);
            }
        }
    }

    private void update(RestaurantId restaurantId, UUID itemId, Row row, boolean hasStockColumn, Instant now) {
        MenuItem item = items.findLiveForUpdate(itemId, restaurantId.value())
                .orElseThrow(() -> new DataIntegrityViolationException("item removed during import"));
        boolean before = item.orderable();
        boolean availableBefore = item.available();
        item.apply(item.categoryId(),
                new MenuItem.Details(row.name(), row.description(), row.pricePaise(), item.position()), now);
        item.setVeg(row.veg(), now);
        item.setAvailable(row.available(), now);
        items.saveAndFlush(item);
        Integer stock = item.stock();
        if (hasStockColumn) {
            // stock is written with SQL only (the entity maps it read-only), as StockLevels does
            jdbc.update("update catalog.menu_items set stock = ?, updated_at = ? where id = ? and restaurant_id = ?",
                    row.stock(), Timestamp.from(now), itemId, restaurantId.value());
            stock = row.stock();
        }
        boolean after = MenuItem.orderable(row.available(), false, stock);
        if (before != after) {
            ItemAvailabilityChanged.Reason reason = availableBefore != row.available()
                    ? ItemAvailabilityChanged.Reason.MANUAL
                    : after ? ItemAvailabilityChanged.Reason.RESTOCKED : ItemAvailabilityChanged.Reason.SOLD_OUT;
            availability.record(restaurantId, itemId, row.name(), before, after, reason);
        }
    }
}
