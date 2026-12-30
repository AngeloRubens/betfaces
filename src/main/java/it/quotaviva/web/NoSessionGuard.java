package it.quotaviva.web;

import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/** An HttpSession would pin a user to a node, so creating one is a bug worth failing on. */
@WebListener
public class NoSessionGuard implements HttpSessionListener {

    @Override
    public void sessionCreated(HttpSessionEvent event) {
        IllegalStateException violation = new IllegalStateException("An HttpSession was created");
        Logger.getLogger(NoSessionGuard.class.getName()).log(Level.SEVERE, violation.getMessage(), violation);
        throw violation;
    }
}
