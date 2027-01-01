package it.betfaces.application.port;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import it.betfaces.domain.feed.Match;

/**
 * Source of matches and odds. Every node must give the same answer for the same instant: that is
 * what lets any node accept or settle a bet placed on another one.
 */
public interface OddsFeed {

    List<Match> matches(Instant at);

    /** The match with this id as it stood at the given instant; a match that is over stays queryable. */
    Optional<Match> match(String id, Instant at);

    /**
     * The earliest the match with this id can end, seen from the given instant, as anybody could work
     * out from its score then; empty once it is over. It tells nothing about how the match will go.
     */
    default Optional<Instant> earliestEnd(String id, Instant at) {
        return Optional.empty();
    }
}
