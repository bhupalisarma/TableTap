package com.tabletap.ordering.internal;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;

import com.tabletap.common.error.ApiException;
import com.tabletap.common.events.ordering.OrderStatus;

/** Error codes of the ordering endpoints. Messages are shown to clients. */
public final class OrderingErrors {

    private OrderingErrors() {
    }

    public static ApiException tableAccessRevoked() {
        return new ApiException(HttpStatus.FORBIDDEN, "TABLE_ACCESS_REVOKED",
                "This table's QR code has changed or the table was removed; scan the code on the table again");
    }

    public static ApiException notJoined() {
        return new ApiException(HttpStatus.CONFLICT, "SESSION_NOT_JOINED", "Join the table's session first");
    }

    public static ApiException sessionClosed() {
        return new ApiException(HttpStatus.CONFLICT, "TABLE_SESSION_CLOSED",
                "This table session has closed; scan the code on the table and sign in again");
    }

    public static ApiException sessionNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "TABLE_SESSION_NOT_FOUND", "Table session not found");
    }

    public static ApiException sessionHasOrders() {
        return new ApiException(HttpStatus.CONFLICT, "SESSION_HAS_ORDERS",
                "The session has orders; it closes when its bill is paid");
    }

    public static ApiException nothingToBill() {
        return new ApiException(HttpStatus.CONFLICT, "NOTHING_TO_BILL", "There is nothing to pay for at this table yet");
    }

    public static ApiException ordersInProgress(long count) {
        return new ApiException(HttpStatus.CONFLICT, "ORDERS_IN_PROGRESS",
                count + " order(s) at this table are not served yet; serve, reject or cancel them before payment");
    }

    public static ApiException ordersReady(long count) {
        return new ApiException(HttpStatus.CONFLICT, "ORDERS_IN_PROGRESS", count + " order(s) at this table are "
                + "ready but not marked served; serve them, or mark the bill paid with serveReadyOrders");
    }

    /** @param current the split as it is now, returned to the client as the error's details */
    public static ApiException splitChanged(Object current) {
        return new ApiException(HttpStatus.CONFLICT, "SPLIT_CHANGED",
                "Someone else changed the split; review the current split and try again", current);
    }

    public static ApiException invalidSplit(String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INVALID_SPLIT", message);
    }

    public static ApiException waiterCallNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "WAITER_CALL_NOT_FOUND", "Waiter call not found");
    }

    public static ApiException waiterCallNotOpen() {
        return new ApiException(HttpStatus.CONFLICT, "WAITER_CALL_NOT_OPEN", "This call was already answered");
    }

    public static ApiException orderNotFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "ORDER_NOT_FOUND", "Order not found");
    }

    public static ApiException invalidTransition(OrderStatus from, OrderStatus to) {
        return new ApiException(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                "An order cannot go from " + from + " to " + to);
    }

    public static ApiException transitionNotAllowed(OrderStatus to) {
        return new ApiException(HttpStatus.FORBIDDEN, "TRANSITION_NOT_ALLOWED",
                "Your role cannot move an order to " + to);
    }

    public static ApiException idempotencyKeyMissing() {
        return new ApiException(HttpStatus.BAD_REQUEST, "IDEMPOTENCY_KEY_REQUIRED",
                "Send an Idempotency-Key header (8 to 100 letters, digits, '-' or '_')");
    }

    public static ApiException idempotencyKeyReused() {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "IDEMPOTENCY_KEY_REUSED",
                "This Idempotency-Key was already used for a different order");
    }

    public static ApiException orderInProgress() {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_IN_PROGRESS",
                "An order with this Idempotency-Key is still being placed; retry shortly");
    }

    /** @param itemIds the items that cannot be ordered, returned as {@code details.itemIds} */
    public static ApiException itemsUnavailable(List<UUID> itemIds) {
        return new ApiException(HttpStatus.CONFLICT, "ITEMS_UNAVAILABLE",
                "Some items are no longer available; refresh the menu", itemDetails(itemIds));
    }

    /** @param itemIds the items without enough portions left, returned as {@code details.itemIds} */
    public static ApiException insufficientStock(List<UUID> itemIds) {
        return new ApiException(HttpStatus.CONFLICT, "INSUFFICIENT_STOCK",
                "Not enough portions are left of some items; refresh the menu", itemDetails(itemIds));
    }

    /** Only IDs the diner sent in the order: nothing about other restaurants' menus is revealed. */
    private static Map<String, List<UUID>> itemDetails(List<UUID> itemIds) {
        return itemIds.isEmpty() ? null : Map.of("itemIds", List.copyOf(itemIds));
    }

    public static ApiException orderNotPlaced() {
        return new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PLACED",
                "This order could not be placed; try again with a new Idempotency-Key");
    }

    /** Re-creates a stored rejection, so a retried request gets the same answer, item IDs included. */
    public static ApiException byCode(String code, List<UUID> itemIds) {
        return switch (code) {
            case "ITEMS_UNAVAILABLE" -> itemsUnavailable(itemIds);
            case "INSUFFICIENT_STOCK" -> insufficientStock(itemIds);
            case "TABLE_SESSION_CLOSED" -> sessionClosed();
            default -> orderNotPlaced();
        };
    }
}
