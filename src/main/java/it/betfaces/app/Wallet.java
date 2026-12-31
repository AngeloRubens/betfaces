package it.betfaces.app;

import java.io.Serializable;
import java.util.List;

import it.betfaces.bet.Bet;

/** Balance in play tokens and bets, newest first. */
public record Wallet(long balance, List<Bet> bets) implements Serializable {

    public Wallet {
        bets = List.copyOf(bets);
    }
}
