/* Puts the parts together: who hears whom. */
import * as socket from "bf/socket";
import {apply} from "bf/board";
import * as subscription from "bf/subscription";
import * as freshness from "bf/freshness";
import * as state from "bf/slip-state";
import * as sync from "bf/slip-sync";
import {render} from "bf/slip-view";
import * as input from "bf/slip-input";
import * as bets from "bf/bets";
import * as filter from "bf/filter";
import * as visibility from "bf/visibility";

function refresh() {
    freshness.mark();
    bets.settle();
    render();
}

function forget() {
    freshness.forget();
    sync.forget();
}

state.listen(wait => {
    sync.tellAfter(wait);
    render();
});
input.start();
bets.start();
filter.start();
visibility.start();
subscription.observe(refresh, freshness.keepOnly);
socket.start({
    opened: () => {
        subscription.reopen(freshness.keepOnly);
        sync.tell();
    },
    received: message => {
        message.matches.forEach(apply);
        freshness.arrived(message.matches);
        if (message.slip) {
            sync.receive(message.slip);
        }
        refresh();
    },
    gap: forget,
    lost: () => {
        forget();
        refresh();
    },
    ticked: refresh
});
// Not "load": that one waits for every image, and the crests come from another host.
window.addEventListener("DOMContentLoaded", () => $(state.restore)); // after PrimeFaces has built its widgets
