/* What the player does to the slip. */
import {field, limit, text} from "bf/page";
import {agree, choose, preferHigher, remove, staked, toggle} from "bf/slip-state";
import {current, line} from "bf/slip-sync";
import {name} from "bf/slip-view";

function priceClicked(event) {
    const button = event.target.closest("button.price");
    if (!button || button.disabled) {
        return;
    }
    const row = button.closest("tr");
    const chosen = {matchId: row.dataset.id, selection: button.dataset.selection};
    name(chosen, text("slip-pick", row.dataset.home, row.dataset.away, button.dataset.label));
    toggle(chosen.matchId, chosen.selection, Number(button.dataset.odds));
}

function formClicked(event) {
    const quick = event.target.closest("[data-stake]");
    if (quick) {
        PF("stakeInput").setValue(quick.dataset.stake);
        staked();
    } else if (event.target.classList.contains("drop")) {
        remove(Number(event.target.dataset.index));
    } else if (event.target.closest("#remove")) {
        choose([]);
    } else if (event.target.closest("#acceptOdds") && current()) {
        agree(pick => (line(pick) || {}).current);
    }
}

export function start() {
    field("board").addEventListener("click", priceClicked);
    const form = field("slip");
    form.addEventListener("click", formClicked);
    ["input", "keyup", "change"].forEach(type => form.addEventListener(type, () => staked(Number(limit("send-gap-millis")))));
    $(document).on("change", "[id='slip:higher_input']", function () {
        preferHigher(this.checked);
    });
}
