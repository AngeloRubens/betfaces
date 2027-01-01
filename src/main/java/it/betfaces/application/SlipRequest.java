package it.betfaces.application;

import java.io.Serializable;
import java.util.List;

import it.betfaces.domain.betting.Pick;

/** A slip not yet placed: each pick carries the price the player agreed to. */
public record SlipRequest(List<Pick> picks, long stake, boolean takeHigher) implements Serializable {

    public SlipRequest {
        picks = List.copyOf(picks);
    }
}
