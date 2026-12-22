package com.tabletap.platform.inmemory;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.common.realtime.LocalRealtimeDelivery;
import com.tabletap.common.realtime.RealtimeMessage;
import com.tabletap.common.realtime.RealtimeTopic;
import com.tabletap.common.tenant.RestaurantId;

class InMemoryRealtimeBroadcasterTest {

    @Test
    void handsTheMessageToEveryLocalDeliveryEvenIfOneFails() {
        List<RealtimeMessage> delivered = new ArrayList<>();
        LocalRealtimeDelivery failing = message -> {
            throw new IllegalStateException("socket closed");
        };
        LocalRealtimeDelivery working = delivered::add;
        var broadcaster = new InMemoryRealtimeBroadcaster(List.of(failing, working));
        var message = new RealtimeMessage(RealtimeTopic.kitchen(RestaurantId.of(UUID.randomUUID())), "PING", "hello");

        broadcaster.broadcast(message);

        assertThat(delivered).containsExactly(message);
    }
}
