package it.betfaces.web.security;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.logging.Logger;

import jakarta.enterprise.context.ApplicationScoped;

/** What only the web layer needs: the key that signs the identity cookie. */
@ApplicationScoped
public class Services {

    private final Identity identity = new Identity(secret());

    public Identity identity() {
        return identity;
    }

    private static byte[] secret() {
        String configured = System.getenv("BETFACES_SECRET");
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        Logger.getLogger(Services.class.getName()).warning(
                "BETFACES_SECRET is not set: using a random key that other nodes will not accept");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }
}
