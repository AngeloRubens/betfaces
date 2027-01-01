package it.betfaces.web.api;

import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

import it.betfaces.web.Texts;

/**
 * Every error of the API is JSON with a message, whatever the runtime: left alone, one answers with its
 * own HTML page, one with nothing, and one with the text of the exception.
 */
@Provider
public class ApiErrors implements ExceptionMapper<RuntimeException> {

    private static final Logger LOG = Logger.getLogger(ApiErrors.class.getName());

    @Override
    public Response toResponse(RuntimeException error) {
        // The original keeps its headers, such as Allow.
        Response original = error instanceof WebApplicationException known ? known.getResponse()
                : Response.serverError().build();
        if (original.getStatus() < 400) {
            return original; // the answer to an OPTIONS travels as an exception too
        }
        if (original.getStatus() >= 500) {
            LOG.log(Level.SEVERE, "API call failed", error);
        }
        return Response.fromResponse(original)
                .entity(ApiJson.error(Texts.get(original.getStatus() < 500 ? "api.badRequest" : "error.page")))
                .type(MediaType.APPLICATION_JSON).header("Cache-Control", "private, no-store").build();
    }
}
