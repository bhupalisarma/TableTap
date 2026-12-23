package com.tabletap.realtime.internal;

import java.util.UUID;

/**
 * Internal message, broadcast to every realtime instance after a table's QR code is rotated or the table is
 * removed, telling each to close its diner connections at that table that no longer hold access. It travels
 * through the {@link com.tabletap.common.realtime.RealtimeBroadcaster} like any push, but is never sent to
 * clients.
 */
record TableAccessRevoked(UUID tableId) {

    static final String TYPE = "INTERNAL_TABLE_ACCESS_REVOKED";
}
