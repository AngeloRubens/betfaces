package it.betfaces.domain.feed;

import java.util.List;

/** The places the teams and players come from; each has a crest. */
public final class Teams {

    private static final List<String> CITIES = List.of("Borgoverde", "Portoluna", "Valchiara", "Roccaferro",
            "Montesole", "Lagorosso", "Pietralta", "Fiumenero", "Castelvento", "Marinella",
            "Serravalle", "Collebruno");

    private Teams() {
    }

    public static List<String> cities() {
        return CITIES;
    }
}
