package it.betfaces.web;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.logging.Logger;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import it.betfaces.bet.BettingService;
import it.betfaces.bet.InMemoryBetStore;
import it.betfaces.feed.OddsFeed;
import it.betfaces.feed.SimulatedFeed;

/** Wiring. To move to a distributed cache, only the {@code BetStore} created here changes. */
@ApplicationScoped
public class Services {

    private final Clock clock = Clock.systemUTC();
    private final OddsFeed feed = new SimulatedFeed(
            Long.parseLong(env("BETFACES_SEED", "2026")),
            Integer.parseInt(env("BETFACES_MATCHES", "20")));
    private final BettingService betting = new BettingService(feed,
            new InMemoryBetStore(clock, Duration.ofHours(2), 10_000), clock);
    private final Identity identity = new Identity(secret());

    @Produces
    public OddsFeed feed() {
        return feed;
    }

    public BettingService betting() {
        return betting;
    }

    public Identity identity() {
        return identity;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private static byte[] secret() {
        String configured = System.getenv("BETFACES_SECRET");
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        Logger.getLogger(Services.class.getName()).warning(
                "BETFACES_SECRET is not set: using a random key that other nodes will not accept");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }
}
