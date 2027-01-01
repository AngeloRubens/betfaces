package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.reward.Offer;
import it.betfaces.domain.feed.Selection;

class RewardsTest {

    private static final Instant T0 = Instant.parse("2026-01-01T12:00:00Z");

    private static final class Time extends Clock {
        Instant now = T0;

        @Override public Instant instant() {
            return now;
        }

        @Override public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    /** Every match is won at home, and over a minute after the start. */
    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) {
            return List.of();
        }

        @Override public Optional<Match> match(String id, Instant at) {
            boolean over = !at.isBefore(T0.plusSeconds(60));
            return Optional.of(new Match(id, 0, "a", "b", 1, over ? 1 : 0, 0, over, false,
                    over ? Map.of() : Map.of(Selection.HOME, 200)));
        }
    };

    private final Time clock = new Time();
    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(48), 3);
    private final BettingService betting = new BettingService(feed, store, clock);
    private final Rewards rewards = new Rewards(betting, store, clock);

    private Rewards.Result claim(String user, Offer.Kind kind, String code) {
        return rewards.claim(user, Rewards.find(kind, code));
    }

    @Test
    void eachBonusAndCouponIsGivenOnce() {
        assertEquals(Rewards.Result.GRANTED, claim("u", Offer.Kind.WELCOME, ""));
        assertEquals(Rewards.Result.ALREADY_CLAIMED, claim("u", Offer.Kind.WELCOME, "other"));
        assertEquals(Rewards.Result.GRANTED, claim("u", Offer.Kind.COUPON, " faces25 "));
        assertEquals(Rewards.Result.ALREADY_CLAIMED, claim("u", Offer.Kind.COUPON, "FACES25"));
        assertNull(Rewards.find(Offer.Kind.COUPON, "FACES26"));
        assertNull(Rewards.find(Offer.Kind.COUPON, null));
        assertEquals(1_225, store.balance("u"));
    }

    @Test
    void theDailyBonusComesBackTheNextDayWithoutPilingUp() {
        for (int day = 0; day < 3; day++) {
            assertEquals(Rewards.Result.GRANTED, claim("u", Offer.Kind.DAILY, ""));
            assertEquals(Rewards.Result.ALREADY_CLAIMED, claim("u", Offer.Kind.DAILY, ""));
            clock.now = clock.now.plus(Duration.ofDays(1));
        }
        assertEquals(1_150, store.balance("u"));
        assertEquals(1, store.claims("u").size());
    }

    @Test
    void manyRequestsAtOnceAreGivenOneReward() throws Exception {
        try (var pool = Executors.newFixedThreadPool(8)) {
            var results = pool.invokeAll(IntStream.range(0, 200)
                    .<java.util.concurrent.Callable<Rewards.Result>>mapToObj(
                            i -> () -> claim("u", Offer.Kind.WELCOME, "")).toList());
            long granted = 0;
            for (var result : results) {
                granted += result.get() == Rewards.Result.GRANTED ? 1 : 0;
            }
            assertEquals(1, granted);
        }
        assertEquals(1_200, store.balance("u"));
    }

    @Test
    void anEarlierDayCannotReopenTheDailyBonus() {
        assertEquals(BetStore.Grant.GRANTED, store.grant("u", "daily:2026-01-02", 50));
        assertEquals(BetStore.Grant.ALREADY, store.grant("u", "daily:2026-01-01", 50));
        assertEquals(BetStore.Grant.ALREADY, store.grant("u", "daily:2026-01-02", 50));
        assertEquals(1_050, store.balance("u"));
    }

    @Test
    void aPrizeIsStillDueWhenTheHistoryHasForgottenTheWin() {
        betting.place("u", "00000000-0000-4000-8000-000000000001", "0-1", Selection.HOME, 200, 10);
        clock.now = T0.plusSeconds(120);
        assertEquals(1, betting.bets("u").size());
        for (int i = 0; i <= InMemoryBetStore.MAX_HISTORY; i++) {
            Bet lost = new Bet("lost" + i, "0-1", "a - b", Selection.AWAY, 200, 1, T0, Bet.Status.ACCEPTED);
            assertEquals(BetStore.Placement.PLACED, store.place("u", lost));
            betting.bets("u");
        }
        assertEquals(0, betting.bets("u").stream().filter(bet -> bet.status() == Bet.Status.WON).count());
        assertEquals(Rewards.Result.GRANTED, claim("u", Offer.Kind.PRIZE, Rewards.FIRST_WIN));
        assertEquals(Rewards.Result.NOT_ELIGIBLE, claim("u", Offer.Kind.PRIZE, Rewards.ACCUMULATOR_WIN));
    }

    @Test
    void newPlayersBeyondTheLimitAreTurnedAway() {
        for (int i = 0; i < 3; i++) {
            assertEquals(Rewards.Result.GRANTED, claim("u" + i, Offer.Kind.WELCOME, ""));
        }
        assertEquals(Rewards.Result.STORE_FULL, claim("late", Offer.Kind.WELCOME, ""));
    }

    @Test
    void aPrizeNeedsTheWinItIsNamedAfter() {
        assertEquals(Rewards.Result.NOT_ELIGIBLE, claim("u", Offer.Kind.PRIZE, Rewards.FIRST_WIN));
        betting.place("u", "00000000-0000-4000-8000-000000000001", "0-1", Selection.HOME, 200, 10);
        clock.now = T0.plusSeconds(120);
        assertEquals(Rewards.Result.GRANTED, claim("u", Offer.Kind.PRIZE, Rewards.FIRST_WIN));
        assertEquals(Rewards.Result.ALREADY_CLAIMED, claim("u", Offer.Kind.PRIZE, Rewards.FIRST_WIN));
        assertEquals(Rewards.Result.NOT_ELIGIBLE, claim("u", Offer.Kind.PRIZE, Rewards.ACCUMULATOR_WIN));
        assertEquals(1_060, store.balance("u"));
    }
}
