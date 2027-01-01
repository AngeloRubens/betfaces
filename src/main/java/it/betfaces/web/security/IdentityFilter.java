package it.betfaces.web.security;

import java.io.IOException;
import java.net.URI;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

import jakarta.inject.Inject;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Rejects cross-site state changes, then puts the user id on a POST, issuing the signed cookie on the
 * first one. A transient view carries no CSRF token, so the origin check is the defence. A GET carries
 * no identity at all, which is what lets a CDN cache the page.
 */
// Not "*.xhtml": on Open Liberty that pattern does not match "/" when it serves the welcome page.
@WebFilter("/*")
public class IdentityFilter extends HttpFilter {

    private static final long serialVersionUID = 1L;
    public static final String USER = "betfaces.user";
    private static final String COOKIE = "bf_id";
    private static final int MAX_AGE = 60 * 60 * 24 * 30;
    /** How long a shared cache may reuse the page: the push corrects its prices within a second. */
    private static final int SHARED_SECONDS = 5;

    @Inject
    private Services services;

    @Override
    protected void doFilter(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (isAnonymous(path)) {
            chain.doFilter(request, response);
            return;
        }
        boolean safe = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
        if (safe && (request.getParameter("jakarta.faces.ViewState") != null || request.getHeader("Faces-Request") != null
                || request.getParameter("jakarta.faces.partial.ajax") != null)) {
            response.setHeader("Cache-Control", "no-store");
            response.sendError(HttpServletResponse.SC_METHOD_NOT_ALLOWED, "Postbacks must use POST");
            return;
        }
        if (!safe && !"same-origin".equals(request.getHeader("Sec-Fetch-Site"))
                && !sameOrigin(request.getHeader("Origin"), request.getHeader("Host"))) {
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Cross-site request rejected");
            return;
        }
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        // Everything under the API is personal but the board: deny by default.
        if (safe && path.startsWith("/api/") && !"/api/board".equals(path)) {
            // Read, never issued, and no cache may keep the answer.
            response.setHeader("Cache-Control", "private, no-store");
            cookie(request).flatMap(services.identity()::verify).ifPresent(id -> request.setAttribute(USER, id));
            chain.doFilter(request, response);
            return;
        }
        if (safe) {
            // No identity is read or issued: the wallet asks for it by POST. The same bytes for everyone,
            // except for those who chose a preset or a direction, which PrimeFaces reads from cookies.
            response.setHeader("Cache-Control", hasTheme(request) ? "private, no-store"
                    : "public, max-age=0, s-maxage=" + SHARED_SECONDS);
            chain.doFilter(request, response);
            return;
        }
        Optional<String> user = cookie(request).flatMap(services.identity()::verify);
        if (user.isEmpty()) {
            String token = services.identity().newToken();
            // Behind a TLS proxy the request itself is plain HTTP.
            boolean secure = request.isSecure() || "https".equals(request.getHeader("X-Forwarded-Proto"));
            String cookiePath = request.getContextPath().isEmpty() ? "/" : request.getContextPath();
            // Written as a header: Quarkus drops the SameSite attribute of a Cookie.
            response.addHeader("Set-Cookie", COOKIE + "=" + token + "; Path=" + cookiePath + "; Max-Age=" + MAX_AGE
                    + "; HttpOnly; SameSite=Lax" + (secure ? "; Secure" : ""));
            user = services.identity().verify(token);
        }
        request.setAttribute(USER, user.orElseThrow());
        response.setHeader("Cache-Control", "no-store");
        chain.doFilter(request, response);
    }

    /** Static resources, which must stay cacheable, and the public odds socket need no identity. */
    public static boolean isAnonymous(String path) {
        // The raw path: the container may still resolve dots in it to a page.
        if (path.contains("..") || path.contains(";") || path.toLowerCase(Locale.ROOT).contains("%2e")) {
            return false;
        }
        return path.startsWith("/jakarta.faces.resource/") || path.startsWith("/ws/");
    }

    /** True when the Origin header names the very host this request was sent to. */
    public static boolean sameOrigin(String origin, String host) {
        if (origin == null || host == null) {
            return false;
        }
        try {
            URI uri = URI.create(origin);
            String port = "https".equals(uri.getScheme()) ? ":443" : ":80";
            String expected = uri.getRawAuthority();
            return host.equalsIgnoreCase(expected) || host.equalsIgnoreCase(expected + port);
        }
        catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean hasTheme(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies != null && Arrays.stream(cookies).map(Cookie::getName)
                .anyMatch(name -> "primefaces.theme".equals(name) || "primefaces.dir".equals(name));
    }

    private static Optional<String> cookie(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        return cookies == null ? Optional.empty() : Arrays.stream(cookies)
                .filter(c -> COOKIE.equals(c.getName())).map(Cookie::getValue).findFirst();
    }
}
