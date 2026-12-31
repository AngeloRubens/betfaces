package it.quotaviva.bet;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import it.quotaviva.feed.Match;
import it.quotaviva.feed.OddsFeed;
import it.quotaviva.feed.Selection;

/**
 * Betting rules. There is no scheduler: pending bets are resolved and finished ones settled when
 * their owner next looks at them. The feed can answer for any instant, so the outcome does not
 * depend on when, or on which node, that happens.
 */
public final class BettingService {

    public static final Duration ACCEPTANCE_DELAY = Duration.ofSeconds(4);
    public static final long MAX_STAKE = 500;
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

    /**
     * @param key idempotency key chosen by the client for this bet slip
     * @param odds the odds the client saw, in hundredths
     */
    public Result place(String user, String key, String matchId, Selection selection, int odds, long stake) {
        return place(user, key, matchId, selection, odds, stake, false);
    }

    /**
     * @param takeHigher the player takes a higher price than the one seen, never a lower one
     */
    public Result place(String user, String key, String matchId, Selection selection, int odds, long stake,
                        boolean takeHigher) {
        if (!isUuid(key) || selection == null || stake < 1 || stake > MAX_STAKE) {
            return Result.INVALID;
        }
        // A replayed POST must report success even if the odds have moved since.
        for (Bet bet : bets(user)) {
            if (bet.key().equals(key)) {
                boolean same = bet.selection() == selection && bet.stake() == stake
                        && bet.matchId().equals(matchId);
                return same ? Result.DUPLICATE : Result.INVALID;
            }
        }
        Instant now = clock.instant();
        Match match = feed.match(matchId, now).orElse(null);
        if (match == null || !match.odds().containsKey(selection)) {
            return Result.MARKET_CLOSED;
        }
        int current = match.odds().get(selection);
        if (current != odds && !(takeHigher && current > odds)) {
            return Result.ODDS_CHANGED;
        }
        Bet bet = new Bet(key, match.id(), match.home() + " - " + match.away(), selection, current, stake,
                now.plus(ACCEPTANCE_DELAY), Bet.Status.PENDING, takeHigher);
        return switch (store.place(user, bet)) {
            case PLACED -> Result.PLACED;
            case DUPLICATE -> Result.DUPLICATE;
            case INSUFFICIENT_FUNDS -> Result.INSUFFICIENT_FUNDS;
            case TOO_MANY_OPEN -> Result.TOO_MANY_OPEN;
            case STORE_FULL -> Result.STORE_FULL;
        };
    }

    public long balance(String user) {
        return store.balance(user);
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

    private void resolve(String user, Bet bet) {
        // Null when the market is not on offer at the instant of acceptance.
        Integer price = feed.match(bet.matchId(), bet.acceptAt())
                .map(match -> match.odds().get(bet.selection()))
                .orElse(null);
        if (price != null && bet.takeHigher() && price > bet.odds()) {
            store.accept(user, bet.key(), price);
        }
        else if (price != null && Math.abs(price - bet.odds()) * 100 <= bet.odds() * TOLERANCE_PERCENT) {
            store.transition(user, bet.key(), Bet.Status.PENDING, Bet.Status.ACCEPTED, 0);
        }
        else {
            store.transition(user, bet.key(), Bet.Status.PENDING, Bet.Status.REJECTED, bet.stake());
        }
    }

    private void settle(String user, Bet bet, Instant now) {
        feed.match(bet.matchId(), now).filter(Match::finished).ifPresent(match -> {
            boolean won = bet.selection().wins(match.homeGoals(), match.awayGoals());
            store.transition(user, bet.key(), Bet.Status.ACCEPTED,
                    won ? Bet.Status.WON : Bet.Status.LOST, won ? bet.payout() : 0);
        });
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
