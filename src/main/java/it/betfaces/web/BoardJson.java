package it.betfaces.web;

import java.util.List;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;

import it.betfaces.app.Texts;
import it.betfaces.feed.Match;

/** Wire format of the live board. Always the whole board, so a skipped message loses nothing. */
final class BoardJson {

    private BoardJson() {
    }

    static String of(List<Match> matches) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Match match : matches) {
            JsonObjectBuilder odds = Json.createObjectBuilder();
            match.odds().forEach((selection, price) -> odds.add(selection.name(), price));
            array.add(Json.createObjectBuilder()
                    .add("slot", match.slot())
                    .add("id", match.id())
                    .add("home", match.home())
                    .add("away", match.away())
                    .add("minute", match.minute())
                    .add("sport", match.sport().key())
                    .add("clock", Texts.clock(match))
                    .add("detail", match.detail())
                    .add("line", match.line())
                    .add("labels", labels(match))
                    .add("score", match.homeGoals() + " - " + match.awayGoals())
                    .add("finished", match.finished())
                    .add("suspended", match.suspended())
                    .add("odds", odds));
        }
        return array.build().toString();
    }

    private static JsonObjectBuilder labels(Match match) {
        JsonObjectBuilder labels = Json.createObjectBuilder();
        match.sport().selections().forEach(s -> labels.add(s.name(), Texts.label(s, match.line())));
        return labels;
    }
}
