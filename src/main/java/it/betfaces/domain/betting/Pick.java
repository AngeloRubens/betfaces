package it.betfaces.domain.betting;

import java.io.Serializable;
import java.util.Arrays;
import java.util.Optional;

import it.betfaces.domain.feed.Selection;

/** What the player asks for: an outcome of a match at the price seen, in hundredths. */
public record Pick(String matchId, Selection selection, int odds) implements Serializable {

    /** No price comes near it. */
    public static final int MAX_ODDS = 999_999;

    /** A pick as written by a client; empty for an unknown outcome or odds no price can have. */
    public static Optional<Pick> of(String matchId, String selection, long odds) {
        return Arrays.stream(Selection.values())
                .filter(candidate -> candidate.name().equals(selection) && matchId != null
                        && odds >= 0 && odds <= MAX_ODDS)
                .findFirst().map(found -> new Pick(matchId, found, (int) odds));
    }
}
