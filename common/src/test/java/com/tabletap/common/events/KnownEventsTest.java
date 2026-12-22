package com.tabletap.common.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.events.identity.OtpRequested;

class KnownEventsTest {

    @Test
    void everyEventHasAUniqueTypeAndVersionAndIsARecord() {
        Set<String> seen = new HashSet<>();
        for (Class<? extends DomainEvent> type : KnownEvents.ALL) {
            EventType meta = EventEnvelope.typeOf(type);
            assertThat(seen.add(meta.name() + "/" + meta.version())).as("duplicate %s", meta.name()).isTrue();
            assertThat(type.isRecord()).as("%s must be a record", type.getSimpleName()).isTrue();
        }
    }

    @Test
    void findsByWireTypeAndVersion() {
        assertThat(KnownEvents.find("OtpRequested", 1)).contains(OtpRequested.class);
        assertThat(KnownEvents.find("OtpRequested", 2)).isEmpty();
        assertThat(KnownEvents.find("Nope", 1)).isEmpty();
    }

    @Test
    void eventsCarryingSecretsKeepThemOutOfToString() {
        var otp = new OtpRequested(UUID.randomUUID(), "a@b.c", "123456", UUID.randomUUID(), Instant.now());
        assertThat(otp.toString()).doesNotContain("123456").doesNotContain("a@b.c");
    }
}
