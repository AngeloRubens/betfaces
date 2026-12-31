package it.betfaces.web;

import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import org.omnifaces.util.Messages;

import it.betfaces.app.BettingFacade;
import it.betfaces.app.Claim;
import it.betfaces.app.ClaimResult;
import it.betfaces.app.Texts;
import it.betfaces.bet.Rewards;

/** The promotions panel: the same for everyone, so a shared page can carry it; a claim is a POST. */
@Named("promotions")
@RequestScoped
public class PromotionsView {

    @Inject
    private BettingFacade betting;
    @Inject
    private HttpServletRequest request;

    private String code;

    public java.util.List<Rewards.Offer> getCoupons() {
        return Rewards.offers().stream().filter(offer -> offer.kind() == Rewards.Kind.COUPON).toList();
    }

    public java.util.List<Rewards.Offer> getPrizes() {
        return Rewards.offers().stream().filter(offer -> offer.kind() == Rewards.Kind.PRIZE).toList();
    }

    public long getWelcomeAmount() {
        return Rewards.WELCOME;
    }

    public long getDailyAmount() {
        return Rewards.DAILY;
    }

    public void welcome() {
        claim(Rewards.Kind.WELCOME, "");
    }

    public void daily() {
        claim(Rewards.Kind.DAILY, "");
    }

    public void coupon() {
        claim(Rewards.Kind.COUPON, code);
    }

    public void prize(String prize) {
        claim(Rewards.Kind.PRIZE, prize);
    }

    private void claim(Rewards.Kind kind, String value) {
        ClaimResult result = betting.claim((String) request.getAttribute(IdentityFilter.USER), new Claim(kind, value));
        if (result.outcome().accepted()) {
            Messages.addGlobalInfo(Texts.of(result));
        }
        else {
            Messages.addGlobalWarn(Texts.of(result));
        }
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }
}
