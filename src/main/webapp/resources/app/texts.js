/* Words and numbers as the page writes them. */

/** A text of the bundle, which the page carries as a data attribute, with {0} replaced. */
export function text(key, value) {
    return document.getElementById("texts").getAttribute("data-" + key).replace("{0}", value);
}

export function price(hundredths) {
    return hundredths ? (hundredths / 100).toFixed(2) : "\u2013";
}
