package it.betfaces.web.faces;

import java.util.List;

import jakarta.enterprise.context.RequestScoped;
import jakarta.faces.context.FacesContext;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import org.omnifaces.util.Messages;
import org.primefaces.PrimeFaces;

import it.betfaces.application.BettingFacade;
import it.betfaces.application.BettingService;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.domain.betting.Pick;
import it.betfaces.application.PlaceBet;
import it.betfaces.application.PlaceResult;
import it.betfaces.web.Texts;

/** The bet slip: it travels in the form, and only the facade judges it. */
@Named("betSlip")
@RequestScoped
public class SlipView {

    @Inject
    private BettingFacade betting;
    @Inject
    private HttpServletRequest request;
    @Inject
    private FacesContext faces;

    private String key;
    private List<Pick> picks;
    private Integer stake = 10;
    /** Ticked unless the player unticked it, which the browser remembers. */
    private boolean takeHigher = true;

    public void place() {
        PlaceResult result = betting.place((String) request.getAttribute(IdentityFilter.USER),
                new PlaceBet(key, picks, stake == null ? 0 : stake, takeHigher));
        boolean ok = result.outcome().accepted();
        if (ok) {
            Messages.addGlobalInfo(Texts.of(result.outcome()));
        }
        else {
            Messages.addGlobalWarn(Texts.of(result.outcome()));
        }
        if (faces.getPartialViewContext().isAjaxRequest()) {
            PrimeFaces.current().ajax().addCallbackParam("placed", ok ? key : null);
        }
    }

    public long getMaxStake() {
        return BettingService.MAX_STAKE;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public List<Pick> getPicks() {
        return picks;
    }

    public void setPicks(List<Pick> picks) {
        this.picks = picks;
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
