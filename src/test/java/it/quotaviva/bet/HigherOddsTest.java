package it.quotaviva.bet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import it.quotaviva.feed.Match;
import it.quotaviva.feed.OddsFeed;
import it.quotaviva.feed.Selection;

import org.junit.jupiter.api.Test;

class HigherOddsTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");

    private Instant now = START;
    private int quoted = 200;
    private int later = 200;

    private final Clock clock = new Clock() {
        @Override public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    /** One match: {@code quoted} at the start, {@code later} from the next instant on. */
    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) {
            return List.of(match("0-1", at).orElseThrow());
        }

        @Override public Optional<Match> match(String id, Instant at) {
            int price = at.isAfter(START) ? later : quoted;
            return Optional.of(new Match(id, 0, "a", "b", 1, 0, 0, false, false, Map.of(Selection.HOME, price)));
        }
    };

    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(1), 10);
    private final BettingService service = new BettingService(feed, store, clock);

    private BettingService.Result place(boolean takeHigher) {
        return service.place("u", UUID.randomUUID().toString(), "0-1", Selection.HOME, 200, 10, takeHigher);
    }

    private Bet resolved() {
        now = START.plusSeconds(5);
        return service.bets("u").getFirst();
    }

    @Test
    void aHigherPriceAtPlacementIsTakenOnlyOnRequest() {
        quoted = 230;
        later = 230;
        assertEquals(BettingService.Result.ODDS_CHANGED, place(false));
        assertEquals(BettingService.Result.PLACED, place(true));
        assertEquals(230, resolved().odds());
    }

    @Test
    void aSmallMoveAtPlacementIsToleratedAtTheServersPrice() {
        quoted = 190;
        later = 190;
        assertEquals(BettingService.Result.PLACED, place(false));
        assertEquals(190, resolved().odds());
        now = START;
        quoted = 210;
        assertEquals(BettingService.Result.PLACED, place(false));
        assertEquals(210, service.bets("u").getFirst().odds());
    }

    @Test
    void aBiggerMoveAtPlacementIsRefused() {
        quoted = 211;
        assertEquals(BettingService.Result.ODDS_CHANGED, place(false));
        quoted = 189;
        assertEquals(BettingService.Result.ODDS_CHANGED, place(false));
    }

    @Test
    void theOptionDoesNotWidenTheToleranceDownwards() {
        quoted = 189;
        assertEquals(BettingService.Result.ODDS_CHANGED, place(true));
    }

    @Test
    void aPriceThatRisesBeforeAcceptanceGoesToThePlayer() {
        assertEquals(BettingService.Result.PLACED, place(true));
        later = 260;
        Bet bet = resolved();
        assertEquals(Bet.Status.ACCEPTED, bet.status());
        assertEquals(260, bet.odds());
        assertEquals(990, service.balance("u"));
    }

    @Test
    void withoutTheOptionABigRiseIsStillRejected() {
        assertEquals(BettingService.Result.PLACED, place(false));
        later = 260;
        assertEquals(Bet.Status.REJECTED, resolved().status());
        assertEquals(1000, service.balance("u"));
    }

    @Test
    void theOptionDoesNotSaveABetWhoseOddsFell() {
        assertEquals(BettingService.Result.PLACED, place(true));
        later = 150;
        assertEquals(Bet.Status.REJECTED, resolved().status());
    }

    @Test
    void onlyAPendingBetCanBeAccepted() {
        assertEquals(BettingService.Result.PLACED, place(false));
        String key = resolved().key();
        assertFalse(store.accept("u", key, List.of(new Leg("0-1", "a - b", Selection.HOME, 900))));
        assertEquals(200, store.bets("u").getFirst().odds());
    }

    @Test
    void theBetStartsFromTheHigherPriceTaken() {
        quoted = 230;
        later = 225;
        assertEquals(BettingService.Result.PLACED, place(true));
        assertEquals(230, resolved().odds());
    }
}
