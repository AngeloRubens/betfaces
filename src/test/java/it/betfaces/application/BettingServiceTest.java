package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import it.betfaces.infrastructure.store.InMemoryBetStoreTest;
import it.betfaces.domain.betting.Bet;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.feed.Selection;

class BettingServiceTest {

    private final InMemoryBetStoreTest.MutableClock clock = new InMemoryBetStoreTest.MutableClock();
    private final Instant start = clock.now;
    private final String key = UUID.randomUUID().toString();

    /** Odds are 2.00 until {@code change}, then 3.00; the match ends 2-0 one minute after the start. */
    private BettingService service(Duration change) {
        OddsFeed feed = new OddsFeed() {
            @Override
            public List<Match> matches(Instant at) {
                return List.of(match("0-1", at).orElseThrow());
            }

            @Override
            public Optional<Match> match(String id, Instant at) {
                if (!"0-1".equals(id)) {
                    return Optional.empty();
                }
                boolean over = !at.isBefore(start.plusSeconds(60));
                int price = at.isBefore(start.plus(change)) ? 200 : 300;
                return Optional.of(new Match(id, 0, "a", "b", 1, over ? 2 : 0, 0, over, false,
                        over ? Map.of() : Map.of(Selection.HOME, price, Selection.AWAY, price)));
            }
        };
        return new BettingService(feed, new InMemoryBetStore(clock, Duration.ofHours(1), 10), clock);
    }

    @Test
    void acceptedBetIsPaidOnceWhenItWins() {
        BettingService service = service(Duration.ofSeconds(30));
        assertEquals(BettingService.Result.PLACED, service.place("u", key, "0-1", Selection.HOME, 200, 100));
        assertEquals(Bet.Status.PENDING, service.bets("u").getFirst().status());
        clock.now = start.plusSeconds(5);
        assertEquals(Bet.Status.ACCEPTED, service.bets("u").getFirst().status());
        clock.now = start.plusSeconds(61);
        service.bets("u");
        assertEquals(Bet.Status.WON, service.bets("u").getFirst().status());
        assertEquals(1100, service.balance("u"));
    }

    @Test
    void losingBetPaysNothingEvenIfFirstLookedAtAfterTheEnd() {
        BettingService service = service(Duration.ofSeconds(30));
        service.place("u", key, "0-1", Selection.AWAY, 200, 100);
        clock.now = start.plusSeconds(600);
        assertEquals(Bet.Status.LOST, service.bets("u").getFirst().status());
        assertEquals(900, service.balance("u"));
    }

    @Test
    void oddsMovingDuringTheDelayRejectAndRefund() {
        BettingService service = service(Duration.ofSeconds(2));
        service.place("u", key, "0-1", Selection.HOME, 200, 100);
        clock.now = start.plusSeconds(10);
        assertEquals(Bet.Status.REJECTED, service.bets("u").getFirst().status());
        assertEquals(1000, service.balance("u"));
    }

    @Test
    void replayAfterAnOddsChangeIsStillADuplicate() {
        BettingService service = service(Duration.ofSeconds(2));
        service.place("u", key, "0-1", Selection.HOME, 200, 100);
        clock.now = start.plusSeconds(3);
        assertEquals(BettingService.Result.DUPLICATE, service.place("u", key, "0-1", Selection.HOME, 200, 100));
        assertEquals(900, service.balance("u"));
    }

    @Test
    void staleClosedAndForgedSlipsAreRefused() {
        BettingService service = service(Duration.ofSeconds(30));
        assertEquals(BettingService.Result.ODDS_CHANGED, service.place("u", key, "0-1", Selection.HOME, 999, 100));
        assertEquals(BettingService.Result.MARKET_CLOSED, service.place("u", key, "0-1", Selection.DRAW, 200, 100));
        assertEquals(BettingService.Result.MARKET_CLOSED, service.place("u", key, "7-7", Selection.HOME, 200, 100));
        assertEquals(BettingService.Result.INVALID, service.place("u", "nope", "0-1", Selection.HOME, 200, 100));
        assertEquals(BettingService.Result.INVALID, service.place("u", key, "0-1", null, 200, 100));
        assertEquals(BettingService.Result.INVALID, service.place("u", key, "0-1", Selection.HOME, 200, 0));
        assertEquals(BettingService.Result.INVALID,
                service.place("u", key, "0-1", Selection.HOME, 200, BettingService.MAX_STAKE + 1));
        assertEquals(1000, service.balance("u"));
    }
}
