package it.betfaces.web.socket;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.StringReader;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;

import org.junit.jupiter.api.Test;

import it.betfaces.application.BettingService;
import it.betfaces.application.Outcome;
import it.betfaces.web.Texts;
import it.betfaces.web.Protocol;
import it.betfaces.application.BettingFacadeImpl;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.feed.Selection;

class ChannelTest {

    /** Three matches, set by hand. */
    private final Map<Integer, Match> board = new java.util.TreeMap<>();

    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) {
            return List.copyOf(board.values());
        }

        @Override public Optional<Match> match(String id, Instant at) {
            return board.values().stream().filter(m -> m.id().equals(id)).findFirst();
        }
    };

    private void put(int slot, int round, int price) {
        board.put(slot, new Match(slot + "-" + round, slot, "a", "b", 1, 0, 0, false, false,
                Map.of(Selection.HOME, price)));
    }

    /** A client that records what it is sent; while {@code slow}, its sends do not end. */
    private static final class Client {
        final List<JsonObject> received = new ArrayList<>();
        boolean slow;
        int closed;
        Runnable leaves;
        SendHandler waiting;
        final Session session;

        Client() {
            Object async = proxy(RemoteEndpoint.Async.class, (name, args) -> {
                if (name.equals("sendText") && leaves != null) {
                    leaves.run();
                    throw new IllegalStateException("closed");
                }
                if (name.equals("sendText")) {
                    received.add(Json.createReader(new StringReader((String) args[0])).readObject());
                    if (slow) {
                        waiting = (SendHandler) args[1];
                    }
                    else {
                        ((SendHandler) args[1]).onResult(new SendResult());
                    }
                }
                return null;
            });
            session = proxy(Session.class, (name, args) -> switch (name) {
                case "isOpen" -> true;
                case "getAsyncRemote" -> async;
                case "close" -> {
                    closed++;
                    yield null;
                }
                default -> null;
            });
        }

        private static <T> T proxy(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer) {
            return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                    (p, method, args) -> switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(p);
                        case "equals" -> p == args[0];
                        default -> answer.apply(method.getName(), args);
                    }));
        }

        /** The members of the match with this id in the last message. */
        java.util.Set<String> members(String id) {
            return received.getLast().getJsonArray("matches").stream().map(m -> m.asJsonObject())
                    .filter(m -> m.getString("id").equals(id)).findFirst().orElseThrow().keySet();
        }

        /** "full" or "delta", then the ids of the matches of the last message. */
        String last() {
            JsonObject message = received.getLast();
            StringBuilder text = new StringBuilder(message.getBoolean("full") ? "full" : "delta");
            message.getJsonArray("matches").forEach(m -> text.append(' ').append(m.asJsonObject().getString("id")));
            return text.toString();
        }
    }

    private final OddsBroadcaster broadcaster = new OddsBroadcaster();

    private void tick() throws Exception {
        Method tick = OddsBroadcaster.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        tick.invoke(broadcaster);
    }

    private Client join(String slots) throws Exception {
        Field field = OddsBroadcaster.class.getDeclaredField("feed");
        field.setAccessible(true);
        field.set(broadcaster, feed);
        Field betting = OddsBroadcaster.class.getDeclaredField("betting");
        betting.setAccessible(true);
        betting.set(broadcaster, new BettingFacadeImpl(feed, null, null));
        Client client = new Client();
        broadcaster.add(client.session);
        if (slots != null) {
            subscribe(client, slots);
        }
        return client;
    }

    private void subscribe(Client client, String slots) {
        broadcaster.subscribe(client.session, "{\"slots\":[" + slots + "]}");
    }

    private void three() {
        put(0, 1, 200);
        put(1, 1, 200);
        put(2, 1, 200);
    }

    @Test
    void aClientGetsOnlyTheMatchesItAskedForAndThenOnlyTheirChanges() throws Exception {
        three();
        Client client = join("0,1");
        Client silent = join(null);
        tick();
        assertEquals("delta 0-1 1-1", client.last(), "whole, as just asked for");
        assertEquals("delta", silent.last(), "nothing was asked for");
        tick();
        assertEquals("delta", client.last(), "a tick without changes is a heartbeat");
        put(1, 1, 210);
        put(2, 1, 210);
        tick();
        assertEquals("delta 1-1", client.last(), "slot 2 was not asked for");
        put(0, 2, 200); // the next match takes the slot
        tick();
        assertEquals("delta 0-2", client.last());
    }

    @Test
    void aMatchAskedForArrivesAtOnceEvenIfNothingChangedAndOneDroppedStops() throws Exception {
        three();
        Client client = join("0");
        tick();
        subscribe(client, "0,2");
        tick();
        assertEquals("delta 2-1", client.last());
        subscribe(client, "0");
        put(2, 1, 250);
        tick();
        assertEquals("delta", client.last());
        // Dropped and taken back between two ticks: the page no longer trusts what it has.
        subscribe(client, "");
        subscribe(client, "0");
        tick();
        assertEquals("delta 0-1", client.last());
    }

    @Test
    void aClientThatSkippedATickGetsAllItsMatchesNext() throws Exception {
        three();
        Client slow = join("0,1");
        slow.slow = true;
        tick();
        put(0, 1, 150); // while the first send is still under way
        tick();
        assertEquals(1, slow.received.size());
        slow.slow = false;
        slow.waiting.onResult(new SendResult());
        tick();
        assertEquals("full 0-1 1-1", slow.last(), "the change it missed would be lost");
        tick();
        assertEquals("delta", slow.last());
    }

    @Test
    void everybodyGetsTheirMatchesAgainNowAndThen() throws Exception {
        three();
        Client client = join("1");
        for (int i = 0; i < 2 * OddsBroadcaster.FULL_EVERY; i++) {
            tick();
        }
        assertTrue(client.received.get(OddsBroadcaster.FULL_EVERY - 1).getBoolean("full"));
        assertEquals(1, client.received.get(2 * OddsBroadcaster.FULL_EVERY - 1).getJsonArray("matches").size());
        assertFalse(client.received.get(OddsBroadcaster.FULL_EVERY).getBoolean("full"));
    }

    @Test
    void onlyWhatMovedIsSentAndNamesOnlyWithAWholeMatch() throws Exception {
        three();
        Client client = join("0");
        tick();
        assertTrue(client.members("0-1").containsAll(List.of("home", "away", "labels", "odds")), "whole at first");
        put(0, 1, 210);
        tick();
        assertEquals(java.util.Set.of("slot", "id", "odds"), client.members("0-1"));
        put(0, 2, 210);
        tick();
        assertTrue(client.members("0-2").containsAll(List.of("home", "labels")), "a new match goes whole");
    }

    @Test
    void messagesAreNumberedWithoutHolesAndAResyncBringsEverything() throws Exception {
        three();
        Client client = join("0,1");
        Client slow = join("0");
        tick();
        slow.slow = true;
        for (int i = 0; i < 4; i++) {
            tick();
        }
        assertEquals(2, slow.received.size(), "nothing is queued for a slow client");
        slow.slow = false;
        slow.waiting.onResult(new SendResult());
        tick();
        assertEquals(3, slow.received.getLast().getInt("seq"), "a skipped tick takes no number");
        for (int i = 0; i < client.received.size(); i++) {
            assertEquals(i + 1, client.received.get(i).getInt("seq"));
        }
        broadcaster.subscribe(client.session, "resync");
        tick();
        assertEquals("full 0-1 1-1", client.last());
        assertEquals(0, client.closed);
    }

    /** It closes while the tick is sending to it: the session must not be kept for ever. */
    @Test
    void nothingIsKeptOfAClientThatLeavesDuringTheTick() throws Exception {
        three();
        Client client = join("0");
        client.leaves = () -> broadcaster.remove(client.session);
        tick();
        for (String name : List.of("clients", "behind", "busy")) {
            Field field = OddsBroadcaster.class.getDeclaredField(name);
            field.setAccessible(true);
            Object kept = field.get(broadcaster);
            assertTrue(kept instanceof Map<?, ?> map ? map.isEmpty() : ((java.util.Set<?>) kept).isEmpty(), name);
        }
    }

    @Test
    void aMessageInPiecesIsPutTogetherButNeverBeyondItsLimit() throws Exception {
        three();
        Client client = join(null);
        broadcaster.subscribe(client.session, "{\"slots\":", false);
        broadcaster.subscribe(client.session, "[1]}", true);
        tick();
        assertEquals("delta 1-1", client.last());
        broadcaster.subscribe(client.session, "1".repeat(Subscription.MAX_MESSAGE), false);
        assertEquals(0, client.closed);
        broadcaster.subscribe(client.session, "1", false);
        assertEquals(1, client.closed);

        Client crumbs = join(null);
        for (int i = 0; i <= Subscription.BURST; i++) {
            broadcaster.subscribe(crumbs.session, "", false);
        }
        assertEquals(1, crumbs.closed, "empty pieces without end");
    }

    private void refused(String message) throws Exception {
        three();
        Client client = join(null);
        broadcaster.subscribe(client.session, message);
        assertEquals(1, client.closed, message);
        tick();
        assertTrue(client.received.isEmpty(), "still served after " + message);
    }

    @Test
    void whatIsNotASetOfKnownMatchesClosesTheConnection() throws Exception {
        for (String message : List.of("", "hello", "{}", "{\"slots\":[0],\"more\":1}", "{\"slots\":[-1]}",
                "{\"slots\":[1.5]}", "{\"slots\":[\"0\"]}", "{\"slots\":[0,]}", "{\"slots\": [0]}")) {
            refused(message);
        }
    }

    @Test
    void anUnknownOrRepeatedMatchClosesTheConnection() throws Exception {
        refused("{\"slots\":[3]}");
        refused("{\"slots\":[1,1]}");
    }

    @Test
    void tooManyMatchesOrTooLongAMessageClosesTheConnection() {
        String many = "0" + ",0".repeat(Protocol.MAX_SLOTS);
        assertEquals("Not a subscription", new Subscription(0).accept("{\"slots\":[" + many + "]}", 1000, 0));
        assertEquals("Too long", new Subscription(0).accept("x".repeat(Subscription.MAX_MESSAGE + 1), 1000, 0));
    }

    @Test
    void changesBeyondTheRateCloseTheConnectionAndTimeGivesThemBack() {
        Subscription subscription = new Subscription(0);
        for (int i = 0; i < Subscription.BURST; i++) {
            assertEquals(null, subscription.accept("{\"slots\":[]}", 3, 0));
        }
        assertEquals("Too many changes", subscription.accept("{\"slots\":[]}", 3, 0));
        assertEquals(null, subscription.accept("{\"slots\":[]}", 3, 1_000_000_000L));
    }

    private static String pick(String match, int agreed) {
        return "{\"match\":\"" + match + "\",\"selection\":\"HOME\",\"agreed\":" + agreed + "}";
    }

    private static String slip(int revision, boolean higher, int stake, String... picks) {
        return "{\"slip\":{\"rev\":" + revision + ",\"higher\":" + higher + ",\"stake\":" + stake + ",\"picks\":["
                + String.join(",", picks) + "]}}";
    }

    private static JsonObject quote(Client client) {
        return client.received.getLast().getJsonObject("slip");
    }

    @Test
    void aSlipIsAnsweredAtOnceAndAgainOnlyWhenWhatItSaysChanges() throws Exception {
        three();
        Client client = join("");
        tick();
        broadcaster.subscribe(client.session, slip(1, false, 10, pick("0-1", 200), pick("1-1", 200)));
        assertEquals(1, quote(client).getInt("rev"), "not answered at once");
        assertFalse(quote(client).getBoolean("blocked"));
        assertTrue(quote(client).getString("total").contains("4.00"), quote(client).toString());
        assertTrue(quote(client).getString("win").contains("40"), quote(client).toString());
        tick();
        assertNull(client.received.getLast().get("slip"), "the same thing said twice");
        put(0, 1, 250);
        tick();
        assertTrue(quote(client).getBoolean("blocked"), "a changed price was not noticed");
        assertTrue(quote(client).getBoolean("acceptable"));
        assertEquals(250, quote(client).getJsonArray("lines").getJsonObject(0).getInt("current"));
        assertEquals(200, quote(client).getJsonArray("lines").getJsonObject(0).getInt("odds"));
        broadcaster.subscribe(client.session, "resync");
        assertNotNull(client.received.getLast().get("slip"), "lost with the gap, and not said again");
        tick();
        long expected = 1;
        for (JsonObject message : client.received) {
            assertEquals(expected++, message.getJsonNumber("seq").longValue());
        }
    }

    @Test
    void aHigherPriceIsTakenOnlyByAPlayerWhoSaidSoAndALowerOneNever() throws Exception {
        three();
        Client client = join("");
        put(0, 1, 250);
        broadcaster.subscribe(client.session, slip(1, true, 10, pick("0-1", 200)));
        assertFalse(quote(client).getBoolean("blocked"));
        assertEquals(250, quote(client).getJsonArray("lines").getJsonObject(0).getInt("odds"));
        assertTrue(quote(client).getString("notes").contains("2.00"), quote(client).toString());
        put(0, 1, 150);
        tick();
        assertTrue(quote(client).getBoolean("blocked"), "a lower price was taken");
    }

    @Test
    void aSlipThatIsNotExactlyOneClosesTheConnection() throws Exception {
        String[] nine = java.util.stream.IntStream.range(0, 9).mapToObj(i -> pick(i + "-1", 200)).toArray(String[]::new);
        for (String message : new String[] {
                slip(1, true, 10, pick("0-1", 200), pick("0-2", 200)).replace("0-2", "0-1"),
                slip(1, true, 10, nine),
                slip(1, true, 10, pick("0-1", 200)).replace("HOME", "NOBODY"),
                slip(1, true, 10).replace("\"stake\":10", "\"stake\":-1"),
                slip(1, true, 10) + " "}) {
            assertNotNull(new Subscription(0).accept(message, 1000, 0), message);
        }
        String[] eight = java.util.Arrays.copyOf(nine, 8);
        assertNull(new Subscription(0).accept(slip(1, true, 999_999, eight), 1000, 0));
    }

    @Test
    void slipsHaveAnAllowanceOfTheirOwn() {
        Subscription subscription = new Subscription(0);
        for (int i = 0; i < Subscription.BURST; i++) {
            assertNull(subscription.accept(slip(i, true, 10), 1000, 0));
        }
        assertNull(subscription.accept("{\"slots\":[]}", 1000, 0), "slips used up the subscriptions");
        assertEquals("Too many changes", subscription.accept(slip(99, true, 10), 1000, 0));
    }
    @Test
    void aSlipIsPricedAgainOnlyWhenOneOfItsMatchesHasMoved() {
        Subscription subscription = new Subscription(0);
        subscription.accept("{\"slip\":{\"rev\":1,\"higher\":true,\"stake\":10,\"picks\":["
                + "{\"match\":\"1-1\",\"selection\":\"HOME\",\"agreed\":200}]}}", 3, 0);
        int[] priced = {0};
        java.util.function.Function<Subscription.Slip, String> quote = slip -> "quote " + ++priced[0];
        assertEquals("quote 1", subscription.news(quote));
        java.util.BitSet elsewhere = new java.util.BitSet();
        elsewhere.set(0);
        elsewhere.set(2);
        subscription.touched(elsewhere);
        assertNull(subscription.news(quote));
        assertEquals(1, priced[0], "priced although none of its matches moved");
        java.util.BitSet its = new java.util.BitSet();
        its.set(1);
        subscription.touched(its);
        subscription.touched(elsewhere); // a client that could not be sent to is still owed the price
        assertEquals("quote 2", subscription.news(quote));
    }

    @Test
    void theLargestNumberAClientMayWriteFillsItsDigits() {
        // The messages are checked by how many digits a number has.
        assertTrue(String.valueOf(Protocol.MAX_NUMBER).matches("9+"), "not all nines: " + Protocol.MAX_NUMBER);
    }


    @Test
    void aSlipAtPricesNoMatchHasIsAnsweredAndDoesNotSilenceItsClient() throws Exception {
        put(0, 1, 200);
        Client client = join("0");
        String picks = java.util.stream.IntStream.range(0, 8)
                .mapToObj(slot -> "{\"match\":\"" + slot + "-9\",\"selection\":\"HOME\",\"agreed\":999999}")
                .collect(java.util.stream.Collectors.joining(","));
        broadcaster.subscribe(client.session, "{\"slip\":{\"rev\":1,\"higher\":true,\"stake\":10,\"picks\":[" + picks + "]}}");
        assertTrue(client.received.stream().anyMatch(message -> message.containsKey("slip")), "the slip is not answered");
        int before = client.received.size();
        tick();
        assertEquals(before + 1, client.received.size(), "the client hears nothing any more");
    }
    @Test
    void aStakeNoBetMayHaveBlocksTheSlipAndSaysWhy() throws Exception {
        put(0, 1, 200);
        Client client = join("0");
        String why = Texts.of(Outcome.BAD_STAKE);
        int revision = 0;
        for (long stake : new long[] {0, BettingService.MAX_STAKE + 1, 1, BettingService.MAX_STAKE}) {
            broadcaster.subscribe(client.session, "{\"slip\":{\"rev\":" + ++revision + ",\"higher\":true,\"stake\":" + stake
                    + ",\"picks\":[{\"match\":\"0-1\",\"selection\":\"HOME\",\"agreed\":200}]}}");
            var said = client.received.get(client.received.size() - 1).getJsonObject("slip");
            assertEquals(revision, said.getInt("rev"));
            boolean refused = stake < 1 || stake > BettingService.MAX_STAKE;
            assertEquals(refused, said.getBoolean("blocked"), "stake " + stake);
            assertEquals(refused, said.getString("notes").contains(why), said.getString("notes"));
            assertEquals(refused, said.getString("win").isEmpty(), "what stake " + stake + " would win");
        }
    }

}
