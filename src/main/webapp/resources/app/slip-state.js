/*
 * What the player chose, and nothing else: picks with the price agreed for each, stake and whether
 * higher prices are welcome. {key, stake, picks: [{matchId, selection, agreed}]}
 */
import {field, limit} from "bf/page";
import {device, tab} from "bf/storage";

export const MAX_PICKS = Number(limit("max-picks"));
export const MAX_NUMBER = Number(limit("max-number"));
const MATCH_ID = new RegExp("^" + limit("match-id") + "$");
const SELECTION = new RegExp("^(?:" + limit("selections") + ")$");

let slip = null;
let revision = 0; // of these choices: a quote of an earlier one is never bet on
let full = false;
let restored = false;
let listener = () => {};

export const picks = () => slip ? slip.picks : [];
export const key = () => slip ? slip.key : "";
export const version = () => revision;
export const refusedAsFull = () => full;
export const isRestored = () => restored;
/** What an outcome of a match is known by, here and in the field the bet is sent in. */
export const outcome = (matchId, selection) => matchId + ":" + selection;
export const outcomeOf = pick => outcome(pick.matchId, pick.selection);

/** @param changed called with the milliseconds that may pass before telling the server */
export function listen(changed) {
    listener = changed;
}

function changed(wait) {
    revision++;
    listener(wait || 0);
}

export function stake() {
    // The widget knows its number, whatever separators it shows; before it is built there is none.
    const widget = PrimeFaces.widgets.stakeInput;
    return widget ? parseInt(widget.getValue(), 10) || 0 : 0;
}

export function higher() {
    return field("slip:higher_input").checked;
}

function newKey() {
    // crypto.randomUUID exists only on secure origins; getRandomValues works everywhere.
    const b = crypto.getRandomValues(new Uint8Array(16));
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    const h = Array.from(b, x => x.toString(16).padStart(2, "0")).join("");
    return h.slice(0, 8) + "-" + h.slice(8, 12) + "-" + h.slice(12, 16) + "-" + h.slice(16, 20) + "-" + h.slice(20);
}

function save() {
    tab.write("slip", slip);
}

/** A different set of outcomes is a different bet, so it gets a new key. */
export function choose(chosen) {
    full = false;
    slip = chosen.length ? {key: newKey(), picks: chosen, stake: stake()} : null;
    save();
    changed();
}

/** A click on a price: takes it, takes it back, or puts it in place of another outcome of the match. */
export function toggle(matchId, selection, price) {
    const all = picks();
    const index = all.findIndex(pick => pick.matchId === matchId);
    const others = all.filter(pick => pick.matchId !== matchId);
    if (index >= 0 && all[index].selection === selection) {
        choose(others);
    } else if (others.length >= MAX_PICKS) {
        full = true;
        listener(0);
    } else {
        others.splice(index < 0 ? others.length : index, 0, {matchId: matchId, selection: selection, agreed: price});
        choose(others);
    }
}

export function remove(index) {
    choose(picks().filter((pick, at) => at !== index));
}

/** The player takes the prices on offer. */
export function agree(priceOf) {
    picks().forEach(pick => {
        pick.agreed = priceOf(pick) || pick.agreed;
    });
    save();
    changed();
}

export function staked(wait) {
    if (slip && slip.stake !== stake()) {
        slip.stake = stake();
        save();
        changed(wait);
    }
}

export function preferHigher(wanted) {
    device.write("higher", String(wanted));
    changed();
}

/** Only what the server accepts: anything else would have it close the connection, again and again. */
function valid(old) {
    return old && typeof old.key === "string" && Array.isArray(old.picks) && old.picks.length > 0
        && old.picks.length <= MAX_PICKS && new Set(old.picks.map(pick => pick && pick.matchId)).size === old.picks.length
        && old.picks.every(pick => pick && typeof pick.matchId === "string" && typeof pick.selection === "string"
            && MATCH_ID.test(pick.matchId) && SELECTION.test(pick.selection)
            && Number.isInteger(pick.agreed) && pick.agreed >= 0 && pick.agreed <= MAX_NUMBER);
}

/** Brings back the slip of before the reload; the widgets must be built. */
export function restore() {
    const old = tab.read("slip");
    slip = valid(old) ? old : null;
    restored = true;
    if (device.read("higher") === "false") {
        PF("higher").uncheck();
    }
    if (slip) {
        PF("stakeInput").setValue(slip.stake || ""); // left empty, it must not come back as a stake never chosen
    }
    changed();
}
