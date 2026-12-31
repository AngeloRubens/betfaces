package it.quotaviva.bet;

import it.quotaviva.feed.Selection;

/** What the player asks for: an outcome of a match at the price seen, in hundredths. */
public record Pick(String matchId, Selection selection, int odds) {
}
