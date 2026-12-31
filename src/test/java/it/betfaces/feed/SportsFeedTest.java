package it.betfaces.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;

class SportsFeedTest {

    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    private final SimulatedFeed feed = new SimulatedFeed(2026, 2, 8, 8);

    @Test
    void everyMatchOfEverySportEndsWithAWinnerWhereThereCanBeNoDraw() {
        for (Match match : feed.matches(T0)) {
            Match over = feed.match(match.id(), T0.plusSeconds(2L * SimulatedFeed.CYCLE_SECONDS)).orElseThrow();
            assertTrue(over.finished(), over.toString());
            assertTrue(over.odds().isEmpty());
            assertEquals(match.home(), over.home());
            assertEquals(match.line(), over.line(), "a line never moves");
            if (over.sport() != Sport.FOOTBALL) {
                assertTrue(over.homeGoals() != over.awayGoals(), over.toString());
            }
            if (over.sport() == Sport.TENNIS) {
                assertEquals(2, Math.max(over.homeGoals(), over.awayGoals()), over.toString());
            }
        }
    }

    @Test
    void marketsOpenSuspendAndCloseWithTheMarginAndOnlyTheOutcomesOfTheSport() {
        Set<Sport> suspended = new HashSet<>();
        Set<Sport> open = new HashSet<>();
        for (int s = 0; s <= SimulatedFeed.CYCLE_SECONDS; s += 4) {
            for (Match match : feed.matches(T0.plusSeconds(s))) {
                assertTrue(match.sport().selections().containsAll(match.odds().keySet()), match.toString());
                match.odds().values().forEach(price -> assertTrue(price >= 101 && price <= 10_000));
                if (match.suspended() || match.finished()) {
                    assertTrue(match.odds().isEmpty());
                }
                if (match.suspended()) {
                    suspended.add(match.sport());
                }
                Integer home = match.odds().get(Selection.HOME);
                Integer away = match.odds().get(Selection.AWAY);
                if (match.sport() != Sport.FOOTBALL && home != null && away != null) {
                    open.add(match.sport());
                    assertEquals(1.06, 100.0 / home + 100.0 / away, 0.02, match.toString());
                }
            }
        }
        assertEquals(Set.of(Sport.FOOTBALL, Sport.TENNIS, Sport.BASKETBALL), suspended);
        assertEquals(Set.of(Sport.TENNIS, Sport.BASKETBALL), open);
    }

    @Test
    void thereIsAlwaysSomethingToBetOnInEverySport() {
        SimulatedFeed board = new SimulatedFeed(2026, 12, 8, 8);
        for (int s = 0; s <= 3 * SimulatedFeed.CYCLE_SECONDS; s += 3) {
            Set<Sport> open = new HashSet<>();
            board.matches(T0.plusSeconds(s)).stream().filter(match -> !match.odds().isEmpty())
                    .forEach(match -> open.add(match.sport()));
            assertEquals(3, open.size(), s + " seconds: only " + open);
        }
    }

    @Test
    void aSetGoesToSixWithTwoClearOrToTheSeventhGame() {
        assertEquals(1, Tennis.set(0.5, 6, 4));
        assertEquals(1, Tennis.set(0.5, 7, 6));
        assertEquals(0, Tennis.set(0.5, 5, 7));
        assertEquals(0.5, Tennis.set(0.5, 0, 0), 1e-9);
        assertEquals(0.6, Tennis.set(0.6, 6, 6), 1e-9);
    }

    @Test
    void totalsSettleOnTheLineOfTheirMatch() {
        assertTrue(Selection.OVER.wins(80, 76, 155));
        assertFalse(Selection.OVER.wins(80, 75, 155));
        assertTrue(Selection.UNDER.wins(80, 75, 155));
        assertFalse(Selection.UNDER.wins(80, 76, 155));
    }
}
