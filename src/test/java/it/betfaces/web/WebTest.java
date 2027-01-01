package it.betfaces.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import it.betfaces.web.socket.BoardJson;
import it.betfaces.web.security.Identity;
import it.betfaces.web.security.IdentityFilter;

class WebTest {

    private static final byte[] SECRET = "0123456789012345678901234567890123".getBytes(StandardCharsets.UTF_8);

    @Test
    void aTokenIsAcceptedByAnyNodeWithTheSecretAndNotWhenTampered() {
        String token = new Identity(SECRET).newToken();
        assertTrue(new Identity(SECRET).verify(token).isPresent());
        assertFalse(new Identity(SECRET).verify("x" + token).isPresent());
        assertFalse(new Identity(SECRET).verify("nodot").isPresent());
        assertFalse(new Identity(SECRET).verify(null).isPresent());
        byte[] other = SECRET.clone();
        other[0]++;
        assertFalse(new Identity(other).verify(token).isPresent());
        assertThrows(IllegalArgumentException.class, () -> new Identity(new byte[8]));
    }

    @Test
    void onlyTheSameOriginMayChangeState() {
        assertTrue(IdentityFilter.sameOrigin("http://localhost:8080", "localhost:8080"));
        assertFalse(IdentityFilter.sameOrigin("http://evil.example", "localhost:8080"));
        assertFalse(IdentityFilter.sameOrigin("null", "localhost:8080"));
        assertFalse(IdentityFilter.sameOrigin(null, "localhost:8080"));
        assertFalse(IdentityFilter.sameOrigin("::", "localhost:8080"));
    }

    @Test
    void anEmptyBoardIsAnEmptyArray() {
        assertEquals("[]", BoardJson.of(java.util.List.of()));
    }
}
