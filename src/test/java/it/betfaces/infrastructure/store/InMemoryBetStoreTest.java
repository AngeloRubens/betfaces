package it.betfaces.infrastructure.store;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.domain.feed.Selection;

public class InMemoryBetStoreTest {

    private final MutableClock clock = new MutableClock();
    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofMinutes(10), 2);

    private static Bet bet(String key, long stake) {
        return new Bet(key, "0-1", "a - b", Selection.HOME, 200, stake, Instant.EPOCH, Bet.Status.PENDING);
    }

    @Test
    void concurrentBetsNeverOverdraw() throws Exception {
        List<Callable<BetStore.Placement>> calls = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            calls.add(() -> store.place("u", bet(UUID.randomUUID().toString(), 100)));
        }
        try (var pool = Executors.newFixedThreadPool(32)) {
            long placed = 0;
            for (var future : pool.invokeAll(calls)) {
                placed += future.get() == BetStore.Placement.PLACED ? 1 : 0;
            }
            assertEquals(10, placed);
        }
        assertEquals(0, store.balance("u"));
    }

    @Test
    void theSameKeyIsDebitedOnce() {
        assertEquals(BetStore.Placement.PLACED, store.place("u", bet("k", 100)));
        assertEquals(BetStore.Placement.DUPLICATE, store.place("u", bet("k", 100)));
        assertEquals(900, store.balance("u"));
    }

    @Test
    void aTransitionCreditsOnce() {
        store.place("u", bet("k", 100));
        for (int i = 0; i < 3; i++) {
            store.transition("u", "k", Bet.Status.PENDING, Bet.Status.REJECTED, 100);
        }
        assertEquals(1000, store.balance("u"));
    }

    @Test
    void openBetsAreLimited() {
        for (int i = 0; i < InMemoryBetStore.MAX_OPEN; i++) {
            store.place("u", bet("k" + i, 1));
        }
        assertEquals(BetStore.Placement.TOO_MANY_OPEN, store.place("u", bet("more", 1)));
    }

    @Test
    void fullStoreRefusesUntilAnAccountIsIdle() {
        store.place("a", bet("k", 1));
        store.place("b", bet("k", 1));
        assertEquals(BetStore.Placement.STORE_FULL, store.place("c", bet("k", 1)));
        clock.now = clock.now.plus(Duration.ofMinutes(11));
        assertEquals(BetStore.Placement.PLACED, store.place("c", bet("k", 1)));
    }

    public static final class MutableClock extends Clock {
        public Instant now = Instant.parse("2026-01-01T12:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return java.time.ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }
}
