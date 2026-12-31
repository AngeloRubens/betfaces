package it.quotaviva.web;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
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
import it.quotaviva.bet.Pick;
import it.quotaviva.feed.Match;
import it.quotaviva.feed.OddsFeed;
import it.quotaviva.feed.Selection;
import it.quotaviva.feed.SimulatedFeed;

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
    /** The slip as the page sends it: {@code matchId:SELECTION:odds}, comma separated. */
    private String legs;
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

    /** The crest file of a team: its city, the last word of the name. */
    public String crest(String team) {
        return team.substring(team.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT) + ".svg";
    }

    public List<String> getCities() {
        return SimulatedFeed.cities();
    }

    /** A GET renders the same page for everyone, so that a shared cache can serve it. */
    public boolean isShell() {
        return "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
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

    public String total(long hundredths) {
        return String.format(Locale.ROOT, "%.2f", hundredths / 100.0);
    }

    public void place() {
        List<Pick> picks = picks(legs);
        BettingService.Result result = services.betting().place(user(), key, picks,
                stake == null ? 0 : stake, takeHigher);
        boolean ok = result == BettingService.Result.PLACED || result == BettingService.Result.DUPLICATE;
        String text = switch (result) {
            case PLACED, DUPLICATE -> "Giocata ricevuta";
            case ODDS_CHANGED -> "La quota è cambiata: ricontrolla la schedina";
            case MARKET_CLOSED -> "Mercato chiuso";
            case INVALID -> picks.isEmpty() ? "Scegli prima una quota"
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

    /** Empty for anything the page would not have written. */
    static List<Pick> picks(String value) {
        if (value == null || value.isEmpty() || value.length() > 500) {
            return List.of();
        }
        List<Pick> picks = new ArrayList<>();
        for (String leg : value.split(",", -1)) {
            String[] parts = leg.split(":", -1);
            if (parts.length != 3 || !parts[2].matches("[0-9]{1,6}")) {
                return List.of();
            }
            Selection selection = Arrays.stream(Selection.values())
                    .filter(candidate -> candidate.name().equals(parts[1]))
                    .findFirst().orElse(null);
            if (selection == null) {
                return List.of();
            }
            picks.add(new Pick(parts[0], selection, Integer.parseInt(parts[2])));
        }
        return picks;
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

    public String getLegs() {
        return legs;
    }

    public void setLegs(String legs) {
        this.legs = legs;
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
