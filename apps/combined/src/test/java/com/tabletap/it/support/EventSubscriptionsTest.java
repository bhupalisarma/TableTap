package com.tabletap.it.support;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.tabletap.common.events.EventHandler;
import com.tabletap.common.events.EventSubscriptions;
import com.tabletap.common.events.EventSubscriptions.Subscription;

/**
 * The combined app holds every module, so its event handlers are every consumer in the system. They must be
 * exactly the shared list every microservice declares queues for (DR-036): a consumer missing from it would
 * get its queue only when its own service starts, and a listed consumer that no longer exists would collect
 * events in a queue nobody reads.
 */
class EventSubscriptionsTest extends ApiTestBase {

    @Autowired
    List<EventHandler<?>> handlers;

    @Test
    void theSharedSubscriptionListIsExactlyTheAppsEventHandlers() {
        // The test suite's own recorders (test-recorder-*) are not part of the application.
        assertThat(handlers.stream().map(Subscription::of).filter(s -> !s.consumerName().startsWith("test-recorder-"))
                .toList())
                .containsExactlyInAnyOrderElementsOf(EventSubscriptions.ALL);
    }
}
