package it.betfaces.web;

import java.util.Locale;
import java.util.ResourceBundle;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.BettingService;
import it.betfaces.application.ClaimResult;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.Outcome;
import it.betfaces.domain.feed.Selection;

/**
 * The wording of codes and numbers, the same through every way in. The words themselves are in
 * {@code it/betfaces/messages.properties}, which the pages read as {@code #{msg}}.
 */
public final class Texts {

    /** Found once: the quotes of every slip take their words from it each second. */
    private static final ResourceBundle WORDS = ResourceBundle.getBundle("it.betfaces.messages", Locale.ITALIAN,
            Texts.class.getClassLoader());

    private Texts() {
    }

    /** The text of a key with {@code {0}}, {@code {1}} replaced, as the page's script does it. */
    public static String get(String key, Object... values) {
        String text = WORDS.getString(key);
        for (int i = 0; i < values.length; i++) {
            text = text.replace("{" + i + "}", String.valueOf(values[i]));
        }
        return text;
    }

    public static String of(Outcome outcome) {
        return outcome == Outcome.BAD_STAKE ? get("outcome.BAD_STAKE", BettingService.MAX_STAKE)
                : get("outcome." + outcome.name());
    }

    /** A claim's answer says how much came in. */
    public static String of(ClaimResult result) {
        return result.outcome() == Outcome.GRANTED ? get("outcome.GRANTED_AMOUNT", result.amount()) : of(result.outcome());
    }

    public static String status(Bet.Status value) {
        return get("status." + value.name());
    }

    /** The over and under carry their line: a line of 2 reads 2.5. */
    public static String label(Selection value, int line) {
        return get("selection." + value.name(), line);
    }

    /** Where a match has got to: the minute, the set or the quarter. */
    public static String clock(Match match) {
        if (match.finished()) {
            return get("board.finished");
        }
        return switch (match.sport()) {
            case FOOTBALL -> String.valueOf(match.minute());
            case TENNIS -> get("board.set", match.homeGoals() + match.awayGoals() + 1);
            case BASKETBALL -> get("board.quarter", Math.min(4, match.minute() / Match.QUARTER + 1));
        };
    }

    /** Odds are kept in hundredths. */
    public static String price(long hundredths) {
        long rest = hundredths % 100; // by hand: a format is dear for every line of every slip
        return hundredths / 100 + (rest < 10 ? ".0" : ".") + rest;
    }
}
