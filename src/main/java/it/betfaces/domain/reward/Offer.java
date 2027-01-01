package it.betfaces.domain.reward;

import java.io.Serializable;

/** A reward on offer: {@code code} tells coupons and prizes apart. */
public record Offer(Offer.Kind kind, String code, long amount) implements Serializable {

    public enum Kind { WELCOME, DAILY, COUPON, PRIZE }
}
