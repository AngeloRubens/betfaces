package it.betfaces.web;

import java.util.List;
import java.util.Locale;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import it.betfaces.app.BettingFacade;
import it.betfaces.app.Texts;
import it.betfaces.feed.Match;
import it.betfaces.feed.Selection;
import it.betfaces.feed.SimulatedFeed;

/** The board of the page, the same for everyone. */
@Named("board")
@RequestScoped
public class BoardView {

    @Inject
    private BettingFacade betting;

    /** One competition of a sport, with the outcomes its table offers. */
    public record Group(String sport, String competition, List<Selection> selections, List<Match> matches) {
    }

    /** A team and where it stands. */
    public record Side(String place, String team) {
    }

    private List<Match> matches;

    @PostConstruct
    void init() {
        matches = betting.board();
    }

    public List<Group> getGroups() {
        List<Selection> selections = List.of(Selection.values());
        int half = matches.size() / 2;
        return List.of(new Group("football", "aurora", selections, matches.subList(0, half)),
                new Group("football", "valli", selections, matches.subList(half, matches.size())));
    }

    public List<String> getSports() {
        return List.of("football");
    }

    public List<Side> sides(Match match) {
        return List.of(new Side("home", match.home()), new Side("away", match.away()));
    }

    /** The crest file of a team: its city, the last word of the name. */
    public String crest(String team) {
        return team.substring(team.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT) + ".svg";
    }

    public List<String> getCities() {
        return SimulatedFeed.cities();
    }

    public String label(Selection value) {
        return Texts.label(value);
    }
}
