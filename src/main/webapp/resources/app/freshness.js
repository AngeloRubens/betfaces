/* Which rows can be trusted: no price is offered on one whose current match has not arrived. */
import {fresh} from "bf/socket";
import {isAsked, observed, wanted} from "bf/subscription";

const ready = new Set();

export function arrived(matches) {
    matches.forEach(match => {
        if (match.home !== undefined && isAsked(match.slot)) {
            ready.add(match.slot);
        }
    });
}

export function forget() {
    ready.clear();
}

/** No longer received: what is on the row will age. */
export function keepOnly(slots) {
    ready.forEach(slot => {
        if (!slots.includes(slot)) {
            ready.delete(slot);
        }
    });
}

function current(slot) {
    return ready.has(slot) && fresh();
}

export function mark() {
    const board = document.getElementById("board");
    board.dataset.live = String(observed() && fresh() && wanted().every(current));
    board.querySelectorAll("tr[data-slot]").forEach(row => {
        const stale = !current(Number(row.dataset.slot));
        const was = row.classList.contains("stale");
        row.classList.toggle("stale", stale);
        if (stale || was) {
            row.querySelectorAll("button.price").forEach(button => {
                button.disabled = stale || !button.dataset.odds;
            });
        }
    });
}
