package it.betfaces.web.faces;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import jakarta.faces.component.UIComponent;
import jakarta.faces.context.FacesContext;
import jakarta.faces.convert.Converter;
import jakarta.faces.convert.FacesConverter;

import it.betfaces.domain.betting.Pick;
import it.betfaces.web.Protocol;

/**
 * The slip as the page sends it: {@code matchId:SELECTION:odds}, comma separated. Anything the page
 * would not have written is no pick at all, which the facade answers as an empty slip.
 */
@FacesConverter("betfaces.picks")
public class PicksConverter implements Converter<List<Pick>> {

    @Override
    public List<Pick> getAsObject(FacesContext context, UIComponent component, String value) {
        return value == null || value.isEmpty() ? null : picks(value);
    }

    @Override
    public String getAsString(FacesContext context, UIComponent component, List<Pick> picks) {
        return picks == null ? "" : picks.stream()
                .map(pick -> pick.matchId() + ":" + pick.selection() + ":" + pick.odds())
                .collect(Collectors.joining(","));
    }

    static List<Pick> picks(String value) {
        if (value == null || value.isEmpty() || value.length() > 500) {
            return List.of();
        }
        List<Pick> picks = new ArrayList<>();
        for (String leg : value.split(",", -1)) {
            String[] parts = leg.split(":", -1);
            if (parts.length != 3 || !parts[2].matches(Protocol.NUMBER)) {
                return List.of();
            }
            Optional<Pick> pick = Pick.of(parts[0], parts[1], Long.parseLong(parts[2]));
            if (pick.isEmpty()) {
                return List.of();
            }
            picks.add(pick.get());
        }
        return picks;
    }
}
