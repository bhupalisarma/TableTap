package com.tabletap.it.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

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
    StubTableDirectory stubTableDirectory() {
        return new StubTableDirectory();
    }

    @Bean
    RecordingEventHandler<RestaurantRegistered> restaurantRegisteredRecorder() {
        return new RecordingEventHandler<>(RestaurantRegistered.class);
    }
}
