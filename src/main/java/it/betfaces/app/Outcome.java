package it.betfaces.app;

/** What became of a request to bet. */
public enum Outcome {
    PLACED, DUPLICATE, ODDS_CHANGED, MARKET_CLOSED, NO_PICK, BAD_STAKE, INVALID, INSUFFICIENT_FUNDS,
    TOO_MANY_OPEN, STORE_FULL;

    /** The bet is in the wallet, now or from an earlier try. */
    public boolean accepted() {
        return this == PLACED || this == DUPLICATE;
    }
}
