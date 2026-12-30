package it.quotaviva.web;

import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.annotation.WebListener;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;

/** Logs sessions created behind the back of {@link NoSessionFilter}, for instance by the container. */
@WebListener
public class NoSessionGuard implements HttpSessionListener {

    @Override
    public void sessionCreated(HttpSessionEvent event) {
        Logger.getLogger(NoSessionGuard.class.getName()).log(Level.SEVERE, "An HttpSession was created", new Throwable());
    }
}
