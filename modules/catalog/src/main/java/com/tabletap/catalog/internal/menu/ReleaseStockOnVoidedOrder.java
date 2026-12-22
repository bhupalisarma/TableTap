package com.tabletap.catalog.internal.menu;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.tabletap.catalog.CatalogModule;
import com.tabletap.catalog.api.StockReservations;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.tenant.RestaurantId;

/**
 * Puts a rejected or cancelled order's stock back. The order ID is the reservation ID. Release is
 * idempotent on its own; the processed-events record also skips redelivered events cheaply.
 */
@Component
class ReleaseStockOnVoidedOrder implements EventHandler<OrderStatusChanged> {

    private static final Logger log = LoggerFactory.getLogger(ReleaseStockOnVoidedOrder.class);

    private final StockReservations reservations;
    private final ProcessedEvents processed;

    ReleaseStockOnVoidedOrder(StockReservations reservations, ProcessedEvents processed) {
        this.reservations = reservations;
        this.processed = processed;
    }

    @Override
    public Class<OrderStatusChanged> eventClass() {
        return OrderStatusChanged.class;
    }

    @Override
    public String consumerName() {
        return "catalog.release-stock";
    }

    @Override
    public void handle(EventEnvelope<OrderStatusChanged> event) {
        if (!event.payload().to().isVoid()) {
            return;
        }
        RestaurantId restaurant = RestaurantId.of(event.restaurantId());
        processed.runOnce(CatalogModule.SCHEMA_REF, consumerName(), event.eventId(), () -> {
            boolean released = reservations.release(restaurant, event.payload().orderId());
            log.info("Order {} {}: stock {}", event.payload().orderId(), event.payload().to(),
                    released ? "released" : "already released");
        });
    }
}
