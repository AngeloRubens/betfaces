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

    board.addEventListener("click", function (event) {
        var button = event.target.closest("button.price");
        if (!button || button.disabled) {
            return;
        }
        var row = button.closest("tr");
        field("key").value = newKey();
        field("matchId").value = row.dataset.id;
        field("selection").value = button.dataset.selection;
        field("odds").value = button.dataset.odds;
        var column = button.closest("td").cellIndex;
        field("slipText").textContent = row.querySelector(".teams").textContent + " \u2014 "
            + board.tHead.rows[0].cells[column].textContent + " a " + price(Number(button.dataset.odds));
    });

    window.quotavivaClear = function (key) {
        if (field("key").value !== key) {
            return; // another price was chosen while the bet was in flight
        }
        ["key", "matchId", "selection", "odds"].forEach(function (id) { field(id).value = ""; });
        field("slipText").textContent = "Scegli una quota.";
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
            if (next && next !== previous && field("matchId").value === match.id
                && field("selection").value === button.dataset.selection) {
                field("odds").value = next;
                var text = field("slipText");
                text.textContent = text.textContent.replace(/[0-9.]+$/, price(next));
            }
        });
    }

    var delay = 1000;

    function connect() {
        var scheme = location.protocol === "https:" ? "wss://" : "ws://";
        var socket = new WebSocket(scheme + location.host + board.dataset.socket);
        socket.onmessage = function (event) {
            delay = 1000;
            JSON.parse(event.data).forEach(apply);
        };
        socket.onclose = function () {
            // Any node will do, so just try again, more slowly each time.
            setTimeout(connect, delay + Math.random() * 500);
            delay = Math.min(delay * 2, 15000);
        };
    }

    connect();
}());
