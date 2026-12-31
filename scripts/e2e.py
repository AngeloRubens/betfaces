#!/usr/bin/env python3
"""End-to-end checks against two running nodes. Standard library only."""
import base64, gzip, pathlib, html, json, os, re, socket, sys, time, urllib.error, urllib.parse, urllib.request, uuid

A, B = ("localhost", 8080), ("localhost", 9080)
PATH = "/"  # GlassFish Embedded deploys a single application at the root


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


def stable_offers(page):
    """(match, selection, odds) for prices unlikely to move: the shortest ones, well before full time."""
    offers = []
    for row in re.findall(r'<tr[^>]* data-id=.*?</tr>', page, re.S):
        minute = re.search(r'class="minute">\s*(\d+)', row)
        if minute and int(minute.group(1)) < 70:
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
    play = re.search(r'<button id="([^"]+)" name="[^"]+"([^>]*)>(?:(?!</button>).)*Gioca', form, re.S)
    submit = play.group(1)
    # Ask for exactly what the browser would: the ids in the button's own PrimeFaces.ab call.
    render = re.search(r'\bu:"([^"]+)"', html.unescape(play.group(2))).group(1)
    render = " ".join(re.split(r"[ ,]+", render))  # as PrimeFaces' own script does before sending
    stake = next(n for n in fields if n.startswith("stake") and n.endswith("_input"))
    offers = offer if isinstance(offer, list) else [offer or button.groups()]
    fields.update({
        "key": str(uuid.uuid4()), "legs": ",".join(":".join(o) for o in offers),
        stake: "10", stake.replace("_input", "_hinput"): "10",
        "jakarta.faces.partial.ajax": "true", "jakarta.faces.source": submit,
        "jakarta.faces.partial.execute": "@all", "jakarta.faces.partial.render": render,
        submit: submit,
    })
    return fields


def websocket_board(node):
    """Opens the odds socket with no cookie and returns the first board pushed."""
    with socket.create_connection(node, timeout=15) as sock:
        key = base64.b64encode(os.urandom(16)).decode()
        sock.sendall(("GET %sws/odds HTTP/1.1\r\nHost: %s:%d\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                      "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n\r\n" % (PATH, *node, key)).encode())
        stream = sock.makefile("rb")
        status = stream.readline()
        assert b"101" in status, status
        while stream.readline() not in (b"\r\n", b""):
            pass
        first = stream.read(2)
        length = first[1] & 0x7F
        if length == 126:
            length = int.from_bytes(stream.read(2), "big")
        elif length == 127:
            length = int.from_bytes(stream.read(8), "big")
        return json.loads(stream.read(length))


def wallet(node, cookie, page):
    """The wallet, asked for as the page does it: the POST that carries, or issues, the identity."""
    fields = {"jakarta.faces.ViewState": "stateless", "jakarta.faces.partial.ajax": "true",
              "jakarta.faces.source": "account:poll", "jakarta.faces.partial.execute": "account:poll",
              "jakarta.faces.partial.render": "account:wallet", "account:poll": "account:poll",
              "account_SUBMIT": "1", "account": "account"}
    return fetch(node, cookie, fields)


def visit(node):
    """A new player: the public page, then the call that gives them an identity."""
    page, cookies = fetch(node)
    assert not cookies, "the shared page sets a cookie: %s" % cookies
    reply, issued = wallet(node, None, page)
    return page, next(c for c in issued if c.startswith("bf_id=")).split(";")[0], reply


def main():
    page, anonymous = fetch(A)
    assert not anonymous, "the shared page sets a cookie: %s" % anonymous
    assert "Saldo:" not in page, "a wallet in the shared page"
    request = urllib.request.Request(base(A) + PATH, headers={"Cookie": "bf_id=whatever"})
    with urllib.request.urlopen(request, timeout=30) as response:
        assert "s-maxage=5" in response.headers["Cache-Control"], response.headers["Cache-Control"]
    reply, cookies = wallet(A, None, page)
    assert "1000 gettoni" in reply, reply[:2000]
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
        if "Giocata ricevuta" in reply:
            break
    else:
        sys.exit("no bet was accepted by node B:\n" + reply[:3000])
    assert "990 gettoni" in reply, reply[:3000]

    with urllib.request.urlopen(urllib.request.Request(base(A) + PATH, headers={"Cookie": cookie}), timeout=30) as response:
        shared = response.read().decode()
    assert "Saldo:" not in shared and "data-key=" not in shared, "a GET shows the wallet of the cookie it carries"
    request = urllib.request.Request(base(A) + PATH, b"account=account", {"Cookie": cookie, "Origin": base(A)})
    with urllib.request.urlopen(request, timeout=30) as response:
        assert "no-store" in ",".join(response.headers.get_all("Cache-Control") or []), "a page with a wallet can be stored"

    # The bet must not stay pending, and prices must usually survive the live delay.
    outcomes = []
    for attempt in range(8):
        page, player, _ = visit(A)
        offers = stable_offers(page)
        if "Giocata ricevuta" in fetch(B, player, slip(page, offers[attempt % len(offers)]))[0]:
            time.sleep(5)
            bets = wallet(B, player, page)[0].split("Saldo:", 1)[1]
            outcomes.append("accettata" if ">accettata<" in bets else "altro")
    assert "accettata" in outcomes, "no bet was accepted after the delay: %s" % outcomes

    # Two matches in one bet, rendered by node A and placed on node B.
    for _ in range(10):
        page, player, _ = visit(A)
        reply, _ = fetch(B, player, slip(page, stable_offers(page)[:2]))
        if "Giocata ricevuta" in reply:
            break
    assert "multipla a" in reply and "990 gettoni" in reply, "no accumulator was placed: " + reply[:3000]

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
            assert "andato storto" in body and "Exception" not in body, "the error page shows: " + body[:500]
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
    for _ in range(3):  # a match may end between the two
        boards = [websocket_board(node) for node in (A, B)]
        if [m["id"] for m in boards[0]] == [m["id"] for m in boards[1]]:
            break
    for board in boards:
        assert len(board) == 20
    assert [m["home"] for m in boards[0]] == [m["home"] for m in boards[1]], "the nodes disagree"

    for resource in re.findall(r'(?:src|href)="(/jakarta\.faces\.resource/[^"]+)"', page):
        assert re.search(r"[?&;]v=", resource), "cached for a year without a version: " + resource
        with urllib.request.urlopen(base(A) + html.unescape(resource), timeout=30) as response:
            assert "max-age=31536000" in (response.headers["Cache-Control"] or ""), "not cached: " + resource
    print("end-to-end checks passed")


if __name__ == "__main__":
    main()
