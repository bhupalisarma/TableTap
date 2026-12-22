package com.tabletap.common.realtime;

import java.util.Objects;

/**
 * A message pushed to connected screens.
 *
 * @param type    what happened, e.g. {@code ORDER_STATUS_CHANGED}; screens switch on it
 * @param payload JSON-serialisable body
 */
public record RealtimeMessage(RealtimeTopic topic, String type, Object payload) {

    public RealtimeMessage {
        Objects.requireNonNull(topic, "topic");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(payload, "payload");
    }
}
