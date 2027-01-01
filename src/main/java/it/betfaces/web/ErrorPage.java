package it.betfaces.web;

import java.io.IOException;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import it.betfaces.app.Texts;

/**
 * What a visitor sees of any error. Not a static file: the server would answer a conditional request
 * for a failed page with 304, a range request with 206, and on Quarkus lose its content type.
 */
@WebServlet("/error")
public class ErrorPage extends HttpServlet {

    private static final long serialVersionUID = 1L;

    @Override
    protected void service(HttpServletRequest request, HttpServletResponse response) throws IOException {
        response.setContentType("text/html;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.getWriter().write("<!DOCTYPE html>\n<html lang=\"it\"><head><title>" + Texts.get("app.name")
                + "</title></head><body><p>" + Texts.get("error.page") + " <a href=\"" + request.getContextPath()
                + "/\">" + Texts.get("error.back") + "</a>.</p></body></html>\n");
    }
}
