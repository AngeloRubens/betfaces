package it.betfaces.application;

import java.io.Serializable;
import java.util.List;

import it.betfaces.domain.betting.Pick;

/**
 * What a slip is worth now.
 *
 * @param total the odds of all the lines together, in hundredths
 * @param payout what it would pay; 0 without a stake that may be placed
 * @param stakeable whether the stake is one a bet may be placed with
 */
public record SlipQuote(List<Line> lines, long total, long payout, boolean stakeable)
        implements Serializable {

    public enum State {
        OK,
        /** The price rose and the player takes higher prices. */
        UP,
        /** Another price than the agreed one: the player has to say. */
        CHANGED,
        SUSPENDED,
        FINISHED;

        public boolean blocks() {
            return compareTo(CHANGED) >= 0;
        }
    }

    /**
     * @param pick as asked, with the agreed price
     * @param home the team or player at home, null for a match that is not known
     * @param line the total the over and under are about, as in {@code Match}
     * @param current the price on offer, 0 when there is none
     */
    public record Line(Pick pick, String home, String away, int line, int current, State state) implements Serializable {

        /** The price the bet would be placed at, were this line accepted as it stands. */
        public int odds() {
            return state == State.UP ? current : pick.odds();
        }
    }
}
