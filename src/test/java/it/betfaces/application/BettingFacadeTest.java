package it.betfaces.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import it.betfaces.domain.betting.Bet;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.domain.feed.Match;
import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;
import it.betfaces.infrastructure.feed.SimulatedFeed;
import it.betfaces.web.Texts;

class BettingFacadeTest {

    private final Clock clock = Clock.fixed(Instant.parse("2026-01-01T12:00:00Z"), ZoneOffset.UTC);
    private final SimulatedFeed feed = new SimulatedFeed(2026, 20);
    private final InMemoryBetStore store = new InMemoryBetStore(clock, Duration.ofHours(1), 10);
    private final BettingService betting = new BettingService(feed, store, clock);
    private final BettingFacade facade = new BettingFacadeImpl(feed, betting, new Rewards(betting, store, clock));

    private Pick open() {
        Match match = feed.matches(clock.instant()).stream().filter(m -> m.odds().containsKey(Selection.HOME))
                .findFirst().orElseThrow();
        return new Pick(match.id(), Selection.HOME, match.odds().get(Selection.HOME));
    }

    @Test
    void saysWhatBecameOfEachRequest() {
        String key = UUID.randomUUID().toString();
        List<Pick> picks = List.of(open());
        assertEquals(Outcome.NO_PICK, facade.place("u", new PlaceBet(key, null, 10, false)).outcome());
        assertEquals(Outcome.BAD_STAKE, facade.place("u", new PlaceBet(key, picks, 0, false)).outcome());
        assertEquals(Outcome.BAD_STAKE,
                facade.place("u", new PlaceBet(key, picks, BettingService.MAX_STAKE + 1, false)).outcome());
        assertEquals(Outcome.INVALID, facade.place("u", new PlaceBet("no key", picks, 10, false)).outcome());
        assertEquals(Outcome.PLACED, facade.place("u", new PlaceBet(key, picks, 10, false)).outcome());
        assertEquals(Outcome.DUPLICATE, facade.place("u", new PlaceBet(key, picks, 10, false)).outcome());
        assertEquals(Outcome.INVALID, facade.place("u", new PlaceBet(key, picks, 20, false)).outcome());
        assertEquals(990, facade.wallet("u").balance());
        assertEquals(1, facade.wallet("u").bets().size());
    }

    /** What a remote interface needs. */
    @Test
    void argumentsAndResultsSurviveSerialization() {
        PlaceBet request = new PlaceBet(UUID.randomUUID().toString(), List.of(open()), 10, true);
        assertEquals(request, copy(request));
        PlaceResult result = facade.place("u", request);
        assertEquals(result, copy(result));
        assertEquals(facade.wallet("u"), copy(facade.wallet("u")));
        List<Match> board = facade.board();
        assertEquals(board, copy(new ArrayList<>(board)));
    }

    @Test
    void everyCodeHasItsWords() {
        for (Outcome outcome : Outcome.values()) {
            assertFalse(Texts.of(outcome).contains("{"), outcome.name());
        }
        for (Bet.Status status : Bet.Status.values()) {
            Texts.status(status);
        }
        for (Selection selection : Selection.values()) {
            Texts.label(selection, 2);
        }
    }

    @Test
    void theBusinessLayerKnowsNothingOfTheWeb() throws IOException {
        for (String name : new String[] {"app", "bet", "feed"}) {
            try (var files = Files.list(Path.of("src/main/java/it/betfaces", name))) {
                for (Path file : files.toList()) {
                    assertFalse(Files.readString(file).matches("(?s).*import (jakarta\\.(faces|servlet|ws|json|websocket)"
                            + "|org\\.(primefaces|omnifaces)|it\\.betfaces\\.web)\\..*"), file.toString());
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T copy(T value) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
                out.writeObject(value);
            }
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                return (T) in.readObject();
            }
        }
        catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        catch (ClassNotFoundException e) {
            throw new IllegalStateException(e);
        }
    }
}
