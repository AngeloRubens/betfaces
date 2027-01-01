/* The sport shown. Choosing one only hides the others: nothing is asked of the server. */
import {tab} from "bf/storage";

function choose(sport) {
    document.querySelectorAll("#board .league").forEach(league => {
        league.hidden = sport !== "all" && league.dataset.sport !== sport;
    });
}

export function start() {
    // Called by the PrimeFaces widget's own callback, which raises no DOM event.
    window.betfacesSport = sport => {
        choose(sport);
        tab.write("sport", sport);
    };
    $(() => { // after PrimeFaces has built its widgets
        const kept = tab.read("sport");
        if (kept) {
            PF("sports").selectValue(kept);
            choose(PF("sports").getSelectedValue() || "all");
        }
    });
}
