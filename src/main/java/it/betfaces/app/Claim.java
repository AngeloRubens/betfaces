package it.betfaces.app;

import java.io.Serializable;

import it.betfaces.bet.Rewards;

/** A request for a reward: {@code code} is the coupon typed, or the prize; unused for the bonuses. */
public record Claim(Rewards.Kind kind, String code) implements Serializable {
}
