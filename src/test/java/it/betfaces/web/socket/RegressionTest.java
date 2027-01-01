package it.betfaces.web.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;

import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;

import org.junit.jupiter.api.Test;

import it.betfaces.web.BoardJson;
import it.betfaces.domain.betting.Bet;
import it.betfaces.application.port.BetStore;
import it.betfaces.application.BettingService;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.web.security.NoSessionFilter;
import it.betfaces.web.security.NoSessionGuard;
import it.betfaces.domain.feed.Selection;
import it.betfaces.infrastructure.feed.SimulatedFeed;

class RegressionTest {

    static final class Ticking extends Clock {
        volatile Instant now = Instant.parse("2026-01-01T12:00:00Z");
        @Override public Instant instant() { return now; }
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId z) { return this; }
    }

    private final Ticking clock = new Ticking();
    private final SimulatedFeed feed = new SimulatedFeed(2026, 20);

    private BettingService service() {
        return new BettingService(feed, new InMemoryBetStore(clock, Duration.ofHours(2), 10_000), clock);
    }

    private static String key() { return UUID.randomUUID().toString(); }

    /** Bets on every price on the board of the real feed, at many instants. */
    @Test
    void mostBetsAreAcceptedWithTheRealFeed() {
        int accepted = 0, total = 0, user = 0;
        InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(2), 1_000_000);
        BettingService service = new BettingService(feed, store, clock);
        for (int s = 0; s < 420; s += 7) {
            Instant t = clock.now;
            List<String> users = new ArrayList<>();
            for (Match m : feed.matches(t)) {
                for (var e : m.odds().entrySet()) {
                    String u = "u" + user++;
                    assertEquals(BettingService.Result.PLACED,
                            service.place(u, key(), m.id(), e.getKey(), e.getValue(), 10));
                    users.add(u);
                }
            }
            clock.now = t.plus(BettingService.ACCEPTANCE_DELAY);
            for (String u : users) {
                total++;
                accepted += service.bets(u).getFirst().status() == Bet.Status.REJECTED ? 0 : 1;
            }
            clock.now = t.plusSeconds(7);
        }
        assertTrue(accepted * 2 > total, "accepted only " + accepted + " of " + total);
    }

    @Test
    void openBetsThatAreAlreadyDecidedDoNotBlockANewOne() {
        BettingService service = service();
        Match m = feed.matches(clock.now).stream().filter(x -> x.odds().size() == 5).findFirst().orElseThrow();
        for (int i = 0; i < 20; i++) {
            assertEquals(BettingService.Result.PLACED,
                    service.place("u", key(), m.id(), Selection.HOME, m.odds().get(Selection.HOME), 1));
        }
        clock.now = clock.now.plusSeconds(600);
        Match n = feed.matches(clock.now).stream().filter(x -> !x.odds().isEmpty()).findFirst().orElseThrow();
        var e = n.odds().entrySet().iterator().next();
        assertEquals(BettingService.Result.PLACED, service.place("u", key(), n.id(), e.getKey(), e.getValue(), 1));
    }

    @Test
    void theStoredMatchIdIsNotTheRawInput() {
        BettingService service = service();
        Match m = feed.matches(clock.now).stream().filter(x -> x.odds().size() == 5).findFirst().orElseThrow();
        String huge = "0".repeat(1_000_000) + m.id();
        service.place("u", key(), huge, Selection.HOME, m.odds().get(Selection.HOME), 1);
        for (Bet bet : service.bets("u")) {
            String stored = bet.legs().getFirst().matchId();
            assertTrue(stored.length() < 50, "stored id length " + stored.length());
        }
    }

    @Test
    void aReusedKeyWithADifferentStakeIsNotReportedAsReceived() {
        BettingService service = service();
        Match m = feed.matches(clock.now).stream().filter(x -> x.odds().size() == 5).findFirst().orElseThrow();
        String k = key();
        int odds = m.odds().get(Selection.HOME);
        service.place("u", k, m.id(), Selection.HOME, odds, 10);
        assertNotEquals(BettingService.Result.DUPLICATE, service.place("u", k, m.id(), Selection.HOME, odds, 50));
    }

    @Test
    void theAccountLimitHoldsUnderConcurrency() throws Exception {
        int worst = 0;
        for (int round = 0; round < 300; round++) {
            InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(2), 1);
            CyclicBarrier barrier = new CyclicBarrier(16);
            List<Callable<BetStore.Placement>> calls = new ArrayList<>();
            for (int i = 0; i < 16; i++) {
                String user = "u" + i;
                calls.add(() -> {
                    barrier.await();
                    Bet bet = new Bet(key(), "0-1", "a", Selection.HOME, 200, 1, Instant.EPOCH, Bet.Status.PENDING);
                    return store.place(user, bet);
                });
            }
            int placed = 0;
            try (var pool = Executors.newFixedThreadPool(16)) {
                for (var f : pool.invokeAll(calls)) placed += f.get() == BetStore.Placement.PLACED ? 1 : 0;
            }
            worst = Math.max(worst, placed);
        }
        assertEquals(1, worst);
    }

    /** Minutes with a goal, per side. */
    private static List<Set<Integer>> goals(SimulatedFeed feed, String id, Instant from) {
        Set<Integer> home = new TreeSet<>(), away = new TreeSet<>();
        int h = 0, a = 0;
        for (int s = 0; s <= 2 * 420; s++) {
            Match m = feed.match(id, from.plusSeconds(s)).orElse(null);
            if (m == null) continue;
            if (m.homeGoals() > h) home.add(m.minute());
            if (m.awayGoals() > a) away.add(m.minute());
            h = m.homeGoals();
            a = m.awayGoals();
        }
        return List.of(home, away);
    }

    /** With seed 0 the next match in a slot must not replay the goals of the current one. */
    @Test
    void theNextMatchDoesNotReplayTheCurrentOne() {
        SimulatedFeed zero = new SimulatedFeed(0, 20);
        int same = 0, any = 0;
        for (int slot = 0; slot < 20; slot++) {
            String id = zero.matches(clock.now).get(slot).id();
            long round = Long.parseLong(id.split("-")[1]);
            var current = goals(zero, id, clock.now.minusSeconds(420));
            var next = goals(zero, slot + "-" + (round + 1), clock.now);
            // draws shifted by one: next home at m uses the draw of current away at m
            for (int minute : next.get(0)) {
                any++;
                if (current.get(1).contains(minute)) same++;
            }
        }
        assertTrue(same * 4 < any,
                same + " of " + any + " next-match home goals fall on the minute of a current away goal");
    }

    // --- websocket ---

    static final class Fake {
        int sent, closed;
        boolean fail;
        boolean stalled;
        final Session session;
        SendHandler last;
        Fake(boolean fail) {
            this.fail = fail;
            RemoteEndpoint.Async async = (RemoteEndpoint.Async) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {RemoteEndpoint.Async.class}, (p, m, args) -> {
                        if (m.getName().equals("sendText")) {
                            if (this.fail) throw new IllegalStateException("The connection has been closed.");
                            sent++;
                            if (!stalled) ((SendHandler) args[1]).onResult(new SendResult());
                        }
                        return null;
                    });
            session = (Session) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[] {Session.class}, (p, m, args) -> switch (m.getName()) {
                case "isOpen" -> closed == 0;
                case "getAsyncRemote" -> async;
                case "hashCode" -> System.identityHashCode(p);
                case "equals" -> p == args[0];
                case "toString" -> "fake";
                case "close" -> { closed++; yield null; }
                default -> null;
            });
        }
    }

    private OddsBroadcaster broadcaster() throws Exception {
        OddsBroadcaster b = new OddsBroadcaster();
        Field f = OddsBroadcaster.class.getDeclaredField("feed");
        f.setAccessible(true);
        f.set(b, feed);
        return b;
    }

    private static void tick(OddsBroadcaster b) throws Exception {
        Method m = OddsBroadcaster.class.getDeclaredMethod("tick");
        m.setAccessible(true);
        m.invoke(b);
    }

    @Test
    void oneFailingClientDoesNotSilenceTheOthers() throws Exception {
        OddsBroadcaster b = broadcaster();
        List<Fake> good = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Fake bad = new Fake(true), ok = new Fake(false);
            good.add(ok);
            b.add(bad.session);
            b.add(ok.session);
        }
        tick(b);
        assertEquals(50, good.stream().filter(g -> g.sent == 1).count());
    }

    @Test
    void aClientWhoseSendFailedOnceIsServedAgain() throws Exception {
        OddsBroadcaster b = broadcaster();
        Fake f = new Fake(true);
        b.add(f.session);
        tick(b);
        f.fail = false;
        tick(b);
        assertTrue(f.sent == 1 || f.closed == 1, "an open client is skipped for ever");
    }

    @Test
    void aClientDroppedOnErrorIsClosedSoThatItReconnects() throws Exception {
        OddsBroadcaster b = broadcaster();
        OddsSocket socket = new OddsSocket();
        Field f = OddsSocket.class.getDeclaredField("broadcaster");
        f.setAccessible(true);
        f.set(socket, b);
        Fake client = new Fake(false);
        socket.open(client.session);
        socket.error(client.session, new RuntimeException("x"));
        tick(b);
        assertTrue(client.sent == 1 || client.closed == 1, "still open but never served again");
    }

    @Test
    void aSlowClientIsNotSentAMessageOnTopOfAnother() throws Exception {
        OddsBroadcaster b = broadcaster();
        Fake slow = new Fake(false);
        slow.stalled = true;
        b.add(slow.session);
        tick(b);
        tick(b);
        assertEquals(1, slow.sent);
    }

    @Test
    void theBoardCarriesTheOdds() {
        String json = BoardJson.of(List.of(new Match("0-1", 0, "a", "b", 3, 1, 0, false, false,
                Map.of(Selection.HOME, 240))));
        assertTrue(json.contains("\"odds\":{\"HOME\":240}"), json);
    }

    private static <T> T fake(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> answer.apply(method.getName(), args)));
    }

    private static jakarta.servlet.http.HttpServletRequest requestFor(String uri) {
        return fake(jakarta.servlet.http.HttpServletRequest.class, (name, args) -> switch (name) {
            case "getRequestURI" -> uri;
            case "getContextPath" -> "";
            default -> null;
        });
    }

    private static jakarta.servlet.http.HttpServletResponse response() {
        return fake(jakarta.servlet.http.HttpServletResponse.class, (name, args) -> null);
    }

    @Test
    void theSocketHandshakeIsToldThereIsNoSession() throws Exception {
        Object[] seen = {"unset"};
        new NoSessionFilter().doFilter(requestFor("/ws/odds"), response(),
                (wrapped, response) -> seen[0] = ((jakarta.servlet.http.HttpServletRequest) wrapped).getSession());
        assertNull(seen[0]);
    }

    @Test
    void askingForASessionFailsTheRequest() {
        var request = requestFor("/index.xhtml");
        assertThrows(IllegalStateException.class, () -> new NoSessionFilter().doFilter(request, response(),
                (wrapped, response) -> ((jakarta.servlet.http.HttpServletRequest) wrapped).getSession()));
    }

    @Test
    void aCreatedSessionIsAlwaysAnError() {
        var session = fake(jakarta.servlet.http.HttpSession.class, (name, args) -> null);
        assertThrows(IllegalStateException.class,
                () -> new NoSessionGuard().sessionCreated(new jakarta.servlet.http.HttpSessionEvent(session)));
    }

    @Test
    void onlyResourcesAndTheSocketSkipTheIdentity() {
        assertTrue(IdentityFilter.isAnonymous("/jakarta.faces.resource/theme.css.xhtml"));
        assertTrue(IdentityFilter.isAnonymous("/ws/odds"));
        for (String page : new String[] {"", "/", "/index.xhtml"}) {
            assertFalse(IdentityFilter.isAnonymous(page), page);
        }
    }

    @Test
    void theDefaultPortIsTheSameOrigin() {
        assertTrue(IdentityFilter.sameOrigin("https://example.com", "example.com:443"));
        assertTrue(IdentityFilter.sameOrigin("http://example.com", "example.com:80"));
    }
}
