/* What was sent to be bet: it leaves the slip when the wallet shows it, even if the answer never came. */
import {tab} from "bf/storage";
import {choose, isRestored, key, outcomeOf, picks} from "bf/slip-state";
import {blocked, render} from "bf/slip-view";

const sent = tab.read("sent") || {};

function save() {
    Object.keys(sent).slice(0, -10).forEach(old => delete sent[old]);
    tab.write("sent", sent);
}

function cleared(bet, was) {
    // What was bet leaves the slip; anything chosen while it was in flight stays.
    const placed = key() === bet ? picks().map(outcomeOf) : was;
    const left = picks().filter(pick => !placed.includes(outcomeOf(pick)));
    if (left.length < picks().length) {
        choose(left);
    }
}

function clear(bet) {
    const was = sent[bet] || [];
    delete sent[bet]; // the same outcome chosen again from now on is another bet
    save();
    cleared(bet, was);
}

/** A bet the wallet shows was placed. */
export function settle() {
    if (!isRestored()) {
        return; // settling now would miss the slip still to be restored
    }
    Object.keys(sent).forEach(bet => {
        if (document.querySelector('.bets li[data-key="' + CSS.escape(bet) + '"]')) {
            clear(bet);
        }
    });
}

export function start() {
    // Called by the button of the slip: before it sends, and when the server says the bet is in.
    window.betfacesReady = () => {
        render();
        if (picks().length) {
            sent[key()] = picks().map(outcomeOf);
            save();
        }
        return !blocked();
    };
    window.betfacesClear = clear;
    // Every answer that carries the wallet, whoever asked, may settle a bet of the slip's.
    $(document).on("pfAjaxComplete", () => {
        settle();
        render();
    });
}
