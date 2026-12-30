package it.quotaviva.web;

import java.util.List;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObjectBuilder;

import it.quotaviva.feed.Match;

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
                    .add("score", match.homeGoals() + " - " + match.awayGoals())
                    .add("finished", match.finished())
                    .add("suspended", match.suspended())
                    .add("odds", odds));
        }
        return array.build().toString();
    }
}
