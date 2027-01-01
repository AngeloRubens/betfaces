package it.betfaces.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.domain.betting.Leg;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;

/**
 * Betting rules. There is no scheduler: pending bets are resolved and finished ones settled when
 * their owner next looks at them. The feed can answer for any instant, so the outcome does not
 * depend on when, or on which node, that happens.
 */
public final class BettingService {

    public static final Duration ACCEPTANCE_DELAY = Duration.ofSeconds(4);
    public static final long MAX_STAKE = 500;
    /** When to look again at a bet whose matches are all over. */
    private static final int ENDED_MEANWHILE_SECONDS = 2;
    /** A pending bet is accepted while the price stays within this percentage of the one quoted. */
    static final int TOLERANCE_PERCENT = 5;

    public enum Result {
        PLACED, DUPLICATE, ODDS_CHANGED, MARKET_CLOSED, INVALID, INSUFFICIENT_FUNDS, TOO_MANY_OPEN, STORE_FULL
    }

    private final OddsFeed feed;
    private final BetStore store;
    private final Clock clock;

    public BettingService(OddsFeed feed, BetStore store, Clock clock) {
        this.feed = feed;
        this.store = store;
        this.clock = clock;
    }

    /** A single at the price seen. */
    public Result place(String user, String key, String matchId, Selection selection, int odds, long stake) {
        return place(user, key, matchId, selection, odds, stake, false);
    }

    public Result place(String user, String key, String matchId, Selection selection, int odds, long stake,
                        boolean takeHigher) {
        return place(user, key, List.of(new Pick(matchId, selection, odds)), stake, takeHigher);
    }

    /**
     * @param key idempotency key chosen by the client for this bet slip
     * @param picks one for a single, up to {@link Bet#MAX_LEGS} on different matches for an accumulator
     * @param takeHigher the player takes a higher price than the one seen, never a lower one
     */
    public Result place(String user, String key, List<Pick> picks, long stake, boolean takeHigher) {
        if (!isUuid(key) || !isValid(picks) || !isStake(stake)) {
            return Result.INVALID;
        }
        // A replayed POST must report success even if the odds have moved since.
        for (Bet bet : bets(user)) {
            if (bet.key().equals(key)) {
                return bet.stake() == stake && sameOutcomes(bet, picks) ? Result.DUPLICATE : Result.INVALID;
            }
        }
        Instant now = clock.instant();
        List<Leg> legs = new ArrayList<>();
        boolean changed = false;
        for (Pick pick : picks) {
            Match match = feed.match(pick.matchId(), now).orElse(null);
            if (match == null || !match.odds().containsKey(pick.selection())) {
                return Result.MARKET_CLOSED;
            }
            int current = match.odds().get(pick.selection());
            changed |= !takes(current, pick.odds(), takeHigher);
            legs.add(new Leg(match.id(), match.home() + " - " + match.away(), pick.selection(), current, match.line()));
        }
        // Never two on the same match: their outcomes are linked. Compared on the feed's own ids,
        // because the client can write one match in several ways ("0-7", "0-07").
        if (legs.stream().map(Leg::matchId).distinct().count() != legs.size()) {
            return Result.INVALID;
        }
        if (changed) {
            return Result.ODDS_CHANGED;
        }
        Bet bet = new Bet(key, legs, stake, now.plus(ACCEPTANCE_DELAY), Bet.Status.PENDING, takeHigher);
        return switch (store.place(user, bet)) {
            case PLACED -> Result.PLACED;
            case DUPLICATE -> Result.DUPLICATE;
            case INSUFFICIENT_FUNDS -> Result.INSUFFICIENT_FUNDS;
            case TOO_MANY_OPEN -> Result.TOO_MANY_OPEN;
            case STORE_FULL -> Result.STORE_FULL;
        };
    }

    /** Whether a bet asked at {@code seen} may be struck at {@code current}: the one rule for quoting and placing. */
    public static boolean takes(int current, int seen, boolean takeHigher) {
        return current == seen || takeHigher && current > seen;
    }

    /** What may be staked, on a bet placed or on a slip being looked at. */
    public static boolean isStake(long stake) {
        return stake >= 1 && stake <= MAX_STAKE;
    }

    /** At least one pick, and not too many. */
    private static boolean isValid(List<Pick> picks) {
        return picks != null && !picks.isEmpty() && picks.size() <= Bet.MAX_LEGS
                && picks.stream().allMatch(pick -> pick.matchId() != null && pick.selection() != null);
    }

    private static boolean sameOutcomes(Bet bet, List<Pick> picks) {
        return bet.legs().size() == picks.size() && picks.stream().allMatch(pick -> bet.legs().stream()
                .anyMatch(leg -> leg.matchId().equals(pick.matchId()) && leg.selection() == pick.selection()));
    }

    public long balance(String user) {
        return store.balance(user);
    }

    /**
     * The earliest an accepted bet can be settled further: when one of its matches can first end, or
     * shortly if none is being played any more. They may have ended since the bets were read, and an open
     * bet that says nothing would be looked at no more.
     */
    public Optional<Instant> nextChange(Bet bet) {
        if (bet.status() != Bet.Status.ACCEPTED) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return bet.legs().stream().map(leg -> feed.earliestEnd(leg.matchId(), now)).flatMap(Optional::stream)
                .min(Comparator.naturalOrder()).or(() -> Optional.of(now.plusSeconds(ENDED_MEANWHILE_SECONDS)));
    }

    /** The user's bets after bringing each one up to date. */
    public List<Bet> bets(String user) {
        Instant now = clock.instant();
        for (Bet bet : store.bets(user)) {
            if (bet.status() == Bet.Status.PENDING && !now.isBefore(bet.acceptAt())) {
                resolve(user, bet);
            }
        }
        for (Bet bet : store.bets(user)) {
            if (bet.status() == Bet.Status.ACCEPTED) {
                settle(user, bet, now);
            }
        }
        return store.bets(user);
    }

    /** All legs or none: one market closed or moved too far rejects the whole bet. */
    private void resolve(String user, Bet bet) {
        List<Leg> struck = new ArrayList<>();
        for (Leg leg : bet.legs()) {
            // Null when the market is not on offer at the instant of acceptance.
            Integer price = feed.match(leg.matchId(), bet.acceptAt())
                    .map(match -> match.odds().get(leg.selection()))
                    .orElse(null);
            if (price != null && bet.takeHigher() && price > leg.odds()) {
                struck.add(leg.at(price));
            }
            else if (price != null && Math.abs(price - leg.odds()) * 100 <= leg.odds() * TOLERANCE_PERCENT) {
                struck.add(leg);
            }
            else {
                store.transition(user, bet.key(), Bet.Status.PENDING, Bet.Status.REJECTED, bet.stake());
                return;
            }
        }
        store.accept(user, bet.key(), struck);
    }

    /** Lost as soon as one leg is, won when the last one has been. */
    private void settle(String user, Bet bet, Instant now) {
        boolean open = false;
        for (Leg leg : bet.legs()) {
            Match match = feed.match(leg.matchId(), now).filter(Match::finished).orElse(null);
            if (match == null) {
                open = true;
            }
            else if (!leg.selection().wins(match.homeGoals(), match.awayGoals(), leg.line())) {
                store.transition(user, bet.key(), Bet.Status.ACCEPTED, Bet.Status.LOST, 0);
                return;
            }
        }
        if (!open) {
            store.transition(user, bet.key(), Bet.Status.ACCEPTED, Bet.Status.WON, bet.payout());
        }
    }

    private static boolean isUuid(String value) {
        if (value == null || value.length() != 36) {
            return false;
        }
        try {
            UUID.fromString(value);
            return true;
        }
        catch (IllegalArgumentException e) {
            return false;
        }
    }
}
