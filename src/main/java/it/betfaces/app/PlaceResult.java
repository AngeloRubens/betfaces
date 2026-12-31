package it.betfaces.app;

import java.io.Serializable;

public record PlaceResult(Outcome outcome, String key) implements Serializable {
}
