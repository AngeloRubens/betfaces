package it.betfaces.web.api;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.core.Application;

/** The JSON API, on the same application facade as the page. */
@ApplicationPath("/api")
public class ApiApplication extends Application {
}
