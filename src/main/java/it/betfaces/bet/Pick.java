package it.betfaces.bet;

import it.betfaces.feed.Selection;

/** What the player asks for: an outcome of a match at the price seen, in hundredths. */
public record Pick(String matchId, Selection selection, int odds) {
}
