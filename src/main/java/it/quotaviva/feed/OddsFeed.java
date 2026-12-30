package it.quotaviva.feed;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Source of matches and odds. Every node must give the same answer for the same instant: that is
 * what lets any node accept or settle a bet placed on another one.
 */
public interface OddsFeed {

    List<Match> matches(Instant at);

    /** The match with this id as it stood at the given instant; a match that is over stays queryable. */
    Optional<Match> match(String id, Instant at);
}
