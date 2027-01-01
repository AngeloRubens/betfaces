package it.betfaces.web.api;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;

import it.betfaces.application.BettingFacade;
import it.betfaces.web.socket.BoardJson;
import it.betfaces.application.Claim;
import it.betfaces.application.ClaimResult;
import it.betfaces.web.security.IdentityFilter;
import it.betfaces.application.PlaceBet;
import it.betfaces.application.PlaceResult;
import it.betfaces.web.Texts;

/**
 * Adapts HTTP and JSON to {@link BettingFacade}; no rules here. {@link IdentityFilter} has checked the
 * origin of a POST and put the player on the request: on a GET only for a genuine cookie, and never on
 * the public board.
 */
@Path("/")
@RequestScoped
@Produces(MediaType.APPLICATION_JSON)
public class ApiResource {

    static final int MAX_BODY = 4_000;

    @Inject
    private BettingFacade betting;

    @GET
    @Path("board")
    public String board() {
        return BoardJson.of(betting.board());
    }

    @GET
    @Path("wallet")
    public Response wallet(@Context HttpServletRequest request) {
        return mine(request);
    }

    /** As the GET, but the filter gives a newcomer an identity first. */
    @POST
    @Path("wallet")
    public Response join(@Context HttpServletRequest request) {
        return mine(request);
    }

    @POST
    @Path("bets")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response place(@Context HttpServletRequest request, InputStream body) throws IOException {
        byte[] bytes = body.readNBytes(MAX_BODY + 1);
        PlaceBet bet = bytes.length > MAX_BODY ? null
                : ApiJson.placeBet(new String(bytes, StandardCharsets.UTF_8)).orElse(null);
        if (bet == null) {
            return personal(400, ApiJson.error(Texts.get("api.badRequest")));
        }
        String player = player(request);
        PlaceResult result = betting.place(player, bet);
        int status = switch (result.outcome()) {
            case PLACED, DUPLICATE -> 200;
            case NO_PICK, BAD_STAKE, INVALID -> 400;
            case STORE_FULL -> 503;
            case ODDS_CHANGED, MARKET_CLOSED, INSUFFICIENT_FUNDS, TOO_MANY_OPEN -> 409;
            case GRANTED, ALREADY_CLAIMED, UNKNOWN_COUPON, NOT_ELIGIBLE ->
                    throw new IllegalStateException("not the outcome of a bet: " + result.outcome());
        };
        return personal(status, ApiJson.placed(result, betting.wallet(player)));
    }

    @GET
    @Path("promotions")
    public Response promotions(@Context HttpServletRequest request) {
        String player = player(request);
        return player == null
                ? personal(401, ApiJson.error(Texts.get("api.noIdentity")))
                : personal(200, ApiJson.promotions(betting.promotions(player)));
    }

    @POST
    @Path("promotions/claim")
    @Consumes(MediaType.APPLICATION_JSON)
    public Response claim(@Context HttpServletRequest request, InputStream body) throws IOException {
        byte[] bytes = body.readNBytes(MAX_BODY + 1);
        Claim claim = bytes.length > MAX_BODY ? null
                : ApiJson.claim(new String(bytes, StandardCharsets.UTF_8)).orElse(null);
        if (claim == null) {
            return personal(400, ApiJson.error(Texts.get("api.badRequest")));
        }
        String player = player(request);
        ClaimResult result = betting.claim(player, claim);
        int status = switch (result.outcome()) {
            case GRANTED -> 200;
            case UNKNOWN_COUPON, INVALID -> 400;
            case STORE_FULL -> 503;
            default -> 409;
        };
        return personal(status, ApiJson.claimed(result, betting.wallet(player)));
    }

    private Response mine(HttpServletRequest request) {
        String player = player(request);
        return player == null
                ? personal(401, ApiJson.error(Texts.get("api.noIdentity")))
                : personal(200, ApiJson.wallet(betting.wallet(player)).toString());
    }

    private static String player(HttpServletRequest request) {
        return (String) request.getAttribute(IdentityFilter.USER);
    }

    /** Whatever concerns one player must not be kept by any cache. */
    private static Response personal(int status, String json) {
        return Response.status(status).entity(json).type(MediaType.APPLICATION_JSON)
                .header("Cache-Control", "private, no-store").build();
    }
}
