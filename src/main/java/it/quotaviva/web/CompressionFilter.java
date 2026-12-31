package it.quotaviva.web;

import java.io.IOException;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import org.omnifaces.filter.CompressedResponseFilter;

/**
 * OmniFaces compression, except on Quarkus: there the server has to compress Faces pages itself, and
 * the two together either compress resources twice or not at all.
 */
public class CompressionFilter extends CompressedResponseFilter {

    private static final boolean SERVER_COMPRESSES = isPresent("io.quarkus.runtime.Quarkus");

    @Override
    public void doFilter(HttpServletRequest request, HttpServletResponse response, HttpSession session,
                         FilterChain chain) throws ServletException, IOException {
        if (SERVER_COMPRESSES) {
            response.addHeader("Vary", "Accept-Encoding");
            chain.doFilter(request, response);
        }
        else {
            // Also when this client gets it uncompressed: a shared cache must know that others may not.
            response.setHeader("Vary", "Accept-Encoding");
            super.doFilter(request, response, session, chain);
        }
    }

    private static boolean isPresent(String className) {
        try {
            Class.forName(className, false, Thread.currentThread().getContextClassLoader());
            return true;
        }
        catch (ClassNotFoundException e) {
            return false;
        }
    }
}
