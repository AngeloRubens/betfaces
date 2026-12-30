package it.quotaviva.web;

import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletContext;
import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/**
 * Guard for the zero-session contract: an HttpSession costs server memory per user and pins them to a
 * node, so creating one is a defect. As in AliFaces, the stage decides how loudly it is reported:
 * <ul>
 *   <li>{@code Development}: fail fast, with a stack trace naming the culprit;</li>
 *   <li>{@code Production}: log at SEVERE and let the request finish.</li>
 * </ul>
 * A container may swallow what a listener throws and keep the session, so {@link NoSessionFilter}
 * is what actually stops a request in development.
 */
@WebListener
public class NoSessionGuard implements HttpSessionListener {

    private static final Logger LOG = Logger.getLogger(NoSessionGuard.class.getName());

    @Override
    public void sessionCreated(HttpSessionEvent event) {
        report(event.getSession().getServletContext(), "An HttpSession was created");
    }

    static void report(ServletContext context, String message) {
        IllegalStateException violation = new IllegalStateException(message);
        LOG.log(Level.SEVERE, message, violation);
        if (!AppStage.isProduction(context)) {
            throw violation;
        }
    }
}
