package it.betfaces.infrastructure.feed;

import java.util.EnumMap;
import java.util.Map;
import java.util.SplittableRandom;

import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.domain.feed.Sport;

/**
 * Four quarters in {@value SimulatedFeed#STEPS} stretches, in each of which a side scores two, three or
 * nothing. A draw at the end is broken by a golden basket, so somebody always wins.
 */
final class Basketball {

    /** Stretches during which betting stays closed after a quarter. */
    static final int SUSPENSION = 2;
    private static final double TWO = 0.28;
    private static final double THREE = 0.10;

    private static final String[] CLUBS = {"Falchi", "Orsi", "Lupi", "Grifoni", "Tori"};

    private Basketball() {
    }

    static Match snapshot(String id, int slot, SplittableRandom random, int step, String[] cities) {
        int first = random.nextInt(cities.length);
        int second = (first + 1 + random.nextInt(cities.length - 1)) % cities.length;
        double homeStrength = 0.85 + random.nextDouble() * 0.3;
        double awayStrength = 0.85 + random.nextDouble() * 0.3;
        // Set before the start and never moved: the total expected, rounded down, and a half.
        int line = (int) (SimulatedFeed.STEPS * (2 * TWO + 3 * THREE) * (homeStrength + awayStrength));

        int home = 0;
        int away = 0;
        for (int s = 0; s < step; s++) {
            home += points(random, homeStrength);
            away += points(random, awayStrength);
        }
        boolean finished = step >= SimulatedFeed.STEPS;
        if (finished && home == away) {
            if (random.nextBoolean()) {
                home += 2;
            }
            else {
                away += 2;
            }
        }
        boolean suspended = !finished && step >= SimulatedFeed.QUARTER && step % SimulatedFeed.QUARTER < SUSPENSION;
        Map<Selection, Integer> odds = finished || suspended ? Map.of()
                : odds(homeStrength, awayStrength, SimulatedFeed.STEPS - step, home, away, line);
        return new Match(id, slot, CLUBS[first % CLUBS.length] + " " + cities[first],
                CLUBS[second % CLUBS.length] + " " + cities[second], step, home, away, finished, suspended, odds,
                Sport.BASKETBALL, line, "");
    }

    private static int points(SplittableRandom random, double strength) {
        double draw = random.nextDouble();
        return draw < TWO * strength ? 2 : draw < (TWO + THREE) * strength ? 3 : 0;
    }

    /** The chance of each number of points still to come in {@code left} stretches. */
    private static double[] remaining(double strength, int left) {
        double[] p = new double[3 * left + 1];
        p[0] = 1;
        double two = TWO * strength;
        double three = THREE * strength;
        for (int s = 0; s < left; s++) {
            for (int points = 3 * s + 3; points >= 0; points--) {
                if (points < p.length) {
                    p[points] = p[points] * (1 - two - three) + (points >= 2 ? p[points - 2] * two : 0)
                            + (points >= 3 ? p[points - 3] * three : 0);
                }
            }
        }
        return p;
    }

    private static Map<Selection, Integer> odds(double homeStrength, double awayStrength, int left,
                                                int homeScore, int awayScore, int line) {
        double[] home = remaining(homeStrength, left);
        double[] away = remaining(awayStrength, left);
        double win = 0;
        double over = 0;
        for (int h = 0; h < home.length; h++) {
            for (int a = 0; a < away.length; a++) {
                double p = home[h] * away[a];
                int difference = homeScore + h - awayScore - a;
                win += difference > 0 ? p : difference == 0 ? p / 2 : 0;
                int total = homeScore + h + awayScore + a + (difference == 0 ? 2 : 0);
                over += total > line ? p : 0;
            }
        }
        Map<Selection, Integer> odds = new EnumMap<>(Selection.class);
        SimulatedFeed.price(odds, Selection.HOME, win);
        SimulatedFeed.price(odds, Selection.AWAY, 1 - win);
        SimulatedFeed.price(odds, Selection.OVER, over);
        SimulatedFeed.price(odds, Selection.UNDER, 1 - over);
        return odds;
    }
}
