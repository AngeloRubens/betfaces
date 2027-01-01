package it.betfaces.web.socket;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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

import it.betfaces.web.Protocol;
import it.betfaces.web.BoardJson;
import it.betfaces.application.BettingFacade;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;

/**
 * Tells this node's clients once a second what moved among the matches each asked for; every node
 * computes the same matches. A match goes whole when it is first asked for and when another takes its
 * slot; otherwise only the members that changed. A client gets all of its matches when it asks, when it
 * has missed a tick and every {@value #FULL_EVERY} ticks. Nothing is queued for a slow client: it gets
 * the latest state with its next send. Messages are numbered for each connection, and a tick with
 * nothing to say still sends an empty one: it is what tells the page that its prices are current.
 */
@ApplicationScoped
public class OddsBroadcaster {

    static final int MAX_CLIENTS = Integer.parseInt(
            Objects.requireNonNullElse(System.getenv("BETFACES_MAX_CLIENTS"), "5000"));
    static final int FULL_EVERY = 10;

    private final Map<Session, Subscription> clients = new ConcurrentHashMap<>();
    /** Clients that need all of their matches again, having missed a change. */
    private final Set<Session> behind = ConcurrentHashMap.newKeySet();
    /** Each match as last computed, by slot: what a change is measured against. Used by the tick only. */
    private final Map<Integer, BoardJson.Written> previous = new HashMap<>();
    private long ticks;
    private volatile int slots;
    /** Sessions with a send under way, and when it started. */
    private final Map<Session, Long> busy = new ConcurrentHashMap<>();
    /** For the load test: each message says when its tick began, and the log how the ticks went. */
    private static final boolean STATS = Boolean.parseBoolean(System.getenv("BETFACES_STATS"));
    private final StringBuilder took = new StringBuilder();
    private final StringBuilder late = new StringBuilder();
    private long firstTick;
    static final long STALLED_NANOS = TimeUnit.SECONDS.toNanos(10);

    @Inject
    private OddsFeed feed;
    @Inject
    private BettingFacade betting;

    /**
     * A plain thread, not a managed executor: the tick only reads computed data and needs no container
     * context, and GlassFish Embedded Web could not look up the default managed executor.
     */
    private ScheduledExecutorService scheduler;

    void start(@Observes Startup startup) {
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("odds-push").factory());
        scheduler.scheduleAtFixedRate(this::tick, Protocol.PUSH_MILLIS, Protocol.PUSH_MILLIS,
                TimeUnit.MILLISECONDS);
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
        // A client only ever sends its short list of matches, and one that stops reading must not keep its
        // slot here. GlassFish and Quarkus may still leave its TCP connection open: a proxy has to time that out.
        session.setMaxTextMessageBufferSize(Subscription.MAX_MESSAGE);
        session.setMaxBinaryMessageBufferSize(Subscription.MAX_MESSAGE);
        session.getAsyncRemote().setSendTimeout(5_000);
        clients.put(session, new Subscription(System.nanoTime()));
    }

    void subscribe(Session session, String message) {
        subscribe(session, message, true);
    }

    void subscribe(Session session, String piece, boolean last) {
        Subscription subscription = clients.get(session);
        if (subscription == null) {
            return;
        }
        if (slots == 0) {
            slots = feed.matches(Instant.now()).size();
        }
        String refusal = subscription.accept(piece, last, slots, System.nanoTime());
        if (refusal != null) {
            refuse(session, refusal);
        }
        else if (subscription.waiting() && busy.putIfAbsent(session, System.nanoTime()) == null) {
            // Answered at once, not a second later; if a send is under way the next tick answers.
            try {
                String news = news(subscription, new HashMap<>(), Instant.now());
                session.getAsyncRemote().sendText(
                        BoardJson.message(subscription.number(), false, List.of(), news),
                        result -> sent(session, result.isOK()));
            }
            catch (RuntimeException e) {
                behind.add(session);
                busy.remove(session);
                Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.WARNING, "Quote failed", e);
            }
            if (!clients.containsKey(session)) {
                remove(session); // it left meanwhile: nothing may be kept of it
            }
        }
    }

    void refuse(Session session, String reason) {
        remove(session);
        close(session, CloseReason.CloseCodes.VIOLATED_POLICY, reason);
    }

    void remove(Session session) {
        clients.remove(session);
        behind.remove(session);
        busy.remove(session);
    }

    /** The quote of a client's slip, computed by the rules that will judge the bet. */
    private String news(Subscription subscription, Map<String, Match> known, Instant at) {
        return subscription.news(slip -> SlipJson.write(slip.revision(), betting.quote(slip.request(), known, at),
                slip.request().stake()));
    }

    private void tick() {
        long begun = System.nanoTime();
        long stamp = System.currentTimeMillis();
        try {
            if (clients.isEmpty()) {
                return;
            }
            // Each match is written once a tick; a client's message is put together from those pieces.
            Map<Integer, String> whole = new HashMap<>();
            Map<Integer, String> moved = new HashMap<>();
            BitSet changed = new BitSet();
            Instant at = Instant.now();
            Map<String, Match> known = new HashMap<>();
            for (Match match : feed.matches(at)) {
                known.put(match.id(), match);
                BoardJson.Written written = BoardJson.write(match);
                whole.put(match.slot(), written.whole());
                String news = written.since(previous.put(match.slot(), written));
                if (news != null) {
                    moved.put(match.slot(), news);
                    changed.set(match.slot());
                }
            }
            boolean everybody = ++ticks % FULL_EVERY == 0;
            clients.forEach((session, subscription) -> {
                subscription.touched(changed); // even if this client cannot be sent anything just now
                push(session, subscription, everybody, whole, moved, changed, known, at, stamp);
                if (!clients.containsKey(session)) {
                    remove(session); // it left meanwhile: nothing may be kept of it
                }
            });
        }
        catch (RuntimeException e) {
            // An exception escaping here would cancel the schedule for good.
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.WARNING, "Odds push failed", e);
        }
        finally {
            if (STATS) {
                record(begun);
            }
        }
    }

    private void record(long begun) {
        long now = System.nanoTime();
        if (firstTick == 0) {
            firstTick = begun;
        }
        long count = took.isEmpty() ? 0 : took.chars().filter(c -> c == ',').count() + 1;
        took.append(count == 0 ? "" : ",").append((now - begun) / 1_000_000);
        late.append(count == 0 ? "" : ",")
                .append(Math.max(0, (begun - firstTick) % 1_000_000_000L > 500_000_000L ? 0
                        : (begun - firstTick) % 1_000_000_000L) / 1_000_000);
        if (count == 4) {
            Logger.getLogger(OddsBroadcaster.class.getName()).info("STATS at=" + System.currentTimeMillis()
                    + " clients=" + clients.size() + " tick=" + took + " late=" + late);
            took.setLength(0);
            late.setLength(0);
        }
    }

    private void push(Session session, Subscription subscription, boolean everybody, Map<Integer, String> whole,
                      Map<Integer, String> moved, BitSet changed, Map<String, Match> known, Instant at, long stamp) {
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
        boolean all = behind.remove(session) || everybody;
        try {
            Subscription.Due due = subscription.due(all, changed);
            List<String> matches = new ArrayList<>();
            due.whole().stream().forEach(slot -> matches.add(whole.get(slot)));
            due.moved().stream().forEach(slot -> matches.add(moved.get(slot)));
            String message = BoardJson.message(due.seq(), due.full(), matches, news(subscription, known, at));
            if (STATS) {
                message = "{\"t\":" + stamp + "," + message.substring(1);
            }
            session.getAsyncRemote().sendText(message, result -> sent(session, result.isOK()));
        }
        catch (RuntimeException e) {
            // This client misses a tick; the others must still get theirs.
            behind.add(session);
            busy.remove(session);
        }
    }

    /** A failed or timed out send means the client is gone or not reading: its slot goes to another. */
    private void sent(Session session, boolean ok) {
        if (ok) {
            busy.remove(session);
        }
        else {
            remove(session);
            close(session, "Not reading");
        }
    }

    static void close(Session session, String reason) {
        close(session, CloseReason.CloseCodes.TRY_AGAIN_LATER, reason);
    }

    private static void close(Session session, CloseReason.CloseCode code, String reason) {
        try {
            session.close(new CloseReason(code, reason));
        }
        catch (IOException e) {
            Logger.getLogger(OddsBroadcaster.class.getName()).log(Level.FINE, "Close failed", e);
        }
    }
}
