package com.tabletap.common.events;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.events.catalog.RestaurantNamed;
import com.tabletap.common.events.catalog.TableTokenRotated;
import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.events.identity.StaffInvited;
import com.tabletap.common.events.ordering.BillPaid;
import com.tabletap.common.events.ordering.BillRequested;
import com.tabletap.common.events.ordering.BillSplitChanged;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.common.events.ordering.TableSessionClosed;
import com.tabletap.common.events.ordering.TableSessionOpened;
import com.tabletap.common.events.ordering.WaiterCallAcknowledged;
import com.tabletap.common.events.ordering.WaiterCalled;

/**
 * Every event consumer in the system: its stable name and the event it consumes. In microservices mode every
 * service declares the queue and binding of every consumer listed here at startup, not only its own, so an
 * event published before the consuming service has ever started still has a queue to wait in (DR-036).
 *
 * <p>Wiring, not business logic. A service refuses to start if one of its {@link EventHandler}s is missing from
 * this list, and a test checks that the combined application's handlers and this list are exactly the same.
 * Add a line here with each new consumer.
 */
public final class EventSubscriptions {

    /** One consumer: its queue is {@code tabletap.<consumerName>}, bound to the event's routing key. */
    public record Subscription(String consumerName, Class<? extends DomainEvent> eventClass) {

        public static Subscription of(EventHandler<?> handler) {
            return new Subscription(handler.consumerName(), handler.eventClass());
        }
    }

    public static final List<Subscription> ALL = List.of(
            // catalog
            new Subscription("catalog.restaurant-registered", RestaurantRegistered.class),
            new Subscription("catalog.release-stock", OrderStatusChanged.class),
            new Subscription("catalog.table-session-opened", TableSessionOpened.class),
            new Subscription("catalog.table-session-closed", TableSessionClosed.class),
            // identity
            new Subscription("identity.restaurant-named", RestaurantNamed.class),
            // notification
            new Subscription("notification.otp-email", OtpRequested.class),
            new Subscription("notification.invitation-email", StaffInvited.class),
            // ordering
            new Subscription("ordering.table-token-rotated", TableTokenRotated.class),
            // realtime
            new Subscription("realtime.table-token-rotated", TableTokenRotated.class),
            new Subscription("realtime.order-placed", OrderPlaced.class),
            new Subscription("realtime.order-status-changed", OrderStatusChanged.class),
            new Subscription("realtime.waiter-called", WaiterCalled.class),
            new Subscription("realtime.waiter-call-acknowledged", WaiterCallAcknowledged.class),
            new Subscription("realtime.bill-requested", BillRequested.class),
            new Subscription("realtime.bill-paid", BillPaid.class),
            new Subscription("realtime.bill-split-changed", BillSplitChanged.class),
            new Subscription("realtime.item-availability", ItemAvailabilityChanged.class));

    private EventSubscriptions() {
    }

    /**
     * Fails if a handler is not listed (by name and event): its queue would otherwise exist only once its own
     * service had started, and events published before that would be lost.
     */
    public static void requireListed(Collection<? extends EventHandler<?>> handlers) {
        Set<Subscription> listed = new HashSet<>(ALL);
        List<String> missing = handlers.stream().map(Subscription::of).filter(s -> !listed.contains(s))
                .map(s -> s.consumerName() + " (" + s.eventClass().getSimpleName() + ")").toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Event consumers missing from EventSubscriptions.ALL: " + missing
                    + ". Add them there, so every service declares their queues");
        }
    }

    /** The event types at least one consumer subscribes to. */
    public static Set<Class<? extends DomainEvent>> consumedEvents() {
        return ALL.stream().map(Subscription::eventClass).collect(Collectors.toUnmodifiableSet());
    }
}
