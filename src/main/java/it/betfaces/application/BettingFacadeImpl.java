package it.betfaces.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import it.betfaces.domain.betting.Bet;
import it.betfaces.domain.feed.Match;
import it.betfaces.application.port.OddsFeed;
import it.betfaces.domain.reward.Offer;
import it.betfaces.domain.betting.Pick;
import it.betfaces.domain.feed.Selection;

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
        if (!BettingService.isStake(request.stake())) {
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
    public SlipQuote quote(SlipRequest slip, Map<String, Match> known, Instant at) {
        List<SlipQuote.Line> lines = slip.picks().stream()
                .map(pick -> line(pick, known.computeIfAbsent(pick.matchId(), id -> feed.match(id, at).orElse(null)),
                        slip.takeHigher()))
                .toList();
        List<Integer> prices = lines.stream().map(SlipQuote.Line::odds).toList();
        boolean stakeable = BettingService.isStake(slip.stake());
        return new SlipQuote(lines, Bet.total(prices),
                lines.isEmpty() || !stakeable ? 0 : Bet.payout(prices, slip.stake()), stakeable);
    }

    private static SlipQuote.Line line(Pick pick, Match match, boolean takeHigher) {
        if (match == null) {
            return new SlipQuote.Line(pick, null, null, Selection.GOALS_LINE, 0, SlipQuote.State.FINISHED);
        }
        int current = match.odds().getOrDefault(pick.selection(), 0);
        SlipQuote.State state = match.finished() ? SlipQuote.State.FINISHED
                : current == 0 ? SlipQuote.State.SUSPENDED
                : !BettingService.takes(current, pick.odds(), takeHigher) ? SlipQuote.State.CHANGED
                : current == pick.odds() ? SlipQuote.State.OK : SlipQuote.State.UP;
        return new SlipQuote.Line(pick, match.home(), match.away(), match.line(), current, state);
    }

    @Override
    public List<Promotion> promotions(String player) {
        var claims = rewards.claims(player);
        return new ArrayList<>(Rewards.offers().stream()
                .map(offer -> new Promotion(offer, rewards.claimed(claims, offer))).toList());
    }

    @Override
    public ClaimResult claim(String player, Claim request) {
        Offer offer = request.kind() == null ? null : Rewards.find(request.kind(), request.code());
        if (offer == null) {
            return new ClaimResult(request.kind() == Offer.Kind.COUPON ? Outcome.UNKNOWN_COUPON : Outcome.INVALID, 0);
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
