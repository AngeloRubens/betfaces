package it.betfaces.feed;

import java.io.Serializable;
import java.util.Map;

/**
 * One match as seen at a given instant. Odds are in hundredths (240 means 2.40); an outcome that
 * cannot be bet on right now is absent from the map.
 */
public record Match(String id, int slot, String home, String away, int minute, int homeGoals,
                    int awayGoals, boolean finished, boolean suspended, Map<Selection, Integer> odds) implements Serializable {
}
