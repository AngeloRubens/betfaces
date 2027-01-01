package it.betfaces.web.faces;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.RequestScoped;
import jakarta.faces.context.FacesContext;
import jakarta.faces.event.PhaseId;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import it.betfaces.domain.betting.Bet;
import it.betfaces.application.BettingFacade;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.domain.betting.Leg;
import it.betfaces.web.Texts;
import it.betfaces.application.Wallet;

/** The player's balance and bets; absent from a GET, which renders the same page for everyone. */
@Named("wallet")
@RequestScoped
public class WalletView {

    @Inject
    private BettingFacade betting;
    @Inject
    private HttpServletRequest request;
    @Inject
    private FacesContext faces;

    private boolean shell;
    private Wallet wallet;
    private int pollSeconds;

    @PostConstruct
    void init() {
        shell = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
    }

    /**
     * Read only while rendering: a partial request visits the tree before its action runs, and a wallet
     * read then would show the balance of before the bet.
     */
    private Wallet wallet() {
        if (wallet == null && !shell && faces.getCurrentPhaseId() == PhaseId.RENDER_RESPONSE) {
            wallet = betting.wallet((String) request.getAttribute(IdentityFilter.USER));
            pollSeconds = secondsToNext(Instant.now());
        }
        return wallet;
    }

    public boolean isShell() {
        return shell;
    }

    public List<Bet> getBets() {
        return wallet() == null ? List.of() : wallet.bets();
    }

    public String getTitle() {
        return wallet() == null ? "" : Texts.get("wallet.title", wallet.balance());
    }

    /**
     * In how many seconds the page should ask again, or 0 for not at all: just after a pending bet can be
     * accepted, or a little after one of an accepted bet's matches can first have ended. A time still to
     * come is always found while a bet is open, so there is nothing to count or to back off.
     */
    public int getPollSeconds() {
        return wallet() == null ? 0 : pollSeconds;
    }

    private int secondsToNext(Instant now) {
        int next = 0;
        for (Bet bet : wallet.bets()) {
            Instant at = bet.status() == Bet.Status.PENDING ? bet.acceptAt() : wallet.nextChange().get(bet.key());
            if (at == null) {
                continue;
            }
            long seconds = Math.max(0, Duration.between(now, at).toSeconds()) + 1;
            if (bet.status() != Bet.Status.PENDING) {
                // Not all together: everybody who bet on a match waits for the same moment.
                seconds += ThreadLocalRandom.current().nextInt(3);
            }
            next = next == 0 ? (int) seconds : (int) Math.min(next, seconds);
        }
        return next;
    }

    public String leg(Leg leg) {
        return Texts.get("wallet.leg", leg.label(), Texts.label(leg.selection(), leg.line()), Texts.price(leg.odds()));
    }

    public String accumulator(Bet bet) {
        return Texts.get("wallet.accumulator", Texts.price(bet.odds()));
    }

    public String stake(Bet bet) {
        return Texts.get("wallet.stake", bet.stake());
    }

    public String status(Bet.Status value) {
        return Texts.status(value);
    }

    public String severity(Bet.Status value) {
        return switch (value) {
            case PENDING -> "warn";
            case ACCEPTED -> "info";
            case REJECTED -> "secondary";
            case WON -> "success";
            case LOST -> "danger";
        };
    }
}
