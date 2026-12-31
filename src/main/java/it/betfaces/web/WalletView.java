package it.betfaces.web;

import java.util.List;
import java.util.stream.Collectors;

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

    /** The matches of a bet, for the script to watch on the live board. */
    public String matches(Bet bet) {
        return bet.legs().stream().map(Leg::matchId).collect(Collectors.joining(" "));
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
