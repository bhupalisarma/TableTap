package com.tabletap.common.events.ordering;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.tabletap.common.events.DomainEvent;
import com.tabletap.common.events.EventType;

/**
 * A table's bill split changed. Carries the split as the bill endpoint shows it, so every screen at the table
 * can show the new split without reloading. The per-viewer {@code me} flags are not included: a client finds its
 * own share by its diner ID. The restaurant ID is in the envelope.
 *
 * @param splitVersion the split's version after this change (clients send it back with their next change)
 * @param splitMode    NONE, EQUAL or BY_ITEMS
 * @param splitWays    the number of equal shares (EQUAL only)
 * @param sharedBy     who shares each bill line (a line not split is shared by whoever ordered it)
 */
@EventType(name = "BillSplitChanged", version = 1)
public record BillSplitChanged(UUID billId, UUID sessionId, UUID tableId, int splitVersion, String splitMode,
        Integer splitWays, long totalPaise, List<Share> shares, List<ItemSharers> sharedBy) implements DomainEvent {

    public record Share(int position, String label, UUID dinerId, long amountPaise) {
    }

    public record ItemSharers(long orderItemId, List<UUID> dinerIds) {

        public ItemSharers {
            dinerIds = List.copyOf(dinerIds);
        }
    }

    public BillSplitChanged {
        Objects.requireNonNull(billId, "billId");
        Objects.requireNonNull(sessionId, "sessionId");
        Objects.requireNonNull(tableId, "tableId");
        Objects.requireNonNull(splitMode, "splitMode");
        shares = List.copyOf(shares);
        sharedBy = List.copyOf(sharedBy);
    }
}
