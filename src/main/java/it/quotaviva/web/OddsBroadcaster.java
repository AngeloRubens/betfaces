package it.quotaviva.web;

import java.io.IOException;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedScheduledExecutorService;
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
    private final Set<Session> busy = ConcurrentHashMap.newKeySet();

    @Inject
    private OddsFeed feed;

    @Resource
    private ManagedScheduledExecutorService scheduler;

    private ScheduledFuture<?> ticker;

    void start(@Observes Startup startup) {
        ticker = scheduler.scheduleAtFixedRate(this::tick, 1, 1, TimeUnit.SECONDS);
    }

    @PreDestroy
    void stop() {
        if (ticker != null) {
            ticker.cancel(false);
        }
    }

    void add(Session session) {
        if (clients.size() >= MAX_CLIENTS) {
            close(session);
            return;
        }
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
                if (session.isOpen() && busy.add(session)) {
                    session.getAsyncRemote().sendText(board, result -> busy.remove(session));
                }
            }
        }
        catch (RuntimeException e) {
            // An exception escaping here would cancel the schedule for good.
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.WARNING, "Odds push failed", e);
        }
    }

    private static void close(Session session) {
        try {
            session.close(new CloseReason(CloseReason.CloseCodes.TRY_AGAIN_LATER, "Too many clients"));
        }
        catch (IOException e) {
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.FINE, "Close failed", e);
        }
    }
}
