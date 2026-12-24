package com.tabletap.catalog.internal.web;

import java.time.Instant;
import java.util.UUID;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.tabletap.catalog.internal.config.CatalogProperties;
import com.tabletap.catalog.internal.menu.MenuCategory;
import com.tabletap.catalog.internal.menu.MenuItem;
import com.tabletap.catalog.internal.menu.MenuLimits;
import com.tabletap.catalog.internal.menu.MenuService;
import com.tabletap.catalog.internal.restaurant.Restaurant;
import com.tabletap.catalog.internal.table.DiningTable;

/** Request and response bodies of the catalog endpoints. */
final class CatalogDtos {

    static final int MAX_NAME = MenuLimits.MAX_NAME;
    static final int MAX_LABEL = 40;
    static final int MAX_DESCRIPTION = MenuLimits.MAX_DESCRIPTION;
    static final int MAX_POSITION = MenuLimits.MAX_POSITION;
    static final long MAX_PRICE_PAISE = MenuLimits.MAX_PRICE_PAISE; // ₹1,00,000
    static final int MAX_STOCK = MenuLimits.MAX_STOCK;

    private CatalogDtos() {
    }

    // ---- restaurant ----

    record RenameRestaurantRequest(@NotBlank @Size(max = MAX_NAME) String name) {
    }

    record RestaurantView(UUID id, String name, Instant createdAt) {

        static RestaurantView of(Restaurant r) {
            return new RestaurantView(r.id(), r.name(), r.createdAt());
        }
    }

    // ---- tables ----

    record TableRequest(@NotBlank @Size(max = MAX_LABEL) String label) {
    }

    /** The QR token and URL are included for owners only. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TableView(UUID id, String label, Instant createdAt, String qrToken, String qrUrl, Instant tokenRotatedAt) {

        static TableView forOwner(DiningTable t, CatalogProperties properties) {
            return new TableView(t.id(), t.label(), t.createdAt(), t.qrToken(), properties.tableUrl(t.qrToken()),
                    t.tokenRotatedAt());
        }

        static TableView forStaff(DiningTable t) {
            return new TableView(t.id(), t.label(), t.createdAt(), null, null, null);
        }
    }

    /** What the landing page of a scanned QR code shows before the diner signs in. */
    record PublicTableView(String restaurantName, String tableLabel) {
    }

    // ---- menu ----

    record CategoryRequest(@NotBlank @Size(max = MAX_NAME) String name,
            @Min(0) @Max(MAX_POSITION) Integer position) {

        int positionOrZero() {
            return position == null ? 0 : position;
        }
    }

    record CategoryView(UUID id, String name, int position) {

        static CategoryView of(MenuCategory c) {
            return new CategoryView(c.id(), c.name(), c.position());
        }
    }

    /**
     * @param available whether diners can order it (default true)
     * @param stock     portions available; omit for an item whose stock is not tracked
     * @param veg       vegetarian; omit if not stated
     */
    record CreateItemRequest(@NotNull UUID categoryId, @NotBlank @Size(max = MAX_NAME) String name,
            @Size(max = MAX_DESCRIPTION) String description,
            @NotNull @Min(1) @Max(MAX_PRICE_PAISE) Long pricePaise,
            @Min(0) @Max(MAX_POSITION) Integer position,
            Boolean available,
            @Min(0) @Max(MAX_STOCK) Integer stock,
            Boolean veg) {

        MenuService.ItemInput input() {
            return new MenuService.ItemInput(categoryId, name, description, pricePaise,
                    position == null ? 0 : position, veg, false);
        }
    }

    /**
     * Availability and stock have their own endpoints, so editing details can never overwrite them.
     *
     * @param veg vegetarian; omit to leave it unchanged
     */
    /**
     * Updating a dish. The type: veg true or false sets it; veg absent or null leaves it as it is (unchanged for
     * existing clients); clearVeg true sets it back to "not stated" (DR-039).
     */
    record UpdateItemRequest(@NotNull UUID categoryId, @NotBlank @Size(max = MAX_NAME) String name,
            @Size(max = MAX_DESCRIPTION) String description,
            @NotNull @Min(1) @Max(MAX_PRICE_PAISE) Long pricePaise,
            @Min(0) @Max(MAX_POSITION) Integer position,
            Boolean veg,
            Boolean clearVeg) {

        MenuService.ItemInput input() {
            return new MenuService.ItemInput(categoryId, name, description, pricePaise,
                    position == null ? 0 : position, veg, Boolean.TRUE.equals(clearVeg));
        }

        /** veg sets the type; clearVeg: true sets it back to "not stated"; both together are refused (DR-039). */
        @AssertTrue(message = "send either veg or clearVeg, not both")
        boolean isVegChoiceValid() {
            return veg == null || !Boolean.TRUE.equals(clearVeg);
        }
    }

    /**
     * The whole dish form in one request (DR-044). The details are as in {@link UpdateItemRequest}; available is
     * the on/off switch; the stock is changed only with updateStock: true, and then null stops tracking it.
     */
    record SaveDishRequest(@NotNull UUID categoryId, @NotBlank @Size(max = MAX_NAME) String name,
            @Size(max = MAX_DESCRIPTION) String description,
            @NotNull @Min(1) @Max(MAX_PRICE_PAISE) Long pricePaise,
            @Min(0) @Max(MAX_POSITION) Integer position,
            Boolean veg,
            Boolean clearVeg,
            @NotNull Boolean available,
            Boolean updateStock,
            @Min(0) @Max(MAX_STOCK) Integer stock) {

        MenuService.ItemInput input() {
            return new MenuService.ItemInput(categoryId, name, description, pricePaise,
                    position == null ? 0 : position, veg, Boolean.TRUE.equals(clearVeg));
        }

        MenuService.StockUpdate stockUpdate() {
            return Boolean.TRUE.equals(updateStock) ? new MenuService.StockUpdate(true, stock) : MenuService.StockUpdate.KEEP;
        }

        @AssertTrue(message = "send either veg or clearVeg, not both")
        boolean isVegChoiceValid() {
            return veg == null || !Boolean.TRUE.equals(clearVeg);
        }

        @AssertTrue(message = "stock is applied only with updateStock: true")
        boolean isStockChoiceValid() {
            return stock == null || Boolean.TRUE.equals(updateStock);
        }
    }

    record AvailabilityRequest(@NotNull Boolean available) {
    }

    record StockRequest(@NotNull @Min(0) @Max(MAX_STOCK) Integer stock) {
    }

    record StockAdjustmentRequest(@NotNull @Min(-MAX_STOCK) @Max(MAX_STOCK) Integer delta) {
    }

    /**
     * @param available the owner's switch
     * @param stock     null when not tracked
     * @param orderable whether diners can order it now (switched on, and in stock if tracked)
     * @param veg       vegetarian; null when not stated
     */
    record ItemView(UUID id, UUID categoryId, String name, String description, long pricePaise, int position,
            boolean available, Integer stock, boolean orderable, Boolean veg, Instant updatedAt) {

        static ItemView of(MenuItem i) {
            return new ItemView(i.id(), i.categoryId(), i.name(), i.description(), i.pricePaise(), i.position(),
                    i.available(), i.stock(), i.orderable(), i.veg(), i.updatedAt());
        }
    }
}
