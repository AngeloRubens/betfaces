package it.betfaces.web;

import java.util.List;
import java.util.Map;

import jakarta.json.Json;
import jakarta.json.JsonBuilderFactory;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;

import it.betfaces.domain.feed.Match;

/** Wire format of the live board: the whole of it for the API, matches and messages for the channels. */
public final class BoardJson {

    /** {@code Json.createObjectBuilder()} looks the provider up at every call: too dear for each client each second. */
    private static final JsonBuilderFactory JSON = Json.createBuilderFactory(Map.of());

    private BoardJson() {
    }

    public static String of(List<Match> matches) {
        JsonArrayBuilder array = JSON.createArrayBuilder();
        matches.forEach(match -> array.add(object(match)));
        return array.build().toString();
    }

    /** What a match can change while it is played. Anything else is sent only with a whole match. */
    private static final List<String> MOVING = List.of("clock", "detail", "score", "finished", "suspended", "odds");

    /** A match as last computed: its members, to tell what moved, and the whole of it written out. */
    public record Written(JsonObject members, String whole) {

        /**
         * What a client that holds {@code before} needs: nothing (null), the members that moved, or the
         * whole match if another one has taken the slot.
         */
        public String since(Written before) {
            if (before == null || !before.members.get("id").equals(members.get("id"))) {
                return whole;
            }
            JsonObjectBuilder moved = JSON.createObjectBuilder()
                    .add("slot", members.get("slot"))
                    .add("id", members.get("id"));
            boolean any = false;
            for (String name : MOVING) {
                if (!members.get(name).equals(before.members.get(name))) {
                    moved.add(name, members.get(name));
                    any = true;
                }
            }
            return any ? moved.build().toString() : null;
        }
    }

    public static Written write(Match match) {
        JsonObject members = object(match).build();
        return new Written(members, members.toString());
    }

    /** A message around matches already written; {@code full} when it holds all a client asked for. */
    public static String message(long seq, boolean full, List<String> matches, String slip) {
        return "{\"seq\":" + seq + ",\"full\":" + full + ",\"matches\":[" + String.join(",", matches) + "]"
                + (slip == null ? "" : ",\"slip\":" + slip) + "}";
    }

    private static JsonObjectBuilder object(Match match) {
        JsonObjectBuilder odds = JSON.createObjectBuilder();
        match.odds().forEach((selection, price) -> odds.add(selection.name(), price));
        return JSON.createObjectBuilder()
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
        JsonObjectBuilder labels = JSON.createObjectBuilder();
        match.sport().selections().forEach(s -> labels.add(s.name(), Texts.label(s, match.line())));
        return labels;
    }
}
