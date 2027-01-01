/* Reading and writing the page: the words and limits the server puts on it, and careful writes. */

export function field(id) {
    return document.getElementById(id);
}

/** A text of the bundle, which the page carries as a data attribute, with {0}, {1}... replaced. */
export function text(key, ...values) {
    return values.reduce((words, value, index) => words.replace("{" + index + "}", value),
        field("texts").getAttribute("data-" + key));
}

/** A value the server and this script must agree on; see Protocol.java. */
export function limit(name) {
    return field("limits").getAttribute("data-" + name);
}

/** The least the page lets pass between two things it says on the socket: the server closes on a flood. */
export const SEND_GAP = Number(limit("send-gap-millis"));

export function price(hundredths) {
    return hundredths ? (hundredths / 100).toFixed(2) : text("board-closed");
}

/** Writes only what changed, so that a button is not replaced while it is being clicked. */
export function write(element, words) {
    if (element.textContent !== words) {
        element.textContent = words;
    }
}

/** Puts a text on an element, hidden while there is none. */
export function show(id, words) {
    const element = field(id);
    element.hidden = !words;
    write(element, words || "");
}
