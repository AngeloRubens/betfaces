package it.betfaces.application;

import java.io.Serializable;
import java.util.List;

import it.betfaces.domain.betting.Pick;

/**
 * A request to bet. The key is chosen by the client, so that a repeated request places one bet;
 * with {@code takeHigher} a price better than the one seen is taken.
 */
public record PlaceBet(String key, List<Pick> picks, long stake, boolean takeHigher) implements Serializable {

    public PlaceBet {
        picks = picks == null ? List.of() : List.copyOf(picks);
    }
}
