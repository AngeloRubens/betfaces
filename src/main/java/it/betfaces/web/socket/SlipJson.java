package it.betfaces.web.socket;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jakarta.json.Json;
import jakarta.json.JsonBuilderFactory;
import jakarta.json.JsonArrayBuilder;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.Outcome;
import it.betfaces.application.SlipQuote;
import it.betfaces.web.Texts;

/** A quote as the page shows it: words from the bundle, numbers only where the page sends them back. */
final class SlipJson {

    /** {@code Json.createObjectBuilder()} looks the provider up at every call: too dear for each client each second. */
    private static final JsonBuilderFactory JSON = Json.createBuilderFactory(Map.of());

    private SlipJson() {
    }

    static String write(long revision, SlipQuote quote, long stake) {
        JsonArrayBuilder lines = JSON.createArrayBuilder();
        List<String> notes = new ArrayList<>();
        boolean blocked = false;
        boolean acceptable = false;
        for (SlipQuote.Line line : quote.lines()) {
            String label = Texts.label(line.pick().selection(), line.line());
            String name = line.home() == null ? label : Texts.get("slip.pick", line.home(), line.away(), label);
            lines.add(JSON.createObjectBuilder()
                    .add("match", line.pick().matchId())
                    .add("selection", line.pick().selection().name())
                    .add("text", Texts.get("slip.line", name, Texts.price(line.odds())))
                    .add("odds", line.odds())
                    .add("current", line.current()));
            blocked |= line.state().blocks();
            acceptable |= line.state() == SlipQuote.State.CHANGED;
            String note = note(line);
            if (note != null) {
                notes.add(quote.lines().size() > 1 ? name + ": " + note : note);
            }
        }
        if (!quote.lines().isEmpty() && !quote.stakeable()) {
            blocked = true; // the words with which the bet itself would be refused
            notes.add(Texts.of(Outcome.BAD_STAKE));
        }
        String total = quote.lines().size() > 1
                ? Texts.get("slip.accumulator", quote.lines().size(), Texts.price(quote.total())) : "";
        String win = quote.payout() == 0 ? ""
                : Texts.get(quote.payout() >= Bet.MAX_PAYOUT ? "slip.winMax" : "slip.win", quote.payout());
        return JSON.createObjectBuilder()
                .add("rev", revision)
                .add("blocked", blocked)
                .add("acceptable", acceptable)
                .add("lines", lines)
                .add("notes", String.join(" ", notes))
                .add("total", total)
                .add("win", win)
                .add("stake", stake)
                .build().toString();
    }

    private static String note(SlipQuote.Line line) {
        return switch (line.state()) {
            case OK -> null;
            case UP -> Texts.get("slip.up", Texts.price(line.pick().odds()), Texts.price(line.current()));
            case CHANGED -> Texts.get("slip.changed", Texts.price(line.pick().odds()), Texts.price(line.current()));
            case SUSPENDED -> Texts.get("slip.suspended");
            case FINISHED -> Texts.get("slip.finished");
        };
    }
}
