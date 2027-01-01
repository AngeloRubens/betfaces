package it.betfaces.web;

import java.util.BitSet;
import java.util.regex.Pattern;

/**
 * The slots one connection wants, and how often it may change its mind. Lives and dies with the
 * connection. Changed by the thread that receives, read by the one that pushes.
 */
final class Subscription {

    static final int MAX_SLOTS = 64;
    /** Longer than any set of {@value #MAX_SLOTS} slots written out. */
    static final int MAX_MESSAGE = 512;
    /** Changes allowed at once, and regained each second: the page sends at most five a second. */
    static final int BURST = 20;
    static final int PER_SECOND = 6;

    /** The client noticed a gap in the numbers and wants all of its matches again. */
    static final String RESYNC = "resync";

    private static final Pattern MESSAGE = Pattern.compile(
            "\\{\"slots\":\\[(?:\\d{1,3}(?:,\\d{1,3}){0," + (MAX_SLOTS - 1) + "})?]}");
    private static final Pattern NUMBER = Pattern.compile("\\d+");

    private BitSet slots = new BitSet();
    private final BitSet added = new BitSet();
    private boolean again;
    private long sent;
    private double allowance = BURST;
    private long heard;
    private final StringBuilder pieces = new StringBuilder();

    Subscription(long nanos) {
        heard = nanos;
    }

    String accept(String message, int known, long nanos) {
        return accept(message, true, known, nanos);
    }

    /**
     * Takes a new set, perhaps in pieces, each of which counts as a change. Returns why not for a message
     * that is not exactly a set of distinct slots below {@code known}, or one too many; the connection is
     * then to be closed.
     */
    synchronized String accept(String piece, boolean last, int known, long nanos) {
        allowance = Math.min(BURST, allowance + (nanos - heard) / 1e9 * PER_SECOND);
        heard = nanos;
        if (--allowance < 0) {
            return "Too many changes";
        }
        if (pieces.length() + piece.length() > MAX_MESSAGE) {
            return "Not a subscription";
        }
        pieces.append(piece);
        if (!last) {
            return null;
        }
        String message = pieces.toString();
        pieces.setLength(0);
        if (RESYNC.equals(message)) {
            again = true;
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
