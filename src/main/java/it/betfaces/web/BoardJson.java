package it.betfaces.web;

import java.util.List;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;

import it.betfaces.app.Texts;
import it.betfaces.feed.Match;

/** Wire format of the live board: the whole of it for the API, matches and messages for the channels. */
final class BoardJson {

    private BoardJson() {
    }

    static String of(List<Match> matches) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        matches.forEach(match -> array.add(object(match)));
        return array.build().toString();
    }

    static String one(Match match) {
        return object(match).build().toString();
    }

    /** A message of a channel around matches already written; {@code full} when it holds them all. */
    static String message(boolean full, List<String> matches) {
        return "{\"full\":" + full + ",\"matches\":[" + String.join(",", matches) + "]}";
    }

    private static JsonObjectBuilder object(Match match) {
        JsonObjectBuilder odds = Json.createObjectBuilder();
        match.odds().forEach((selection, price) -> odds.add(selection.name(), price));
        return Json.createObjectBuilder()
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
                    .add("odds", odds);
    }

    private static JsonObjectBuilder labels(Match match) {
        JsonObjectBuilder labels = Json.createObjectBuilder();
        match.sport().selections().forEach(s -> labels.add(s.name(), Texts.label(s, match.line())));
        return labels;
    }
}
