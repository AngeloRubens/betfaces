#!/usr/bin/env python3
"""End-to-end checks against two running nodes. Standard library only."""
import base64, gzip, pathlib, html, json, os, re, socket, sys, time, urllib.error, urllib.parse, urllib.request, uuid

A, B = ("localhost", 8080), ("localhost", 9080)
PATH = "/"  # GlassFish Embedded deploys a single application at the root


def _bundle():
    path = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/it/betfaces/messages.properties"
    lines = path.read_text(encoding="utf-8").splitlines()
    return dict(line.split("=", 1) for line in lines if line and not line.startswith("#"))


BUNDLE = _bundle()
SALDO = BUNDLE["wallet.title"].split("{")[0].strip()


def t(key, *values):
    """The application's own wording, as it writes it."""
    text = BUNDLE[key]
    for index, value in enumerate(values):
        text = text.replace("{%d}" % index, str(value))
    return text


def base(node):
    return "http://%s:%d" % node


def fetch(node, cookie=None, data=None, origin=None, path=PATH):
    headers = {}
    if cookie:
        headers["Cookie"] = cookie
    if data is not None:
        headers.update({"Content-Type": "application/x-www-form-urlencoded", "Faces-Request": "partial/ajax",
                        "Origin": origin or base(node)})
        data = urllib.parse.urlencode(data).encode()
    with urllib.request.urlopen(urllib.request.Request(base(node) + path, data, headers), timeout=30) as response:
        cookies = response.headers.get_all("Set-Cookie") or []
        assert not any("JSESSIONID" in c for c in cookies), "a session cookie was set: %s" % cookies
        return response.read().decode(), cookies


def stable_offers(page, sport="football"):
    """(match, selection, odds) for prices unlikely to move: the shortest ones, well before full time."""
    offers = []
    for row in re.findall(r'<tr[^>]* data-id=.*?</tr>', page, re.S):
        minute = re.search(r'class="minute">\s*(\d+)', row)
        if 'data-sport="%s"' % sport in row and (sport != "football" or minute and int(minute.group(1)) < 70):
            match = re.search(r' data-id="([^"]+)"', row).group(1)
            prices = [(int(o), s) for s, o in re.findall(r'data-selection="(\w+)"[^>]* data-odds="(\d+)"', row)]
            if prices:
                odds, selection = min(prices)
                offers.append((match, selection, str(odds)))
    return sorted(offers, key=lambda offer: int(offer[2]))


def slip(page, offer=None):
    """Fields of the bet slip form, filled with the given offer or offers, or else the first odds."""
    form = re.search(r'<form id="slip".*?</form>', page, re.S).group(0)
    fields = {}
    for tag in re.findall(r"<input[^>]*>", form):
        name = re.search(r'name="([^"]*)"', tag)
        value = re.search(r'value="([^"]*)"', tag)
        if name:
            fields[name.group(1)] = html.unescape(value.group(1)) if value else ""
    state = fields["jakarta.faces.ViewState"]
    assert state == "stateless", "the view is not transient: %s" % state
    button = re.search(r'<tr[^>]* data-id="([^"]+)"(?:(?!</tr>).)*?data-selection="(\w+)"[^>]* data-odds="(\d+)"',
                       page, re.S)
    assert button, "no odds on the board"
    play = re.search(r'<button id="([^"]+)" name="[^"]+"([^>]*)>(?:(?!</button>).)*' + t("slip.play"), form, re.S)
    submit = play.group(1)
    # Ask for exactly what the browser would: the ids in the button's own PrimeFaces.ab call.
    render = re.search(r'\bu:"([^"]+)"', html.unescape(play.group(2))).group(1)
    render = " ".join(re.split(r"[ ,]+", render))  # as PrimeFaces' own script does before sending
    stake = "slip:stake_input"
    assert stake in fields, sorted(fields)
    offers = offer if isinstance(offer, list) else [offer or button.groups()]
    fields.update({
        "slip:key": str(uuid.uuid4()), "slip:legs": ",".join(":".join(o) for o in offers),
        stake: "10", stake.replace("_input", "_hinput"): "10",
        "jakarta.faces.partial.ajax": "true", "jakarta.faces.source": submit,
        "jakarta.faces.partial.execute": "@all", "jakarta.faces.partial.render": render,
        submit: submit,
    })
    return fields


class Channel:
    """The odds socket, as a client with no cookie would use it."""

    def __init__(self, node):
        self.socket = socket.create_connection(node, timeout=15)
        key = base64.b64encode(os.urandom(16)).decode()
        self.socket.sendall(("GET %sws/odds HTTP/1.1\r\nHost: %s:%d\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                             "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n" % (PATH, *node, key)).encode())
        self.stream = self.socket.makefile("rb")
        status = self.stream.readline()
        assert b"101" in status, status
        while self.stream.readline() not in (b"\r\n", b""):
            pass

    def send(self, payload, opcode=1, last=True):
        data = payload.encode() if isinstance(payload, str) else payload
        length = bytes([0x80 | len(data)]) if len(data) < 126 else bytes([0x80 | 126]) + len(data).to_bytes(2, "big")
        mask = os.urandom(4)
        self.socket.sendall(bytes([(0x80 if last else 0) | opcode]) + length + mask
                            + bytes(byte ^ mask[i % 4] for i, byte in enumerate(data)))

    def subscribe(self, slots):
        self.send(json.dumps({"slots": list(slots)}, separators=(",", ":")))

    def receive(self):
        """The next message, or None once the server has closed."""
        try:
            first = self.stream.read(2)
            if len(first) < 2 or first[0] & 0x0F != 1:
                return None
            length = first[1] & 0x7F
            if length == 126:
                length = int.from_bytes(self.stream.read(2), "big")
            elif length == 127:
                length = int.from_bytes(self.stream.read(8), "big")
            return json.loads(self.stream.read(length))
        except ConnectionError:
            return None

    def until(self, wanted, most=15):
        for _ in range(most):
            message = self.receive()
            assert message is not None, "closed"
            if wanted(message):
                return message
        raise AssertionError("the message did not come")

    def close(self):
        self.socket.close()


def slots_of(message):
    return {m["slot"] for m in message["matches"]}


def whole(message, slot):
    return any(m["slot"] == slot and "home" in m for m in message["matches"])


def channel_checks():
    """Only the matches asked for: whole at first, then what moves, and whole again now and then."""
    everything = range(sum(SPORTS.values()))
    for _ in range(3):  # a match may end between the two
        boards = []
        for node in (A, B):
            channel = Channel(node)
            channel.subscribe(everything)
            boards.append(channel.until(lambda m: m["matches"])["matches"])
            channel.close()
        ids = [sorted(m["id"] for m in board) for board in boards]
        if ids[0] == ids[1]:
            break
    assert ids[0] == ids[1] and len(ids[0]) == len(everything), "the nodes disagree: %s" % ids

    channel = Channel(A)
    channel.subscribe([0, 1, 12])
    first = channel.until(lambda m: m["matches"])
    assert slots_of(first) == {0, 1, 12} and all(whole(first, slot) for slot in (0, 1, 12)), first
    messages = [first] + [channel.receive() for _ in range(12)]
    assert [m["seq"] for m in messages] == list(range(first["seq"], first["seq"] + len(messages))), "a hole"
    assert all(slots_of(m) <= {0, 1, 12} for m in messages), "a match nobody asked for"
    assert any(m["full"] for m in messages[1:]), "no periodic snapshot"
    moved = [match for m in messages if not m["full"] for match in m["matches"] if "home" not in match]
    for _ in range(40):  # a quiet stretch: wait for something to move
        if moved:
            break
        message = channel.receive()
        if not message["full"]:
            moved = [match for match in message["matches"] if "home" not in match]
    assert moved and all("labels" not in match for match in moved), "names are sent again: %s" % moved[:2]
    # The slip goes the same way: any node prices it, by the rules that judge the bet.
    channel.subscribe(everything)  # three matches may all be closed at once; the whole board is not
    for attempt in range(1, 7):  # a market may be suspended, or a match may end, while asked about
        channel.send("resync")
        fresh = channel.until(lambda m: m["full"] and m["matches"])
        open_now = [match for match in fresh["matches"] if match["odds"]]
        if not open_now:
            time.sleep(2)
            continue
        entry = open_now[0]
        choice = next(iter(entry["odds"]))

        def slip(revision, agreed, higher):
            return json.dumps({"slip": {"rev": revision, "higher": higher, "stake": 10, "picks": [
                {"match": entry["id"], "selection": choice, "agreed": agreed}]}}, separators=(",", ":"))

        said = []
        for node_channel in (channel, Channel(B)):
            node_channel.send(slip(attempt, 1, True))
            said.append(node_channel.until(lambda m: "slip" in m and m["slip"]["rev"] == attempt)["slip"])
        if not any(s["blocked"] for s in said):
            break
    assert all(not s["blocked"] and s["lines"][0]["odds"] > 1 and s["win"] for s in said), said
    channel.send(slip(8, 999999, False))
    answer = channel.until(lambda m: "slip" in m and m["slip"]["rev"] == 8, 3)["slip"]
    assert answer["blocked"] and answer["acceptable"], answer
    channel.send('{"slip":{"rev":9,"higher":true,"stake":10,"picks":[]}}')
    channel.until(lambda m: "slip" in m and m["slip"]["rev"] == 9, 3)
    channel.subscribe([0, 1, 12])
    channel.subscribe([0, 20])
    added = channel.until(lambda m: whole(m, 20))
    later = [channel.receive() for _ in range(3)]
    assert all(slots_of(m) <= {0, 20} for m in later), "dropped matches still arrive: %s" % added
    channel.send("resync")
    again = channel.until(lambda m: m["full"], 3)
    assert slots_of(again) == {0, 20}, again
    channel.close()

    bad = [("hello", 1), ('{"slots":[999]}', 1), ('{"slots":[0,0]}', 1), ("x" * 600, 1), (b"\x00\x01", 2)]
    for payload, opcode in bad:
        channel = Channel(A)
        channel.send(payload, opcode)
        assert any(channel.receive() is None for _ in range(5)), "still open after %r" % payload[:20]
        channel.close()
    channel = Channel(A)
    try:
        channel.send("{", 1, last=False)
        for _ in range(6):  # a message without end, which nobody may put together
            channel.send("1" * 200, 0, last=False)
    except ConnectionError:
        pass
    assert any(channel.receive() is None for _ in range(5)), "an endless message is kept in memory"
    channel.close()
    channel = Channel(A)
    try:
        for i in range(60):
            channel.subscribe([i % 2])
    except ConnectionError:
        pass  # closed while still sending
    assert any(channel.receive() is None for _ in range(5)), "no limit on how often a client changes its mind"
    channel.close()


def wallet(node, cookie, page):
    """The wallet, asked for as the page does it: the POST that carries, or issues, the identity."""
    fields = {"jakarta.faces.ViewState": "stateless", "jakarta.faces.partial.ajax": "true",
              "jakarta.faces.source": "account:betfacesWallet", "jakarta.faces.partial.execute": "account:betfacesWallet",
              "jakarta.faces.partial.render": "account:wallet", "account:betfacesWallet": "account:betfacesWallet",
              "account_SUBMIT": "1", "account": "account"}
    return fetch(node, cookie, fields)


def visit(node):
    """A new player: the public page, then the call that gives them an identity."""
    page, cookies = fetch(node)
    assert not cookies, "the shared page sets a cookie: %s" % cookies
    reply, issued = wallet(node, None, page)
    return page, next(c for c in issued if c.startswith("bf_id=")).split(";")[0], reply


def api(node, path, cookie=None, body=None, origin=None, method=None, content=None):
    """A call of the JSON API: status, headers and the decoded answer."""
    headers = {"Cookie": cookie} if cookie else {}
    data = None
    if body is not None or method == "POST":
        headers["Content-Type"] = content or "application/json"
        data = (body if isinstance(body, str) else json.dumps({} if body is None else body)).encode()
        if origin != "":
            headers["Origin"] = origin or base(node)
    request = urllib.request.Request(base(node) + PATH + "api/" + path, data, headers)
    try:
        response = urllib.request.urlopen(request, timeout=30)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        assert not any("JSESSIONID" in c for c in response.headers.get_all("Set-Cookie") or []), "a session cookie"
        answer = response.read()
        if response.headers["Content-Encoding"] == "gzip":
            answer = gzip.decompress(answer)
        answer = answer.decode()
        is_json = "json" in (response.headers["Content-Type"] or "")
        return response.status, response.headers, json.loads(answer) if is_json else answer


def personal(headers):
    cache = ",".join(headers.get_all("Cache-Control") or [])
    assert "no-store" in cache and "s-maxage" not in cache and "public" not in cache, "a cache may keep it: " + cache


SPORTS = {"football": 12, "tennis": 8, "basketball": 8}


def sports(board):
    return {sport: sum(m["sport"] == sport for m in board) for sport in {m["sport"] for m in board}}


def across_sports():
    """One bet on a football, a tennis and a basketball match, through the API."""
    player = next(c for c in api(A, "wallet", method="POST")[1].get_all("Set-Cookie")).split(";")[0]
    seen = []
    for _ in range(12):
        page = fetch(A)[0]
        offers = [stable_offers(page, sport) for sport in SPORTS]
        if all(offers):
            picks = [{"matchId": o[0][0], "selection": o[0][1], "odds": int(o[0][2])} for o in offers]
            bet = {"key": str(uuid.uuid4()), "stake": 10, "takeHigher": True, "picks": picks}
            status, _, answer = api(B, "bets", player, bet)
            if status == 200:
                break
            assert status == 409, (status, answer)
            seen.append((answer["outcome"], picks))
        else:
            seen.append([len(o) for o in offers])
        time.sleep(1)
    else:
        sys.exit("no bet across the three sports was accepted: %s" % seen[-4:])
    legs = answer["wallet"]["bets"][0]["legs"]
    assert len(legs) == 3 and answer["wallet"]["balance"] == 990, answer


def api_checks():
    status, headers, board = api(A, "board")
    assert status == 200 and sports(board) == SPORTS and "s-maxage=5" in headers["Cache-Control"], (status, headers)
    assert not headers.get_all("Set-Cookie"), "the public board sets a cookie"
    status, headers, _ = api(A, "wallet")
    assert status == 401 and not headers.get_all("Set-Cookie"), status
    personal(headers)
    status, headers, mine = api(B, "wallet", method="POST")
    assert status == 200 and mine["balance"] == 1000, (status, mine)
    personal(headers)
    player = next(c for c in headers.get_all("Set-Cookie") if c.startswith("bf_id=")).split(";")[0]
    status, headers, mine = api(B, "wallet", player)
    assert status == 200 and mine == {"balance": 1000, "bets": []}, (status, mine)
    personal(headers)
    for origin in ("http://evil.example", ""):
        status, headers, answer = api(B, "wallet", player, method="POST", origin=origin)
        assert status == 403 and t("error.page") in answer, "cross-site: %r %s %s" % (origin, status, answer)
        personal(headers)
        assert api(B, "bets", player, {}, origin=origin)[0] == 403, "cross-site: %r" % origin
    for body in ("nonsense", "[]", {"picks": 1}, "x" * 5000, '{"key":' + "[" * 3000,
                 '{"key": "k", "picks": [], "stake": 1e99999999999}'):
        assert api(B, "bets", player, body)[0] == 400, body
    # Whatever goes wrong the answer is JSON, and the same on every runtime.
    for path, method, content, expected in (("nothing", "GET", None, 404), ("bets", "GET", None, 405),
                                            ("bets", "POST", "text/plain", 415)):
        status, headers, answer = api(B, path, player, method=method, content=content)
        assert status == expected and answer == {"message": t("api.badRequest")}, (path, status, answer)
        personal(headers)
    for _ in range(10):
        offer = stable_offers(fetch(B)[0])[0]
        key = str(uuid.uuid4())
        bet = {"key": key, "stake": 10, "picks": [{"matchId": offer[0], "selection": offer[1], "odds": int(offer[2])}]}
        status, headers, answer = api(B, "bets", player, dict(bet, stake=501))
        assert status == 400 and answer["outcome"] == "BAD_STAKE", (status, answer)
        status, headers, answer = api(B, "bets", player, bet)
        if status == 200:
            break
        assert status == 409, (status, answer)
    assert answer["outcome"] == "PLACED" and answer["message"] == t("outcome.PLACED"), answer
    personal(headers)
    status, _, again = api(B, "bets", player, bet)
    assert status == 200 and again["outcome"] == "DUPLICATE" and len(again["wallet"]["bets"]) == 1, again
    # One facade: the page shows the bet placed through the API.
    page, _ = fetch(B)
    assert 'data-key="%s"' % key in wallet(B, player, page)[0], "the page does not see the API's bet"


def promotions_checks():
    """Rewards through the API: once each, by POST of the same origin only, never cached."""
    status, headers, _ = api(A, "promotions")
    assert status == 401, status
    personal(headers)
    player = api(A, "wallet", method="POST")[1].get_all("Set-Cookie")[0].split(";")[0]
    welcome = {"kind": "WELCOME"}
    assert api(A, "promotions/claim", player, welcome, origin="http://evil.example")[0] == 403
    status, headers, answer = api(A, "promotions/claim", player, welcome)
    assert status == 200 and answer["wallet"]["balance"] == 1200 and answer["message"] == t("outcome.GRANTED_AMOUNT", 200), answer
    personal(headers)
    status, _, answer = api(A, "promotions/claim", player, welcome)
    assert status == 409 and answer["outcome"] == "ALREADY_CLAIMED" and answer["wallet"]["balance"] == 1200, answer
    status, _, answer = api(A, "promotions/claim", player, {"kind": "COUPON", "code": "nope"})
    assert status == 400 and answer["outcome"] == "UNKNOWN_COUPON", answer
    status, _, answer = api(A, "promotions/claim", player, {"kind": "PRIZE", "code": "FIRST_WIN"})
    assert status == 409 and answer["outcome"] == "NOT_ELIGIBLE", answer
    assert api(A, "promotions/claim", player, {"kind": "MONEY"})[0] == 400
    status, headers, offers = api(A, "promotions", player)
    assert status == 200 and [o["kind"] for o in offers if o["claimed"]] == ["WELCOME"], offers
    personal(headers)


def main():
    page, anonymous = fetch(A)
    assert not anonymous, "the shared page sets a cookie: %s" % anonymous
    assert SALDO not in page, "a wallet in the shared page"
    assert "<!--" not in page, "comments of the sources reach the browser"
    request = urllib.request.Request(base(A) + PATH, headers={"Cookie": "bf_id=whatever"})
    with urllib.request.urlopen(request, timeout=30) as response:
        assert "s-maxage=5" in response.headers["Cache-Control"], response.headers["Cache-Control"]
    reply, cookies = wallet(A, None, page)
    assert t("wallet.title", 1000) in reply, reply[:2000]
    missing = re.findall(r'[^"]*RES_NOT_FOUND[^"]*|[^"]*/jakarta\.faces\.resource/theme\.css[^"]*ln=primefaces-saga[^"]*', page)
    assert not missing, "the page asks for resources that do not exist: %s" % missing
    mine = [c for c in cookies if c.startswith("bf_id=")]
    assert mine, "no identity cookie in %r, page starts %r" % (cookies, page[:300])
    cookie = mine[0].split(";")[0]
    buttons = re.findall(r'<button[^>]*data-selection=[^>]*>', page)
    # However many markets are closed right now, a button is disabled exactly when it has no price.
    wrong = [b for b in buttons if ('data-odds=""' in b) != ("disabled" in b)]
    assert buttons and not wrong, "%d of %d buttons are wrong: %s" % (len(wrong), len(buttons), wrong[:2])
    assert "HttpOnly" in mine[0] and "SameSite=Lax" in mine[0], mine[0]

    _, again = wallet(B, cookie, page)
    assert not any(c.startswith("bf_id=") for c in again), \
        "node B did not recognise the identity issued by node A: sent %r, got %r" % (cookie, again)

    # A page rendered by node A is posted to node B. Odds move, so allow a few attempts.
    for _ in range(10):
        page, _ = fetch(A)
        reply, _ = fetch(B, cookie, slip(page))
        if t("outcome.PLACED") in reply:
            break
    else:
        sys.exit("no bet was accepted by node B:\n" + reply[:3000])
    assert t("wallet.title", 990) in reply, reply[:3000]

    with urllib.request.urlopen(urllib.request.Request(base(A) + PATH, headers={"Cookie": cookie}), timeout=30) as response:
        shared = response.read().decode()
    assert SALDO not in shared and "data-key=" not in shared, "a GET shows the wallet of the cookie it carries"
    request = urllib.request.Request(base(A) + PATH, b"account=account", {"Cookie": cookie, "Origin": base(A)})
    with urllib.request.urlopen(request, timeout=30) as response:
        assert "no-store" in ",".join(response.headers.get_all("Cache-Control") or []), "a page with a wallet can be stored"

    # The bet must not stay pending, and prices must usually survive the live delay.
    outcomes = []
    for attempt in range(8):
        page, player, _ = visit(A)
        offers = stable_offers(page)
        if t("outcome.PLACED") in fetch(B, player, slip(page, offers[attempt % len(offers)]))[0]:
            time.sleep(5)
            bets = wallet(B, player, page)[0].split(SALDO, 1)[1]
            outcomes.append("accettata" if ">%s<" % t("status.ACCEPTED") in bets else "altro")
    assert "accettata" in outcomes, "no bet was accepted after the delay: %s" % outcomes

    # Two matches in one bet, rendered by node A and placed on node B.
    for _ in range(10):
        page, player, _ = visit(A)
        reply, _ = fetch(B, player, slip(page, stable_offers(page)[:2]))
        if t("outcome.PLACED") in reply:
            break
    assert t("wallet.accumulator", "").rstrip(" ,") in reply and t("wallet.title", 990) in reply, "no accumulator was placed: " + reply[:3000]

    # A GET must never be treated as a postback.
    try:
        fetch(A, cookie, path=PATH + "?" + urllib.parse.urlencode({"jakarta.faces.ViewState": "stateless"}))
        sys.exit("a GET postback was accepted")
    except urllib.error.HTTPError as error:
        assert error.code == 405, error.code

    resource = html.unescape(re.search(r'href="(/jakarta\.faces\.resource/theme\.css[^"]*)"', page).group(1))
    script = html.unescape(re.search(r'src="(/jakarta\.faces\.resource/core\.js[^"]*)"', page).group(1))
    encodings = {}
    for path in (PATH, PATH + "index.xhtml", resource, script):
        request = urllib.request.Request(base(A) + path, headers={"Accept-Encoding": "gzip"})
        with urllib.request.urlopen(request, timeout=30) as response:
            encodings[path.split("?")[0]] = response.headers.get("Content-Encoding")
            vary = ",".join(response.headers.get_all("Vary") or []).lower()
            assert "accept-encoding" in vary, "%s has no Vary: Accept-Encoding: %r" % (path, vary)
            body = gzip.decompress(response.read())
            assert not body.startswith(b"\x1f\x8b"), "%s is compressed twice" % path
    assert set(encodings.values()) == {"gzip"}, "not everything is compressed: %s" % encodings

    for path, data in ((PATH, b"account=account&jakarta.faces.ViewState=broken"), (PATH + "nope", None)):
        request = urllib.request.Request(base(A) + path, data, {"Origin": base(A), "Accept-Encoding": "gzip",
                                                                "If-Modified-Since": "Fri, 01 Jan 2038 00:00:00 GMT"})
        try:
            urllib.request.urlopen(request, timeout=30)
            sys.exit("no error for " + path)
        except urllib.error.HTTPError as error:
            body = error.read()
            body = (gzip.decompress(body) if error.headers["Content-Encoding"] == "gzip" else body).decode()
            assert error.code == (500 if data else 404), error.code
            assert t("error.page") in body and "Exception" not in body, "the error page shows: " + body[:500]
            assert "text/html" in (error.headers["Content-Type"] or ""), "the error page has no type"

    try:
        fetch(B, cookie, slip(page), origin="http://evil.example")
        sys.exit("a cross-site POST was accepted")
    except urllib.error.HTTPError as error:
        assert error.code == 403, error.code

    crests = set(re.findall(r'data-src="([^"]+)"', page))
    assert len(crests) == 12, crests
    shown = set(re.findall(r'<img[^>]* src="([^"]+)"', page))
    assert shown and shown <= crests, "crests from elsewhere: %s" % (shown - crests)
    for source in crests:
        # From the CDN, and the very file of this build: a crest changed without a new tag fails here.
        assert source.startswith("https://cdn.jsdelivr.net/gh/"), source
        local = pathlib.Path(__file__).resolve().parent.parent / "src/main/webapp/resources/crests"
        with urllib.request.urlopen(source, timeout=30) as response:
            assert response.headers["Content-Type"].startswith("image/svg+xml"), response.headers["Content-Type"]
            assert response.read() == (local / source.rsplit("/", 1)[1]).read_bytes(), "stale crest: " + source
    channel_checks()

    for resource in re.findall(r'(?:src|href)="(/jakarta\.faces\.resource/[^"]+)"', page):
        assert re.search(r"[?&;]v=", resource), "cached for a year without a version: " + resource
        with urllib.request.urlopen(base(A) + html.unescape(resource), timeout=30) as response:
            assert "max-age=31536000" in (response.headers["Cache-Control"] or ""), "not cached: " + resource
    api_checks()
    across_sports()
    promotions_checks()
    print("end-to-end checks passed")


if __name__ == "__main__":
    main()
