package it.betfaces.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.zip.CRC32;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.faces.application.ResourceHandler;
import jakarta.faces.context.FacesContext;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.ServletContext;

import it.betfaces.feed.SimulatedFeed;

/** The version put on the URLs of our own resources: it changes with their content, alike on every node. */
@Named("assets")
@ApplicationScoped
public class Assets {

    /** The page's ES modules, one behaviour each; {@code main} puts them together. */
    static final List<String> MODULES = List.of("main", "texts", "dom", "storage", "socket", "board", "subscription",
            "freshness", "filter", "visibility", "slip-state", "slip-sync", "slip-view", "slip-input", "bets");

    @Inject
    private ServletContext context;

    private String version;

    @PostConstruct
    void init() {
        CRC32 sum = new CRC32();
        MODULES.forEach(name -> add(sum, "app/" + name + ".js"));
        List.of("app/app.css", "app/tokens.css").forEach(name -> add(sum, name));
        SimulatedFeed.cities().forEach(city -> add(sum, "crests/" + city.toLowerCase(Locale.ROOT) + ".svg"));
        version = Long.toHexString(sum.getValue());
    }

    public String getVersion() {
        return version;
    }

    /**
     * The import map and the entry module, as markup. An {@code import "bf/x"} gets the same versioned URL
     * Faces gives the resource, which a relative import could not.
     */
    public String getModules() {
        ResourceHandler resources = FacesContext.getCurrentInstance().getApplication().getResourceHandler();
        String map = MODULES.stream()
                .map(name -> "\"bf/" + name + "\":\"" + resources.createResource(name + ".js", "app").getRequestPath() + "\"")
                .collect(Collectors.joining(","));
        String main = resources.createResource("main.js", "app").getRequestPath();
        return "<script type=\"importmap\">{\"imports\":{" + map + "}}</script>"
                + "<script type=\"module\" src=\"" + main.replace("&", "&amp;") + "\"></script>";
    }

    private void add(CRC32 sum, String name) {
        try (InputStream in = context.getResourceAsStream("/resources/" + name)) {
            if (in == null) {
                throw new IllegalStateException("Missing resource " + name);
            }
            sum.update(in.readAllBytes());
        }
        catch (IOException e) {
            throw new IllegalStateException("Unreadable resource " + name, e);
        }
    }
}
