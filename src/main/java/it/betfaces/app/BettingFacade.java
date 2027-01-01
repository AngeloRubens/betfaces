package it.betfaces.app;

import java.util.List;

import it.betfaces.feed.Match;

/**
 * Everything a client of the application can do, whatever the way in: the Faces page, the JSON API,
 * or tomorrow a thin SOAP or remote EJB wrapper. No web types here: the player is an id that the
 * caller has already authenticated, arguments and results are serializable values, and what happened
 * is a code that each entry point renders as it likes.
 */
public interface BettingFacade {

    List<Match> board();

    /** Balance and bets of a player, each bet brought up to date. */
    Wallet wallet(String player);

    PlaceResult place(String player, PlaceBet request);

    /** The rewards on offer, marked with those this player has had. */
    List<Promotion> promotions(String player);

    ClaimResult claim(String player, Claim request);
}
