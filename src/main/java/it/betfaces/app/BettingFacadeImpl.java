package it.betfaces.app;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import it.betfaces.bet.BettingService;
import it.betfaces.bet.Rewards;
import it.betfaces.feed.Match;
import it.betfaces.feed.OddsFeed;

/** The one implementation of {@link BettingFacade}: it holds no state of its own. */
@ApplicationScoped
public class BettingFacadeImpl implements BettingFacade {

    @Inject
    private OddsFeed feed;
    @Inject
    private BettingService betting;
    @Inject
    private Rewards rewards;

    /** For the container, which fills the fields. */
    public BettingFacadeImpl() {
    }

    public BettingFacadeImpl(OddsFeed feed, BettingService betting, Rewards rewards) {
        this.feed = feed;
        this.betting = betting;
        this.rewards = rewards;
    }

    @Override
    public List<Match> board() {
        return new ArrayList<>(feed.matches(Instant.now()));
    }

    @Override
    public Wallet wallet(String player) {
        // The bets first: looking at them settles the finished ones into the balance.
        var bets = betting.bets(player);
        Map<String, Instant> next = new HashMap<>();
        bets.forEach(bet -> betting.nextChange(bet).ifPresent(at -> next.put(bet.key(), at)));
        return new Wallet(betting.balance(player), bets, next);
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

    @Override
    public List<Promotion> promotions(String player) {
        var claims = rewards.claims(player);
        return new ArrayList<>(Rewards.offers().stream()
                .map(offer -> new Promotion(offer, rewards.claimed(claims, offer))).toList());
    }

    @Override
    public ClaimResult claim(String player, Claim request) {
        Rewards.Offer offer = request.kind() == null ? null : Rewards.find(request.kind(), request.code());
        if (offer == null) {
            return new ClaimResult(request.kind() == Rewards.Kind.COUPON ? Outcome.UNKNOWN_COUPON : Outcome.INVALID, 0);
        }
        return switch (rewards.claim(player, offer)) {
            case GRANTED -> new ClaimResult(Outcome.GRANTED, offer.amount());
            case ALREADY_CLAIMED -> new ClaimResult(Outcome.ALREADY_CLAIMED, 0);
            case UNKNOWN_COUPON -> new ClaimResult(Outcome.UNKNOWN_COUPON, 0);
            case NOT_ELIGIBLE -> new ClaimResult(Outcome.NOT_ELIGIBLE, 0);
            case STORE_FULL -> new ClaimResult(Outcome.STORE_FULL, 0);
        };
    }
}
