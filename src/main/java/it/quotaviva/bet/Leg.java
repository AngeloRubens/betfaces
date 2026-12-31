package it.quotaviva.bet;

import it.quotaviva.feed.Selection;

/** One outcome of a bet: {@code odds} in hundredths, {@code label} names the match. */
public record Leg(String matchId, String label, Selection selection, int odds) {

    Leg at(int price) {
        return new Leg(matchId, label, selection, price);
    }
}
