package it.quotaviva.bet;

import java.time.Instant;

import it.quotaviva.feed.Selection;

/**
 * A bet. {@code stake} is in play tokens, {@code odds} in hundredths, {@code label} names the match.
 * With {@code takeHigher} a price that rises before acceptance is given to the player.
 */
public record Bet(String key, String matchId, String label, Selection selection, int odds, long stake,
                  Instant acceptAt, Status status, boolean takeHigher) {

    public Bet(String key, String matchId, String label, Selection selection, int odds, long stake,
               Instant acceptAt, Status status) {
        this(key, matchId, label, selection, odds, stake, acceptAt, status, false);
    }

    public enum Status {
        /** Waiting for the live acceptance delay. */
        PENDING,
        ACCEPTED,
        /** Odds moved or the market closed before acceptance: the stake went back. */
        REJECTED,
        WON,
        LOST
    }

    public long payout() {
        return stake * odds / 100;
    }

    Bet withStatus(Status newStatus) {
        return new Bet(key, matchId, label, selection, odds, stake, acceptAt, newStatus, takeHigher);
    }

    Bet acceptedAt(int price) {
        return new Bet(key, matchId, label, selection, price, stake, acceptAt, Status.ACCEPTED, takeHigher);
    }
}
