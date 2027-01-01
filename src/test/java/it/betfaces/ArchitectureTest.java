package it.betfaces;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * Dependencies point inward: a layer may name only the layers listed for it. Read from the sources, so it
 * needs no library; it sees imports and names written in full, which is every way out of a package.
 */
class ArchitectureTest {

    /** Each layer, by the start of its package, and what of this application it may use. */
    private static final Map<String, List<String>> MAY_USE = Map.of(
            "domain", List.of("domain"),
            "application", List.of("domain", "application"),
            "infrastructure", List.of("domain", "application", "infrastructure"),
            "web.api", List.of("domain", "application", "web.api", "web.security", "web.BoardJson", "web.Protocol",
                    "web.Texts"),
            "web.faces", List.of("domain", "application", "web.faces", "web.security",
                    "web.BoardJson", "web.Protocol", "web.Texts"),
            "web.socket", List.of("domain", "application", "web.socket", "web.security",
                    "web.BoardJson", "web.Protocol", "web.Texts"),
            "web.security", List.of("domain", "application", "web.security", "web.Texts"),
            "web", List.of("domain", "application", "web"),
            "config", List.of("domain", "application", "infrastructure", "config"));

    /** The inner layers know of no web technology; the domain of no framework at all. */
    private static final Map<String, Pattern> FOREIGN = Map.of(
            "domain", Pattern.compile("\\b(jakarta|org\\.(omnifaces|primefaces))\\."),
            "application", Pattern.compile("\\b(jakarta\\.(faces|servlet|websocket|ws|json)|org\\.(omnifaces|primefaces))\\."),
            "infrastructure", Pattern.compile("\\b(jakarta\\.(faces|servlet|websocket|ws|json)|org\\.(omnifaces|primefaces))\\."));

    private static final Pattern OURS = Pattern.compile("\\bit\\.betfaces\\.([a-z.]+\\.(?:[A-Z]\\w*|\\*))");

    @Test
    void dependenciesPointInward() throws IOException {
        Path root = Path.of("src/main/java/it/betfaces");
        List<String> wrong = new ArrayList<>();
        int read = 0;
        try (var files = Files.walk(root)) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                String name = root.relativize(file).toString().replace('\\', '/').replace('/', '.');
                String layer = MAY_USE.keySet().stream().filter(l -> name.startsWith(l + "."))
                        .max((a, b) -> a.length() - b.length()).orElse(null);
                assertTrue(layer != null, name + " belongs to no layer");
                // Comments may speak of anything.
                String code = Files.readString(file).replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)^\\s*//.*$", "")
                        .replaceAll("(?m)^package .*$", "").replaceAll("\"it\\.betfaces\\.messages\"", "");
                for (var used = OURS.matcher(code); used.find();) {
                    String target = used.group(1);
                    if (MAY_USE.get(layer).stream().noneMatch(allowed -> target.startsWith(allowed + ".")
                            || target.equals(allowed))) {
                        wrong.add(name + " uses " + target);
                    }
                }
                if (FOREIGN.containsKey(layer) && FOREIGN.get(layer).matcher(code).find()) {
                    wrong.add(name + " uses a framework its layer must not know");
                }
                read++;
            }
        }
        assertTrue(read > 40, "the sources were not found: " + read);
        assertEquals(List.of(), wrong);
    }
}
