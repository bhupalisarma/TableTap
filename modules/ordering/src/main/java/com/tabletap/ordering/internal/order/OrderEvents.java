package com.tabletap.ordering.internal.order;

import java.time.Clock;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.common.events.ordering.OrderStatus;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.common.persistence.outbox.ModuleOutbox;
import com.tabletap.ordering.internal.session.TableSession;

/** Writes ordering's events to its outbox, in the transaction of the change. */
@Component
class OrderEvents {

    private final ModuleOutbox outbox;
    private final Clock clock;

    OrderEvents(@Qualifier("orderingOutbox") ModuleOutbox orderingOutbox, Clock clock) {
        this.outbox = orderingOutbox;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void placed(Order order, TableSession session) {
        outbox.append(EventEnvelope.of(order.restaurantId(), new OrderPlaced(order.id(), order.number(), session.id(), session.tableId(),
                session.tableLabel(), order.items().stream()
                        .map(i -> new OrderPlaced.Line(i.itemId(), i.name(), i.quantity(), i.unitPricePaise(), i.note()))
                        .toList(), order.totalPaise()), clock));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    void statusChanged(Order order, TableSession session, OrderStatus from, String actorRole, String reason) {
        outbox.append(EventEnvelope.of(order.restaurantId(), new OrderStatusChanged(order.id(), order.number(), session.id(),
                session.tableId(), session.tableLabel(), from, order.status(), actorRole, reason), clock));
    }
}
