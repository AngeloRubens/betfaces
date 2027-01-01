package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;

import it.betfaces.infrastructure.store.InMemoryBetStoreTest;
import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.infrastructure.feed.SimulatedFeed;

class BettingGapsTest {
    private final InMemoryBetStoreTest.MutableClock clock = new InMemoryBetStoreTest.MutableClock();
    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofMinutes(10), 2);

    private static Bet bet(String key, int odds, long stake) {
        return new Bet(key, "0-1", "a - b", Selection.HOME, odds, stake, Instant.EPOCH, Bet.Status.PENDING);
    }

    @Test
    void placementIsAtomic() throws Exception {
        List<Callable<Integer>> calls = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int thread = t;
            calls.add(() -> {
                int placed = 0;
                for (int i = 0; i < 20_000; i++) {
                    String key = thread + "/" + i;
                    placed += store.place("u", bet(key, 200, 1)) == BetStore.Placement.PLACED ? 1 : 0;
                    store.transition("u", key, Bet.Status.PENDING, Bet.Status.REJECTED, 1);
                }
                return placed;
            });
        }
        try (var pool = Executors.newFixedThreadPool(8)) {
            for (var f : pool.invokeAll(calls)) assertEquals(20_000, f.get());
        }
        assertEquals(1000, store.balance("u"));
    }

    @Test
    void historyIsTrimmedNewestFirstAndOpenBetsStay() {
        store.place("u", bet("open", 200, 1));
        for (int i = 0; i < 80; i++) {
            store.place("u", bet("k" + i, 200, 1));
            store.transition("u", "k" + i, Bet.Status.PENDING, Bet.Status.LOST, 0);
        }
        List<Bet> bets = store.bets("u");
        assertEquals(InMemoryBetStore.MAX_HISTORY, bets.size());
        assertEquals("k79", bets.getFirst().key());
        assertEquals("open", bets.getLast().key());
    }

    @Test
    void acceptedBetsCountAsOpen() {
        for (int i = 0; i < InMemoryBetStore.MAX_OPEN; i++) {
            store.place("u", bet("k" + i, 200, 1));
            store.transition("u", "k" + i, Bet.Status.PENDING, Bet.Status.ACCEPTED, 0);
        }
        assertEquals(BetStore.Placement.TOO_MANY_OPEN, store.place("u", bet("more", 200, 1)));
    }

    @Test
    void lookingAtBetsKeepsTheAccountAlive() {
        store.place("a", bet("k", 200, 1));
        store.place("b", bet("k", 200, 1));
        clock.now = clock.now.plus(Duration.ofMinutes(8));
        store.bets("a");
        store.bets("b");
        clock.now = clock.now.plus(Duration.ofMinutes(8));
        assertEquals(BetStore.Placement.STORE_FULL, store.place("c", bet("k", 200, 1)));
    }

    @Test
    void payoutUsesTheOdds() {
        assertEquals(37, bet("k", 375, 10).payout());
    }

    @Test
    void theBoardIsStaggeredAndADrawGetsLikelierWithTime() {
        SimulatedFeed feed = new SimulatedFeed(1, 20);
        assertTrue(feed.matches(clock.now).stream().map(Match::minute).distinct().count() > 10);
        for (int s = 0; s < 420; s++) {
            for (Match m : feed.matches(clock.now.plusSeconds(s))) {
                if (m.minute() == 80 && m.homeGoals() == m.awayGoals() && m.odds().containsKey(Selection.DRAW)) {
                    assertTrue(m.odds().get(Selection.DRAW) < 150);
                    return;
                }
            }
        }
        fail("no level match at minute 80");
    }
}
