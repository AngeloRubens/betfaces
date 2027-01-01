package it.betfaces.web.socket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.SendHandler;
import jakarta.websocket.SendResult;
import jakarta.websocket.Session;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.BettingService;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.feed.Selection;
import it.betfaces.web.security.Services;
import it.betfaces.infrastructure.feed.SimulatedFeed;

class FilterAndSocketTest {

    private final RegressionTest.Ticking clock = new RegressionTest.Ticking();
    private int laterPrice = 200;

    /** One match at 2.00 now and at {@link #laterPrice} from the next second on. */
    private BettingService service() {
        Instant start = clock.now;
        OddsFeed feed = new OddsFeed() {
            @Override public List<Match> matches(Instant at) { return List.of(match("0-1", at).orElseThrow()); }
            @Override public Optional<Match> match(String id, Instant at) {
                int price = at.isAfter(start) ? laterPrice : 200;
                Map<Selection, Integer> prices = Map.of(Selection.HOME, price, Selection.AWAY, price);
                return Optional.of(new Match(id, 0, "a", "b", 1, 0, 0, false, false, prices));
            }
        };
        return new BettingService(feed, new InMemoryBetStore(clock, Duration.ofHours(1), 10), clock);
    }

    private Bet.Status after(int price) {
        laterPrice = price;
        BettingService service = service();
        service.place("u", UUID.randomUUID().toString(), "0-1", Selection.HOME, 200, 10);
        clock.now = clock.now.plusSeconds(5);
        return service.bets("u").getFirst().status();
    }

    @Test
    void theToleranceIsFivePercentBothWays() {
        assertEquals(Bet.Status.ACCEPTED, after(210));
        assertEquals(Bet.Status.ACCEPTED, after(190));
        assertEquals(Bet.Status.REJECTED, after(211));
        assertEquals(Bet.Status.REJECTED, after(189));
    }

    @Test
    void aReusedKeyForAnotherBetIsInvalid() {
        BettingService service = service();
        String key = UUID.randomUUID().toString();
        assertEquals(BettingService.Result.PLACED, service.place("u", key, "0-1", Selection.HOME, 200, 10));
        assertEquals(BettingService.Result.INVALID, service.place("u", key, "0-1", Selection.AWAY, 200, 10));
        assertEquals(BettingService.Result.INVALID, service.place("u", key, "0-2", Selection.HOME, 200, 10));
        assertEquals(BettingService.Result.DUPLICATE, service.place("u", key, "0-1", Selection.HOME, 200, 10));
    }

    private Cookie issued;

    /** Status sent by the filter, or 0 when the request went through. */
    private int filter(String method, String uri, Map<String, String> headers, String viewState) throws Exception {
        issued = null;
        IdentityFilter filter = new IdentityFilter();
        Field services = IdentityFilter.class.getDeclaredField("services");
        services.setAccessible(true);
        services.set(filter, new Services());
        int[] status = {-1};
        HttpServletRequest request = proxy(HttpServletRequest.class, (name, args) -> switch (name) {
            case "getMethod" -> method;
            case "getRequestURI" -> uri;
            case "getContextPath" -> "";
            case "getHeader" -> headers.get(args[0]);
            case "getParameter" -> viewState;
            case "isSecure" -> false;
            default -> null;
        });
        HttpServletResponse response = proxy(HttpServletResponse.class, (name, args) -> {
            if (name.equals("sendError")) status[0] = (Integer) args[0];
            if (name.equals("addHeader") && "Set-Cookie".equals(args[0])) {
                issued = new Cookie("x", "y");
                issued.setSecure(args[1].toString().contains("; Secure"));
            }
            return null;
        });
        filter.doFilter(request, response, (q, r) -> status[0] = 0);
        return status[0];
    }

    private static <T> T proxy(Class<T> type, java.util.function.BiFunction<String, Object[], Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (p, m, a) -> answer.apply(m.getName(), a)));
    }

    @Test
    void theFilterGuardsPostbacks() throws Exception {
        assertEquals(0, filter("GET", "/", Map.of(), null));
        assertEquals(405, filter("GET", "/", Map.of(), "stateless"));
        assertEquals(405, filter("HEAD", "/", Map.of(), "stateless"));
        assertEquals(403, filter("POST", "/", Map.of("Host", "h"), "stateless"));
        assertEquals(403, filter("POST", "/",
                Map.of("Host", "h", "Origin", "http://evil", "Sec-Fetch-Site", "cross-site"), "stateless"));
        assertEquals(403, filter("POST", "/",
                Map.of("Host", "h", "Origin", "http://a.h", "Sec-Fetch-Site", "same-site"), "stateless"));
        assertEquals(0, filter("POST", "/",
                Map.of("Host", "backend", "Origin", "https://h", "Sec-Fetch-Site", "same-origin"), "stateless"));
        assertEquals(0, filter("POST", "/", Map.of("Host", "h", "Origin", "http://h"), "stateless"));
    }

    @Test
    void theCookieIsSecureBehindATlsProxy() throws Exception {
        filter("POST", "/", Map.of("Host", "h", "Origin", "http://h"), "stateless");
        assertFalse(issued.getSecure());
        filter("POST", "/", Map.of("Host", "h", "Origin", "https://h", "X-Forwarded-Proto", "https"), "stateless");
        assertTrue(issued.getSecure());
    }

    @Test
    void aGetIssuesNoIdentitySoThatItCanBeShared() throws Exception {
        assertEquals(0, filter("GET", "/", Map.of(), null));
        assertNull(issued);
    }

    @Test
    void aPathThatClimbsOutIsNotAnonymous() {
        for (String path : List.of("/ws/../index.xhtml", "/ws/%2e%2E/index.xhtml", "/ws/x/..;a=b/../index.xhtml",
                "/jakarta.faces.resource/../index.xhtml")) {
            assertFalse(IdentityFilter.isAnonymous(path), path);
        }
    }

    @Test
    void aNewClientGetsLimitsOnWhatItSendsAndOnHowLongASendMayTake() {
        List<String> limits = new ArrayList<>();
        RemoteEndpoint.Async async = proxy(RemoteEndpoint.Async.class, (name, args) -> {
            limits.add(name + " " + args[0]);
            return null;
        });
        Session session = proxy(Session.class, (name, args) -> {
            if (name.equals("getAsyncRemote")) {
                return async;
            }
            if (name.startsWith("setMax")) {
                limits.add(name + " " + args[0]);
            }
            return name.equals("hashCode") ? 1 : null;
        });
        new OddsBroadcaster().add(session);
        assertEquals(List.of("setMaxTextMessageBufferSize 768", "setMaxBinaryMessageBufferSize 768",
                "setSendTimeout 5000"), limits);
    }

    @Test
    void aClientWhoseSendTimedOutIsClosed() throws Exception {
        int[] closed = {0};
        RemoteEndpoint.Async async = proxy(RemoteEndpoint.Async.class, (name, args) -> {
            if (name.equals("sendText")) {
                ((SendHandler) args[1]).onResult(new SendResult(new java.util.concurrent.TimeoutException()));
            }
            return null;
        });
        Session session = (Session) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Session.class}, (p, m, a) -> switch (m.getName()) {
            case "isOpen" -> closed[0] == 0;
            case "getAsyncRemote" -> async;
            case "hashCode" -> 1;
            case "equals" -> p == a[0];
            case "close" -> { closed[0]++; yield null; }
            default -> null;
        });
        OddsBroadcaster b = new OddsBroadcaster();
        Field f = OddsBroadcaster.class.getDeclaredField("feed");
        f.setAccessible(true);
        f.set(b, new SimulatedFeed(1, 2));
        b.add(session);
        Method tick = OddsBroadcaster.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        tick.invoke(b);
        assertEquals(1, closed[0]);
    }
}
