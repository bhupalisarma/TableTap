package com.tabletap.catalog.internal;

import org.springframework.http.HttpStatus;

import com.tabletap.common.error.ApiException;

/** Error codes of the catalog endpoints. Messages are shown to clients. */
public final class CatalogErrors {

    private CatalogErrors() {
    }

    /** Sign-up committed but the catalog has not yet processed RestaurantRegistered (normally milliseconds). */
    public static ApiException restaurantNotReady() {
        return new ApiException(HttpStatus.CONFLICT, "RESTAURANT_NOT_READY",
                "The restaurant is still being set up; try again in a moment");
    }

    public static ApiException tableNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TABLE_NOT_FOUND", "Table not found");
    }

    public static ApiException tableHasOpenSession() {
        return new ApiException(HttpStatus.CONFLICT, "TABLE_HAS_OPEN_SESSION",
                "This table has an open session; settle its bill (or close the session) before removing the table");
    }

    public static ApiException tableLabelTaken() {
        return new ApiException(HttpStatus.CONFLICT, "TABLE_LABEL_TAKEN", "Another table already has this label");
    }

    public static ApiException categoryNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "CATEGORY_NOT_FOUND", "Menu category not found");
    }

    public static ApiException categoryNameTaken() {
        return new ApiException(HttpStatus.CONFLICT, "CATEGORY_NAME_TAKEN", "Another category already has this name");
    }

    public static ApiException categoryNotEmpty() {
        return new ApiException(HttpStatus.CONFLICT, "CATEGORY_NOT_EMPTY",
                "Move or remove the category's items before removing it");
    }

    public static ApiException itemNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ITEM_NOT_FOUND", "Menu item not found");
    }

    public static ApiException itemNameTaken() {
        return new ApiException(HttpStatus.CONFLICT, "ITEM_NAME_TAKEN", "Another menu item already has this name");
    }

    public static ApiException stockNotTracked() {
        return new ApiException(HttpStatus.CONFLICT, "STOCK_NOT_TRACKED",
                "This item's stock is not tracked; set a stock level first");
    }

    public static ApiException stockWouldGoNegative() {
        return new ApiException(HttpStatus.CONFLICT, "STOCK_WOULD_GO_NEGATIVE",
                "That would take the stock below zero");
    }
}
