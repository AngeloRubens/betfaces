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
import it.betfaces.feed.Sport;

class ChannelTest {

    /** Two football slots and one tennis match, set by hand. */
    private final Map<Integer, Match> board = new java.util.TreeMap<>();

    private final OddsFeed feed = new OddsFeed() {
        @Override public List<Match> matches(Instant at) {
            return List.copyOf(board.values());
        }

        @Override public Optional<Match> match(String id, Instant at) {
            return Optional.empty();
        }
    };

    private void put(int slot, int round, Sport sport, int price) {
        board.put(slot, new Match(slot + "-" + round, slot, "a", "b", 1, 0, 0, false, false,
                Map.of(Selection.HOME, price), sport, 0, ""));
    }

    /** A client that records what it is sent; while {@code slow}, its sends do not end. */
    private static final class Client {
        final List<JsonObject> received = new ArrayList<>();
        boolean slow;
        SendHandler waiting;
        final Session session;

        Client() {
            Object async = proxy(RemoteEndpoint.Async.class, (name, args) -> {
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

    private Client join(Sport sport) throws Exception {
        Field field = OddsBroadcaster.class.getDeclaredField("feed");
        field.setAccessible(true);
        field.set(broadcaster, feed);
        Client client = new Client();
        broadcaster.add(client.session, sport);
        return client;
    }

    @Test
    void aNewClientGetsItsSportWholeThenOnlyWhatChanges() throws Exception {
        put(0, 1, Sport.FOOTBALL, 200);
        put(1, 1, Sport.FOOTBALL, 200);
        put(2, 1, Sport.TENNIS, 200);
        Client football = join(Sport.FOOTBALL);
        tick();
        assertEquals("full 0-1 1-1", football.last());
        tick();
        assertEquals("delta", football.last(), "a tick without changes is a heartbeat");
        put(1, 1, Sport.FOOTBALL, 210);
        put(2, 1, Sport.TENNIS, 210);
        tick();
        assertEquals("delta 1-1", football.last());
        Client tennis = join(Sport.TENNIS);
        tick();
        assertEquals("full 2-1", tennis.last());
        assertEquals("delta", football.last());
        put(0, 2, Sport.FOOTBALL, 200); // the next match takes the slot
        tick();
        assertEquals("delta 0-2", football.last());
    }

    @Test
    void aClientThatSkippedATickGetsEverythingNext() throws Exception {
        put(0, 1, Sport.FOOTBALL, 200);
        put(1, 1, Sport.FOOTBALL, 200);
        Client slow = join(Sport.FOOTBALL);
        slow.slow = true;
        tick();
        put(0, 1, Sport.FOOTBALL, 150); // while the first send is still under way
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
    void everybodyGetsEverythingNowAndThen() throws Exception {
        put(0, 1, Sport.FOOTBALL, 200);
        Client client = join(Sport.FOOTBALL);
        for (int i = 0; i < 2 * OddsBroadcaster.FULL_EVERY; i++) {
            tick();
        }
        assertTrue(client.received.get(OddsBroadcaster.FULL_EVERY - 1).getBoolean("full"));
        assertTrue(client.received.get(2 * OddsBroadcaster.FULL_EVERY - 1).getBoolean("full"));
        assertFalse(client.received.get(OddsBroadcaster.FULL_EVERY).getBoolean("full"));
    }
}
