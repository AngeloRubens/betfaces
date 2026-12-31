package it.quotaviva.web;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import jakarta.enterprise.context.RequestScoped;
import jakarta.faces.application.FacesMessage;
import jakarta.faces.context.FacesContext;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import it.quotaviva.bet.Bet;
import it.quotaviva.bet.BettingService;
import it.quotaviva.feed.Match;
import it.quotaviva.feed.OddsFeed;
import it.quotaviva.feed.Selection;

/** Backing bean of the only page. Request scoped: the bet slip travels in the form. */
@Named("board")
@RequestScoped
public class BoardView {

    @Inject
    private OddsFeed feed;
    @Inject
    private Services services;
    @Inject
    private HttpServletRequest request;

    private List<Match> matches;
    private List<Bet> bets;

    private String key;
    private String matchId;
    private String selection;
    private int odds;
    private Integer stake = 10;
    private boolean takeHigher;

    public List<Match> getMatches() {
        if (matches == null) {
            matches = feed.matches(Instant.now());
        }
        return matches;
    }

    public List<Bet> getBets() {
        if (bets == null) {
            bets = services.betting().bets(user());
        }
        return bets;
    }

    public long getBalance() {
        getBets();
        return services.betting().balance(user());
    }

    public Selection[] getSelections() {
        return Selection.values();
    }

    public String price(Integer hundredths) {
        return hundredths == null ? "–" : String.format(Locale.ROOT, "%.2f", hundredths / 100.0);
    }

    public String label(Selection value) {
        return switch (value) {
            case HOME -> "1";
            case DRAW -> "X";
            case AWAY -> "2";
            case OVER -> "Over 2.5";
            case UNDER -> "Under 2.5";
        };
    }

    public String status(Bet.Status value) {
        return switch (value) {
            case PENDING -> "in attesa";
            case ACCEPTED -> "accettata";
            case REJECTED -> "rifiutata, gettoni resi";
            case WON -> "vinta";
            case LOST -> "persa";
        };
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

    public void place() {
        BettingService.Result result = services.betting().place(user(), key, matchId, parse(selection), odds,
                stake == null ? 0 : stake, takeHigher);
        boolean ok = result == BettingService.Result.PLACED || result == BettingService.Result.DUPLICATE;
        String text = switch (result) {
            case PLACED, DUPLICATE -> "Giocata ricevuta";
            case ODDS_CHANGED -> "La quota è cambiata: ricontrolla la schedina";
            case MARKET_CLOSED -> "Mercato chiuso";
            case INVALID -> parse(selection) == null ? "Scegli prima una quota"
                    : stake == null || stake < 1 || stake > BettingService.MAX_STAKE
                    ? "Schedina non valida: punta da 1 a " + BettingService.MAX_STAKE
                    : "Schedina già giocata: scegli di nuovo la quota";
            case INSUFFICIENT_FUNDS -> "Gettoni insufficienti";
            case TOO_MANY_OPEN -> "Hai troppe giocate aperte";
            case STORE_FULL -> "Demo al completo, riprova più tardi";
        };
        FacesContext.getCurrentInstance().addMessage(null, new FacesMessage(
                ok ? FacesMessage.SEVERITY_INFO : FacesMessage.SEVERITY_WARN, text, null));
        bets = null;
        org.primefaces.PrimeFaces.current().ajax().addCallbackParam("placed", ok ? key : null);
    }

    private static Selection parse(String value) {
        for (Selection candidate : Selection.values()) {
            if (candidate.name().equals(value)) {
                return candidate;
            }
        }
        return null;
    }

    private String user() {
        return (String) request.getAttribute(IdentityFilter.USER);
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getMatchId() {
        return matchId;
    }

    public void setMatchId(String matchId) {
        this.matchId = matchId;
    }

    public String getSelection() {
        return selection;
    }

    public void setSelection(String selection) {
        this.selection = selection;
    }

    public int getOdds() {
        return odds;
    }

    public void setOdds(int odds) {
        this.odds = odds;
    }

    public boolean isTakeHigher() {
        return takeHigher;
    }

    public void setTakeHigher(boolean takeHigher) {
        this.takeHigher = takeHigher;
    }

    public Integer getStake() {
        return stake;
    }

    public void setStake(Integer stake) {
        this.stake = stake;
    }
}
