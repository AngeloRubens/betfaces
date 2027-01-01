package it.betfaces.application;

import java.io.Serializable;

import it.betfaces.domain.reward.Offer;

/** A request for a reward: {@code code} is the coupon typed, or the prize; unused for the bonuses. */
public record Claim(Offer.Kind kind, String code) implements Serializable {
}
