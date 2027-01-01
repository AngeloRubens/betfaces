package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.infrastructure.feed.SimulatedFeed;

class NextChangeTest {

    private Instant now = Instant.ofEpochSecond(4_000_000L * 420 + 30); // half a minute into a match

    /** The match ends between reading the bets and asking when to look again. */
    @Test
    void anOpenBetAlwaysHasATimeToLookAgain() {
        Clock clock = new Clock() {
            @Override public Instant instant() {
                return now;
            }

            @Override public ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override public Clock withZone(ZoneId zone) {
                return this;
            }
        };
        SimulatedFeed feed = new SimulatedFeed(2026, 1);
        InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(1), 1);
        BettingService betting = new BettingService(feed, store, clock);
        Match match = feed.matches(now).getFirst();
        store.place("u", new Bet("k", match.id(), "a - b", Selection.HOME, 200, 10, now, Bet.Status.ACCEPTED));
        now = feed.earliestEnd(match.id(), now).orElseThrow().minusSeconds(1);
        Bet open = betting.bets("u").getFirst();
        assertEquals(Bet.Status.ACCEPTED, open.status());
        assertEquals(now.plusSeconds(1), betting.nextChange(open).orElseThrow());
        now = now.plusSeconds(1);
        assertTrue(betting.nextChange(open).orElseThrow().isAfter(now));
        now = now.plusSeconds(1);
        assertTrue(betting.nextChange(betting.bets("u").getFirst()).isEmpty(), "settled: nothing more to ask");
    }
}
