package com.tabletap.realtime.internal;

import java.time.Instant;
import java.util.UUID;

/**
 * The body of every realtime message. Screens switch on {@code type}; {@code eventId} lets them ignore a
 * message they have already seen (delivery is at least once).
 */
record Push(String type, UUID eventId, Instant occurredAt, Object data) {
}
