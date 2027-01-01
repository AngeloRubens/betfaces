package it.betfaces.infrastructure.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;

class SimulatedFeedTest {

    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    @Test
    void twoNodesWithTheSameSeedAgree() {
        for (int s = 0; s < 1000; s += 37) {
            assertEquals(new SimulatedFeed(1, 8).matches(T0.plusSeconds(s)),
                    new SimulatedFeed(1, 8).matches(T0.plusSeconds(s)));
        }
    }

    @Test
    void matchesRunSuspendOnGoalsAndFinish() {
        SimulatedFeed feed = new SimulatedFeed(1, 20);
        boolean suspended = false;
        boolean finished = false;
        for (int s = 0; s <= SimulatedFeed.CYCLE_SECONDS; s += SimulatedFeed.SECONDS_PER_MINUTE) {
            for (Match match : feed.matches(T0.plusSeconds(s))) {
                assertTrue(match.minute() >= 0 && match.minute() <= SimulatedFeed.FULL_TIME);
                assertFalse(match.home().equals(match.away()));
                if (match.suspended() || match.finished()) {
                    assertTrue(match.odds().isEmpty());
                }
                match.odds().values().forEach(price -> assertTrue(price >= 101 && price <= 10_000));
                suspended |= match.suspended();
                finished |= match.finished();
            }
        }
        assertTrue(suspended);
        assertTrue(finished);
    }

    @Test
    void bookmakerKeepsAMarginOnTheMatchResult() {
        for (Match match : new SimulatedFeed(3, 20).matches(T0)) {
            var odds = match.odds();
            if (odds.keySet().containsAll(List.of(Selection.HOME, Selection.DRAW, Selection.AWAY))) {
                double book = 100.0 / odds.get(Selection.HOME) + 100.0 / odds.get(Selection.DRAW)
                        + 100.0 / odds.get(Selection.AWAY);
                assertEquals(1.06, book, 0.02);
            }
        }
    }

    @Test
    void aPastMatchStaysQueryableAndAnUnknownOneDoesNot() {
        SimulatedFeed feed = new SimulatedFeed(1, 2);
        Match now = feed.matches(T0).getFirst();
        Match later = feed.match(now.id(), T0.plusSeconds(10L * SimulatedFeed.CYCLE_SECONDS)).orElseThrow();
        assertTrue(later.finished());
        assertEquals(now.home(), later.home());
        for (String id : List.of("x", "0-x", "9-1", "-1-5", "0-999999999999")) {
            assertTrue(feed.match(id, T0).isEmpty(), id);
        }
        assertTrue(feed.match(null, T0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new SimulatedFeed(1, 0));
    }

    @Test
    void selectionsSettleOnTheScore() {
        assertTrue(Selection.HOME.wins(2, 1));
        assertTrue(Selection.DRAW.wins(1, 1));
        assertTrue(Selection.AWAY.wins(0, 1));
        assertTrue(Selection.OVER.wins(2, 1));
        assertTrue(Selection.UNDER.wins(1, 1));
        assertFalse(Selection.OVER.wins(1, 1));
        assertFalse(Selection.UNDER.wins(2, 1));
    }
}
