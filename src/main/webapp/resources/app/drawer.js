/*
 * The slip, the bets and the bonuses are one p:sidebar: a column beside the board on a wide screen, a drawer
 * on a phone (the stylesheet decides which).
 */
const narrow = matchMedia("(max-width: 760px)");

export function start() {
    // For the navigation: no argument goes back to the board, a number opens that tab.
    window.betfacesSide = tab => {
        if (tab === undefined) {
            if (narrow.matches) {
                PF("drawer").hide();
            }
            return true;
        }
        PF("side").select(tab);
        PF("drawer").show();
        return false;
    };
    // Beside the board it is always shown, so that assistive technology is not told it is hidden.
    const fit = () => narrow.matches ? PF("drawer").hide() : PF("drawer").show();
    narrow.addEventListener("change", fit);
    window.addEventListener("DOMContentLoaded", () => $(fit)); // after PrimeFaces has built its widgets
}
