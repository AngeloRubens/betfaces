package it.betfaces.config;

import java.time.Clock;
import java.time.Duration;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Produces;

import it.betfaces.application.port.BetStore;
import it.betfaces.application.BettingService;
import it.betfaces.infrastructure.store.InMemoryBetStore;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.application.Rewards;
import it.betfaces.infrastructure.feed.SimulatedFeed;

/** To move to a distributed cache, only the {@code BetStore} created here changes. */
@ApplicationScoped
public class Wiring {

    private final Clock clock = Clock.systemUTC();
    private final OddsFeed feed = new SimulatedFeed(
            Long.parseLong(env("BETFACES_SEED", "2026")),
            Integer.parseInt(env("BETFACES_MATCHES", "12")), 8, 8); // football, tennis, basketball
    private final BetStore store = new InMemoryBetStore(clock, Duration.ofHours(2),
            Integer.parseInt(env("BETFACES_MAX_ACCOUNTS", "10000")));
    private final BettingService betting = new BettingService(feed, store, clock);
    private final Rewards rewards = new Rewards(betting, store, clock);

    @Produces
    public OddsFeed feed() {
        return feed;
    }

    /** Dependent scope: the class is final, so it cannot be proxied, and there is one instance anyway. */
    @Produces
    public BettingService betting() {
        return betting;
    }

    @Produces
    public Rewards rewards() {
        return rewards;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
