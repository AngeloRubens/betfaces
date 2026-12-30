package it.quotaviva.web;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.logging.Logger;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import it.quotaviva.bet.BettingService;
import it.quotaviva.bet.InMemoryBetStore;
import it.quotaviva.feed.OddsFeed;
import it.quotaviva.feed.SimulatedFeed;

/** Wiring. To move to a distributed cache, only the {@code BetStore} created here changes. */
@ApplicationScoped
public class Services {

    private final Clock clock = Clock.systemUTC();
    private final OddsFeed feed = new SimulatedFeed(
            Long.parseLong(env("QUOTAVIVA_SEED", "2026")),
            Integer.parseInt(env("QUOTAVIVA_MATCHES", "20")));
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
        String configured = System.getenv("QUOTAVIVA_SECRET");
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        Logger.getLogger(Services.class.getName()).warning(
                "QUOTAVIVA_SECRET is not set: using a random key that other nodes will not accept");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }
}
