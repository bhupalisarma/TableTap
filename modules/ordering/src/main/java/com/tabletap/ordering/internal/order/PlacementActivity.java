package com.tabletap.ordering.internal.order;

import java.time.Clock;
import java.time.Instant;

import org.springframework.stereotype.Component;

/**
 * When this process last started, finished or released an order placement (DR-055). An unfinished placement
 * can only become abandoned {@code abandon-after} after such a moment, so the sweeper needs to look at the
 * database only for a while after the last one. The app's start counts as activity: placements left
 * unfinished by a crash are swept too.
 */
@Component
public class PlacementActivity {

    private final Clock clock;
    private volatile Instant last;

    PlacementActivity(Clock clock) {
        this.clock = clock;
        this.last = clock.instant();
    }

    void touch() {
        last = clock.instant();
    }

    public Instant last() {
        return last;
    }
}
