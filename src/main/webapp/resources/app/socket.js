/* The one connection of the page: opening it again, numbering, silence. */

// The server pushes every second: past this, what it said cannot be trusted.
const STALE_AFTER = 5000;
// A connection can die without a close event: after this long without a message, open another.
const SILENT_AFTER = 10000;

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
    const mine = new WebSocket(scheme + location.host + document.getElementById("board").dataset.socket);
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
export function suspend() {
    clearTimeout(retry);
    const idle = socket;
    if (idle) {
        drop();
        idle.close();
    }
}

export function resume() {
    clearTimeout(retry);
    delay = 1000;
    connect();
}

/** {opened(), received(message), gap(), lost(), ticked()}: ticked once a second, also in silence. */
export function start(callbacks) {
    listener = callbacks;
    setInterval(() => {
        if (socket && since(heard) > SILENT_AFTER) {
            const dead = socket;
            reconnect();
            dead.close();
        }
        listener.ticked();
    }, 1000);
    connect();
}
