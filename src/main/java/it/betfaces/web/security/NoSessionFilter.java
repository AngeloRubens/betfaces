package it.betfaces.web.security;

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
 * Fails any request in which the application asks for a session before one exists, which
 * {@link NoSessionGuard} cannot achieve alone: a container may swallow what a listener throws.
 *
 * <p>The one exception is the WebSocket handshake, where Open Liberty's own implementation asks for a
 * session. It is told there is none, which the specification allows, so none is created.
 */
@WebFilter("/*")
public class NoSessionFilter extends HttpFilter {

    private static final long serialVersionUID = 1L;

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        boolean socket = request.getRequestURI().startsWith(request.getContextPath() + "/ws/");
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public HttpSession getSession() {
                return getSession(true);
            }

            @Override
            public HttpSession getSession(boolean create) {
                HttpSession session = super.getSession(false);
                if (session == null && create && !socket) {
                    NoSessionGuard.fail("An HttpSession was requested");
                }
                return session;
            }
        }, response);
    }
}
