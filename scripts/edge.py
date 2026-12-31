#!/usr/bin/env python3
"""Puts a real shared cache in front of a node and checks that players share the page and nothing else."""
import pathlib
import sys
import time
import urllib.request

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import e2e  # noqa: E402

EDGE = ("localhost", 6081)


def get(cookie):
    request = urllib.request.Request(e2e.base(EDGE) + e2e.PATH, headers={"Cookie": cookie} if cookie else {})
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read().decode(), response.headers


def main():
    for _ in range(60):
        try:
            page, _ = get(None)
            break
        except OSError as error:
            failure = error
            time.sleep(1)
    else:
        sys.exit("the cache does not answer: %s" % failure)
    reply, cookies = e2e.wallet(EDGE, None, page)
    player = next(c for c in cookies if c.startswith("qv_id=")).split(";")[0]
    assert "1000 gettoni" in reply, reply[:2000]
    bet = e2e.slip(page, e2e.stable_offers(page)[0])
    assert "Giocata ricevuta" in e2e.fetch(EDGE, player, bet)[0]

    time.sleep(17)  # past s-maxage and Varnish grace, so that the player with a bet fills the next copy
    _, first = get(player)
    page, second = get(None)
    assert first["X-Cache"] == "MISS" and second["X-Cache"] == "HIT", (first["X-Cache"], second["X-Cache"])
    assert second["Set-Cookie"] is None, "the cache hands out a cookie"
    assert "Saldo:" not in page and "data-key=" not in page, "a player's data is in the shared page"

    reply, cookies = e2e.wallet(EDGE, None, page)
    assert "1000 gettoni" in reply and any(c.startswith("qv_id=") for c in cookies), "a newcomer got a used wallet"
    # Not the balance: the bet may have been refused after its delay, and the tokens given back.
    assert 'data-key="%s"' % bet["key"] in e2e.wallet(EDGE, player, page)[0], "the player lost their wallet behind the cache"
    themed, _ = get("primefaces.theme=lara")
    assert "ln=primefaces-lara" in themed, "the chosen preset is lost behind the cache"
    assert "ln=primefaces-lara" not in get(None)[0], "one visitor's preset is in the shared page"
    print("edge cache checks passed")


if __name__ == "__main__":
    main()
