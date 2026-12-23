package com.tabletap.catalog.internal.menu;

/** Field limits for menus, shared by the API's validation and the CSV import. */
public final class MenuLimits {

    public static final int MAX_NAME = 80;
    public static final int MAX_DESCRIPTION = 500;
    public static final int MAX_POSITION = 10_000;
    public static final long MAX_PRICE_PAISE = 10_000_000; // ₹1,00,000
    public static final int MAX_STOCK = 100_000;

    private MenuLimits() {
    }
}
