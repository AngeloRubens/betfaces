package it.betfaces.web.faces;

import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.http.HttpServletRequest;

import org.omnifaces.util.Messages;

import it.betfaces.application.BettingFacade;
import it.betfaces.application.Claim;
import it.betfaces.application.ClaimResult;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.domain.reward.Offer;
import it.betfaces.application.Rewards;
import it.betfaces.web.Texts;

/** The promotions panel: the same for everyone, so a shared page can carry it; a claim is a POST. */
@Named("promotions")
@RequestScoped
public class PromotionsView {

    @Inject
    private BettingFacade betting;
    @Inject
    private HttpServletRequest request;

    private String code;

    public java.util.List<Offer> getCoupons() {
        return Rewards.offers().stream().filter(offer -> offer.kind() == Offer.Kind.COUPON).toList();
    }

    public java.util.List<Offer> getPrizes() {
        return Rewards.offers().stream().filter(offer -> offer.kind() == Offer.Kind.PRIZE).toList();
    }

    public long getWelcomeAmount() {
        return Rewards.WELCOME;
    }

    public long getDailyAmount() {
        return Rewards.DAILY;
    }

    public void welcome() {
        claim(Offer.Kind.WELCOME, "");
    }

    public void daily() {
        claim(Offer.Kind.DAILY, "");
    }

    public void coupon() {
        claim(Offer.Kind.COUPON, code);
    }

    public void prize(String prize) {
        claim(Offer.Kind.PRIZE, prize);
    }

    private void claim(Offer.Kind kind, String value) {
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
