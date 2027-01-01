package it.betfaces.web.faces;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;

class SlipFieldTest {

    @Test
    void readsOneOrMorePicks() {
        assertEquals(List.of(new Pick("0-1", Selection.HOME, 200), new Pick("3-9", Selection.OVER, 135)),
                PicksConverter.picks("0-1:HOME:200,3-9:OVER:135"));
    }

    @Test
    void readsNothingFromAnythingElse() {
        for (String value : new String[] {null, "", "0-1", "0-1:HOME", "0-1:NONE:200", "0-1:HOME:-1",
                "0-1:HOME:99999999999", "0-1:HOME:200,", "0-1:HOME:200:1", "x".repeat(501)}) {
            assertEquals(List.of(), PicksConverter.picks(value), value);
        }
    }

    @Test
    void readsNothingFromATooLongField() {
        String tooLong = String.join(",", java.util.Collections.nCopies(40, "0-1:HOME:200"));
        assertEquals(List.of(), PicksConverter.picks(tooLong));
    }
}
