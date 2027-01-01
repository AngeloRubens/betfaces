package it.betfaces.web;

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

import it.betfaces.feed.Match;
import it.betfaces.feed.OddsFeed;
import it.betfaces.feed.Selection;

class ChannelTest {

    /** Three matches, set by hand. */
    private final Map<Integer, Match> board = new java.util.TreeMap<>();

    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) {
            return List.copyOf(board.values());
        }

        @Override public Optional<Match> match(String id, Instant at) {
            return Optional.empty();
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
        String many = "0" + ",0".repeat(Subscription.MAX_SLOTS);
        assertEquals("Not a subscription", new Subscription(0).accept("{\"slots\":[" + many + "]}", 1000, 0));
        assertEquals("Not a subscription", new Subscription(0).accept("x".repeat(Subscription.MAX_MESSAGE + 1), 1000, 0));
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
}
