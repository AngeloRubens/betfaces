package it.quotaviva.feed;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Invented matches computed purely from a seed and the clock: no thread, no memory, no coordination.
 * One match minute lasts {@value #SECONDS_PER_MINUTE} seconds, so a match is over in six minutes and
 * its slot starts another after a one minute break.
 */
public final class SimulatedFeed implements OddsFeed {

    static final int SECONDS_PER_MINUTE = 4;
    static final int FULL_TIME = 90;
    static final int CYCLE_SECONDS = FULL_TIME * SECONDS_PER_MINUTE + 60;
    /** Match minutes during which betting stays closed after a goal. */
    static final int SUSPENSION = 2;
    private static final double MARGIN = 1.06;
    private static final int MAX_GOALS = 12;

    private static final String[] CITIES = {"Borgoverde", "Portoluna", "Valchiara", "Roccaferro",
            "Montesole", "Lagorosso", "Pietralta", "Fiumenero", "Castelvento", "Marinella",
            "Serravalle", "Collebruno"};
    private static final String[] CLUBS = {"Atletico", "Virtus", "Real", "Sporting", "Dinamo"};

    public static List<String> cities() {
        return List.of(CITIES);
    }

    private final long seed;
    private final int slots;

    public SimulatedFeed(long seed, int slots) {
        if (slots < 1) {
            throw new IllegalArgumentException("slots must be positive: " + slots);
        }
        this.seed = seed;
        this.slots = slots;
    }

    @Override
    public List<Match> matches(Instant at) {
        return IntStream.range(0, slots)
                .mapToObj(slot -> snapshot(slot, round(slot, at.getEpochSecond()), at.getEpochSecond()))
                .toList();
    }

    @Override
    public Optional<Match> match(String id, Instant at) {
        String[] parts = id == null ? new String[0] : id.split("-");
        if (parts.length != 2) {
            return Optional.empty();
        }
        try {
            int slot = Integer.parseInt(parts[0]);
            long round = Long.parseLong(parts[1]);
            if (slot < 0 || slot >= slots || round < 0 || round > round(slot, at.getEpochSecond())) {
                return Optional.empty();
            }
            return Optional.of(snapshot(slot, round, at.getEpochSecond()));
        }
        catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Slots start staggered so that the board is never all at the same minute. */
    private long offset(int slot) {
        return (long) slot * CYCLE_SECONDS / slots;
    }

    private long round(int slot, long second) {
        return (second + offset(slot)) / CYCLE_SECONDS;
    }

    private Match snapshot(int slot, long round, long second) {
        SplittableRandom random = new SplittableRandom(new SplittableRandom(seed ^ (round * 0x9E3779B97F4A7C15L + slot)).nextLong());
        int homeTeam = random.nextInt(CITIES.length);
        int awayTeam = (homeTeam + 1 + random.nextInt(CITIES.length - 1)) % CITIES.length;
        // Expected goals over a whole match.
        double homeStrength = 0.8 + random.nextDouble() * 1.2;
        double awayStrength = 0.6 + random.nextDouble() * 1.0;

        long start = round * CYCLE_SECONDS - offset(slot);
        int minute = (int) Math.clamp((second - start) / SECONDS_PER_MINUTE, 0, FULL_TIME);
        int homeGoals = 0;
        int awayGoals = 0;
        int lastGoal = -SUSPENSION;
        for (int m = 1; m <= minute; m++) {
            boolean home = random.nextDouble() < homeStrength / FULL_TIME;
            boolean away = random.nextDouble() < awayStrength / FULL_TIME;
            if (home) {
                homeGoals++;
            }
            if (away) {
                awayGoals++;
            }
            if (home || away) {
                lastGoal = m;
            }
        }
        boolean finished = minute >= FULL_TIME;
        boolean suspended = !finished && minute - lastGoal < SUSPENSION;
        Map<Selection, Integer> odds = finished || suspended
                ? Map.of()
                : odds(homeStrength, awayStrength, FULL_TIME - minute, homeGoals, awayGoals);
        return new Match(slot + "-" + round, slot, CLUBS[homeTeam % CLUBS.length] + " " + CITIES[homeTeam],
                CLUBS[awayTeam % CLUBS.length] + " " + CITIES[awayTeam], minute, homeGoals, awayGoals,
                finished, suspended, odds);
    }

    /** Poisson model of the goals still to come, turned into decimal odds with a margin. */
    private static Map<Selection, Integer> odds(double homeStrength, double awayStrength, int left,
                                                int homeGoals, int awayGoals) {
        double[] home = poisson(homeStrength * left / FULL_TIME);
        double[] away = poisson(awayStrength * left / FULL_TIME);
        Map<Selection, Double> probability = new EnumMap<>(Selection.class);
        for (int h = 0; h < MAX_GOALS; h++) {
            for (int a = 0; a < MAX_GOALS; a++) {
                for (Selection selection : Selection.values()) {
                    if (selection.wins(homeGoals + h, awayGoals + a)) {
                        probability.merge(selection, home[h] * away[a], Double::sum);
                    }
                }
            }
        }
        Map<Selection, Integer> odds = new EnumMap<>(Selection.class);
        probability.forEach((selection, p) -> {
            int price = (int) Math.round(100 / (p * MARGIN));
            // Below 1.01 there is nothing to win, above 100 the market is closed.
            if (price >= 101 && price <= 10_000) {
                odds.put(selection, price);
            }
        });
        return odds;
    }

    private static double[] poisson(double mean) {
        double[] p = new double[MAX_GOALS];
        p[0] = Math.exp(-mean);
        for (int k = 1; k < MAX_GOALS; k++) {
            p[k] = p[k - 1] * mean / k;
        }
        return p;
    }
}
