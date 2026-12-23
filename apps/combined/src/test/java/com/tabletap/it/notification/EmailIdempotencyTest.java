package com.tabletap.it.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.it.support.ApiTestBase;

/** At-least-once delivery means duplicates: the notification module must send each email once. */
class EmailIdempotencyTest extends ApiTestBase {

    @Autowired
    EventPublisher events;

    @Autowired
    @Qualifier("otpEmailHandler")
    EventHandler<OtpRequested> otpEmailHandler;

    @Test
    void aRedeliveredEventDoesNotSendASecondEmail() {
        String email = uniqueEmail("diner");
        var event = EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new OtpRequested(UUID.randomUUID(), email,
                "123456", UUID.randomUUID(), Instant.now().plus(Duration.ofMinutes(5))), Clock.systemUTC());

        events.publish(event);
        events.publish(event);
        events.publish(event);

        await().atMost(Duration.ofSeconds(10)).until(() -> emails.to(email).size() >= 1);
        // a duplicate would (wrongly) arrive through the same bus: the count must hold at one
        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(3)).until(() -> emails.to(email).size() == 1);
        assertThat(jdbc.queryForObject("select count(*) from notification.processed_events where event_id = ?",
                Integer.class, event.eventId())).isEqualTo(1);
    }

    @Test
    void expiredCodesAreNotEmailed() {
        String email = uniqueEmail("diner");
        var expired = EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new OtpRequested(UUID.randomUUID(), email,
                "123456", UUID.randomUUID(), Instant.now().minusSeconds(1)), Clock.systemUTC());

        otpEmailHandler.handle(expired); // the bus's consumer, called directly: it returns once it has decided

        assertThat(emails.to(email)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from notification.processed_events where event_id = ?",
                Integer.class, expired.eventId())).as("skipped, not recorded as sent").isZero();
    }
}
