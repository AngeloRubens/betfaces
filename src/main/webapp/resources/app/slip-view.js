/* Shows the slip: the choices, and the server's words and figures about them. */
import {field, show, text, write} from "bf/page";
import {fresh} from "bf/socket";
import {cell} from "bf/board";
import {MAX_PICKS, key, outcome, outcomeOf, picks, refusedAsFull} from "bf/slip-state";
import {current, last, line} from "bf/slip-sync";

const names = {}; // what to show for a pick until the server has said

export function name(pick, words) {
    names[outcomeOf(pick)] = words;
}

const walletLoading = () => Boolean(document.querySelector("#account .loading"));

/** Whether a bet may not be sent: only on the server's word about exactly this slip. */
export function blocked() {
    if (!picks().length) {
        return false;
    }
    const said = current();
    // The first answer brings the identity: a bet sent before it would belong to another player.
    return !said || said.blocked || walletLoading();
}

function list() {
    const lines = picks().map(pick => {
        const said = line(pick);
        return said ? said.text : names[outcomeOf(pick)] || "\u2026";
    });
    const box = field("slipText");
    const signature = JSON.stringify(lines);
    if (box.dataset.signature === signature) {
        return;
    }
    box.dataset.signature = signature;
    box.textContent = lines.length ? "" : text("slip-empty");
    lines.forEach((words, index) => {
        const row = document.createElement("div");
        row.className = "pick";
        const label = document.createElement("span");
        label.textContent = words;
        const remove = document.createElement("button");
        remove.type = "button";
        remove.className = "drop";
        remove.dataset.index = index;
        remove.setAttribute("aria-label", text("slip-remove", words));
        row.append(label, remove);
        box.append(row);
    });
}

function notes() {
    const said = [];
    if (picks().length && !fresh()) {
        said.push(text("slip-stale"));
    } else if (picks().length) {
        if (walletLoading()) {
            said.push(text("wallet-loading"));
        }
        const quote = last();
        if (quote && quote.notes) {
            said.push(quote.notes);
        }
    }
    if (refusedAsFull()) {
        said.push(text("slip-full", MAX_PICKS));
    }
    return said.join(" ");
}

function marks() {
    document.querySelectorAll("#board button.picked").forEach(button => button.classList.remove("picked"));
    picks().forEach(pick => {
        const button = cell(pick.matchId, pick.selection);
        if (button) {
            button.classList.add("picked");
        }
    });
}

export function render() {
    marks();
    list();
    const now = picks().length ? current() : null;
    field("slip:key").value = key();
    field("slip:legs").value = now ? now.lines.map(one => outcome(one.match, one.selection) + ":" + one.odds).join(",") : "";
    const words = notes();
    field("notice").hidden = !words;
    write(field("noticeText"), words);
    field("acceptOdds").hidden = !(now && now.acceptable);
    field("remove").hidden = !picks().length;
    // The last figures stay while the next are on their way; without a connection there are none.
    const figures = picks().length && last() || {total: "", win: ""};
    show("total", figures.total);
    show("win", figures.win);
    const play = field("slip:place");
    const held = blocked();
    play.classList.toggle("blocked", held);
    play.setAttribute("aria-disabled", String(held));
    write(document.querySelector("#nav .nav-slip .p-badge"), String(picks().length));
    field("slip").dataset.quoted = String(Boolean(current()));
}
