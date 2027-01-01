package it.betfaces.app;

import java.io.Serializable;

import it.betfaces.bet.Rewards;

/** A reward on offer, and whether this player has had it. */
public record Promotion(Rewards.Offer offer, boolean claimed) implements Serializable {
}
