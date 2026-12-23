package com.tabletap.realtime.internal;

import java.util.List;
import java.util.function.Function;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.events.ordering.BillPaid;
import com.tabletap.common.events.ordering.BillRequested;
import com.tabletap.common.events.ordering.BillSplitChanged;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.common.events.ordering.WaiterCallAcknowledged;
import com.tabletap.common.events.ordering.WaiterCalled;
import com.tabletap.common.persistence.ProcessedEvents;
import com.tabletap.common.realtime.RealtimeBroadcaster;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.realtime.RealtimeModule;

/**
 * Which screens hear about what:
 * <ul>
 * <li>orders placed or changed: kitchen, waiters and the order's table</li>
 * <li>waiter called or acknowledged: waiters and the table</li>
 * <li>bill requested or paid: waiters and the table</li>
 * <li>bill split changed: the table (its diners, and the waiters and owner listening to it)</li>
 * <li>an item's availability: everyone at the restaurant (menu topic)</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class RealtimeEventHandlers {

    @Bean
    EventHandler<OrderPlaced> pushOrderPlaced(Pusher pusher) {
        return pusher.handler(OrderPlaced.class, "realtime.order-placed", "ORDER_PLACED",
                e -> List.of(RealtimeTopic.kitchen(tenant(e)), RealtimeTopic.waiters(tenant(e)),
                        RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<OrderStatusChanged> pushOrderStatusChanged(Pusher pusher) {
        return pusher.handler(OrderStatusChanged.class, "realtime.order-status-changed", "ORDER_STATUS_CHANGED",
                e -> List.of(RealtimeTopic.kitchen(tenant(e)), RealtimeTopic.waiters(tenant(e)),
                        RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<WaiterCalled> pushWaiterCalled(Pusher pusher) {
        return pusher.handler(WaiterCalled.class, "realtime.waiter-called", "WAITER_CALLED",
                e -> List.of(RealtimeTopic.waiters(tenant(e)), RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<WaiterCallAcknowledged> pushWaiterCallAcknowledged(Pusher pusher) {
        return pusher.handler(WaiterCallAcknowledged.class, "realtime.waiter-call-acknowledged",
                "WAITER_CALL_ACKNOWLEDGED",
                e -> List.of(RealtimeTopic.waiters(tenant(e)), RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<BillRequested> pushBillRequested(Pusher pusher) {
        return pusher.handler(BillRequested.class, "realtime.bill-requested", "BILL_REQUESTED",
                e -> List.of(RealtimeTopic.waiters(tenant(e)), RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<BillPaid> pushBillPaid(Pusher pusher) {
        return pusher.handler(BillPaid.class, "realtime.bill-paid", "BILL_PAID",
                e -> List.of(RealtimeTopic.waiters(tenant(e)), RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<BillSplitChanged> pushBillSplitChanged(Pusher pusher) {
        return pusher.handler(BillSplitChanged.class, "realtime.bill-split-changed", "BILL_SPLIT_CHANGED",
                e -> List.of(RealtimeTopic.table(tenant(e), e.payload().tableId())));
    }

    @Bean
    EventHandler<ItemAvailabilityChanged> pushItemAvailability(Pusher pusher) {
        return pusher.handler(ItemAvailabilityChanged.class, "realtime.item-availability", "ITEM_AVAILABILITY_CHANGED",
                e -> List.of(RealtimeTopic.menu(tenant(e))));
    }

    @Bean
    Pusher pusher(RealtimeBroadcaster broadcaster, ProcessedEvents processed) {
        return new Pusher(broadcaster, processed);
    }

    static RestaurantId tenant(EventEnvelope<?> event) {
        return RestaurantId.of(event.restaurantId());
    }

    /** Builds handlers that push an event to its topics once per event ID. */
    record Pusher(RealtimeBroadcaster broadcaster, ProcessedEvents processed) {

        <T extends DomainEvent> EventHandler<T> handler(Class<T> type, String consumer, String messageType,
                Function<EventEnvelope<T>, List<RealtimeTopic>> topics) {
            return new EventHandler<>() {
                @Override
                public Class<T> eventClass() {
                    return type;
                }

                @Override
                public String consumerName() {
                    return consumer;
                }

                @Override
                public void handle(EventEnvelope<T> event) {
                    processed.runOnce(RealtimeModule.SCHEMA_REF, consumer, event.eventId(), () -> {
                        Push push = new Push(messageType, event.eventId(), event.occurredAt(), event.payload());
                        for (RealtimeTopic topic : topics.apply(event)) {
                            broadcaster.broadcast(new RealtimeMessage(topic, messageType, push));
                        }
                    });
                }
            };
        }
    }
}
