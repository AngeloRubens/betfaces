package it.betfaces.application;

import java.io.Serializable;

import it.betfaces.domain.reward.Offer;

/** A reward on offer, and whether this player has had it. */
public record Promotion(Offer offer, boolean claimed) implements Serializable {
}
