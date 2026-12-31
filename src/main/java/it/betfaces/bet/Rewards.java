package it.betfaces.bet;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Bonuses, coupons and prizes, all in play tokens that are worth nothing. Each is given once: the
 * store checks and credits in one step.
 */
public final class Rewards {

    public enum Kind { WELCOME, DAILY, COUPON, PRIZE }

    public enum Result { GRANTED, ALREADY_CLAIMED, UNKNOWN_COUPON, NOT_ELIGIBLE, STORE_FULL }

    /** A reward on offer: {@code code} tells coupons and prizes apart. */
    public record Offer(Kind kind, String code, long amount) implements java.io.Serializable {
    }

    public static final long WELCOME = 200;
    public static final long DAILY = 50;
    public static final String FIRST_WIN = "FIRST_WIN";
    public static final String ACCUMULATOR_WIN = "ACCUMULATOR_WIN";
    /** Demo codes, shown on the page to whoever wants to try them. */
    private static final List<Offer> COUPONS = List.of(new Offer(Kind.COUPON, "BENVENUTO100", 100),
            new Offer(Kind.COUPON, "TRIPLETTA50", 50), new Offer(Kind.COUPON, "FACES25", 25));
    private static final Map<String, Long> PRIZES = Map.of(FIRST_WIN, 50L, ACCUMULATOR_WIN, 100L);
    /** The day changes at midnight of the players the texts are written for. */
    private static final ZoneId ZONE = ZoneId.of("Europe/Rome");

    private final BettingService betting;
    private final BetStore store;
    private final Clock clock;

    public Rewards(BettingService betting, BetStore store, Clock clock) {
        this.betting = betting;
        this.store = store;
        this.clock = clock;
    }

    /** Everything there is to claim, the same for everyone. */
    public static List<Offer> offers() {
        var all = new java.util.ArrayList<Offer>();
        all.add(new Offer(Kind.WELCOME, "", WELCOME));
        all.add(new Offer(Kind.DAILY, "", DAILY));
        all.addAll(COUPONS);
        all.add(new Offer(Kind.PRIZE, FIRST_WIN, PRIZES.get(FIRST_WIN)));
        all.add(new Offer(Kind.PRIZE, ACCUMULATOR_WIN, PRIZES.get(ACCUMULATOR_WIN)));
        return List.copyOf(all);
    }

    public boolean claimed(Set<String> claims, Offer offer) {
        return claims.contains(claim(offer));
    }

    public Set<String> claims(String user) {
        return store.claims(user);
    }

    /** The offer a request names, however the code was typed; null if there is none. */
    public static Offer find(Kind kind, String code) {
        String wanted = code == null || code.length() > 40 ? "" : code.strip().toUpperCase(Locale.ROOT);
        return offers().stream()
                .filter(offer -> offer.kind() == kind
                        && (kind == Kind.WELCOME || kind == Kind.DAILY || offer.code().equals(wanted)))
                .findFirst().orElse(null);
    }

    public Result claim(String user, Offer offer) {
        if (offer.kind() == Kind.PRIZE && !store.claims(user).contains(claim(offer)) && !earned(user, offer.code())) {
            return Result.NOT_ELIGIBLE;
        }
        return switch (store.grant(user, claim(offer), offer.amount())) {
            case GRANTED -> Result.GRANTED;
            case ALREADY -> Result.ALREADY_CLAIMED;
            case STORE_FULL -> Result.STORE_FULL;
        };
    }

    private boolean earned(String user, String prize) {
        return betting.bets(user).stream().anyMatch(bet -> bet.status() == Bet.Status.WON
                && (FIRST_WIN.equals(prize) || bet.legs().size() > 1));
    }

    private String claim(Offer offer) {
        return switch (offer.kind()) {
            case WELCOME -> "welcome";
            case DAILY -> "daily:" + LocalDate.ofInstant(clock.instant(), ZONE);
            case COUPON -> "coupon-" + offer.code();
            case PRIZE -> "prize-" + offer.code();
        };
    }
}
