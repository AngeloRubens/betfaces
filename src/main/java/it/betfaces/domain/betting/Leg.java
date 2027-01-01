package it.betfaces.domain.betting;

import java.io.Serializable;

import it.betfaces.domain.feed.Selection;

/** One outcome of a bet: {@code odds} in hundredths, {@code label} names the match, {@code line} as struck. */
public record Leg(String matchId, String label, Selection selection, int odds, int line) implements Serializable {

    public Leg(String matchId, String label, Selection selection, int odds) {
        this(matchId, label, selection, odds, Selection.GOALS_LINE);
    }

    public Leg at(int price) {
        return new Leg(matchId, label, selection, price, line);
    }
}
