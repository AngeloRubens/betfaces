/*
 * The slip: only what the player chose is kept here. What it is worth, what stands in the way of a bet
 * and the words for both come from the server, over the same socket as the prices.
 */
(function () {
    "use strict";
    var live = window.betfacesLive;
    var price = live.price;
    var stored = live.stored;
    var board = document.getElementById("board");

    function field(id) {
        return document.getElementById(id);
    }

    /** A text of the bundle, which the page carries as a data attribute, with {0} replaced. */
    function text(key, value) {
        return field("texts").getAttribute("data-" + key).replace("{0}", value);
    }

    function newKey() {
        // crypto.randomUUID exists only on secure origins; getRandomValues works everywhere.
        var b = crypto.getRandomValues(new Uint8Array(16));
        b[6] = (b[6] & 0x0f) | 0x40;
        b[8] = (b[8] & 0x3f) | 0x80;
        var h = Array.from(b, function (x) { return x.toString(16).padStart(2, "0"); }).join("");
        return h.slice(0, 8) + "-" + h.slice(8, 12) + "-" + h.slice(12, 16) + "-" + h.slice(16, 20) + "-" + h.slice(20);
    }

    var STORE = "betfaces.slip";
    var SENT = "betfaces.sent";
    var MAX_PICKS = 8;
    // {key, stake, picks: [{matchId, selection, agreed}]}: agreed is the player's price for that outcome.
    // Several picks, on different matches, make an accumulator.
    var slip = null;
    var revision = 0; // of the slip: a quote of an earlier one is never bet on
    var quote = null; // what the server last said, on this connection
    var names = {}; // what to show for a pick until the server has said
    var full = false;
    var loaded = false;
    // What each key was sent with: kept like the slip, for the answer that never arrives.
    var sent = stored(function () {
        return JSON.parse(sessionStorage.getItem(SENT));
    }) || {};

    function outcome(pick) {
        return pick.matchId + ":" + pick.selection;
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
                // Only what the server accepts: anything else would have it close the connection, again and again.
                return pick && /^(0|[1-9]\d{0,2})-(0|[1-9]\d{0,11})$/.test(pick.matchId)
                    && /^(HOME|DRAW|AWAY|OVER|UNDER)$/.test(pick.selection)
                    && Number.isInteger(pick.agreed) && pick.agreed >= 0 && pick.agreed <= 999999;
            });
        return valid ? old : null;
    }

    function stake() {
        // The widget knows its number, whatever separators it shows; before it is built there is none.
        var widget = PrimeFaces.widgets.stakeInput;
        return widget ? parseInt(widget.getValue(), 10) || 0 : 0;
    }

    function cell(matchId, selection) {
        var row = board.querySelector('tr[data-id="' + CSS.escape(matchId) + '"]');
        return row ? row.querySelector('button.price[data-selection="' + CSS.escape(selection) + '"]') : null;
    }

    var sending = null;

    /** Says what is on the slip now, and how it is to be judged. */
    function send() {
        clearTimeout(sending);
        sending = null;
        live.send(JSON.stringify({slip: {
            rev: revision,
            higher: field("slip:higher_input").checked,
            stake: Math.min(Math.max(stake(), 0), 999999),
            picks: (slip ? slip.picks : []).map(function (pick) {
                return {match: pick.matchId, selection: pick.selection, agreed: pick.agreed};
            })
        }}));
    }

    /** The slip changed: nothing said before holds for it. Typing is sent when it pauses. */
    function changed(wait) {
        revision++;
        clearTimeout(sending);
        sending = setTimeout(send, wait || 0);
        render();
    }

    /** The server's word on the slip as it is now, or null. */
    function quoted() {
        return quote && quote.rev === revision && live.fresh() ? quote : null;
    }

    /** The quote's line for a pick; an earlier quote still names it. */
    function line(pick) {
        return quote && quote.lines.find(function (one) {
            return one.match === pick.matchId && one.selection === pick.selection;
        });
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
        var lines = (slip ? slip.picks : []).map(function (pick) {
            var said = line(pick);
            return said ? said.text : names[outcome(pick)] || "\u2026";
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

    /** Whether a bet may be sent: only on the server's word about exactly this slip. */
    function blocked() {
        if (!slip) {
            return false;
        }
        var said = quoted();
        // The first answer brings the identity: a bet sent before it would belong to another player.
        return !said || said.blocked || Boolean(document.querySelector("#account .loading"));
    }

    function render() {
        board.querySelectorAll("button.picked").forEach(function (button) {
            button.classList.remove("picked");
        });
        var picks = slip ? slip.picks : [];
        picks.forEach(function (pick) {
            var button = cell(pick.matchId, pick.selection);
            if (button) {
                button.classList.add("picked");
            }
        });
        var said = slip ? quoted() : null;
        field("slip:key").value = slip ? slip.key : "";
        field("slip:legs").value = said ? said.lines.map(function (one) {
            return one.match + ":" + one.selection + ":" + one.odds;
        }).join(",") : "";
        list();
        var notes = [];
        if (slip && !live.fresh()) {
            notes.push(text("slip-stale"));
        } else if (slip) {
            if (document.querySelector("#account .loading")) {
                notes.push(text("wallet-loading"));
            }
            if (quote && quote.notes) {
                notes.push(quote.notes);
            }
        }
        if (full) {
            notes.push(text("slip-full", MAX_PICKS));
        }
        show("notice", notes.join(" "));
        write(field("noticeText"), notes.join(" "));
        show("acceptOdds", said && said.acceptable);
        show("remove", slip);
        // The last figures stay while the next are on their way; without a connection there are none.
        var figures = slip && quote && live.fresh() ? quote : {total: "", win: ""};
        write(show("total", figures.total), figures.total);
        write(show("win", figures.win), figures.win);
        var play = field("slip:place");
        play.classList.toggle("blocked", blocked());
        play.setAttribute("aria-disabled", String(blocked()));
        field("slipCount").textContent = picks.length;
        field("slip").dataset.quoted = String(Boolean(quoted()));
    }

    /** A different set of outcomes is a different bet, so it gets a new key. */
    function choose(picks) {
        slip = picks.length ? {key: newKey(), picks: picks, stake: stake()} : null;
        save();
        changed();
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
        var pick = {matchId: row.dataset.id, selection: button.dataset.selection, agreed: Number(button.dataset.odds)};
        names[outcome(pick)] = row.dataset.names + " \u2014 " + button.dataset.label;
        others.splice(index < 0 ? others.length : index, 0, pick);
        choose(others);
    });

    var form = field("slip");

    form.addEventListener("click", function (event) {
        var quick = event.target.closest("[data-stake]");
        if (quick) {
            PF("stakeInput").setValue(quick.dataset.stake);
            staked(0);
        } else if (event.target.classList.contains("drop")) {
            full = false;
            choose(slip.picks.filter(function (pick, index) {
                return index !== Number(event.target.dataset.index);
            }));
        } else if (event.target.closest("#remove")) {
            full = false;
            choose([]);
        } else if (event.target.closest("#acceptOdds") && quoted()) {
            slip.picks.forEach(function (pick) {
                var said = line(pick);
                if (said && said.current) {
                    pick.agreed = said.current;
                }
            });
            save();
            changed();
        }
    });

    function staked(wait) {
        if (slip && slip.stake !== stake()) {
            slip.stake = stake();
            save();
            changed(wait);
        }
    }

    ["input", "keyup", "change"].forEach(function (type) {
        form.addEventListener(type, function () {
            staked(200);
        });
    });

    live.listen({
        opened: send,
        lost: function () {
            quote = null;
        },
        slip: function (said) {
            quote = said;
        },
        changed: function () {
            if (loaded) {
                settleSent();
            }
            render();
        }
    });

    window.betfacesReady = function () {
        render();
        if (slip) {
            sent[slip.key] = slip.picks.map(outcome);
            saveSent();
        }
        return !blocked();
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

    // Ticked unless the player unticked it: without it almost every slip stops to ask.
    $(document).on("change", "[id='slip:higher_input']", function () {
        var checked = String(this.checked);
        stored(function () {
            localStorage.setItem("betfaces.higher", checked);
        });
        changed();
    });
    // PrimeFaces builds its widgets in ready callbacks.
    window.addEventListener("DOMContentLoaded", function () {
        $(function () {
            slip = restored();
            loaded = true; // before this, settling would miss the slip still to be restored
            if (stored(function () {
                return localStorage.getItem("betfaces.higher");
            }) === "false") {
                PF("higher").uncheck();
            }
            if (slip && slip.stake) {
                PF("stakeInput").setValue(slip.stake);
            }
            changed();
        });
        // Every answer that carries the wallet, whoever asked, may settle a bet of the slip's.
        $(document).on("pfAjaxComplete", function () {
            settleSent();
            render();
        });
    });
}());
