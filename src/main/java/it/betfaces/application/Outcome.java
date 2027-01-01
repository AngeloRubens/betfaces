package it.betfaces.application;

/** What became of a request: to bet, or to claim a reward. */
public enum Outcome {
    PLACED, DUPLICATE, ODDS_CHANGED, MARKET_CLOSED, NO_PICK, BAD_STAKE, INVALID, INSUFFICIENT_FUNDS,
    TOO_MANY_OPEN, STORE_FULL, GRANTED, ALREADY_CLAIMED, UNKNOWN_COUPON, NOT_ELIGIBLE;

    /** The player got what was asked: the bet is in the wallet, now or from an earlier try, or the tokens are. */
    public boolean accepted() {
        return this == PLACED || this == DUPLICATE || this == GRANTED;
    }
}
