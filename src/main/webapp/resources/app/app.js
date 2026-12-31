/* The board is rendered by Faces; this only patches the cells that change and fills the slip. */
(function () {
    "use strict";
    var board = document.getElementById("board");

    function field(id) {
        return document.getElementById(id);
    }

    /** A text of the bundle, which the page carries as a data attribute, with {0}, {1} replaced. */
    function text(key) {
        var values = Array.prototype.slice.call(arguments, 1);
        return field("texts").getAttribute("data-" + key).replace(/\{(\d)\}/g, function (all, index) {
            return values[index];
        });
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
    var STORE = "betfaces.slip";
    // {key, stake, picks: [{matchId, selection, agreed, odds, name, moved}]}: agreed is the player's price
    // for that outcome, odds the one to bet at. Several picks, on different matches, make an accumulator.
    var slip = null;
    var MAX_PICKS = 8;
    var MAX_PAYOUT = 100000;
    // The server pushes every second: past this, the prices on the page cannot be trusted.
    var STALE_AFTER = 5000;
    // The server sends only the match slots asked for: those on screen and those of the slip.
    var socket = null;
    var subscribed = null; // what was last asked on this connection
    var ready = {}; // slots whose current match has arrived since they were asked for
    var visible = {};
    var observed = false;
    var lastPush = 0;
    var SENT = "betfaces.sent";
    // What each key was sent with: kept like the slip, for the answer that never arrives.
    var sent = stored(function () {
        return JSON.parse(sessionStorage.getItem(SENT));
    }) || {};
    var loaded = false;
    var full = false;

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
        var valid = old && typeof old.key === "string" && Array.isArray(old.picks) && old.picks.length > 0
            && old.picks.length <= MAX_PICKS && old.picks.every(function (pick) {
                return pick && [pick.matchId, pick.selection, pick.name].every(function (value) {
                    return typeof value === "string";
                }) && [pick.agreed, pick.odds].every(Number.isInteger);
            });
        return valid ? old : null;
    }

    function cell(pick) {
        var row = board.querySelector('tr[data-id="' + CSS.escape(pick.matchId) + '"]');
        return row ? row.querySelector('button.price[data-selection="' + CSS.escape(pick.selection) + '"]') : null;
    }

    /** The slot of a match: its id starts with it. Null for an id that is on no row. */
    function slotOf(matchId) {
        var slot = String(matchId).split("-")[0];
        return /^\d+$/.test(slot) && board.querySelector('tr[data-slot="' + slot + '"]') ? slot : null;
    }

    /** Whether the price of a slot can be trusted: its match has arrived, and the server still speaks. */
    function live(slot) {
        return Boolean(ready[slot]) && Date.now() - lastPush < STALE_AFTER;
    }

    /** What is wrong with one pick, or null. A better price may be taken on the way. */
    function problem(pick) {
        var button = cell(pick);
        if (!button || button.closest("tr").dataset.finished === "true") {
            return {text: text("slip-finished")};
        }
        var live = Number(button.dataset.odds);
        if (!live) {
            return {text: text("slip-suspended")};
        }
        if (live !== pick.odds && live >= pick.agreed && field("slip:higher").checked) {
            pick.moved = live === pick.agreed ? null
                : text("slip-up", price(pick.agreed), price(live));
            pick.odds = live;
            save();
        }
        return live === pick.odds ? null
            : {text: text("slip-changed", price(pick.odds), price(live)), live: live};
    }

    /** Everything that stands between the slip and a bet, and what to tell the player. */
    function review() {
        var result = {blocked: false, acceptable: false, notes: []};
        if (!slip) {
            return result;
        }
        if (slip.picks.some(function (pick) {
            var slot = slotOf(pick.matchId);
            return slot !== null && !live(slot);
        })) {
            result.blocked = true;
            result.notes.push(text("slip-stale"));
            return result;
        }
        // The first answer brings the identity: a bet sent before it would belong to another player.
        if (document.querySelector("#account .loading")) {
            result.blocked = true;
            result.notes.push(text("wallet-loading"));
        }
        slip.picks.forEach(function (pick) {
            var found = problem(pick);
            var note = found ? found.text : pick.moved;
            if (found) {
                result.blocked = true;
                result.acceptable = result.acceptable || Boolean(found.live);
            }
            if (note) {
                result.notes.push(slip.picks.length > 1 ? pick.name + ": " + note : note);
            }
        });
        return result;
    }

    function stake() {
        // The widget writes thousands with a separator.
        return parseInt(field("slip:stake_input").value.replace(/[^\d-]/g, ""), 10) || 0;
    }

    /** Exact product of the odds, as the server computes it. */
    function product() {
        return slip.picks.reduce(function (total, pick) {
            return total * BigInt(pick.odds);
        }, BigInt(1));
    }

    function hundred(power) {
        return BigInt("1" + "00".repeat(power));
    }

    function show(id, text) {
        var element = field(id);
        element.hidden = !text;
        return element;
    }

    /** Writes only what changed, so that a button is not replaced while it is being clicked. */
    function write(element, text) {
        if (element.textContent !== text) {
            element.textContent = text;
        }
    }

    function list() {
        var picks = slip ? slip.picks : [];
        var lines = picks.map(function (pick) {
            return pick.name + " a " + price(pick.odds);
        });
        var box = field("slipText");
        var signature = JSON.stringify(lines);
        if (box.dataset.signature === signature) {
            return;
        }
        box.dataset.signature = signature;
        box.textContent = lines.length ? "" : text("slip-empty");
        lines.forEach(function (line, index) {
            var row = document.createElement("div");
            row.className = "pick";
            var label = document.createElement("span");
            label.textContent = line;
            var remove = document.createElement("button");
            remove.type = "button";
            remove.className = "drop";
            remove.dataset.index = index;
            remove.setAttribute("aria-label", text("slip-remove", line));
            row.append(label, remove);
            box.append(row);
        });
    }

    function render() {
        if (loaded) {
            follow();
        }
        board.querySelectorAll("button.picked").forEach(function (button) {
            button.classList.remove("picked");
        });
        var state = review(); // may take better prices: everything below shows the result
        var picks = slip ? slip.picks : [];
        picks.forEach(function (pick) {
            var button = cell(pick);
            if (button) {
                button.classList.add("picked");
            }
        });
        field("slip:key").value = slip ? slip.key : "";
        field("slip:legs").value = picks.map(function (pick) {
            return pick.matchId + ":" + pick.selection + ":" + pick.odds;
        }).join(",");
        list();
        var notes = state.notes.concat(full ? [text("slip-full", MAX_PICKS)] : []).join(" ");
        show("notice", notes);
        write(field("noticeText"), notes);
        show("acceptOdds", state.acceptable);
        show("remove", slip);
        var total = picks.length > 1
            ? text("slip-accumulator", picks.length, price(Number(product() / hundred(picks.length - 1))))
            : "";
        write(show("total", total), total);
        var win = 0;
        if (slip && stake() > 0) {
            win = Math.min(Number(product() * BigInt(stake()) / hundred(picks.length)), MAX_PAYOUT);
        }
        var winText = win ? text(win === MAX_PAYOUT ? "slip-win-max" : "slip-win", win) : "";
        write(show("win", winText), winText);
        var play = field("slip:place");
        play.classList.toggle("blocked", state.blocked);
        play.setAttribute("aria-disabled", String(state.blocked));
        board.dataset.live = String(observed && Date.now() - lastPush < STALE_AFTER && wanted().every(live));
        // No price is offered for a row whose current match has not arrived.
        board.querySelectorAll("tr[data-slot]").forEach(function (row) {
            var stale = !live(row.dataset.slot);
            var was = row.classList.contains("stale");
            row.classList.toggle("stale", stale);
            if (stale || was) {
                row.querySelectorAll("button.price").forEach(function (button) {
                    button.disabled = stale || !button.dataset.odds;
                });
            }
        });
        field("slipCount").textContent = picks.length;
        var balance = document.querySelector("#account .balance");
        if (balance) {
            write(field("chip"), balance.dataset.title);
            field("chip").hidden = false;
        }
    }

    function keepStake() {
        if (slip) {
            slip.stake = stake();
            save();
        }
    }

    /** A different set of outcomes is a different bet, so it gets a new key. */
    function choose(picks) {
        slip = picks.length ? {key: newKey(), picks: picks, stake: stake()} : null;
        save();
        render();
    }

    function outcome(pick) {
        return pick.matchId + ":" + pick.selection;
    }

    // Choosing a sport only hides the others: nothing is asked of the server.
    var sports = document.querySelector(".sports");
    var SPORT = "betfaces.sport";

    function choice(sport) {
        sports.querySelectorAll("button").forEach(function (button) {
            button.setAttribute("aria-pressed", String(button.dataset.sport === sport));
        });
        board.querySelectorAll(".league").forEach(function (league) {
            league.hidden = sport !== "all" && league.dataset.sport !== sport;
        });
    }

    sports.addEventListener("click", function (event) {
        var button = event.target.closest("button[data-sport]");
        if (button) {
            choice(button.dataset.sport);
            stored(function () {
                sessionStorage.setItem(SPORT, button.dataset.sport);
            });
        }
    });
    var kept = stored(function () {
        return sessionStorage.getItem(SPORT);
    });
    if (kept && sports.querySelector('button[data-sport="' + CSS.escape(kept) + '"]')) {
        choice(kept);
    }

    board.addEventListener("click", function (event) {
        var button = event.target.closest("button.price");
        if (!button || button.disabled) {
            return;
        }
        var row = button.closest("tr");
        var picks = slip ? slip.picks : [];
        var others = picks.filter(function (pick) {
            return pick.matchId !== row.dataset.id;
        });
        full = false;
        if (button.classList.contains("picked")) {
            choose(others);
            return;
        }
        if (others.length >= MAX_PICKS) {
            full = true;
            render();
            return;
        }
        // Another outcome of a match already chosen takes its place.
        var index = picks.findIndex(function (pick) {
            return pick.matchId === row.dataset.id;
        });
        others.splice(index < 0 ? others.length : index, 0, {
            matchId: row.dataset.id,
            selection: button.dataset.selection,
            agreed: Number(button.dataset.odds),
            odds: Number(button.dataset.odds),
            name: row.dataset.names + " \u2014 " + button.dataset.label
        });
        choose(others);
    });

    var form = field("slip");

    form.addEventListener("click", function (event) {
        var quick = event.target.closest("button[data-stake]");
        if (quick) {
            PF("stakeInput").setValue(quick.dataset.stake);
            keepStake();
            render();
        } else if (event.target.classList.contains("drop")) {
            full = false;
            choose(slip.picks.filter(function (pick, index) {
                return index !== Number(event.target.dataset.index);
            }));
        } else if (event.target.id === "remove") {
            full = false;
            choose([]);
        } else if (event.target.id === "acceptOdds") {
            slip.picks.forEach(function (pick) {
                var button = cell(pick);
                if (button && Number(button.dataset.odds)) {
                    pick.agreed = pick.odds = Number(button.dataset.odds);
                    pick.moved = null;
                }
            });
            save();
            render();
        }
    });

    ["input", "keyup", "change"].forEach(function (type) {
        form.addEventListener(type, function () {
            keepStake();
            render();
        });
    });

    window.betfacesReady = function () {
        render();
        if (slip) {
            sent[slip.key] = slip.picks.map(outcome);
            saveSent();
        }
        return !review().blocked;
    };

    function saveSent() {
        Object.keys(sent).slice(0, -10).forEach(function (key) {
            delete sent[key];
        });
        stored(function () {
            sessionStorage.setItem(SENT, JSON.stringify(sent));
        });
    }

    /** A bet the wallet shows was placed, whether or not its answer ever came. */
    function settleSent() {
        if (!loaded) {
            return;
        }
        Object.keys(sent).forEach(function (key) {
            if (document.querySelector('.bets li[data-key="' + CSS.escape(key) + '"]')) {
                var placed = sent[key];
                forget(key);
                cleared(key, placed);
            }
        });
    }

    function forget(key) {
        delete sent[key];
        saveSent();
    }

    window.betfacesClear = function (key) {
        var placed = sent[key] || [];
        forget(key); // the wallet shows it too: the same outcome chosen again from now on is another bet
        cleared(key, placed);
    };

    function cleared(key, was) {
        if (!slip) {
            return;
        }
        // What was bet leaves the slip; anything chosen while it was in flight stays.
        var placed = slip.key === key ? slip.picks.map(outcome) : was;
        var left = slip.picks.filter(function (pick) {
            return placed.indexOf(outcome(pick)) < 0;
        });
        if (left.length < slip.picks.length) {
            full = false;
            choose(left);
        }
    }

    function crest(mark, team) {
        var name = team.slice(team.lastIndexOf(" ") + 1);
        if (mark.tagName !== "IMG") {
            write(mark, name.charAt(0)); // a player: the initial stands for a crest
            return;
        }
        var source = document.querySelector('#crests [data-city="' + CSS.escape(name) + '"]');
        if (source && mark.getAttribute("src") !== source.dataset.src) {
            mark.setAttribute("src", source.dataset.src);
        }
    }

    /** Puts a match on its row. A whole one carries the names; otherwise only what moved is there. */
    function apply(match) {
        var row = board.querySelector('tr[data-slot="' + match.slot + '"]');
        // What moved in a match means nothing on the row of another: its whole is on the way.
        if (!row || match.home === undefined && row.dataset.id !== match.id) {
            return;
        }
        row.dataset.id = match.id;
        if (match.home !== undefined) {
            row.dataset.names = match.home + " - " + match.away;
            row.querySelector(".name.home").textContent = match.home;
            row.querySelector(".name.away").textContent = match.away;
            crest(row.querySelector(".crest.home"), match.home);
            crest(row.querySelector(".crest.away"), match.away);
            row.querySelectorAll(".line").forEach(function (line) {
                if (match.line !== undefined) {
                    line.textContent = match.line + ".5";
                }
            });
        }
        if (match.finished !== undefined) {
            row.dataset.finished = String(match.finished);
        }
        if (match.clock !== undefined) {
            row.querySelector(".minute").textContent = match.clock;
        }
        if (match.score !== undefined) {
            row.querySelector(".points").textContent = match.score;
        }
        if (match.detail !== undefined) {
            row.querySelector(".detail").textContent = match.detail;
        }
        if (match.suspended !== undefined) {
            row.classList.toggle("suspended", match.suspended);
        }
        row.querySelectorAll("button.price").forEach(function (button) {
            if (match.labels) {
                button.dataset.label = match.labels[button.dataset.selection];
            }
            if (!match.odds) {
                return;
            }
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

    /** The slots to receive: the rows in or near sight, and the slip's matches. */
    function wanted() {
        var slots = Object.assign({}, visible);
        (slip ? slip.picks : []).forEach(function (pick) {
            var slot = slotOf(pick.matchId);
            if (slot !== null) {
                slots[slot] = true;
            }
        });
        return Object.keys(slots).map(Number).sort(function (a, b) {
            return a - b;
        });
    }

    var sending = null;

    /** Asks for what is wanted now, a moment later: scrolling changes it many times in a row. */
    function follow() {
        if (sending === null) {
            sending = setTimeout(subscribe, 200);
        }
    }

    function subscribe() {
        sending = null;
        if (!socket || socket.readyState !== 1) {
            return;
        }
        var next = wanted();
        var list = next.join();
        if (list === subscribed) {
            return;
        }
        subscribed = list;
        Object.keys(ready).forEach(function (slot) {
            if (next.indexOf(Number(slot)) < 0) {
                delete ready[slot]; // no longer received: what is on the row will age
            }
        });
        socket.send('{"slots":[' + list + "]}");
    }

    var expected = 1; // the number of the next message on this connection

    /** One connection while the tab is shown, none while it is hidden. */
    function connect() {
        if (socket || document.hidden) {
            return;
        }
        var scheme = location.protocol === "https:" ? "wss://" : "ws://";
        var mine = new WebSocket(scheme + location.host + board.dataset.socket);
        socket = mine;
        subscribed = null;
        expected = 1;
        heard = Date.now();
        mine.onopen = function () {
            if (socket === mine) {
                subscribe();
            }
        };
        mine.onmessage = function (event) {
            if (socket !== mine) {
                return;
            }
            delay = 1000;
            lastPush = heard = Date.now();
            var message = JSON.parse(event.data);
            if (message.seq !== undefined) {
                if (message.seq > expected) {
                    // Something was lost: no row can be trusted until it has arrived again, whole.
                    ready = {};
                    mine.send("resync");
                }
                expected = message.seq + 1;
            }
            var asked = subscribed ? subscribed.split(",") : [];
            message.matches.forEach(function (match) {
                apply(match);
                if (match.home !== undefined && asked.indexOf(String(match.slot)) >= 0) {
                    ready[match.slot] = true;
                }
            });
            render();
        };
        mine.onclose = function () {
            if (socket === mine) {
                reconnect();
            }
        };
    }

    function drop() {
        socket = null;
        ready = {};
        lastPush = 0;
        render();
    }

    var retry = null;

    function reconnect() {
        drop();
        // Any node will do, so just try again: more slowly each time, and not all clients together.
        retry = setTimeout(connect, delay * (0.5 + Math.random()));
        delay = Math.min(delay * 2, 15000);
    }

    var rows = new IntersectionObserver(function (entries) {
        entries.forEach(function (entry) {
            if (entry.isIntersecting) {
                visible[entry.target.dataset.slot] = true;
            } else {
                delete visible[entry.target.dataset.slot];
            }
        });
        observed = true;
        render();
    }, {rootMargin: "200px"});
    board.querySelectorAll("tr[data-slot]").forEach(function (row) {
        rows.observe(row);
    });

    // The wallet is asked for only when something may have happened to a bet, and never while the tab is hidden.
    var BACKOFF = [4500, 2000, 4000, 8000, 16000, 30000]; // the first is just past the acceptance delay
    var asking = false;
    var again = false;
    var timer = null;
    var attempt = 0;
    var pending = "";
    var unanswered = false;

    function openBets() {
        return Array.from(document.querySelectorAll("#account .bets li[data-status]")).filter(function (bet) {
            return bet.dataset.status === "PENDING" || bet.dataset.status === "ACCEPTED";
        });
    }

    function refresh() {
        if (document.hidden) {
            return;
        }
        if (asking) {
            again = true;
            return;
        }
        asking = true;
        betfacesWallet();
    }

    /**
     * Sets the one timer there may be. A pending bet is asked about soon; an accepted one only when one
     * of its matches can first have ended, which the wallet says; none at all once no bet is open.
     */
    function schedule() {
        clearTimeout(timer);
        if (document.hidden) {
            return;
        }
        var bets = openBets();
        var waiting = bets.filter(function (bet) {
            return bet.dataset.status === "PENDING";
        }).map(function (bet) {
            return bet.dataset.key;
        }).join();
        if (waiting !== pending) {
            pending = waiting;
            attempt = 0;
        }
        var soon = waiting || unanswered || document.querySelector("#account .loading");
        var due = Math.min.apply(null, bets.map(function (bet) {
            return bet.dataset.due ? Number(bet.dataset.due) : Infinity;
        }));
        if (!soon && due === Infinity) {
            return;
        }
        var wait = BACKOFF[Math.min(attempt, BACKOFF.length - 1)];
        if (!soon && due >= 1000) {
            attempt = 0;
            // A little later and not all together: everybody who bet on a match waits for the same moment.
            wait = due + 500 + Math.random() * 2000;
        }
        timer = setTimeout(function () {
            attempt++;
            refresh();
        }, wait);
    }

    window.betfacesAsked = function () {
        asking = false;
        if (again) {
            again = false;
            refresh();
        } else {
            schedule();
        }
    };

    window.betfacesLost = function () {
        unanswered = true;
        attempt = 0;
        schedule();
    };

    // Every answer that carries the wallet, whoever asked, replaces it.
    new MutationObserver(function () {
        unanswered = false;
        settleSent();
        render();
        schedule();
    }).observe(field("account"), {childList: true, subtree: true});

    document.addEventListener("visibilitychange", function () {
        clearTimeout(retry);
        if (document.hidden) {
            clearTimeout(timer);
            var idle = socket; // a hidden tab shows nothing: nothing needs to be sent to it
            if (idle) {
                drop();
                idle.close();
            }
        } else {
            refresh();
            delay = 1000;
            connect();
        }
    });

    // Ticked unless the player unticked it: without it almost every slip stops to ask.
    field("slip:higher").checked = stored(function () {
        return localStorage.getItem("betfaces.higher");
    }) !== "false";
    field("slip:higher").addEventListener("change", function () {
        var checked = String(this.checked);
        stored(function () {
            localStorage.setItem("betfaces.higher", checked);
        });
        render();
    });
    // Not "load": that one waits for every image, and the crests come from another host.
    window.addEventListener("DOMContentLoaded", function () {
        slip = slip || restored();
        loaded = true; // before this, settling would miss the slip still to be restored
        var kept = slip && slip.stake;
        render();
        $(function () { // PrimeFaces builds its widgets in ready callbacks, which may run after load
            if (kept) {
                PF("stakeInput").setValue(kept);
                render();
            }
        });
    });
    // Notices a silent connection too: nothing else would call render() then.
    setInterval(function () {
        settleSent();
        if (socket && Date.now() - heard > SILENT_AFTER) {
            var dead = socket;
            reconnect();
            dead.close();
        }
        render();
    }, 1000);
    connect();
}());
