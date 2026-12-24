package com.tabletap.catalog.internal.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.tabletap.catalog.internal.menu.MenuQueries;
import com.tabletap.catalog.internal.menu.MenuService;
import com.tabletap.catalog.internal.menu.MenuView;
import com.tabletap.catalog.internal.menu.StockLevels;
import com.tabletap.catalog.internal.web.CatalogDtos.AvailabilityRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.CategoryRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.CategoryView;
import com.tabletap.catalog.internal.web.CatalogDtos.CreateItemRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.ItemView;
import com.tabletap.catalog.internal.web.CatalogDtos.StockAdjustmentRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.SaveDishRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.StockRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.UpdateItemRequest;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.common.web.PageResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** The menu: read by everyone at the restaurant (cached), edited by the owner. */
@RestController
@RequestMapping("/api/v1/menu")
@Tag(name = "Menu")
class MenuController {

    private final MenuQueries queries;
    private final MenuService menu;
    private final StockLevels stock;
    private final CurrentUser currentUser;

    MenuController(MenuQueries queries, MenuService menu, StockLevels stock, CurrentUser currentUser) {
        this.queries = queries;
        this.menu = menu;
        this.stock = stock;
        this.currentUser = currentUser;
    }

    @Operation(summary = "The menu as diners see it: sections in order, each item marked orderable or not")
    @GetMapping
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER', 'DINER')")
    MenuView menu() {
        return queries.menu(restaurant());
    }

    // ---- categories ----

    @Operation(summary = "Add a menu section")
    @PostMapping("/categories")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    CategoryView createCategory(@Valid @RequestBody CategoryRequest request) {
        return CategoryView.of(menu.createCategory(restaurant(), request.name(), request.positionOrZero()));
    }

    @Operation(summary = "List menu sections")
    @GetMapping("/categories")
    @PreAuthorize("hasRole('OWNER')")
    PageResponse<CategoryView> categories(@PageableDefault(size = 50, sort = "position", direction = Sort.Direction.ASC)
            Pageable pageable) {
        return PageResponse.of(menu.listCategories(restaurant(), pageable), CategoryView::of);
    }

    @Operation(summary = "Rename or move a menu section")
    @PutMapping("/categories/{categoryId}")
    @PreAuthorize("hasRole('OWNER')")
    CategoryView updateCategory(@PathVariable UUID categoryId, @Valid @RequestBody CategoryRequest request) {
        return CategoryView.of(menu.updateCategory(restaurant(), categoryId, request.name(), request.positionOrZero()));
    }

    @Operation(summary = "Remove an empty menu section")
    @DeleteMapping("/categories/{categoryId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OWNER')")
    void removeCategory(@PathVariable UUID categoryId) {
        menu.removeCategory(restaurant(), categoryId);
    }

    // ---- items ----

    @Operation(summary = "Add a menu item (price in paise; stock optional)")
    @PostMapping("/items")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    ItemView createItem(@Valid @RequestBody CreateItemRequest request) {
        return ItemView.of(menu.createItem(restaurant(), request.input(),
                request.available() == null || request.available(), request.stock()));
    }

    @Operation(summary = "List menu items with their stock, optionally for one section")
    @GetMapping("/items")
    @PreAuthorize("hasRole('OWNER')")
    PageResponse<ItemView> items(@RequestParam(required = false) UUID categoryId,
            @PageableDefault(size = 50, sort = "name", direction = Sort.Direction.ASC) Pageable pageable) {
        return PageResponse.of(menu.listItems(restaurant(), categoryId, pageable), ItemView::of);
    }

    @Operation(summary = "One menu item with its stock")
    @GetMapping("/items/{itemId}")
    @PreAuthorize("hasRole('OWNER')")
    ItemView item(@PathVariable UUID itemId) {
        return ItemView.of(menu.getItem(restaurant(), itemId));
    }

    @Operation(summary = "Edit an item's details (not its availability or stock)")
    @PutMapping("/items/{itemId}")
    @PreAuthorize("hasRole('OWNER')")
    ItemView updateItem(@PathVariable UUID itemId, @Valid @RequestBody UpdateItemRequest request) {
        return ItemView.of(menu.updateItem(restaurant(), itemId, request.input()));
    }

    @Operation(summary = "Save a dish: details, availability and stock together, in one transaction (all or nothing)")
    @PutMapping("/items/{itemId}/full")
    @PreAuthorize("hasRole('OWNER')")
    ItemView saveDish(@PathVariable UUID itemId, @Valid @RequestBody SaveDishRequest request) {
        return ItemView.of(menu.saveDish(restaurant(), itemId, request.input(), request.available(),
                request.stockUpdate()));
    }

    /** The kitchen may do this too (sold out / back on); it is the only menu change the kitchen can make. */
    @Operation(summary = "Switch an item on or off for ordering (owner or kitchen)")
    @PutMapping("/items/{itemId}/availability")
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN')")
    ItemView setAvailability(@PathVariable UUID itemId, @Valid @RequestBody AvailabilityRequest request) {
        return ItemView.of(menu.setAvailable(restaurant(), itemId, request.available()));
    }

    @Operation(summary = "Set the number of portions left (starts tracking stock)")
    @PutMapping("/items/{itemId}/stock")
    @PreAuthorize("hasRole('OWNER')")
    ItemView setStock(@PathVariable UUID itemId, @Valid @RequestBody StockRequest request) {
        return ItemView.of(stock.setStock(restaurant(), itemId, request.stock()));
    }

    @Operation(summary = "Add or remove portions relative to the current level (safe while orders come in)")
    @PostMapping("/items/{itemId}/stock/adjust")
    @PreAuthorize("hasRole('OWNER')")
    ItemView adjustStock(@PathVariable UUID itemId, @Valid @RequestBody StockAdjustmentRequest request) {
        return ItemView.of(stock.adjustStock(restaurant(), itemId, request.delta()));
    }

    @Operation(summary = "Stop tracking an item's stock (unlimited)")
    @DeleteMapping("/items/{itemId}/stock")
    @PreAuthorize("hasRole('OWNER')")
    ItemView stopTrackingStock(@PathVariable UUID itemId) {
        return ItemView.of(stock.setStock(restaurant(), itemId, null));
    }

    @Operation(summary = "Remove an item from the menu")
    @DeleteMapping("/items/{itemId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OWNER')")
    void removeItem(@PathVariable UUID itemId) {
        menu.removeItem(restaurant(), itemId);
    }

    private RestaurantId restaurant() {
        return currentUser.requireRestaurantId();
    }
}
