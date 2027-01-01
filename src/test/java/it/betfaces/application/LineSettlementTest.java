package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.feed.Selection;
import it.betfaces.domain.feed.Sport;

class LineSettlementTest {

    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    /** The status of a bet on the over, with a line of 155.5, once the match ends with these points. */
    private static Bet.Status over(int home, int away) {
        return over(home, away, 190);
    }

    /** As above, with the price at acceptance: a higher one is taken. */
    private static Bet.Status over(int home, int away, int accepted) {
        Instant[] now = {T0};
        Clock clock = new Clock() {
            @Override public Instant instant() {
                return now[0];
            }

            @Override public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        OddsFeed feed = new OddsFeed() {
            @Override public List<Match> matches(Instant at) {
                return List.of();
            }

            @Override public Optional<Match> match(String id, Instant at) {
                boolean finished = !at.isBefore(T0.plusSeconds(60));
                return Optional.of(new Match(id, 0, "a", "b", 1, finished ? home : 0, finished ? away : 0, finished,
                        false, finished ? Map.of() : Map.of(Selection.OVER, at.isAfter(T0) ? accepted : 190), Sport.BASKETBALL, 155, ""));
            }
        };
        BettingService betting = new BettingService(feed, new InMemoryBetStore(clock, Duration.ofHours(1), 1), clock);
        betting.place("u", UUID.randomUUID().toString(), "0-1", Selection.OVER, 190, 10, true);
        now[0] = T0.plusSeconds(120);
        return betting.bets("u").getFirst().status();
    }

    @Test
    void aTotalIsSettledOnTheLineStruckWithTheBet() {
        assertEquals(Bet.Status.WON, over(80, 76));
        assertEquals(Bet.Status.LOST, over(78, 76));
    }

    @Test
    void aHigherPriceTakenOnTheWayLeavesTheLineAlone() {
        assertEquals(Bet.Status.WON, over(80, 76, 210));
        assertEquals(Bet.Status.LOST, over(78, 76, 210));
    }
}
