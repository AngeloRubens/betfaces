/* The board is rendered by Faces; this keeps it current over the one socket of the page. */
(function () {
    "use strict";
    var board = document.getElementById("board");
    // The server pushes every second: past this, the prices on the page cannot be trusted.
    var STALE_AFTER = 5000;
    // The server sends only the match slots asked for: those on screen.
    var socket = null;
    var subscribed = null; // what was last asked on this connection
    var ready = {}; // slots whose current match has arrived since they were asked for
    var visible = {};
    var observed = false;
    var lastPush = 0;
    var listeners = [];
    /** What the rest of the page may use of the connection. */
    var live = window.betfacesLive = {
        /** {opened(), lost(), slip(quote), changed()}: any of them may be missing. */
        listen: function (listener) {
            listeners.push(listener);
        },
        /** Whether the server still speaks: past this, nothing it said earlier can be trusted. */
        fresh: function () {
            return Date.now() - lastPush < STALE_AFTER;
        },
        send: function (message) {
            if (socket && socket.readyState === 1) {
                socket.send(message);
            }
        },
        price: function (hundredths) {
            return hundredths ? (hundredths / 100).toFixed(2) : "\u2013";
        },
        /** Runs a storage access; the browser may refuse them all, and the page must work without. */
        stored: function (access) {
            try {
                return access();
            } catch (ignored) {
                return null;
            }
        }
    };
    var price = live.price;
    var stored = live.stored;

    function tell(what, value) {
        listeners.forEach(function (listener) {
            if (listener[what]) {
                listener[what](value);
            }
        });
    }

    function field(id) {
        return document.getElementById(id);
    }

    /** Writes only what changed, so that a button is not replaced while it is being clicked. */
    function write(element, text) {
        if (element.textContent !== text) {
            element.textContent = text;
        }
    }

    /** Whether the price of a slot can be trusted: its match has arrived, and the server still speaks. */
    function current(slot) {
        return Boolean(ready[slot]) && live.fresh();
    }

    function render() {
        follow();
        board.dataset.live = String(observed && live.fresh() && wanted().every(current));
        // No price is offered for a row whose current match has not arrived.
        board.querySelectorAll("tr[data-slot]").forEach(function (row) {
            var stale = !current(row.dataset.slot);
            var was = row.classList.contains("stale");
            row.classList.toggle("stale", stale);
            if (stale || was) {
                row.querySelectorAll("button.price").forEach(function (button) {
                    button.disabled = stale || !button.dataset.odds;
                });
            }
        });
        tell("changed");
    }

    // Choosing a sport only hides the others: nothing is asked of the server.
    var SPORT = "betfaces.sport";

    function choice(sport) {
        board.querySelectorAll(".league").forEach(function (league) {
            league.hidden = sport !== "all" && league.dataset.sport !== sport;
        });
    }

    // The widget's own callback: it raises no DOM event.
    window.betfacesSport = function (sport) {
        choice(sport);
        stored(function () {
            sessionStorage.setItem(SPORT, sport);
        });
    };
    $(function () { // after PrimeFaces has built its widgets
        var kept = stored(function () {
            return sessionStorage.getItem(SPORT);
        });
        if (kept) {
            PF("sports").selectValue(kept);
            choice(PF("sports").getSelectedValue() || "all");
        }
    });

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

    /** The slots to receive: the rows in or near sight. */
    function wanted() {
        return Object.keys(visible).map(Number).sort(function (a, b) {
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
    // A connection can die without a close event: after this long without a message, open another.
    var SILENT_AFTER = 10000;
    var delay = 1000;
    var heard = 0;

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
                tell("opened");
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
                    tell("lost");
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
            if (message.slip) {
                tell("slip", message.slip);
            }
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
        tell("lost");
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

    // A hidden tab shows nothing: it has no connection, and its polls do not start (see the page).
    document.addEventListener("visibilitychange", function () {
        clearTimeout(retry);
        if (document.hidden) {
            var idle = socket;
            if (idle) {
                drop();
                idle.close();
            }
        } else {
            betfacesWallet(); // once, for whatever happened meanwhile
            delay = 1000;
            connect();
        }
    });

    // Not "load": that one waits for every image, and the crests come from another host.
    window.addEventListener("DOMContentLoaded", render);
    // Notices a silent connection too: nothing else would call render() then.
    setInterval(function () {
        if (socket && Date.now() - heard > SILENT_AFTER) {
            var dead = socket;
            reconnect();
            dead.close();
        }
        render();
    }, 1000);
    connect();
}());
