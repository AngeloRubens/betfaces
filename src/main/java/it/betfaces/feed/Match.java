package it.betfaces.feed;

import java.io.Serializable;
import java.util.Map;

/**
 * One match as seen at a given instant. Odds are in hundredths (240 means 2.40); an outcome that
 * cannot be bet on right now is absent from the map. The score counts goals, sets or points; the
 * minute is a football minute, a tennis game or one of the {@value SimulatedFeed#STEPS} stretches of a
 * basketball match; {@code detail} is the games of the current tennis set.
 */
public record Match(String id, int slot, String home, String away, int minute, int homeGoals,
                    int awayGoals, boolean finished, boolean suspended, Map<Selection, Integer> odds,
                    Sport sport, int line, String detail) implements Serializable {

    /** A football match. */
    public Match(String id, int slot, String home, String away, int minute, int homeGoals, int awayGoals,
                 boolean finished, boolean suspended, Map<Selection, Integer> odds) {
        this(id, slot, home, away, minute, homeGoals, awayGoals, finished, suspended, odds, Sport.FOOTBALL,
                Selection.GOALS_LINE, "");
    }
}
