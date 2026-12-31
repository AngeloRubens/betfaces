package it.betfaces.web;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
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

import it.betfaces.feed.Match;
import it.betfaces.feed.OddsFeed;
import it.betfaces.feed.Sport;

/**
 * Tells this node's clients once a second what changed in the sport of their channel; every node
 * computes the same board. The whole sport is sent to a new client, to one that missed a tick, and to
 * everybody every {@value #FULL_EVERY} ticks. A tick with no change still sends an empty message: it is
 * what tells the page that its prices are current.
 */
@ApplicationScoped
public class OddsBroadcaster {

    /** Connections: a page holds one for each sport it follows. */
    static final int MAX_CLIENTS = 15_000;
    static final int FULL_EVERY = 10;

    private final Map<Session, Sport> clients = new ConcurrentHashMap<>();
    /** Clients that need the whole sport: new, or having missed a change. */
    private final Set<Session> behind = ConcurrentHashMap.newKeySet();
    /** Each match as last computed, by slot: what a change is measured against. Used by the tick only. */
    private final Map<Integer, String> previous = new HashMap<>();
    private long ticks;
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

    void add(Session session, Sport sport) {
        if (clients.size() >= MAX_CLIENTS) {
            close(session, "Too many clients");
            return;
        }
        // Nothing is expected from clients, and one that stops reading must not keep its slot here.
        // GlassFish and Quarkus may still leave its TCP connection open: a proxy has to time that out.
        session.setMaxTextMessageBufferSize(128);
        session.setMaxBinaryMessageBufferSize(128);
        session.getAsyncRemote().setSendTimeout(5_000);
        behind.add(session); // before it is visible to the tick
        clients.put(session, sport);
    }

    void remove(Session session) {
        clients.remove(session);
        behind.remove(session);
        busy.remove(session);
    }

    private void tick() {
        try {
            if (clients.isEmpty()) {
                return;
            }
            // Each message is written once a tick, whatever the number of clients.
            Map<Sport, List<String>> all = new EnumMap<>(Sport.class);
            Map<Sport, List<String>> changed = new EnumMap<>(Sport.class);
            for (Match match : feed.matches(Instant.now())) {
                String json = BoardJson.one(match);
                all.computeIfAbsent(match.sport(), sport -> new ArrayList<>()).add(json);
                if (!json.equals(previous.put(match.slot(), json))) {
                    changed.computeIfAbsent(match.sport(), sport -> new ArrayList<>()).add(json);
                }
            }
            Map<Sport, String> full = new EnumMap<>(Sport.class);
            Map<Sport, String> delta = new EnumMap<>(Sport.class);
            for (Sport sport : Sport.values()) {
                full.put(sport, BoardJson.message(true, all.getOrDefault(sport, List.of())));
                delta.put(sport, BoardJson.message(false, changed.getOrDefault(sport, List.of())));
            }
            boolean everybody = ++ticks % FULL_EVERY == 0;
            clients.forEach((session, sport) -> {
                // A slow client skips a tick instead of queueing messages without limit.
                Long since = session.isOpen() ? busy.putIfAbsent(session, System.nanoTime()) : Long.valueOf(System.nanoTime());
                if (since != null) {
                    behind.add(session); // what it misses now must reach it with the next send
                    if (System.nanoTime() - since > STALLED_NANOS) {
                        // Not every runtime reports the send timeout, and closing may block.
                        Thread.ofVirtual().start(() -> sent(session, false));
                    }
                    return;
                }
                boolean whole = behind.remove(session) || everybody;
                try {
                    session.getAsyncRemote().sendText((whole ? full : delta).get(sport),
                            result -> sent(session, result.isOK()));
                }
                catch (RuntimeException e) {
                    // This client misses a tick; the others must still get theirs.
                    behind.add(session);
                    busy.remove(session);
                }
            });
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
            behind.remove(session);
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
