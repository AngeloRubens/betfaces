/* Small writes to the page. */

export function field(id) {
    return document.getElementById(id);
}

/** Writes only what changed, so that a button is not replaced while it is being clicked. */
export function write(element, text) {
    if (element.textContent !== text) {
        element.textContent = text;
    }
}

/** Puts a text on an element, hidden while there is none. */
export function show(id, text) {
    const element = field(id);
    element.hidden = !text;
    write(element, text || "");
}
