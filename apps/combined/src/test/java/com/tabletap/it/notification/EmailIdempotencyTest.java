package com.tabletap.it.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.EventEnvelope;
import com.tabletap.common.events.EventPublisher;
import com.tabletap.common.events.identity.OtpRequested;
import com.tabletap.common.tenant.RestaurantId;
import com.tabletap.it.support.ApiTestBase;

/** At-least-once delivery means duplicates: the notification module must send each email once. */
class EmailIdempotencyTest extends ApiTestBase {

    @Autowired
    EventPublisher events;

    @Test
    void aRedeliveredEventDoesNotSendASecondEmail() throws InterruptedException {
        String email = uniqueEmail("diner");
        var event = EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new OtpRequested(UUID.randomUUID(), email,
                "123456", UUID.randomUUID(), Instant.now().plus(Duration.ofMinutes(5))), Clock.systemUTC());

        events.publish(event);
        events.publish(event);
        events.publish(event);

        await().atMost(Duration.ofSeconds(10)).until(() -> emails.to(email).size() >= 1);
        Thread.sleep(500); // give any duplicate time to (wrongly) arrive
        assertThat(emails.to(email)).hasSize(1);
        assertThat(jdbc.queryForObject("select count(*) from notification.processed_events where event_id = ?",
                Integer.class, event.eventId())).isEqualTo(1);
    }

    @Test
    void expiredCodesAreNotEmailed() throws InterruptedException {
        String email = uniqueEmail("diner");
        events.publish(EventEnvelope.of(RestaurantId.of(UUID.randomUUID()), new OtpRequested(UUID.randomUUID(), email,
                "123456", UUID.randomUUID(), Instant.now().minusSeconds(1)), Clock.systemUTC()));

        Thread.sleep(500);
        assertThat(emails.to(email)).isEmpty();
    }
}
