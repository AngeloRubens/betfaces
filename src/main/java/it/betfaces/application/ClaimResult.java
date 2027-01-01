package it.betfaces.application;

import java.io.Serializable;

/** {@code amount} is what was credited, nothing unless the outcome is {@link Outcome#GRANTED}. */
public record ClaimResult(Outcome outcome, long amount) implements Serializable {
}
