package it.betfaces.domain.feed;

import java.util.List;
import java.util.Locale;

/** The sports on offer, each with the outcomes its matches can be bet on. */
public enum Sport {
    FOOTBALL(Selection.HOME, Selection.DRAW, Selection.AWAY, Selection.OVER, Selection.UNDER),
    TENNIS(Selection.HOME, Selection.AWAY),
    BASKETBALL(Selection.HOME, Selection.AWAY, Selection.OVER, Selection.UNDER);

    private final List<Selection> selections;

    Sport(Selection... selections) {
        this.selections = List.of(selections);
    }

    public List<Selection> selections() {
        return selections;
    }

    /** The name used by the pages, the bundle and the style sheet. */
    public String key() {
        return name().toLowerCase(Locale.ROOT);
    }
}
