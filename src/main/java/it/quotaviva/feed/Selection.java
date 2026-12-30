package it.quotaviva.feed;

/** The outcomes a shopper can bet on: match result and total goals. */
public enum Selection {
    HOME, DRAW, AWAY, OVER, UNDER;

    public boolean wins(int homeGoals, int awayGoals) {
        return switch (this) {
            case HOME -> homeGoals > awayGoals;
            case DRAW -> homeGoals == awayGoals;
            case AWAY -> homeGoals < awayGoals;
            case OVER -> homeGoals + awayGoals > 2;
            case UNDER -> homeGoals + awayGoals < 3;
        };
    }
}
