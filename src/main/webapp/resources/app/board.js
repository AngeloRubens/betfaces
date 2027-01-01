/*
 * The rows of the board, which Faces renders: puts what arrives on the cells that change, and says which rows
 * can be trusted. No price is offered on one whose current match has not arrived.
 */
import {field, price, text, write} from "bf/page";
import {fresh} from "bf/socket";
import {isAsked, observed, wanted} from "bf/subscription";

const board = field("board");
const ready = new Set();

export function cell(matchId, selection) {
    const row = board.querySelector('tr[data-id="' + CSS.escape(matchId) + '"]');
    return row ? row.querySelector('button.price[data-selection="' + CSS.escape(selection) + '"]') : null;
}

function crest(mark, team) {
    const name = team.slice(team.lastIndexOf(" ") + 1);
    if (mark.tagName !== "IMG") {
        write(mark, name.charAt(0)); // a player: the initial stands for a crest
        return;
    }
    const source = document.querySelector('#crests [data-city="' + CSS.escape(name) + '"]');
    if (source && mark.getAttribute("src") !== source.dataset.src) {
        mark.setAttribute("src", source.dataset.src);
    }
}

function names(row, match) {
    row.dataset.home = match.home;
    row.dataset.away = match.away;
    row.querySelector(".name.home").textContent = match.home;
    row.querySelector(".name.away").textContent = match.away;
    crest(row.querySelector(".crest.home"), match.home);
    crest(row.querySelector(".crest.away"), match.away);
    row.querySelectorAll(".line").forEach(line => {
        if (match.line !== undefined) {
            line.textContent = text("board-line", match.line);
        }
    });
}

/** Whether a price can be chosen: the one place that says so. */
function offer(button, row) {
    button.disabled = row.classList.contains("stale") || !button.dataset.odds;
}

function prices(row, match) {
    row.querySelectorAll("button.price").forEach(button => {
        if (match.labels) {
            button.dataset.label = match.labels[button.dataset.selection];
        }
        if (!match.odds) {
            return;
        }
        const next = match.odds[button.dataset.selection];
        const previous = Number(button.dataset.odds);
        button.textContent = price(next);
        button.classList.remove("up", "down");
        if (next && previous && next !== previous) {
            void button.offsetWidth; // restart the highlight animation
            button.classList.add(next > previous ? "up" : "down");
        }
        button.dataset.odds = next || "";
        offer(button, row);
    });
}

/** Puts a match on its row. A whole one carries the names; otherwise only what moved is there. */
function apply(match) {
    const row = board.querySelector('tr[data-slot="' + match.slot + '"]');
    // What moved in a match means nothing on the row of another: its whole is on the way.
    if (!row || match.home === undefined && row.dataset.id !== match.id) {
        return;
    }
    row.dataset.id = match.id;
    if (match.home !== undefined) {
        names(row, match);
    }
    if (match.finished !== undefined) {
        row.dataset.finished = String(match.finished);
    }
    if (match.clock !== undefined) {
        row.querySelector(".minute").textContent = match.clock;
    }
    if (match.score !== undefined) {
        row.querySelector(".points").textContent = match.score;
    }
    if (match.detail !== undefined) {
        row.querySelector(".detail").textContent = match.detail;
    }
    if (match.suspended !== undefined) {
        row.classList.toggle("suspended", match.suspended);
    }
    prices(row, match);
}

export function arrived(matches) {
    matches.forEach(match => {
        apply(match);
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
    board.dataset.live = String(observed() && fresh() && wanted().every(current));
    board.querySelectorAll("tr[data-slot]").forEach(row => {
        const stale = !current(Number(row.dataset.slot));
        const was = row.classList.contains("stale");
        row.classList.toggle("stale", stale);
        if (stale || was) {
            row.querySelectorAll("button.price").forEach(button => offer(button, row));
        }
    });
}
