package it.betfaces.web.socket;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import it.betfaces.domain.betting.Bet;
import it.betfaces.domain.betting.Pick;
import it.betfaces.application.SlipRequest;
import it.betfaces.web.Protocol;

/**
 * The slots one connection wants, its slip, and how often it may change its mind. Lives and dies with the
 * connection. Changed by the thread that receives, read by the one that pushes.
 */
final class Subscription {

    /** Longer than any set of {@value Protocol#MAX_SLOTS} slots, or any slip, written out. */
    static final int MAX_MESSAGE = 768;
    /** Changes allowed at once; {@link Protocol#CHANGES_PER_SECOND} are regained each second. */
    static final int BURST = 20;

    /** The client noticed a gap in the numbers and wants all of its matches again. */
    static final String RESYNC = "resync";

    private static final Pattern MESSAGE = Pattern.compile(
            "\\{\"slots\":\\[(?:\\d{1,3}(?:,\\d{1,3}){0," + (Protocol.MAX_SLOTS - 1) + "})?]}");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    private static final String PICK = "\\{\"match\":\"" + Protocol.MATCH_ID + "\",\"selection\":\"(?:"
            + Protocol.SELECTIONS + ")\",\"agreed\":" + Protocol.NUMBER + "}";
    private static final Pattern SLIP = Pattern.compile("\\{\"slip\":\\{\"rev\":(\\d{1,9}),\"higher\":(true|false),"
            + "\"stake\":(" + Protocol.NUMBER + "),\"picks\":\\[((?:" + PICK + "(?:," + PICK + "){0," + (Bet.MAX_LEGS - 1) + "})?)]}}");
    private static final Pattern FIELDS = Pattern.compile(
            "\"match\":\"([0-9-]+)\",\"selection\":\"([A-Z]+)\",\"agreed\":(\\d+)");

    private BitSet slots = new BitSet();
    private final BitSet added = new BitSet();
    private boolean again;
    private long sent;
    private final Bucket subscriptions;
    private final Bucket slips;
    /** The slip to quote, and what was last said about it; null while there is none. */
    private Slip slip;
    private String said;
    /** The slots of the slip's matches, and whether one of them has moved since the slip was last priced. */
    private final BitSet watched = new BitSet();
    private boolean stale;
    private final StringBuilder pieces = new StringBuilder();

    Subscription(long nanos) {
        subscriptions = new Bucket(nanos);
        slips = new Bucket(nanos);
    }

    record Slip(long revision, SlipRequest request) {
    }

    /** So many at once, and as many again as the seconds give back. */
    private static final class Bucket {
        private double allowance = BURST;
        private long last;

        Bucket(long nanos) {
            last = nanos;
        }

        boolean take(long nanos) {
            allowance = Math.min(BURST, allowance + (nanos - last) / 1e9 * Protocol.CHANGES_PER_SECOND);
            last = nanos;
            return --allowance >= 0;
        }
    }

    String accept(String message, int known, long nanos) {
        return accept(message, true, known, nanos);
    }

    /**
     * Takes a new set or a new slip, perhaps in pieces, each of which counts as a change. Returns why not
     * for a message that is not exactly a set of distinct slots below {@code known} or a slip on distinct
     * matches, or one too many; the connection is then to be closed.
     */
    synchronized String accept(String piece, boolean last, int known, long nanos) {
        if (pieces.length() + piece.length() > MAX_MESSAGE) {
            return "Too long";
        }
        pieces.append(piece);
        if (!last) {
            return subscriptions.take(nanos) ? null : "Too many changes";
        }
        String message = pieces.toString();
        pieces.setLength(0);
        var asked = SLIP.matcher(message);
        boolean isSlip = asked.matches();
        if (!(isSlip ? slips : subscriptions).take(nanos)) {
            return "Too many changes";
        }
        if (isSlip) {
            return quoteFrom(asked);
        }
        if (RESYNC.equals(message)) {
            again = true;
            said = null;
            return null;
        }
        if (!MESSAGE.matcher(message).matches()) {
            return "Not a subscription";
        }
        BitSet next = new BitSet();
        var numbers = NUMBER.matcher(message);
        while (numbers.find()) {
            int slot = Integer.parseInt(numbers.group());
            if (slot >= known || next.get(slot)) {
                return "Unknown or repeated match";
            }
            next.set(slot);
        }
        BitSet fresh = (BitSet) next.clone();
        fresh.andNot(slots);
        added.or(fresh);
        added.and(next);
        slots = next;
        return null;
    }

    private String quoteFrom(java.util.regex.Matcher asked) {
        List<Pick> picks = new ArrayList<>();
        Set<String> matches = new HashSet<>();
        var fields = FIELDS.matcher(asked.group(4));
        while (fields.find()) {
            if (!matches.add(fields.group(1))) {
                return "Repeated match";
            }
            picks.add(Pick.of(fields.group(1), fields.group(2), Long.parseLong(fields.group(3))).orElseThrow());
        }
        slip = new Slip(Long.parseLong(asked.group(1)), new SlipRequest(picks,
                Long.parseLong(asked.group(3)), Boolean.parseBoolean(asked.group(2))));
        said = null;
        watched.clear();
        // The slot is where a match's id begins.
        picks.forEach(pick -> watched.set(Integer.parseInt(pick.matchId().substring(0, pick.matchId().indexOf('-')))));
        return null;
    }

    /** Takes note of what moved on the board: a slip none of it touches keeps the quote it has. */
    synchronized void touched(BitSet changed) {
        stale |= watched.intersects(changed);
    }

    /** Whether a slip has arrived that nothing has been said about yet. */
    synchronized boolean waiting() {
        return slip != null && said == null;
    }

    /** What to say about the slip now, or null if there is none or it was already said. */
    synchronized String news(Function<Slip, String> quote) {
        if (slip == null || said != null && !stale) {
            return null;
        }
        stale = false;
        String now = quote.apply(slip);
        if (now.equals(said)) {
            return null;
        }
        said = now;
        return now;
    }

    /** The number of a message that carries only news of the slip. */
    synchronized long number() {
        return ++sent;
    }

    /**
     * The next message: its number, whether it holds everything, which slots go whole and which only
     * with what moved. {@code all} asks for everything.
     */
    synchronized Due due(boolean all, BitSet changed) {
        boolean full = all || again;
        BitSet whole = (BitSet) (full ? slots : added).clone();
        BitSet moved = (BitSet) slots.clone();
        moved.and(changed);
        moved.andNot(whole);
        again = false;
        added.clear();
        return new Due(++sent, full, whole, moved);
    }

    record Due(long seq, boolean full, BitSet whole, BitSet moved) {
    }
}
