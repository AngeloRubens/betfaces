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

    private List<Match> matches;

    @PostConstruct
    void init() {
        matches = betting.board();
    }

    public List<Match> getMatches() {
        return matches;
    }

    /** The crest file of a team: its city, the last word of the name. */
    public String crest(String team) {
        return team.substring(team.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT) + ".svg";
    }

    public List<String> getCities() {
        return SimulatedFeed.cities();
    }

    public Selection[] getSelections() {
        return Selection.values();
    }

    public String label(Selection value) {
        return Texts.label(value);
    }
}
