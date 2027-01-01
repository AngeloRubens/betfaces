/* The board is rendered by Faces; this puts what arrives on the cells that change. */
import {price} from "bf/texts";
import {write} from "bf/dom";

const board = document.getElementById("board");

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
    row.dataset.names = match.home + " - " + match.away;
    row.querySelector(".name.home").textContent = match.home;
    row.querySelector(".name.away").textContent = match.away;
    crest(row.querySelector(".crest.home"), match.home);
    crest(row.querySelector(".crest.away"), match.away);
    row.querySelectorAll(".line").forEach(line => {
        if (match.line !== undefined) {
            line.textContent = match.line + ".5";
        }
    });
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
        button.disabled = !next;
        button.textContent = price(next);
        button.classList.remove("up", "down");
        if (next && previous && next !== previous) {
            void button.offsetWidth; // restart the highlight animation
            button.classList.add(next > previous ? "up" : "down");
        }
        button.dataset.odds = next || "";
    });
}

/** Puts a match on its row. A whole one carries the names; otherwise only what moved is there. */
export function apply(match) {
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
