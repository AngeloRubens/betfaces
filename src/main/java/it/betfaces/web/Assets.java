package it.betfaces.web;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import jakarta.servlet.ServletContext;

import it.betfaces.feed.SimulatedFeed;

/** The version put on the URLs of our own resources: it changes with their content, alike on every node. */
@Named("assets")
@ApplicationScoped
public class Assets {

    @Inject
    private ServletContext context;

    private String version;

    @PostConstruct
    void init() {
        CRC32 sum = new CRC32();
        List.of("app/live.js", "app/slip.js", "app/app.css", "app/tokens.css").forEach(name -> add(sum, name));
        SimulatedFeed.cities().forEach(city -> add(sum, "crests/" + city.toLowerCase(Locale.ROOT) + ".svg"));
        version = Long.toHexString(sum.getValue());
    }

    public String getVersion() {
        return version;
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
