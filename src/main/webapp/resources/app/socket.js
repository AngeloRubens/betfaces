/* The one connection of the page: opening it again, numbering, silence, none while the tab is hidden. */
import {field, limit} from "bf/page";

const PUSH = Number(limit("push-millis"));
// After so many pushes missed, what the server said cannot be trusted.
const STALE_AFTER = 5 * PUSH;
// A connection can die without a close event: after this long without a message, open another.
const SILENT_AFTER = 10 * PUSH;

let socket = null;
let retry = null;
let delay = 1000;
let heard = 0;
let lastPush = 0;
let expected = 1; // the number of the next message on this connection
let listener = null;

/** Milliseconds passed; large, not negative, if the computer's clock was put back meanwhile. */
function since(then) {
    return Math.abs(Date.now() - then);
}

/** Whether the server still speaks. */
export function fresh() {
    return since(lastPush) < STALE_AFTER;
}

export function send(message) {
    if (socket && socket.readyState === 1) {
        socket.send(message);
    }
}

/** One connection while the tab is shown, none while it is hidden. */
function connect() {
    if (socket || document.hidden) {
        return;
    }
    const scheme = location.protocol === "https:" ? "wss://" : "ws://";
    const mine = new WebSocket(scheme + location.host + field("board").dataset.socket);
    socket = mine;
    expected = 1;
    heard = Date.now();
    mine.onopen = () => {
        if (socket === mine) {
            listener.opened();
        }
    };
    mine.onmessage = event => {
        if (socket !== mine) {
            return;
        }
        delay = 1000;
        lastPush = heard = Date.now();
        const message = JSON.parse(event.data);
        if (message.seq !== undefined) {
            if (message.seq > expected) {
                // Something was lost: nothing can be trusted until it has arrived again, whole.
                listener.gap();
                mine.send("resync");
            }
            expected = message.seq + 1;
        }
        listener.received(message);
    };
    mine.onclose = () => {
        if (socket === mine) {
            reconnect();
        }
    };
}

function drop() {
    socket = null;
    lastPush = 0;
    listener.lost();
}

function reconnect() {
    drop();
    // Any node will do, so just try again: more slowly each time, and not all clients together.
    retry = setTimeout(connect, delay * (0.5 + Math.random()));
    delay = Math.min(delay * 2, 15000);
}

/** Closes the connection and stays closed until resumed. */
function suspend() {
    clearTimeout(retry);
    const idle = socket;
    if (idle) {
        drop();
        idle.close();
    }
}

function resume() {
    clearTimeout(retry);
    delay = 1000;
    connect();
}

/**
 * {opened(), received(message), gap(), lost(), ticked(), shown()}: ticked once a push period, also in silence;
 * shown when the tab comes back.
 */
export function start(callbacks) {
    listener = callbacks;
    setInterval(() => {
        if (socket && since(heard) > SILENT_AFTER) {
            const dead = socket;
            reconnect();
            dead.close();
        }
        listener.ticked();
    }, PUSH);
    // A hidden tab shows nothing: it has no connection, and its polls do not start (see the page).
    document.addEventListener("visibilitychange", () => {
        if (document.hidden) {
            suspend();
        } else {
            resume();
            listener.shown();
        }
    });
    connect();
}
