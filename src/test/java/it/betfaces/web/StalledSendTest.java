package it.betfaces.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.websocket.RemoteEndpoint;
import jakarta.websocket.Session;

import org.junit.jupiter.api.Test;

import it.betfaces.feed.SimulatedFeed;

class StalledSendTest {

    /** The runtime never answers: neither success nor a timeout. */
    @Test
    @SuppressWarnings("unchecked")
    void aSendThatNeverEndsClosesTheClient() throws Exception {
        CountDownLatch closed = new CountDownLatch(1);
        int[] sent = {0};
        Object async = Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {RemoteEndpoint.Async.class}, (p, m, a) -> {
            if (m.getName().equals("sendText")) sent[0]++;
            return null;
        });
        Session session = (Session) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Session.class}, (p, m, a) -> switch (m.getName()) {
            case "isOpen" -> true;
            case "getAsyncRemote" -> async;
            case "hashCode" -> 1;
            case "equals" -> p == a[0];
            case "close" -> { closed.countDown(); yield null; }
            default -> null;
        });
        OddsBroadcaster b = new OddsBroadcaster();
        Field feed = OddsBroadcaster.class.getDeclaredField("feed");
        feed.setAccessible(true);
        feed.set(b, new SimulatedFeed(1, 2));
        Method tick = OddsBroadcaster.class.getDeclaredMethod("tick");
        tick.setAccessible(true);
        b.add(session, it.betfaces.feed.Sport.FOOTBALL);
        tick.invoke(b);
        tick.invoke(b);
        assertEquals(1, closed.getCount(), "closed too early");
        Field busy = OddsBroadcaster.class.getDeclaredField("busy");
        busy.setAccessible(true);
        ((Map<Session, Long>) busy.get(b)).put(session, System.nanoTime() - OddsBroadcaster.STALLED_NANOS - 1);
        tick.invoke(b);
        assertTrue(closed.await(5, TimeUnit.SECONDS), "a stalled client keeps its slot");
        assertEquals(1, sent[0]);
    }
}
