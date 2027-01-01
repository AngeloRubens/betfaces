package it.betfaces.web;

import java.util.Arrays;
import java.util.stream.Collectors;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Named;

import it.betfaces.domain.betting.Bet;
import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;

/**
 * What the page's script and the server have to agree on. The server reads the constants; the page is given
 * them as data attributes, as it is given its words, so that none is written twice.
 */
@Named("protocol")
@ApplicationScoped
public class Protocol {

    /** Matches one connection may follow. */
    public static final int MAX_SLOTS = 64;
    /** The largest price or stake a client may write, all nines: so many digits and no more. */
    public static final int MAX_NUMBER = Pick.MAX_ODDS;
    public static final String NUMBER = "\\d{1," + String.valueOf(MAX_NUMBER).length() + "}";
    /** Slot and round, as the feed numbers a match; a pattern that Java and the browser read alike. */
    public static final String MATCH_ID = "(?:0|[1-9]\\d{0,2})-(?:0|[1-9]\\d{0,11})";
    public static final String SELECTIONS = Arrays.stream(Selection.values()).map(Enum::name)
            .collect(Collectors.joining("|"));
    /** Between one push of the odds and the next. */
    public static final int PUSH_MILLIS = 1000;
    /** Changes a connection regains each second. */
    public static final int CHANGES_PER_SECOND = 6;
    /** What the page lets pass before it speaks again: a fifth more than the server's pace asks. */
    public static final int SEND_GAP_MILLIS = 1200 / CHANGES_PER_SECOND;

    public int getMaxPicks() {
        return Bet.MAX_LEGS;
    }

    public int getMaxSlots() {
        return MAX_SLOTS;
    }

    public int getMaxNumber() {
        return MAX_NUMBER;
    }

    public String getMatchId() {
        return MATCH_ID;
    }

    public String getSelections() {
        return SELECTIONS;
    }

    public int getPushMillis() {
        return PUSH_MILLIS;
    }

    public int getSendGapMillis() {
        return SEND_GAP_MILLIS;
    }
}
