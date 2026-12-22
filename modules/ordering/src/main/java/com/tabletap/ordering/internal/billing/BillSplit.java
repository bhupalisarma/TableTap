package com.tabletap.ordering.internal.billing;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Splits a bill into shares. Pure arithmetic in paise; the shares always add up to the total exactly.
 * When an amount does not divide evenly, the leftover paise go one each to the first shares (for items, to
 * the sharers who joined the table first), so no two shares differ by more than one paisa.
 */
public final class BillSplit {

    public enum Mode {
        /** One share: the whole table pays together. */
        NONE,
        /** {@code ways} equal shares. */
        EQUAL,
        /** Each diner pays for their items; shared items are divided among their sharers. */
        BY_ITEMS
    }

    /** A billable order line, and who ordered it. */
    public record Item(long id, UUID orderedBy, long amountPaise) {
    }

    /** One person's part. {@code dinerId} is the session diner for BY_ITEMS shares, otherwise null. */
    public record Share(int position, String label, UUID dinerId, long amountPaise) {
    }

    private BillSplit() {
    }

    /**
     * @param diners      the session's diners in the order they joined
     * @param assignments for BY_ITEMS: who shares each line; lines not listed are paid by whoever ordered them
     */
    public static List<Share> compute(Mode mode, Integer ways, List<UUID> diners, List<Item> items,
            Map<Long, List<UUID>> assignments) {
        long total = items.stream().mapToLong(Item::amountPaise).sum();
        return switch (mode) {
            case NONE -> List.of(new Share(1, "Whole table", null, total));
            case EQUAL -> equal(total, ways);
            case BY_ITEMS -> byItems(diners, items, assignments);
        };
    }

    private static List<Share> equal(long total, Integer ways) {
        if (ways == null || ways < 2) {
            throw new IllegalArgumentException("An equal split needs at least 2 ways");
        }
        long[] parts = divide(total, ways);
        List<Share> shares = new ArrayList<>(ways);
        for (int i = 0; i < ways; i++) {
            shares.add(new Share(i + 1, "Share " + (i + 1), null, parts[i]));
        }
        return shares;
    }

    private static List<Share> byItems(List<UUID> diners, List<Item> items, Map<Long, List<UUID>> assignments) {
        Map<UUID, Integer> joinOrder = new LinkedHashMap<>();
        for (UUID diner : diners) {
            joinOrder.putIfAbsent(diner, joinOrder.size());
        }
        Map<UUID, Long> owed = new LinkedHashMap<>();
        joinOrder.keySet().forEach(d -> owed.put(d, 0L));
        for (Item item : items) {
            List<UUID> sharers = assignments.getOrDefault(item.id(), List.of(item.orderedBy())).stream().distinct()
                    .sorted(Comparator.comparingInt(d -> joinOrder.getOrDefault(d, Integer.MAX_VALUE)))
                    .toList();
            for (UUID sharer : sharers) {
                if (!joinOrder.containsKey(sharer)) {
                    throw new IllegalArgumentException("Not a diner at this table: " + sharer);
                }
            }
            long[] parts = divide(item.amountPaise(), sharers.size());
            for (int i = 0; i < sharers.size(); i++) {
                owed.merge(sharers.get(i), parts[i], Long::sum);
            }
        }
        List<Share> shares = new ArrayList<>(owed.size());
        int position = 1;
        for (Map.Entry<UUID, Long> entry : owed.entrySet()) {
            shares.add(new Share(position, "Diner " + position, entry.getKey(), entry.getValue()));
            position++;
        }
        return shares;
    }

    /** {@code amount} in {@code ways} parts that differ by at most one, larger parts first. */
    static long[] divide(long amount, int ways) {
        long base = amount / ways;
        long remainder = amount % ways;
        long[] parts = new long[ways];
        for (int i = 0; i < ways; i++) {
            parts[i] = base + (i < remainder ? 1 : 0);
        }
        return parts;
    }
}
