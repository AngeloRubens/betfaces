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
    player = next(c for c in cookies if c.startswith("bf_id=")).split(";")[0]
    assert e2e.t("wallet.title", 1000) in reply, reply[:2000]
    for _ in range(5):  # a goal or a market closing during the delay refuses a bet, as it should
        bet = e2e.slip(page, e2e.stable_offers(e2e.fetch(EDGE, None)[0])[0])
        answer = e2e.fetch(EDGE, player, bet)[0]
        if e2e.t("outcome.PLACED") in answer:
            break
        time.sleep(6)  # for the next copy of the page
    assert e2e.t("outcome.PLACED") in answer, answer[:2000]

    time.sleep(17)  # past s-maxage and Varnish grace, so that the player with a bet fills the next copy
    _, first = get(player)
    page, second = get(None)
    assert first["X-Cache"] == "MISS" and second["X-Cache"] == "HIT", (first["X-Cache"], second["X-Cache"])
    assert second["Set-Cookie"] is None, "the cache hands out a cookie"
    assert e2e.SALDO not in page and "data-key=" not in page, "a player's data is in the shared page"

    reply, cookies = e2e.wallet(EDGE, None, page)
    assert e2e.t("wallet.title", 1000) in reply and any(c.startswith("bf_id=") for c in cookies), "a newcomer got a used wallet"
    # Not the balance: the bet may have been refused after its delay, and the tokens given back.
    assert 'data-key="%s"' % bet["slip:key"] in e2e.wallet(EDGE, player, page)[0], "the player lost their wallet behind the cache"
    themed, _ = get("primefaces.theme=lara")
    assert "ln=primefaces-lara" in themed, "the chosen preset is lost behind the cache"
    assert "ln=primefaces-lara" not in get(None)[0], "one visitor's preset is in the shared page"
    # The API through the cache: each player gets their own wallet, none of it is kept.
    other = next(c for c in e2e.api(EDGE, "wallet", method="POST")[1].get_all("Set-Cookie") if c.startswith("bf_id="))
    for cookie, fresh in ((player, False), (other.split(";")[0], True), (player, False)):
        status, headers, wallet = e2e.api(EDGE, "wallet", cookie)
        assert status == 200 and headers["X-Cache"] == "MISS", (status, headers["X-Cache"])
        e2e.personal(headers)
        assert (wallet == {"balance": 1000, "bets": []}) == fresh, "somebody else's wallet: %s" % wallet
    assert e2e.api(EDGE, "wallet")[0] == 401, "a wallet for a visitor without identity"
    e2e.api(EDGE, "board")
    assert e2e.api(EDGE, "board", player)[1]["X-Cache"] == "HIT", "the public board is not shared"
    print("edge cache checks passed")


if __name__ == "__main__":
    main()
