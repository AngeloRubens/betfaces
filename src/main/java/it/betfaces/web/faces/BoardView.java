package it.betfaces.web.faces;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import jakarta.inject.Named;

import it.betfaces.application.BettingFacade;
import it.betfaces.domain.feed.Match;
import it.betfaces.domain.feed.Selection;
import it.betfaces.domain.feed.Sport;
import it.betfaces.domain.feed.Teams;
import it.betfaces.web.Texts;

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

    /** The competition of the table with the featured match alone. */
    private static final String FEATURED = "evidenza";

    private List<Match> matches;

    @PostConstruct
    void init() {
        matches = betting.board();
    }

    /**
     * The tables of the board: first the match to look at, the football one longest to play, then each
     * competition with its finished matches at the bottom.
     */
    public List<Group> getGroups() {
        Match featured = matches.stream().filter(match -> match.sport() == Sport.FOOTBALL && !match.finished())
                .min(Comparator.comparingInt(Match::minute)).orElse(null);
        List<Group> groups = new ArrayList<>();
        if (featured != null) {
            groups.add(new Group(featured.sport().key(), FEATURED, featured.sport().selections(), List.of(featured)));
        }
        for (Sport sport : Sport.values()) {
            List<Match> of = matches.stream().filter(match -> match.sport() == sport && match != featured).toList();
            if (sport == Sport.FOOTBALL && of.size() > 1) {
                int half = (of.size() + 1) / 2;
                groups.add(group(sport, "aurora", of.subList(0, half)));
                groups.add(group(sport, "valli", of.subList(half, of.size())));
            }
            else if (!of.isEmpty()) {
                groups.add(group(sport, switch (sport) {
                    case FOOTBALL -> "aurora";
                    case TENNIS -> "isole";
                    case BASKETBALL -> "canestri";
                }, of));
            }
        }
        return groups;
    }

    private static Group group(Sport sport, String competition, List<Match> matches) {
        return new Group(sport.key(), competition, sport.selections(),
                matches.stream().sorted(Comparator.comparing(Match::finished)).toList());
    }

    public List<String> getSports() {
        return matches.stream().map(match -> match.sport().key()).distinct().toList();
    }

    public List<Side> sides(Match match) {
        return List.of(new Side("home", match.home()), new Side("away", match.away()));
    }

    /** A tennis player has no crest: the initial of the surname stands for one. */
    public String initial(String player) {
        return player.substring(player.lastIndexOf(' ') + 1, player.lastIndexOf(' ') + 2);
    }

    public String clock(Match match) {
        return Texts.clock(match);
    }

    public String line(Match match) {
        return Texts.get("board.line", match.line());
    }

    public String selection(Selection selection, Match match) {
        return Texts.label(selection, match.line());
    }

    /** The head of a column: the line of a basketball total differs from match to match. */
    public String column(String sport, Selection selection) {
        return "basketball".equals(sport) && (selection == Selection.OVER || selection == Selection.UNDER)
                ? Texts.get("column." + selection.name())
                : Texts.label(selection, Selection.GOALS_LINE);
    }

    /** The crest file of a team: its city, the last word of the name. */
    public String crest(String team) {
        return team.substring(team.lastIndexOf(' ') + 1).toLowerCase(Locale.ROOT) + ".svg";
    }

    public List<String> getCities() {
        return Teams.cities();
    }

}
