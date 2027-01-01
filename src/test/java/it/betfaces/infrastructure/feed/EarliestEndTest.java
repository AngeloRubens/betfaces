package it.betfaces.infrastructure.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Sport;

class EarliestEndTest {

    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    private final SimulatedFeed feed = new SimulatedFeed(2026, 2, 8, 2);

    /** Never later than the real end, or a bet would be settled late; never in the past, or it would be asked for ever. */
    @Test
    void isNeverAfterTheRealEndNorInThePast() {
        for (Match first : feed.matches(T0)) {
            Instant end = T0;
            while (!feed.match(first.id(), end).orElseThrow().finished()) {
                end = end.plusSeconds(1);
            }
            for (Instant at = T0; at.isBefore(end); at = at.plusSeconds(1)) {
                Instant earliest = feed.earliestEnd(first.id(), at).orElseThrow();
                assertTrue(earliest.isAfter(at), first.id() + " at " + at + ": " + earliest);
                assertFalse(earliest.isAfter(end), first.id() + " at " + at + ": " + earliest + " after " + end);
                if (first.sport() != Sport.TENNIS) {
                    assertEquals(end, earliest, first.id());
                }
            }
            assertTrue(feed.earliestEnd(first.id(), end).isEmpty());
        }
    }

    @Test
    void aTennisMatchNeedsAtLeastTheGamesStillMissing() {
        assertEquals(12, Tennis.gamesLeft(tennis(0, 0, "0-0")));
        assertEquals(1, Tennis.gamesLeft(tennis(1, 0, "5-2")));
        assertEquals(2, Tennis.gamesLeft(tennis(1, 1, "5-5")));
        assertEquals(1, Tennis.gamesLeft(tennis(1, 1, "6-6")));
        assertEquals(8, Tennis.gamesLeft(tennis(0, 0, "5-5")));
        assertEquals(2, Tennis.gamesLeft(tennis(0, 1, "5-5")), "the player a set up may close it first");
    }

    private static Match tennis(int home, int away, String games) {
        return new Match("0-1", 0, "a", "b", 0, home, away, false, false, java.util.Map.of(), Sport.TENNIS, 0, games);
    }
}
