/* The board is rendered by Faces; this only patches the cells that change and fills the slip. */
(function () {
    "use strict";
    var board = document.getElementById("board");

    function field(id) {
        return document.getElementById(id);
    }

    function price(hundredths) {
        return hundredths ? (hundredths / 100).toFixed(2) : "\u2013";
    }

    function newKey() {
        // crypto.randomUUID exists only on secure origins; getRandomValues works everywhere.
        var b = crypto.getRandomValues(new Uint8Array(16));
        b[6] = (b[6] & 0x0f) | 0x40;
        b[8] = (b[8] & 0x3f) | 0x80;
        var h = Array.from(b, function (x) { return x.toString(16).padStart(2, "0"); }).join("");
        return h.slice(0, 8) + "-" + h.slice(8, 12) + "-" + h.slice(12, 16) + "-" + h.slice(16, 20) + "-" + h.slice(20);
    }

    // The slip lives in the browser and survives a reload; the server checks it all again.
    var STORE = "quotaviva.slip";
    // {key, matchId, selection, agreed, odds, name, stake}: agreed is the player's price, odds the one to bet at.
    var slip = null;

    /** Runs a storage access; the browser may refuse them all, and the board must work without. */
    function stored(access) {
        try {
            return access();
        } catch (ignored) {
            return null;
        }
    }

    function save() {
        stored(function () {
            sessionStorage.setItem(STORE, JSON.stringify(slip));
        });
    }

    /** The slip of before the reload, or null for anything this page did not write. */
    function restored() {
        var old = stored(function () {
            return JSON.parse(sessionStorage.getItem(STORE));
        });
        return old && [old.key, old.matchId, old.selection, old.name].every(function (value) {
            return typeof value === "string";
        }) && [old.agreed, old.odds].every(Number.isInteger) ? old : null;
    }

    function cell() {
        var row = slip && board.querySelector('tr[data-id="' + CSS.escape(slip.matchId) + '"]');
        return row ? row.querySelector('button.price[data-selection="' + CSS.escape(slip.selection) + '"]') : null;
    }

    /** What stands between the slip and a bet, or null. A better price may be taken on the way. */
    function problem() {
        var button = cell();
        if (!button || button.closest("tr").querySelector(".minute").textContent === "Fine") {
            return {text: "Partita terminata."};
        }
        var live = Number(button.dataset.odds);
        if (!live) {
            return {text: "Mercato sospeso."};
        }
        if (live !== slip.odds && live >= slip.agreed && field("higher").checked) {
            slip.moved = live === slip.agreed ? null : "Quota salita: " + price(slip.agreed) + " \u2192 " + price(live);
            slip.odds = live;
            save();
        }
        return live === slip.odds ? null
            : {text: "Quota cambiata: " + price(slip.odds) + " \u2192 " + price(live), live: live};
    }

    function stake() {
        // The widget writes thousands with a separator.
        return parseInt(field("stake_input").value.replace(/[^\d-]/g, ""), 10) || 0;
    }

    function show(id, text) {
        var element = field(id);
        element.hidden = !text;
        return element;
    }

    function render() {
        board.querySelectorAll("button.picked").forEach(function (button) {
            button.classList.remove("picked");
        });
        var found = slip ? problem() : null;
        if (slip && cell()) {
            cell().classList.add("picked");
        }
        ["key", "matchId", "selection", "odds"].forEach(function (id) {
            field(id).value = slip ? slip[id] : "";
        });
        field("slipText").textContent = slip ? slip.name + " a " + price(slip.odds) : "Scegli una quota.";
        var note = found ? found.text : slip && slip.moved;
        show("notice", note);
        field("noticeText").textContent = note || "";
        show("acceptOdds", found && found.live);
        show("remove", slip);
        // The same whole-token division the server pays with.
        var win = slip && stake() > 0 ? Math.floor(stake() * slip.odds / 100) : 0;
        show("win", win).textContent = win ? "Vincita potenziale: " + win + " gettoni" : "";
        var play = field("play");
        play.classList.toggle("blocked", Boolean(found));
        play.setAttribute("aria-disabled", String(Boolean(found)));
    }

    function keepStake() {
        if (slip) {
            slip.stake = stake();
            save();
        }
    }

    function choose(next) {
        slip = next;
        save();
        render();
    }

    board.addEventListener("click", function (event) {
        var button = event.target.closest("button.price");
        if (!button || button.disabled) {
            return;
        }
        if (button.classList.contains("picked")) {
            choose(null);
            return;
        }
        var row = button.closest("tr");
        choose({
            key: newKey(),
            matchId: row.dataset.id,
            selection: button.dataset.selection,
            stake: stake(),
            agreed: Number(button.dataset.odds),
            odds: Number(button.dataset.odds),
            name: row.querySelector(".teams").textContent + " \u2014 "
                + board.tHead.rows[0].cells[button.closest("td").cellIndex].textContent
        });
    });

    var form = field("slip");

    form.addEventListener("click", function (event) {
        var quick = event.target.closest("button[data-stake]");
        if (quick) {
            PF("stakeInput").setValue(quick.dataset.stake);
            keepStake();
            render();
        } else if (event.target.id === "remove") {
            choose(null);
        } else if (event.target.id === "acceptOdds") {
            var button = cell();
            if (button && Number(button.dataset.odds)) {
                slip.agreed = slip.odds = Number(button.dataset.odds);
                slip.moved = null;
                save();
            }
            render();
        }
    });

    ["input", "keyup", "change"].forEach(function (type) {
        form.addEventListener(type, function () {
            keepStake();
            render();
        });
    });

    window.quotavivaReady = function () {
        render();
        return !slip || !problem();
    };

    window.quotavivaClear = function (key) {
        if (slip && slip.key === key) { // another price may have been chosen while the bet was in flight
            choose(null);
        }
    };

    function apply(match) {
        var row = board.querySelector('tr[data-slot="' + match.slot + '"]');
        if (!row) {
            return;
        }
        row.dataset.id = match.id;
        row.querySelector(".minute").textContent = match.finished ? "Fine" : match.minute;
        row.querySelector(".teams").textContent = match.home + " - " + match.away;
        row.querySelector(".score").textContent = match.score;
        row.classList.toggle("suspended", match.suspended);
        row.querySelectorAll("button.price").forEach(function (button) {
            var next = match.odds[button.dataset.selection];
            var previous = Number(button.dataset.odds);
            button.disabled = !next;
            button.textContent = price(next);
            button.classList.remove("up", "down");
            if (next && previous && next !== previous) {
                void button.offsetWidth; // restart the highlight animation
                button.classList.add(next > previous ? "up" : "down");
            }
            button.dataset.odds = next || "";
        });
    }

    var delay = 1000;

    function connect() {
        var scheme = location.protocol === "https:" ? "wss://" : "ws://";
        var socket = new WebSocket(scheme + location.host + board.dataset.socket);
        socket.onmessage = function (event) {
            delay = 1000;
            JSON.parse(event.data).forEach(apply);
            render();
        };
        socket.onclose = function () {
            // Any node will do, so just try again, more slowly each time.
            setTimeout(connect, delay + Math.random() * 500);
            delay = Math.min(delay * 2, 15000);
        };
    }

    // Ticked unless the player unticked it: without it almost every slip stops to ask.
    field("higher").checked = stored(function () {
        return localStorage.getItem("quotaviva.higher");
    }) !== "false";
    field("higher").addEventListener("change", function () {
        var checked = String(this.checked);
        stored(function () {
            localStorage.setItem("quotaviva.higher", checked);
        });
        render();
    });
    window.addEventListener("load", function () {
        slip = slip || restored();
        var kept = slip && slip.stake;
        render();
        $(function () { // PrimeFaces builds its widgets in ready callbacks, which may run after load
            if (kept) {
                PF("stakeInput").setValue(kept);
                render();
            }
        });
    });
    connect();
}());
