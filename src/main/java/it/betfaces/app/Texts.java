package it.betfaces.app;

import java.util.Locale;
import java.util.ResourceBundle;

import it.betfaces.bet.Bet;
import it.betfaces.bet.BettingService;
import it.betfaces.feed.Selection;

/**
 * The wording of codes and numbers, the same through every way in. The words themselves are in
 * {@code it/betfaces/messages.properties}, which the pages read as {@code #{msg}}.
 */
public final class Texts {

    private static final String BUNDLE = "it.betfaces.messages";

    private Texts() {
    }

    /** The text of a key with {@code {0}}, {@code {1}} replaced, as the page's script does it. */
    public static String get(String key, Object... values) {
        String text = ResourceBundle.getBundle(BUNDLE, Locale.ITALIAN,
                Thread.currentThread().getContextClassLoader()).getString(key);
        for (int i = 0; i < values.length; i++) {
            text = text.replace("{" + i + "}", String.valueOf(values[i]));
        }
        return text;
    }

    public static String of(Outcome outcome) {
        return outcome == Outcome.BAD_STAKE ? get("outcome.BAD_STAKE", BettingService.MAX_STAKE)
                : get("outcome." + outcome.name());
    }

    public static String status(Bet.Status value) {
        return get("status." + value.name());
    }

    public static String label(Selection value) {
        return get("selection." + value.name());
    }

    /** Odds are kept in hundredths. */
    public static String price(long hundredths) {
        return String.format(Locale.ROOT, "%.2f", hundredths / 100.0);
    }
}
