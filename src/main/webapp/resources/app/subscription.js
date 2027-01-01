/* Which matches to receive: those of the rows on screen or near it. */
import {limit} from "bf/page";
import {send} from "bf/socket";

const MAX_SLOTS = Number(limit("max-slots")); // the server refuses a longer list
const visible = new Set();
let asked = null; // what was last asked on this connection
let seen = false;
let sending = null;

export function wanted() {
    return [...visible].slice(0, MAX_SLOTS).sort((a, b) => a - b);
}

/** Whether the browser has said yet which rows are on screen. */
export function observed() {
    return seen;
}

export function isAsked(slot) {
    return asked !== null && asked.includes(slot);
}

function ask(dropped) {
    sending = null;
    const next = wanted();
    if (asked !== null && next.join() === asked.join()) {
        return;
    }
    asked = next;
    dropped(next);
    send('{"slots":[' + next + "]}");
}

/** A new connection knows nothing yet. */
export function reopen(dropped) {
    asked = null;
    ask(dropped);
}

/** @param changed called when the rows on screen change; dropped(slots) just before a new set is asked */
export function observe(changed, dropped) {
    const rows = new IntersectionObserver(entries => {
        entries.forEach(entry => {
            const slot = Number(entry.target.dataset.slot);
            if (entry.isIntersecting) {
                visible.add(slot);
            } else {
                visible.delete(slot);
            }
        });
        seen = true;
        // A moment later: scrolling changes the set many times in a row.
        if (sending === null) {
            sending = setTimeout(ask, Number(limit("send-gap-millis")), dropped);
        }
        changed();
    }, {rootMargin: "200px"});
    document.querySelectorAll("#board tr[data-slot]").forEach(row => rows.observe(row));
}
