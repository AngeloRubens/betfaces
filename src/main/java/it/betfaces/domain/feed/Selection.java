package it.betfaces.domain.feed;

/**
 * The outcomes a player can bet on: who wins, and whether the total goes over a line. A line of 2
 * stands for 2.5: a total is over it from 3 on.
 */
public enum Selection {
    HOME, DRAW, AWAY, OVER, UNDER;

    public static final int GOALS_LINE = 2;

    public boolean wins(int home, int away) {
        return wins(home, away, GOALS_LINE);
    }

    public boolean wins(int home, int away, int line) {
        return switch (this) {
            case HOME -> home > away;
            case DRAW -> home == away;
            case AWAY -> home < away;
            case OVER -> home + away > line;
            case UNDER -> home + away <= line;
        };
    }
}
