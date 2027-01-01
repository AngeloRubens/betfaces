package it.betfaces.application;

import java.io.Serializable;

public record PlaceResult(Outcome outcome, String key) implements Serializable {
}
