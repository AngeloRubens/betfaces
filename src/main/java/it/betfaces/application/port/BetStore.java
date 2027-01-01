package it.betfaces.application.port;

import java.util.List;
import java.util.Set;

import it.betfaces.domain.betting.Bet;
import it.betfaces.domain.betting.Leg;

/**
 * Wallets and bets. The operations are atomic on purpose: a distributed implementation (a Redis
 * script, a data grid entry processor) must keep them so, or double clicks and concurrent nodes
 * would spend the same tokens twice.
 */
public interface BetStore {

    enum Placement { PLACED, DUPLICATE, INSUFFICIENT_FUNDS, TOO_MANY_OPEN, STORE_FULL }

    long balance(String user);

    /** Debits the stake and records the bet in one step; a repeated key changes nothing. */
    Placement place(String user, Bet bet);

    /**
     * Moves a bet from one status to another and credits the wallet, only if the bet is still in
     * the expected status. Returns false when somebody else already did it.
     */
    boolean transition(String user, String key, Bet.Status expected, Bet.Status next, long credit);

    /**
     * Accepts a pending bet with its legs at the given prices, only if it is still pending: the
     * other half of {@link #transition}, since a price may have moved in the player's favour.
     */
    boolean accept(String user, String key, List<Leg> legs);

    enum Grant { GRANTED, ALREADY, STORE_FULL }

    /**
     * Credits the wallet once for this claim, in one step: replays and concurrent requests find it
     * claimed. A claim written {@code group:value} takes the place of the earlier ones of its group,
     * so that a daily bonus cannot make the account grow without end; one that sorts before the claim
     * its group already has counts as claimed, or two days could take turns around midnight.
     */
    Grant grant(String user, String claim, long amount);

    /** Whether the user ever won a bet, or an accumulator: remembered when the bet itself is forgotten. */
    boolean hasWon(String user, boolean accumulator);

    /** What the user has claimed. */
    Set<String> claims(String user);

    /** The user's bets, newest first. */
    List<Bet> bets(String user);
}
