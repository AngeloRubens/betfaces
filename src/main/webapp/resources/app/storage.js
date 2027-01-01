/* What the browser keeps. It may refuse all storage, and the page must work without. */

function attempt(access) {
    try {
        return access();
    } catch (ignored) {
        return null;
    }
}

/** For as long as the tab, as JSON. */
export const tab = {
    read: name => attempt(() => JSON.parse(sessionStorage.getItem("betfaces." + name))),
    write: (name, value) => attempt(() => sessionStorage.setItem("betfaces." + name, JSON.stringify(value)))
};

/** For longer: the player's preferences. */
export const device = {
    read: name => attempt(() => localStorage.getItem("betfaces." + name)),
    write: (name, value) => attempt(() => localStorage.setItem("betfaces." + name, value))
};
