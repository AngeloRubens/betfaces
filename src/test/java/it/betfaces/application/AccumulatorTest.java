package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;
import it.betfaces.infrastructure.feed.SimulatedFeed;

class AccumulatorTest {

    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    /** Price of the home win by match; a match without one is suspended. */
    private final Map<String, Integer> prices = new HashMap<>();
    /** Home goals of the finished matches: the away side never scores. */
    private final Map<String, Integer> results = new HashMap<>();

    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) { return List.of(); }

        @Override public Optional<Match> match(String id, Instant at) {
            boolean finished = results.containsKey(id);
            Integer price = prices.get(id);
            Map<Selection, Integer> odds = finished || price == null ? Map.of() : Map.of(Selection.HOME, price);
            return Optional.of(new Match(id, 0, "a", "b", 1, results.getOrDefault(id, 0), 0, finished, false, odds));
        }
    };

    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(1), 10);
    private final BettingService service = new BettingService(feed, store, clock);

    private List<Pick> picks(int... odds) {
        List<Pick> picks = new ArrayList<>();
        for (int i = 0; i < odds.length; i++) {
            prices.put("m" + i, odds[i]);
            picks.add(new Pick("m" + i, Selection.HOME, odds[i]));
        }
        return picks;
    }

    private BettingService.Result place(List<Pick> picks, long stake) {
        return service.place("u", UUID.randomUUID().toString(), picks, stake, false);
    }

    private Bet latest() {
        now = now.plusSeconds(5);
        return service.bets("u").getFirst();
    }

    @Test
    void paysTheExactProductRoundedDownOnce() {
        assertEquals(BettingService.Result.PLACED, place(picks(133, 133, 133), 100));
        // 1.33^3 = 2.352637: rounding each step would lose tokens.
        assertEquals(235, latest().odds());
        results.putAll(Map.of("m0", 1, "m1", 1, "m2", 1));
        assertEquals(Bet.Status.WON, latest().status());
        assertEquals(900 + 235, service.balance("u"));
    }

    @Test
    void waitsForEveryLegToWin() {
        assertEquals(BettingService.Result.PLACED, place(picks(200, 300), 10));
        latest();
        results.put("m0", 1);
        assertEquals(Bet.Status.ACCEPTED, latest().status());
        results.put("m1", 2);
        assertEquals(Bet.Status.WON, latest().status());
        assertEquals(1050, service.balance("u"));
    }

    @Test
    void isLostAsSoonAsOneLegIs() {
        assertEquals(BettingService.Result.PLACED, place(picks(200, 300), 10));
        latest();
        results.put("m1", 0);
        assertEquals(Bet.Status.LOST, latest().status());
        assertEquals(990, service.balance("u"));
    }

    @Test
    void oneMovedOrClosedLegRejectsTheWholeBet() {
        assertEquals(BettingService.Result.PLACED, place(picks(200, 300), 10));
        prices.put("m1", 400);
        assertEquals(Bet.Status.REJECTED, latest().status());
        assertEquals(BettingService.Result.PLACED, place(picks(200, 300), 10));
        prices.remove("m1");
        assertEquals(Bet.Status.REJECTED, latest().status());
        assertEquals(1000, service.balance("u"));
    }

    @Test
    void oneStalePriceOrClosedMarketRefusesTheSlip() {
        List<Pick> picks = picks(200, 300);
        prices.put("m1", 310);
        assertEquals(BettingService.Result.ODDS_CHANGED, place(picks, 10));
        prices.remove("m1");
        assertEquals(BettingService.Result.MARKET_CLOSED, place(picks, 10));
        assertEquals(1000, service.balance("u"));
    }

    @Test
    void takesTheHigherPriceOfEachLeg() {
        List<Pick> picks = picks(200, 300);
        prices.put("m0", 220);
        assertEquals(BettingService.Result.PLACED,
                service.place("u", UUID.randomUUID().toString(), picks, 10, true));
        prices.put("m1", 450);
        assertEquals(990, latest().odds());
    }

    @Test
    void refusesTwoPicksOnOneMatchAndMoreThanEight() {
        List<Pick> twice = new ArrayList<>(picks(200));
        twice.add(twice.getFirst());
        assertEquals(BettingService.Result.INVALID, place(twice, 10));
        assertEquals(BettingService.Result.INVALID, place(picks(200, 200, 200, 200, 200, 200, 200, 200, 200), 10));
        assertEquals(BettingService.Result.INVALID, place(List.of(), 10));
        assertEquals(BettingService.Result.PLACED, place(picks(200, 200, 200, 200, 200, 200, 200, 200), 10));
    }

    @Test
    void oneMatchWrittenInAnotherWayIsStillOneMatch() {
        SimulatedFeed real = new SimulatedFeed(2026, 20);
        BettingService betting = new BettingService(real, store, clock);
        Match match = real.matches(now).stream().filter(m -> m.odds().containsKey(Selection.HOME)).findFirst().orElseThrow();
        int price = match.odds().get(Selection.HOME);
        String[] id = match.id().split("-");
        for (String other : List.of(id[0] + "-0" + id[1], id[0] + "-+" + id[1], "0" + match.id())) {
            assertEquals(BettingService.Result.INVALID, betting.place("u", UUID.randomUUID().toString(),
                    List.of(new Pick(match.id(), Selection.HOME, price), new Pick(other, Selection.HOME, price)), 10, false), other);
        }
        assertEquals(1000, store.balance("u"));
    }

    @Test
    void theStakeMultipliesTheExactProductNotTheRoundedOdds() {
        assertEquals(BettingService.Result.PLACED, place(picks(133, 133, 133), 500));
        assertEquals(1176, latest().payout()); // 2.352637 * 500, where 2.35 * 500 is 1175
    }

    @Test
    void aStalePriceOnTheFirstLegIsNotHiddenByTheLast() {
        List<Pick> picks = picks(200, 300);
        prices.put("m0", 210);
        assertEquals(BettingService.Result.ODDS_CHANGED, place(picks, 10));
    }

    @Test
    void capsWhatABetCanPay() {
        assertEquals(BettingService.Result.PLACED,
                place(picks(10_000, 10_000, 10_000, 10_000, 10_000, 10_000, 10_000, 10_000), 500));
        assertEquals(Bet.MAX_PAYOUT, latest().payout());
    }

    @Test
    void aReplayIsRecognisedInAnyOrderButNotForOtherOutcomes() {
        List<Pick> picks = picks(200, 300);
        String key = UUID.randomUUID().toString();
        assertEquals(BettingService.Result.PLACED, service.place("u", key, picks, 10, false));
        assertEquals(BettingService.Result.DUPLICATE, service.place("u", key, picks.reversed(), 10, false));
        assertEquals(BettingService.Result.INVALID, service.place("u", key, picks.subList(0, 1), 10, false));
        assertEquals(990, service.balance("u"));
    }
}
