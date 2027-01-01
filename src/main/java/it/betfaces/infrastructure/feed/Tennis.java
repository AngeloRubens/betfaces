package it.betfaces.infrastructure.feed;

import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import java.util.SplittableRandom;

import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.domain.feed.Sport;

/** Best of three sets, one game every {@value #SECONDS_PER_GAME} seconds. */
final class Tennis {

    static final int SECONDS_PER_GAME = 9;
    /** Betting stays closed this long after a set. */
    static final int SUSPENSION_SECONDS = 3;

    private static final String[] NAMES = {"Ivo", "Lia", "Dario", "Nora", "Ettore", "Mina", "Tullio", "Ada"};
    private static final String[] SURNAMES = {"Bellavista", "Corradini", "Fontechiara", "Gallinaro", "Lombrici",
            "Marzolini", "Nevicato", "Ombrosi", "Pratolungo", "Quercetti", "Rivabella", "Sassofino"};

    private Tennis() {
    }

    static Match snapshot(String id, int slot, SplittableRandom random, long elapsed) {
        int first = random.nextInt(SURNAMES.length);
        int second = (first + 1 + random.nextInt(SURNAMES.length - 1)) % SURNAMES.length;
        String home = NAMES[random.nextInt(NAMES.length)] + " " + SURNAMES[first];
        String away = NAMES[random.nextInt(NAMES.length)] + " " + SURNAMES[second];
        // The chance that the first player takes a game.
        double p = 0.38 + random.nextDouble() * 0.24;

        int games = (int) Math.max(0, elapsed / SECONDS_PER_GAME);
        int homeSets = 0;
        int awaySets = 0;
        int homeGames = 0;
        int awayGames = 0;
        int played = 0;
        boolean setEnded = false;
        while (played < games && homeSets < 2 && awaySets < 2) {
            if (random.nextDouble() < p) {
                homeGames++;
            }
            else {
                awayGames++;
            }
            played++;
            setEnded = isSet(homeGames, awayGames) || isSet(awayGames, homeGames);
            if (setEnded) {
                if (homeGames > awayGames) {
                    homeSets++;
                }
                else {
                    awaySets++;
                }
                homeGames = 0;
                awayGames = 0;
            }
        }
        boolean finished = homeSets == 2 || awaySets == 2;
        boolean suspended = !finished && setEnded && elapsed % SECONDS_PER_GAME < SUSPENSION_SECONDS;
        Map<Selection, Integer> odds = new EnumMap<>(Selection.class);
        if (!finished && !suspended) {
            double set = set(p, homeGames, awayGames);
            double win = set * match(p, homeSets + 1, awaySets) + (1 - set) * match(p, homeSets, awaySets + 1);
            SimulatedFeed.price(odds, Selection.HOME, win);
            SimulatedFeed.price(odds, Selection.AWAY, 1 - win);
        }
        return new Match(id, slot, home, away, played, homeSets, awaySets, finished, suspended, odds,
                Sport.TENNIS, 0, finished ? "" : homeGames + "-" + awayGames);
    }

    /** The fewest games after which an unfinished match can be over. */
    static int gamesLeft(Match match) {
        String[] games = match.detail().split("-");
        int home = Integer.parseInt(games[0]);
        int away = Integer.parseInt(games[1]);
        return Math.min(gamesToWin(match.homeGoals(), home, away), gamesToWin(match.awayGoals(), away, home));
    }

    private static int gamesToWin(int sets, int mine, int theirs) {
        int thisSet = (theirs <= 4 ? 6 : 7) - mine;
        return thisSet + (1 - sets) * 6;
    }

    /** Six games with two more than the other side, or the seventh. */
    private static boolean isSet(int mine, int theirs) {
        return mine == 7 || mine == 6 && mine - theirs >= 2;
    }

    /** The chance that the first player takes the set standing at these games. */
    static double set(double p, int home, int away) {
        if (isSet(home, away)) {
            return 1;
        }
        if (isSet(away, home)) {
            return 0;
        }
        if (home == 6 && away == 6) {
            return p; // the tie break is one more game
        }
        return p * set(p, home + 1, away) + (1 - p) * set(p, home, away + 1);
    }

    private static double match(double p, int home, int away) {
        if (home == 2) {
            return 1;
        }
        if (away == 2) {
            return 0;
        }
        double set = set(p, 0, 0);
        return set * match(p, home + 1, away) + (1 - set) * match(p, home, away + 1);
    }
}
