package com.tabletap.it.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.tabletap.common.events.catalog.ItemAvailabilityChanged;
import com.tabletap.common.events.identity.RestaurantRegistered;

/** Test doubles shared by every {@link AppIntegrationTest}, so all those tests share one application context. */
@TestConfiguration(proxyBeanMethods = false)
public class TestDoubles {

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
}
