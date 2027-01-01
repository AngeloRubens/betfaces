package it.betfaces.app;

import java.io.Serializable;

import it.betfaces.bet.Offer;

/** A reward on offer, and whether this player has had it. */
public record Promotion(Offer offer, boolean claimed) implements Serializable {
}
