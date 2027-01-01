/*
 * What the player chose, and nothing else: picks with the price agreed for each, stake and whether
 * higher prices are welcome. {key, stake, picks: [{matchId, selection, agreed}]}
 */
import {device, tab} from "bf/storage";

export const MAX_PICKS = 8;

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
export const outcome = pick => pick.matchId + ":" + pick.selection;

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
    return document.getElementById("slip:higher_input").checked;
}

function newKey() {
    // crypto.randomUUID exists only on secure origins; getRandomValues works everywhere.
    const b = crypto.getRandomValues(new Uint8Array(16));
    b[6] = (b[6] & 0x0f) | 0x40;
    b[8] = (b[8] & 0x3f) | 0x80;
    const h = Array.from(b, x => x.toString(16).padStart(2, "0")).join("");
    return h.slice(0, 8) + "-" + h.slice(8, 12) + "-" + h.slice(12, 16) + "-" + h.slice(16, 20) + "-" + h.slice(20);
}

/** A different set of outcomes is a different bet, so it gets a new key. */
export function choose(chosen) {
    full = false;
    slip = chosen.length ? {key: newKey(), picks: chosen, stake: stake()} : null;
    tab.write("slip", slip);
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
    tab.write("slip", slip);
    changed();
}

export function staked(wait) {
    if (slip && slip.stake !== stake()) {
        slip.stake = stake();
        tab.write("slip", slip);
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
        && old.picks.length <= MAX_PICKS && old.picks.every(pick => pick
            && /^(0|[1-9]\d{0,2})-(0|[1-9]\d{0,11})$/.test(pick.matchId)
            && /^(HOME|DRAW|AWAY|OVER|UNDER)$/.test(pick.selection)
            && Number.isInteger(pick.agreed) && pick.agreed >= 0 && pick.agreed <= 999999);
}

/** Brings back the slip of before the reload; the widgets must be built. */
export function restore() {
    const old = tab.read("slip");
    slip = valid(old) ? old : null;
    restored = true;
    if (device.read("higher") === "false") {
        PF("higher").uncheck();
    }
    if (slip && slip.stake) {
        PF("stakeInput").setValue(slip.stake);
    }
    changed();
}
