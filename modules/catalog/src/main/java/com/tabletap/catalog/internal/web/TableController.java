package com.tabletap.catalog.internal.web;

import java.util.UUID;

import jakarta.validation.Valid;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

import com.tabletap.catalog.internal.config.CatalogProperties;
import com.tabletap.catalog.internal.table.DiningTable;
import com.tabletap.catalog.internal.table.QrCodes;
import com.tabletap.catalog.internal.table.TableService;
import com.tabletap.catalog.internal.web.CatalogDtos.TableRequest;
import com.tabletap.catalog.internal.web.CatalogDtos.TableView;
import com.tabletap.common.error.ApiException;
import com.tabletap.common.error.ErrorCodes;
import com.tabletap.common.security.AuthenticatedUser;
import com.tabletap.common.security.CurrentUser;
import com.tabletap.common.security.Role;
import com.tabletap.common.web.PageResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

/** Tables and their QR codes. The restaurant always comes from the caller's token. */
@RestController
@RequestMapping("/api/v1/tables")
@Tag(name = "Tables")
class TableController {

    private final TableService tables;
    private final CatalogProperties properties;
    private final CurrentUser currentUser;

    TableController(TableService tables, CatalogProperties properties, CurrentUser currentUser) {
        this.tables = tables;
        this.properties = properties;
        this.currentUser = currentUser;
    }

    @Operation(summary = "Add a table (gets a fresh QR token)")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('OWNER')")
    TableView create(@Valid @RequestBody TableRequest request) {
        return TableView.forOwner(tables.create(currentUser.requireRestaurantId(), request.label()), properties);
    }

    @Operation(summary = "List tables (QR tokens are shown to owners only)")
    @GetMapping
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER')")
    PageResponse<TableView> list(@PageableDefault(size = 50, sort = "label", direction = Sort.Direction.ASC)
            Pageable pageable) {
        AuthenticatedUser user = currentUser.require();
        return PageResponse.of(tables.list(user.restaurantId(), pageable), t -> view(user, t));
    }

    @Operation(summary = "One table")
    @GetMapping("/{tableId}")
    @PreAuthorize("hasAnyRole('OWNER', 'KITCHEN', 'WAITER')")
    TableView get(@PathVariable UUID tableId) {
        AuthenticatedUser user = currentUser.require();
        return view(user, tables.get(user.restaurantId(), tableId));
    }

    @Operation(summary = "Change a table's label")
    @PutMapping("/{tableId}")
    @PreAuthorize("hasRole('OWNER')")
    TableView relabel(@PathVariable UUID tableId, @Valid @RequestBody TableRequest request) {
        return TableView.forOwner(tables.relabel(currentUser.requireRestaurantId(), tableId, request.label()), properties);
    }

    @Operation(summary = "Issue a new QR token; QR codes printed with the old one stop working")
    @PostMapping("/{tableId}/rotate-token")
    @PreAuthorize("hasRole('OWNER')")
    TableView rotateToken(@PathVariable UUID tableId) {
        return TableView.forOwner(tables.rotateToken(currentUser.requireRestaurantId(), tableId), properties);
    }

    @Operation(summary = "Remove a table; its QR code stops working")
    @DeleteMapping("/{tableId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('OWNER')")
    void remove(@PathVariable UUID tableId) {
        tables.remove(currentUser.requireRestaurantId(), tableId);
    }

    @Operation(summary = "The table's QR code as a PNG, ready to print")
    @GetMapping(value = "/{tableId}/qr.png", produces = MediaType.IMAGE_PNG_VALUE)
    @PreAuthorize("hasRole('OWNER')")
    ResponseEntity<byte[]> qrCode(@PathVariable UUID tableId, @RequestParam(defaultValue = "512") int size) {
        if (size < QrCodes.MIN_SIZE || size > QrCodes.MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.VALIDATION_FAILED,
                    "size must be between " + QrCodes.MIN_SIZE + " and " + QrCodes.MAX_SIZE);
        }
        DiningTable table = tables.get(currentUser.requireRestaurantId(), tableId);
        return ResponseEntity.ok()
                .contentType(MediaType.IMAGE_PNG)
                .cacheControl(CacheControl.noStore()) // the token changes on rotation
                .body(QrCodes.png(properties.tableUrl(table.qrToken()), size));
    }

    private TableView view(AuthenticatedUser user, DiningTable table) {
        return user.role() == Role.OWNER ? TableView.forOwner(table, properties) : TableView.forStaff(table);
    }
}
