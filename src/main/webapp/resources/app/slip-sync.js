/* Says to the server what is on the slip, and keeps what it answers. */
import {SEND_GAP} from "bf/page";
import {fresh, send} from "bf/socket";
import {MAX_NUMBER, higher, outcome, outcomeOf, picks, stake, version} from "bf/slip-state";

let quote = null; // what the server last said, on this connection
let sending = null;
let told = 0;

export function tell() {
    clearTimeout(sending);
    told = performance.now();
    send(JSON.stringify({slip: {
        rev: version(),
        higher: higher(),
        stake: Math.min(Math.max(stake(), 0), MAX_NUMBER),
        picks: picks().map(pick => ({match: pick.matchId, selection: pick.selection, agreed: pick.agreed}))
    }}));
}

/** Typing is sent when it pauses; a choice at once, unless the last was told a moment ago. */
export function tellAfter(wait) {
    clearTimeout(sending);
    sending = setTimeout(tell, Math.max(wait, told + SEND_GAP - performance.now()));
}

export function receive(said) {
    quote = said;
}

export function forget() {
    quote = null;
}

/** The last word of the server, possibly on an earlier slip; null without a connection. */
export function last() {
    return fresh() ? quote : null;
}

/** The server's word on the slip as it is now, or null. */
export function current() {
    return quote && quote.rev === version() && fresh() ? quote : null;
}

/** The line of a pick; an earlier quote still names it. */
export function line(pick) {
    return quote && quote.lines.find(one => outcome(one.match, one.selection) === outcomeOf(pick));
}
