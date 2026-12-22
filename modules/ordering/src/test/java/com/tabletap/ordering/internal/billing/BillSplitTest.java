package com.tabletap.ordering.internal.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.tabletap.ordering.internal.billing.BillSplit.Item;
import com.tabletap.ordering.internal.billing.BillSplit.Mode;
import com.tabletap.ordering.internal.billing.BillSplit.Share;

class BillSplitTest {

    private static final UUID A = UUID.randomUUID();
    private static final UUID B = UUID.randomUUID();
    private static final UUID C = UUID.randomUUID();

    @Test
    void noSplitIsOneShareForTheWholeTable() {
        List<Share> shares = BillSplit.compute(Mode.NONE, null, List.of(A, B), List.of(item(1, A, 500), item(2, B, 250)),
                Map.of());
        assertThat(shares).extracting(Share::amountPaise).containsExactly(750L);
    }

    @Test
    void equalSplitGivesLeftoverPaiseToTheFirstShares() {
        List<Share> shares = BillSplit.compute(Mode.EQUAL, 3, List.of(A), List.of(item(1, A, 1000)), Map.of());
        assertThat(shares).extracting(Share::amountPaise).containsExactly(334L, 333L, 333L);
        assertThat(shares).extracting(Share::label).containsExactly("Share 1", "Share 2", "Share 3");
    }

    @Test
    void equalSplitNeedsAtLeastTwoWays() {
        assertThatThrownBy(() -> BillSplit.compute(Mode.EQUAL, 1, List.of(A), List.of(item(1, A, 1)), Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void byItemsEachDinerPaysForWhatTheyOrdered() {
        List<Share> shares = BillSplit.compute(Mode.BY_ITEMS, null, List.of(A, B, C),
                List.of(item(1, A, 30_000), item(2, B, 12_000), item(3, A, 5_000)), Map.of());
        assertThat(shares).extracting(Share::dinerId).containsExactly(A, B, C);
        assertThat(shares).extracting(Share::amountPaise).containsExactly(35_000L, 12_000L, 0L);
        assertThat(shares).extracting(Share::label).containsExactly("Diner 1", "Diner 2", "Diner 3");
    }

    @Test
    void sharedItemsAreDividedWithLeftoversToWhoeverJoinedFirst() {
        // C is listed first but joined last: the extra paisa goes to A
        List<Share> shares = BillSplit.compute(Mode.BY_ITEMS, null, List.of(A, B, C),
                List.of(item(1, B, 1_000), item(2, C, 700)), Map.of(1L, List.of(C, A, B)));
        assertThat(shares).extracting(Share::amountPaise).containsExactly(334L, 333L, 333L + 700L);
    }

    @Test
    void anItemCanBePaidBySomeoneElse() {
        List<Share> shares = BillSplit.compute(Mode.BY_ITEMS, null, List.of(A, B), List.of(item(1, A, 900)),
                Map.of(1L, List.of(B)));
        assertThat(shares).extracting(Share::amountPaise).containsExactly(0L, 900L);
    }

    @Test
    void strangersCannotBeGivenItems() {
        assertThatThrownBy(() -> BillSplit.compute(Mode.BY_ITEMS, null, List.of(A), List.of(item(1, A, 900)),
                Map.of(1L, List.of(UUID.randomUUID())))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void sharesAlwaysAddUpToTheTotalAndDifferByAtMostOnePaisaPerItem() {
        Random random = new Random(42);
        for (int round = 0; round < 2_000; round++) {
            List<UUID> diners = new ArrayList<>();
            for (int i = 0, n = 1 + random.nextInt(8); i < n; i++) {
                diners.add(UUID.randomUUID());
            }
            List<Item> items = new ArrayList<>();
            Map<Long, List<UUID>> sharedBy = new HashMap<>();
            long total = 0;
            for (int i = 0, n = 1 + random.nextInt(12); i < n; i++) {
                long amount = 1 + random.nextInt(100_000);
                total += amount;
                items.add(item(i, diners.get(random.nextInt(diners.size())), amount));
                if (random.nextBoolean()) {
                    List<UUID> sharers = new ArrayList<>(diners);
                    java.util.Collections.shuffle(sharers, random);
                    sharedBy.put((long) i, sharers.subList(0, 1 + random.nextInt(sharers.size())));
                }
            }
            int ways = 2 + random.nextInt(49);
            for (Mode mode : Mode.values()) {
                List<Share> shares = BillSplit.compute(mode, ways, diners, items, sharedBy);
                assertThat(shares.stream().mapToLong(Share::amountPaise).sum()).as("%s round %d", mode, round)
                        .isEqualTo(total);
                assertThat(shares).allSatisfy(s -> assertThat(s.amountPaise()).isNotNegative());
            }
            List<Share> equal = BillSplit.compute(Mode.EQUAL, ways, diners, items, sharedBy);
            long max = equal.stream().mapToLong(Share::amountPaise).max().orElseThrow();
            long min = equal.stream().mapToLong(Share::amountPaise).min().orElseThrow();
            assertThat(max - min).isLessThanOrEqualTo(1);
        }
    }

    private static Item item(long id, UUID orderedBy, long amount) {
        return new Item(id, orderedBy, amount);
    }
}
