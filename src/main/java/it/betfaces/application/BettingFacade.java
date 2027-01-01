package it.betfaces.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import it.betfaces.domain.feed.Match;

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

    /**
     * What a slip would be at this instant; it changes nothing and concerns no player.
     *
     * @param known matches already looked up at this instant, to share among many slips; others are added
     */
    SlipQuote quote(SlipRequest slip, Map<String, Match> known, Instant at);

    /** The rewards on offer, marked with those this player has had. */
    List<Promotion> promotions(String player);

    ClaimResult claim(String player, Claim request);
}
