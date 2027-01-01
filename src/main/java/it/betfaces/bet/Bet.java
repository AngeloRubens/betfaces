package it.betfaces.bet;

import java.io.Serializable;
import java.math.BigInteger;
import java.time.Instant;
import java.util.List;

import it.betfaces.feed.Selection;

/**
 * A single (one leg) or an accumulator (several, on different matches): it pays the product of the
 * odds, and only if every leg wins. {@code stake} is in play tokens. With {@code takeHigher} a price
 * that rises before acceptance is given to the player.
 */
public record Bet(String key, List<Leg> legs, long stake, Instant acceptAt, Status status, boolean takeHigher) implements Serializable {

    public static final int MAX_LEGS = 8;
    /** The most a bet can pay: an accumulator's product grows without limit. */
    public static final long MAX_PAYOUT = 100_000;

    public enum Status {
        /** Waiting for the live acceptance delay. */
        PENDING,
        ACCEPTED,
        /** Odds moved or a market closed before acceptance: the stake went back. */
        REJECTED,
        WON,
        LOST
    }

    public Bet {
        legs = List.copyOf(legs);
    }

    /** A single. */
    public Bet(String key, String matchId, String label, Selection selection, int odds, long stake,
               Instant acceptAt, Status status) {
        this(key, List.of(new Leg(matchId, label, selection, odds)), stake, acceptAt, status, false);
    }

    /** The total odds in hundredths, rounded down. */
    public long odds() {
        return product().divide(BigInteger.valueOf(100).pow(legs.size() - 1)).longValueExact();
    }

    /** Whole tokens, rounded down once, on the exact product. */
    public long payout() {
        return product().multiply(BigInteger.valueOf(stake))
                .divide(BigInteger.valueOf(100).pow(legs.size()))
                .min(BigInteger.valueOf(MAX_PAYOUT))
                .longValueExact();
    }

    private BigInteger product() {
        return legs.stream().map(leg -> BigInteger.valueOf(leg.odds())).reduce(BigInteger.ONE, BigInteger::multiply);
    }

    Bet withStatus(Status newStatus) {
        return new Bet(key, legs, stake, acceptAt, newStatus, takeHigher);
    }

    Bet acceptedWith(List<Leg> struck) {
        return new Bet(key, struck, stake, acceptAt, Status.ACCEPTED, takeHigher);
    }
}
