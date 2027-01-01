/* A hidden tab shows nothing: it has no connection, and its polls do not start (see the page). */
import {resume, suspend} from "bf/socket";

export function start() {
    document.addEventListener("visibilitychange", () => {
        if (document.hidden) {
            suspend();
        } else {
            resume();
            betfacesWallet(); // once, for whatever happened meanwhile
        }
    });
}
