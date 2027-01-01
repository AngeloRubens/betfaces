/* Puts the parts together: who hears whom. */
import * as socket from "bf/socket";
import * as board from "bf/board";
import * as subscription from "bf/subscription";
import * as state from "bf/slip-state";
import * as sync from "bf/slip-sync";
import {render} from "bf/slip-view";
import * as input from "bf/slip-input";
import * as bets from "bf/bets";
import * as filter from "bf/filter";
import * as drawer from "bf/drawer";

function refresh() {
    board.mark();
    bets.settle();
    render();
}

function forget() {
    board.forget();
    sync.forget();
}

state.listen(wait => {
    sync.tellAfter(wait);
    render();
});
input.start();
bets.start();
filter.start();
drawer.start();
subscription.observe(refresh, board.keepOnly);
socket.start({
    opened: () => {
        subscription.reopen(board.keepOnly);
        sync.tell();
    },
    received: message => {
        board.arrived(message.matches);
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
    ticked: refresh,
    shown: () => betfacesWallet() // once, for whatever happened meanwhile
});
// Not "load": that one waits for every image, and the crests come from another host.
window.addEventListener("DOMContentLoaded", () => $(state.restore)); // after PrimeFaces has built its widgets
