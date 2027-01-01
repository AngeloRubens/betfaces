package it.betfaces.application;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import it.betfaces.domain.betting.Bet;

/**
 * Balance in play tokens and bets, newest first. {@code nextChange} says, by key, when an accepted bet can next change: there is no use asking before.
 */
public record Wallet(long balance, List<Bet> bets, Map<String, Instant> nextChange) implements Serializable {

    public Wallet {
        bets = List.copyOf(bets);
        nextChange = Map.copyOf(nextChange);
    }
}
