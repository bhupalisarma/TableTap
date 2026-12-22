package com.tabletap.catalog.internal.menu;

import java.time.Clock;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.common.tenant.RestaurantId;

/** Records that an item became orderable or not: an outbox event, in the transaction that caused it. */
@Component
class AvailabilityChanges {

    private final ModuleOutbox outbox;
    private final Clock clock;

    AvailabilityChanges(@Qualifier("catalogOutbox") ModuleOutbox catalogOutbox, Clock clock) {
        this.outbox = catalogOutbox;
        this.clock = clock;
    }

    /** Publishes only if orderability actually changed. */
    @Transactional(propagation = Propagation.MANDATORY)
    void record(RestaurantId restaurantId, UUID itemId, String itemName, boolean before, boolean after,
            ItemAvailabilityChanged.Reason reason) {
        if (before != after) {
            outbox.append(EventEnvelope.of(restaurantId, new ItemAvailabilityChanged(itemId, itemName, after, reason),
                    clock));
        }
    }
}
