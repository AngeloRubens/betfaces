package it.betfaces.web;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import jakarta.json.Json;
import jakarta.json.JsonArrayBuilder;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonValue;

import it.betfaces.app.Claim;
import it.betfaces.app.ClaimResult;
import it.betfaces.app.PlaceBet;
import it.betfaces.app.Promotion;
import it.betfaces.app.PlaceResult;
import it.betfaces.app.Texts;
import it.betfaces.app.Wallet;
import it.betfaces.bet.Bet;
import it.betfaces.bet.Leg;
import it.betfaces.bet.Pick;
import it.betfaces.bet.Rewards;

/** Wire format of the API. */
final class ApiJson {

    private ApiJson() {
    }

    /** Empty for anything that is not an object of the expected shape: the values are the facade's to judge. */
    static Optional<PlaceBet> placeBet(String body) {
        try (JsonReader reader = Json.createReader(new StringReader(body))) {
            JsonObject object = reader.readObject();
            List<Pick> picks = new ArrayList<>();
            for (JsonValue value : object.getJsonArray("picks")) {
                JsonObject pick = value.asJsonObject();
                Optional<Pick> read = Pick.of(pick.getString("matchId"), pick.getString("selection"),
                        pick.getJsonNumber("odds").longValueExact());
                if (read.isEmpty()) {
                    return Optional.empty();
                }
                picks.add(read.get());
            }
            return Optional.of(new PlaceBet(object.getString("key"), picks,
                    object.getJsonNumber("stake").longValueExact(), object.getBoolean("takeHigher", false)));
        }
        // Not JSON, a missing member, or one of another type.
        catch (JsonException | NullPointerException | ClassCastException | ArithmeticException
                | IllegalStateException e) {
            return Optional.empty();
        }
    }

    static JsonObject wallet(Wallet wallet) {
        JsonArrayBuilder bets = Json.createArrayBuilder();
        for (Bet bet : wallet.bets()) {
            JsonArrayBuilder legs = Json.createArrayBuilder();
            for (Leg leg : bet.legs()) {
                legs.add(Json.createObjectBuilder()
                        .add("matchId", leg.matchId())
                        .add("match", leg.label())
                        .add("selection", leg.selection().name())
                        .add("selectionLabel", Texts.label(leg.selection(), leg.line()))
                        .add("odds", leg.odds()));
            }
            bets.add(Json.createObjectBuilder()
                    .add("key", bet.key())
                    .add("status", bet.status().name())
                    .add("statusText", Texts.status(bet.status()))
                    .add("stake", bet.stake())
                    .add("odds", bet.odds())
                    .add("payout", bet.payout())
                    .add("legs", legs));
        }
        return Json.createObjectBuilder().add("balance", wallet.balance()).add("bets", bets).build();
    }

    static String placed(PlaceResult result, Wallet wallet) {
        return Json.createObjectBuilder()
                .add("outcome", result.outcome().name())
                .add("message", Texts.of(result.outcome()))
                .add("wallet", wallet(wallet))
                .build().toString();
    }

    static Optional<Claim> claim(String body) {
        try (JsonReader reader = Json.createReader(new StringReader(body))) {
            JsonObject object = reader.readObject();
            return Optional.of(new Claim(Rewards.Kind.valueOf(object.getString("kind")), object.getString("code", "")));
        }
        // Not JSON, no kind, or one there is not.
        catch (JsonException | NullPointerException | ClassCastException | IllegalArgumentException
                | IllegalStateException e) {
            return Optional.empty();
        }
    }

    static String promotions(List<Promotion> promotions) {
        JsonArrayBuilder array = Json.createArrayBuilder();
        for (Promotion promotion : promotions) {
            array.add(Json.createObjectBuilder()
                    .add("kind", promotion.offer().kind().name())
                    .add("code", promotion.offer().code())
                    .add("amount", promotion.offer().amount())
                    .add("claimed", promotion.claimed()));
        }
        return array.build().toString();
    }

    static String claimed(ClaimResult result, Wallet wallet) {
        return Json.createObjectBuilder()
                .add("outcome", result.outcome().name())
                .add("message", Texts.of(result))
                .add("wallet", wallet(wallet))
                .build().toString();
    }

    static String error(String message) {
        return Json.createObjectBuilder().add("message", message).build().toString();
    }
}
