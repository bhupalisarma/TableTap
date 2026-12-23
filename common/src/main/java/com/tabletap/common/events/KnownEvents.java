package com.tabletap.common.events;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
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
 * Every event type in the system, so a stored or received envelope can be turned back into its Java
 * type from the {@code type} and {@code version} on the wire. Add each new event here.
 */
public final class KnownEvents {

    public static final List<Class<? extends DomainEvent>> ALL = List.of(
            RestaurantRegistered.class,
            StaffInvited.class,
            OtpRequested.class,
            ItemAvailabilityChanged.class,
            RestaurantNamed.class,
            TableTokenRotated.class,
            OrderPlaced.class,
            OrderStatusChanged.class,
            WaiterCalled.class,
            WaiterCallAcknowledged.class,
            BillRequested.class,
            BillPaid.class,
            TableSessionOpened.class,
            TableSessionClosed.class,
            BillSplitChanged.class);

    private static final Map<String, Class<? extends DomainEvent>> BY_KEY = ALL.stream()
            .collect(Collectors.toUnmodifiableMap(KnownEvents::key, Function.identity()));

    private KnownEvents() {
    }

    public static Optional<Class<? extends DomainEvent>> find(String type, int version) {
        return Optional.ofNullable(BY_KEY.get(type + "/v" + version));
    }

    private static String key(Class<? extends DomainEvent> type) {
        EventType meta = EventEnvelope.typeOf(type);
        return meta.name() + "/v" + meta.version();
    }
}
