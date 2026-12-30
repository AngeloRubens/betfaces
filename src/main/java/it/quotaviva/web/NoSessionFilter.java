package it.quotaviva.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Catches the application asking for a session before one exists. In development the request fails,
 * which {@link NoSessionGuard} cannot achieve alone: the container may swallow what a listener throws.
 */
@WebFilter("/*")
public class NoSessionFilter extends HttpFilter {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public HttpSession getSession() {
                return getSession(true);
            }

            @Override
            public HttpSession getSession(boolean create) {
                HttpSession session = super.getSession(false);
                if (session == null && create) {
                    // Fails the request in development; in production it is only logged.
                    NoSessionGuard.report(request.getServletContext(), "An HttpSession was requested");
                    return super.getSession(true);
                }
                return session;
            }
        }, response);
    }
}
