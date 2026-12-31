package it.betfaces.web;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import it.betfaces.app.BettingFacade;
import it.betfaces.app.Texts;
import it.betfaces.app.Wallet;
import it.betfaces.bet.Bet;
import it.betfaces.bet.Leg;

/** The player's balance and bets; absent from a GET, which renders the same page for everyone. */
@Named("wallet")
@RequestScoped
public class WalletView {

    @Inject
    private BettingFacade betting;
    @Inject
    private HttpServletRequest request;

    private boolean shell;
    private Wallet wallet;

    @PostConstruct
    void init() {
        shell = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
        if (!shell) {
            wallet = betting.wallet((String) request.getAttribute(IdentityFilter.USER));
        }
    }

    public boolean isShell() {
        return shell;
    }

    public List<Bet> getBets() {
        return wallet == null ? List.of() : wallet.bets();
    }

    public String getTitle() {
        return wallet == null ? "" : Texts.get("wallet.title", wallet.balance());
    }

    /** For the script: in how many milliseconds an accepted bet can next change; empty otherwise. */
    public String due(Bet bet) {
        Instant at = wallet.nextChange().get(bet.key());
        return at == null ? "" : String.valueOf(Math.max(0, Duration.between(Instant.now(), at).toMillis()));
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
