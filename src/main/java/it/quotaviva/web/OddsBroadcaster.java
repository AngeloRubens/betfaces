package it.quotaviva.web;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.event.Startup;
import jakarta.inject.Inject;
import jakarta.websocket.CloseReason;
import jakarta.websocket.Session;

import it.quotaviva.feed.OddsFeed;

/** Sends the board to this node's clients once a second; every node computes the same board. */
@ApplicationScoped
public class OddsBroadcaster {

    static final int MAX_CLIENTS = 5_000;

    private final Set<Session> clients = ConcurrentHashMap.newKeySet();
    /** Sessions with a send under way, and when it started. */
    private final Map<Session, Long> busy = new ConcurrentHashMap<>();
    static final long STALLED_NANOS = TimeUnit.SECONDS.toNanos(10);

    @Inject
    private OddsFeed feed;

    /**
     * A plain thread, not a managed executor: the tick only reads computed data and needs no container
     * context, and GlassFish Embedded Web could not look up the default managed executor.
     */
    private ScheduledExecutorService scheduler;

    void start(@Observes Startup startup) {
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("odds-push").factory());
        scheduler.scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    void add(Session session) {
        if (clients.size() >= MAX_CLIENTS) {
            close(session, "Too many clients");
            return;
        }
        // Nothing is expected from clients, and one that stops reading must not keep its slot here.
        // GlassFish and Quarkus may still leave its TCP connection open: a proxy has to time that out.
        session.setMaxTextMessageBufferSize(128);
        session.setMaxBinaryMessageBufferSize(128);
        session.getAsyncRemote().setSendTimeout(5_000);
        clients.add(session);
    }

    void remove(Session session) {
        clients.remove(session);
        busy.remove(session);
    }

    private void tick() {
        try {
            if (clients.isEmpty()) {
                return;
            }
            String board = BoardJson.of(feed.matches(Instant.now()));
            for (Session session : clients) {
                // A slow client skips a tick instead of queueing messages without limit.
                Long since = session.isOpen() ? busy.putIfAbsent(session, System.nanoTime()) : Long.valueOf(System.nanoTime());
                if (since != null && System.nanoTime() - since > STALLED_NANOS) {
                    // Not every runtime reports the send timeout, and closing may block.
                    Thread.ofVirtual().start(() -> sent(session, false));
                }
                if (since == null) {
                    try {
                        session.getAsyncRemote().sendText(board, result -> sent(session, result.isOK()));
                    }
                    catch (RuntimeException e) {
                        // This client misses a tick; the others must still get theirs.
                        busy.remove(session);
                    }
                }
            }
        }
        catch (RuntimeException e) {
            // An exception escaping here would cancel the schedule for good.
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.WARNING, "Odds push failed", e);
        }
    }

    /** A failed or timed out send means the client is gone or not reading: its slot goes to another. */
    private void sent(Session session, boolean ok) {
        busy.remove(session);
        if (!ok) {
            clients.remove(session);
            close(session, "Not reading");
        }
    }

    static void close(Session session, String reason) {
        try {
            session.close(new CloseReason(CloseReason.CloseCodes.TRY_AGAIN_LATER, reason));
        }
        catch (IOException e) {
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.FINE, "Close failed", e);
        }
    }
}
