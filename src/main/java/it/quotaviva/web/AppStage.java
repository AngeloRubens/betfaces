package it.quotaviva.web;

import jakarta.servlet.ServletContext;

/** The Faces project stage, as declared in web.xml. */
final class AppStage {

    private AppStage() {
    }

    static boolean isProduction(ServletContext context) {
        return "Production".equals(context.getInitParameter("jakarta.faces.PROJECT_STAGE"));
    }
}
