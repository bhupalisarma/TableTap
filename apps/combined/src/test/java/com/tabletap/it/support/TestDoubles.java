package com.tabletap.it.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.events.identity.RestaurantRegistered;
import com.tabletap.common.events.ordering.BillPaid;
import com.tabletap.common.events.ordering.BillRequested;
import com.tabletap.common.events.ordering.OrderPlaced;
import com.tabletap.common.events.ordering.OrderStatusChanged;
import com.tabletap.common.events.ordering.WaiterCalled;

/** Test doubles shared by every {@link AppIntegrationTest}, so all those tests share one application context. */
@TestConfiguration(proxyBeanMethods = false)
public class TestDoubles {

    /** Wraps catalog's stock reservations so tests can imitate a remote catalog failing (microservices mode). */
    @Bean
    @Primary
    SwitchableStockReservations switchableStockReservations(
            @org.springframework.beans.factory.annotation.Qualifier("stockService")
            com.tabletap.catalog.api.StockReservations real) {
        return new SwitchableStockReservations(real);
    }

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock();
    }

    @Bean
    @Primary
    RecordingEmailSender recordingEmailSender() {
        return new RecordingEmailSender();
    }

    @Bean
    RecordingEventHandler<RestaurantRegistered> restaurantRegisteredRecorder() {
        return new RecordingEventHandler<>(RestaurantRegistered.class);
    }

    @Bean
    RecordingEventHandler<ItemAvailabilityChanged> availabilityRecorder() {
        return new RecordingEventHandler<>(ItemAvailabilityChanged.class);
    }

    @Bean
    RecordingEventHandler<OrderPlaced> orderPlacedRecorder() {
        return new RecordingEventHandler<>(OrderPlaced.class);
    }

    @Bean
    RecordingEventHandler<OrderStatusChanged> orderStatusRecorder() {
        return new RecordingEventHandler<>(OrderStatusChanged.class);
    }

    @Bean
    RecordingEventHandler<WaiterCalled> waiterCalledRecorder() {
        return new RecordingEventHandler<>(WaiterCalled.class);
    }

    @Bean
    RecordingEventHandler<BillRequested> billRequestedRecorder() {
        return new RecordingEventHandler<>(BillRequested.class);
    }

    @Bean
    RecordingEventHandler<BillPaid> billPaidRecorder() {
        return new RecordingEventHandler<>(BillPaid.class);
    }
}
