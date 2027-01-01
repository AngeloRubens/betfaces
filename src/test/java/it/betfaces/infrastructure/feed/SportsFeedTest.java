package it.betfaces.infrastructure.feed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.domain.feed.Sport;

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

    /** Betting once on each outcome of a thousand rounds halfway through loses about the margin, and never wins. */
    @Test
    void noOutcomeOfAnySportPaysMoreThanItsChance() {
        Map<String, double[]> returns = new TreeMap<>();
        for (int round = 0; round < 1_000; round++) {
            Instant at = T0.plusSeconds((long) round * SimulatedFeed.CYCLE_SECONDS);
            for (Match match : feed.matches(at)) {
                if (match.sport() == Sport.FOOTBALL) {
                    continue;
                }
                Match over = feed.match(match.id(), at.plusSeconds(SimulatedFeed.CYCLE_SECONDS)).orElseThrow();
                match.odds().forEach((selection, price) -> {
                    if (price > 130 && price < 400) {
                        double[] sum = returns.computeIfAbsent(match.sport() + " " + selection, key -> new double[2]);
                        sum[0] += selection.wins(over.homeGoals(), over.awayGoals(), match.line()) ? price / 100.0 : 0;
                        sum[1]++;
                    }
                });
            }
        }
        assertEquals(6, returns.size());
        returns.forEach((what, sum) -> assertEquals(0.94, sum[0] / sum[1], 0.06, what + " over " + sum[1] + " bets"));
    }

    /** A tie with the total on the line: the basket that breaks it takes the total over, whatever else happens. */
    @Test
    void theGoldenBasketCountsForWinnerAndTotal() {
        SimulatedFeed basket = new SimulatedFeed(2026, 0, 0, 1);
        int ties = 0;
        for (int round = 1; round <= 3_000; round++) {
            Instant start = Instant.ofEpochSecond((long) round * SimulatedFeed.CYCLE_SECONDS);
            Match over = basket.match("0-" + round, start.plusSeconds(400)).orElseThrow();
            assertTrue(over.homeGoals() != over.awayGoals(), over.toString());
            for (int step = SimulatedFeed.STEPS - 12; step < SimulatedFeed.STEPS; step++) {
                Match match = basket.match("0-" + round, start.plusSeconds(step * 4L)).orElseThrow();
                if (match.homeGoals() == match.awayGoals() && match.homeGoals() + match.awayGoals() == match.line()) {
                    ties++;
                    assertFalse(match.odds().containsKey(Selection.OVER), match.toString());
                    assertTrue(Selection.OVER.wins(over.homeGoals(), over.awayGoals(), over.line()), over.toString());
                }
            }
        }
        assertTrue(ties > 0, "no such tie in the sample");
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
