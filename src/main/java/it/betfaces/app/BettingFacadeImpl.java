package it.betfaces.app;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import it.betfaces.bet.BettingService;
import it.betfaces.feed.Match;
import it.betfaces.feed.OddsFeed;

/** The one implementation of {@link BettingFacade}: it holds no state of its own. */
@ApplicationScoped
public class BettingFacadeImpl implements BettingFacade {

    @Inject
    private OddsFeed feed;
    @Inject
    private BettingService betting;

    /** For the container, which fills the fields. */
    public BettingFacadeImpl() {
    }

    public BettingFacadeImpl(OddsFeed feed, BettingService betting) {
        this.feed = feed;
        this.betting = betting;
    }

    @Override
    public List<Match> board() {
        return new ArrayList<>(feed.matches(Instant.now()));
    }

    @Override
    public Wallet wallet(String player) {
        // The bets first: looking at them settles the finished ones into the balance.
        var bets = betting.bets(player);
        return new Wallet(betting.balance(player), bets);
    }

    @Override
    public PlaceResult place(String player, PlaceBet request) {
        if (request.picks().isEmpty()) {
            return new PlaceResult(Outcome.NO_PICK, request.key());
        }
        if (request.stake() < 1 || request.stake() > BettingService.MAX_STAKE) {
            return new PlaceResult(Outcome.BAD_STAKE, request.key());
        }
        Outcome outcome = switch (betting.place(player, request.key(), request.picks(), request.stake(),
                request.takeHigher())) {
            case PLACED -> Outcome.PLACED;
            case DUPLICATE -> Outcome.DUPLICATE;
            case ODDS_CHANGED -> Outcome.ODDS_CHANGED;
            case MARKET_CLOSED -> Outcome.MARKET_CLOSED;
            case INVALID -> Outcome.INVALID;
            case INSUFFICIENT_FUNDS -> Outcome.INSUFFICIENT_FUNDS;
            case TOO_MANY_OPEN -> Outcome.TOO_MANY_OPEN;
            case STORE_FULL -> Outcome.STORE_FULL;
        };
        return new PlaceResult(outcome, request.key());
    }
}
