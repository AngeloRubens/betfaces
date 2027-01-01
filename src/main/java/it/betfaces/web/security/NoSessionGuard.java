package it.betfaces.web.security;

import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/**
 * Guard for the zero-session contract: an HttpSession costs server memory per user and pins them to a
 * node, so creating one is a defect in every project stage, production included.
 *
 * <p>A container may swallow what a listener throws and keep the session, so {@link NoSessionFilter}
 * is what actually fails the request when the application asks for one.
 */
@WebListener
public class NoSessionGuard implements HttpSessionListener {

    private static final Logger LOG = Logger.getLogger(NoSessionGuard.class.getName());

    @Override
    public void sessionCreated(HttpSessionEvent event) {
        fail("An HttpSession was created");
    }

    static void fail(String message) {
        IllegalStateException violation = new IllegalStateException(message);
        LOG.log(Level.SEVERE, message, violation);
        throw violation;
    }
}
