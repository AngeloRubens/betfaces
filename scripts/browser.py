#!/usr/bin/env python3
"""Plays the page in a real Chrome: what an HTTP client cannot see, the page's own scripts."""
import re
import socket
import time

from selenium import webdriver
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import WebDriverWait

options = webdriver.ChromeOptions()
for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000"):
    options.add_argument(argument)
options.set_capability("goog:loggingPrefs", {"browser": "ALL"})
driver = webdriver.Chrome(options=options)


def text(selector):
    # In one step: the poll may replace the element between finding it and reading it.
    return driver.execute_script("return document.querySelector(arguments[0]).innerText", selector)


js = driver.execute_script
BETS = "return document.querySelectorAll('.bets li').length"
# Two open prices on different matches.
PICK = """
const rows = [...document.querySelectorAll('#board tbody tr')]
    .map(r => r.querySelector('button.price:not([disabled])')).filter(b => b);
return [rows[0], rows[rows.length - 1]];
"""


def balance():
    return int(re.search(r"Saldo: (\d+)", text("[id='account:wallet']")).group(1))


def clear():
    js("const r = document.getElementById('remove'); if (!r.hidden) r.click()")


def value(name):
    return js("return document.getElementById(arguments[0]).value", name)


def odds():
    """The price of the first pick, as the form would send it."""
    return int(value("legs").split(",")[0].split(":")[2])


def live():
    return js("return document.getElementById('board').dataset.live") == "true"


def loaded():
    """The page, its live prices and the player's own wallet, which arrives by a call of its own."""
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete" and live()
                                    and "Saldo:" in text("[id='account:wallet']"))


def reload():
    driver.refresh()
    loaded()


def rows_stacked():
    """Two teams on two lines, each beside its own crest, and no name broken over two lines."""
    wrong = js("""return [...document.querySelectorAll('#board tbody tr[data-id]')].filter(row => {
        const sides = [...row.querySelectorAll('.side')];
        if (sides.length !== 2) { return true; }
        const boxes = sides.map(side => {
            const img = side.querySelector('img').getBoundingClientRect(), name = side.querySelector('.name');
            const text = name.getBoundingClientRect();
            return {img, text, one: name.getClientRects().length === 1 && text.height < 2 * parseFloat(getComputedStyle(name).lineHeight || 24)};
        });
        return boxes.some(b => !b.one || b.img.right > b.text.left + 1 || b.img.bottom < b.text.top || b.img.top > b.text.bottom)
            || boxes[1].text.top < boxes[0].text.bottom - 1;
    }).map(row => row.dataset.names)""")
    assert not wrong, "teams not stacked beside their crests: %s" % wrong[:3]


def offline():
    """Prices that stop arriving must block the slip, and their return must free it."""
    clear()
    js("document.querySelector('#board tbody button.price:not([disabled])').click()")
    js("window.mute = true")
    WebDriverWait(driver, 10).until(lambda d: "non aggiornate" in text("#notice"))
    assert js("return document.getElementById('play').classList.contains('blocked')"), "offline and playable"
    assert js("return quotavivaReady()") is False, "offline and submittable"
    sockets = js("return window.sockets")
    WebDriverWait(driver, 15).until(lambda d: js("return window.sockets") > sockets)  # it was silent, not closed
    js("window.mute = false")
    WebDriverWait(driver, 5).until(lambda d: live())
    assert "non aggiornate" not in js("return document.getElementById('noticeText').textContent")
    js("window.lastSocket.onclose()")
    assert js("return quotavivaReady()") is False, "a closed connection still looks live"
    WebDriverWait(driver, 20).until(lambda d: live())


def accumulator():
    """Several matches in one bet."""
    clear()
    buttons = """const open = [...document.querySelectorAll('#board tbody tr')]
        .map(r => [...r.querySelectorAll('button.price:not([disabled])')]).filter(b => b.length > 1);"""
    js(buttons + "open[0][0].click(); open[1][0].click();")
    assert len(value("legs").split(",")) == 2 and "Multipla, 2 partite" in text("#total"), value("legs")
    first = value("legs").split(",")
    key = value("key")
    js(buttons + "open[0][1].click()")  # another outcome of the same match takes its place
    second = value("legs").split(",")
    assert len(second) == 2 and second[1] == first[1] and second[0] != first[0], (first, second)
    assert value("key") != key, "a different bet under the same key"
    js("document.querySelector('.drop').click()")
    assert value("legs") == first[1] and js("return document.getElementById('total').hidden"), value("legs")
    js(buttons + "open[0][0].click()")
    cents = [int(leg.split(":")[2]) for leg in value("legs").split(",")]
    js("document.querySelector('button[data-stake=\\'10\\']').click()")
    expected = "Vincita potenziale: %d gettoni" % min(cents[0] * cents[1] * 10 // 10000, 100000)
    assert text("#win") == expected, (text("#win"), expected)
    js("document.querySelectorAll('.price.picked').forEach(b => { b.dataset.odds = 10000; });")
    js("document.querySelector('button[data-stake=\\'50\\']').click()")
    assert text("#win") == "Vincita potenziale: 100000 gettoni (il massimo)", text("#win")
    for _ in range(10):  # the prices are those of the last load: a market may have moved or closed since
        reload()
        clear()
        js(buttons + "open[0][0].click(); open[1][0].click();")
        bets = js(BETS)
        js("document.getElementById('play').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
    else:
        raise AssertionError("no accumulator was placed: %r" % text("[id=messages]"))
    newest = js("return document.querySelector('.bets li')")
    assert len(newest.find_elements(By.CSS_SELECTOR, ".leg")) == 2 and "multipla a" in newest.text, newest.text
    WebDriverWait(driver, 5).until(lambda d: value("legs") == "")
    # Eight at most.
    js(buttons + "open.slice(0, 9).forEach(b => b[0].click())")
    assert len(value("legs").split(",")) == 8 and "Al massimo 8" in text("#notice"), value("legs")
    driver.save_screenshot("accumulator.png")
    clear()


def lost_answer():
    """The bet is placed but its answer never reaches the slip: the wallet must empty it."""
    for _ in range(10):
        reload()
        clear()
        js("window.quotavivaClear = function () {}")
        bets = js(BETS)
        js("document.querySelector('#board tbody button.price:not([disabled])').click()")
        js("document.getElementById('play').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
    else:
        raise AssertionError("no bet to lose the answer of: %r" % text("[id=messages]"))
    WebDriverWait(driver, 5).until(lambda d: value("legs") == "")


def bet_again():
    """A bet already answered must not touch what is chosen next, but one lost over a reload must leave."""
    for _ in range(10):
        reload()
        clear()
        # Chosen again at the very moment the answer empties the slip.
        js("""const clear = window.quotavivaClear, b = document.querySelector('#board tbody button.price:not([disabled])');
              window.quotavivaClear = function (key) { clear(key); window.answered = key; b.click(); };
              b.click();
              document.getElementById('play').click();
              window.before = [sessionStorage.getItem('quotaviva.slip'), sessionStorage.getItem('quotaviva.sent')];""")
        time.sleep(3.5)
        if js("return window.answered"):
            break
    else:
        raise AssertionError("no bet was placed: %r" % text("[id=messages]"))
    assert value("legs"), "the same outcome chosen again was taken off the slip"
    # As if the answer had been lost after another choice: the bet is in the wallet, its pick still in the slip.
    slip, sent = js("return window.before")
    # The second time on a page still loading, whose slip is not restored yet when the wallet is first read.
    for script in ("", """const add = window.addEventListener;
            window.addEventListener = function (type, listener, options) {
                add.call(window, type, type === 'DOMContentLoaded' ? e => setTimeout(() => listener(e), 2500) : listener, options);
            };"""):
        js("""const s = JSON.parse(arguments[0]);
              s.key = '00000000-0000-4000-8000-000000000000';
              s.picks.push(Object.assign({}, s.picks[0], {matchId: 'later'}));
              sessionStorage.setItem('quotaviva.slip', JSON.stringify(s));
              sessionStorage.setItem('quotaviva.sent', arguments[1] || '{}');""", slip, sent)
        added = driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": script})
        reload()
        WebDriverWait(driver, 8).until(lambda d: value("legs").startswith("later:") and "," not in value("legs"))
        driver.execute_cdp_cmd("Page.removeScriptToEvaluateOnNewDocument", added)
    clear()


def slip_features():
    """What the slip does on its own, with the live push stopped so that the test sets the prices."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument",
                           {"source": """
        window.WebSocket = function () {
            const socket = {close() {}};
            window.sockets = (window.sockets || 0) + 1;
            window.lastSocket = socket;
            setInterval(function () {
                if (!window.mute && socket.onmessage) { socket.onmessage({data: '[]'}); }
            }, 500);
            return socket;
        };"""})
    reload()
    clear()
    assert js("return document.getElementById('higher').checked"), "better prices are not taken by default"
    js("document.getElementById('higher').click()")  # first, what the slip does when it has to ask
    button = "document.querySelector('#board tbody button.price:not([disabled])')"
    js(button + ".click()")
    assert js("return " + button + ".classList.contains('picked')"), "the chosen price is not marked"
    agreed = odds()
    field = driver.find_element(By.ID, "stake_input")
    driver.execute_script("arguments[0].select()", field)
    field.send_keys("1000")
    assert js("return JSON.parse(sessionStorage.getItem('quotaviva.slip')).stake") == 1000, "1,000 was read as 1"
    js("document.querySelector('button[data-stake=\\'50\\']').click()")
    assert text("#win") == "Vincita potenziale: %d gettoni" % (50 * agreed // 100), text("#win")

    def move(odds):
        js(button + ".dataset.odds = arguments[0]", str(odds) if odds else "")
        js("document.getElementById('slip').dispatchEvent(new Event('change'))")

    def blocked():
        return js("return document.getElementById('play').classList.contains('blocked')")

    move(agreed - 1)
    assert "Quota cambiata" in text("#notice") and blocked(), "a lower price went unnoticed"
    driver.save_screenshot("slip.png")
    js("""window.sent = 0;
          const send = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.send = function (body) {
              if (String(body).includes("faces.source=play")) { window.sent++; }
              return send.apply(this, arguments);
          };""")
    js("document.getElementById('play').click()")
    time.sleep(1.5)
    assert js("return window.sent") == 0, "a blocked slip was sent"
    js("document.getElementById('acceptOdds').click()")
    assert odds() == agreed - 1 and not blocked(), "the new price was not accepted"
    move(agreed + 20)
    assert "Quota cambiata" in text("#notice") and blocked(), "a higher price went unnoticed"
    js("document.getElementById('higher').click()")
    assert odds() == agreed + 20 and not blocked(), "the better price was not taken"
    assert "Quota salita" in text("#notice"), text("#notice")
    move(agreed + 5)
    assert odds() == agreed + 5 and not blocked(), "a price above the agreed one was refused"
    move(agreed - 2)
    assert odds() == agreed + 5 and blocked(), "the box took a price below the agreed one"
    js("document.getElementById('acceptOdds').click()")
    move(agreed - 1)
    assert odds() == agreed - 1 and not blocked(), "the accepted price is not the agreed one"
    move(None)
    assert "sospeso" in text("#notice") and blocked(), "a suspended market looks open"
    move(agreed + 20)
    before = (value("key"), text("#slipText"))
    reload()
    assert value("key") == before[0], "the slip was lost on reload"
    assert js("return document.getElementById('higher').checked"), "the preference was lost on reload"
    WebDriverWait(driver, 5).until(lambda d: value("stake_input") == "50")  # the stake comes back too
    js("document.getElementById('higher').click()")
    reload()
    assert not js("return document.getElementById('higher').checked"), "unticking was lost on reload"
    js("document.getElementById('higher').click()")
    # With the box ticked the server itself takes the higher price: here the page shows one that is too low.
    for _ in range(5):
        clear()
        bets = js(BETS)
        js("const b = " + button + "; b.dataset.odds = Math.floor(b.dataset.odds * 0.6); b.click()")
        js("document.getElementById('play').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
        reload()  # the market closed in the meantime
    else:
        raise AssertionError("the box did not reach the server: %r" % text("[id=messages]"))
    js("sessionStorage.setItem('quotaviva.slip', '{}')")
    reload()
    assert text("#slipText") == "Scegli una quota.", "a slip this page did not write was restored"
    js(button + ".click()")
    js("""const s = JSON.parse(sessionStorage.getItem('quotaviva.slip')); s.picks[0].matchId = 'gone';
          sessionStorage.setItem('quotaviva.slip', JSON.stringify(s))""")
    reload()
    assert "terminata" in text("#notice") and blocked(), "a finished match looks open"
    js("document.getElementById('remove').click()")
    assert value("key") == "" and text("#slipText") == "Scegli una quota.", "the slip was not emptied"
    assert not js("return document.getElementById('remove').offsetParent"), "a hidden button still shows"
    js(button + ".click()")
    js(button + ".click()")
    assert value("key") == "", "a second click did not take the price off"
    js("""lastSocket.onmessage({data: JSON.stringify([{slot: 0, id: '0-x', home: 'Real Marinella', away: 'Dinamo Valchiara',
          minute: 1, score: '0 - 0', finished: false, suspended: false, odds: {HOME: 200}}])})""")
    crests = js("return [...document.querySelectorAll('tr[data-slot=\\'0\\'] img')].map(i => i.src)")
    assert "marinella" in crests[0] and "valchiara" in crests[1], "a new match kept the old crests: %s" % crests
    reload()
    offline()
    accumulator()
    lost_answer()
    bet_again()


def blocked_storage():
    """A browser may refuse all storage: the slip and the live board must work without it."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": """
        ['getItem', 'setItem', 'removeItem'].forEach(function (name) {
            Storage.prototype[name] = function () { throw new DOMException('blocked', 'SecurityError'); };
        });"""})
    driver.get("http://localhost:8080/")
    board = text("#board tbody")
    WebDriverWait(driver, 15).until(lambda d: text("#board tbody") != board)
    js("document.querySelector('#board tbody button.price:not([disabled])').click()")
    assert value("key") and text("#slipText") != "Scegli una quota.", "no slip without storage"


def first_visit():
    """Until the first answer has brought an identity, a bet would go to a player who is then lost."""
    driver.delete_all_cookies()
    # The first call is held back, longer than a click takes.
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": """
        const send = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.send = function () {
            const wait = window.asked ? 0 : 3000;
            window.asked = true;
            setTimeout(() => send.apply(this, arguments), wait);
        };"""})
    driver.get("http://localhost:8080/")
    WebDriverWait(driver, 10).until(lambda d: live())
    assert "Carico" in text("[id='account:wallet']"), "the wallet came before the check"
    js("document.querySelector('#board tbody button.price:not([disabled])').click()")
    assert js("return quotavivaReady()") is False, "a bet can be sent before the player has an identity"
    loaded()


def wallet_without_the_poll():
    """The wallet must arrive with the page, not with the first tick of the poll."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument",
                           {"source": "window.setInterval = function () { return 0; };"})
    driver.get("http://localhost:8080/")
    WebDriverWait(driver, 15).until(lambda d: "Saldo:" in text("[id='account:wallet']"))


def hanging_crests():
    """The host of the crests may accept connections and never answer: the slip must come back all the same."""
    with socket.create_server(("127.0.0.1", 0)) as silent:
        slow = webdriver.ChromeOptions()
        slow.page_load_strategy = "none"  # the load event never comes
        for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000",
                         "--host-resolver-rules=MAP cdn.jsdelivr.net 127.0.0.1:%d" % silent.getsockname()[1]):
            slow.add_argument(argument)
        other = webdriver.Chrome(options=slow)
        try:
            other.get("http://localhost:8080/")
            legs = "const legs = document.getElementById('legs'); return legs && !window.old ? legs.value : ''"
            WebDriverWait(other, 15).until(lambda d: d.execute_script(
                "const b = document.getElementById('board'); return b && b.dataset.live === 'true'"))
            other.execute_script("document.querySelector('#board tbody button.price:not([disabled])').click()")
            assert other.execute_script(legs), "nothing was chosen"
            other.execute_script("window.old = true")
            other.refresh()
            WebDriverWait(other, 10).until(lambda d: d.execute_script(legs), "the slip waits for the crests")
            assert other.execute_script("return document.readyState") != "complete", "the crests did not hang"
        finally:
            other.quit()


def play(stake):
    """Chooses a price, bets the stake and waits for the wallet to show it."""
    for _ in range(15):
        before = balance()
        clear()  # clicking the price already on the slip would take it off
        driver.find_element(By.CSS_SELECTOR, "button.price:not([disabled])").click()
        field = driver.find_element(By.CSS_SELECTOR, "input[id^='stake'][id$='_input']")
        driver.execute_script("arguments[0].select()", field)
        field.send_keys(str(stake) + "\t")
        driver.find_element(By.XPATH, "//button[contains(.,'Gioca')]").click()
        time.sleep(1.5)
        if "Giocata ricevuta" in text("[id=messages]") and balance() == before - stake:
            return
    raise AssertionError("no bet of %d was placed: %r" % (stake, text("[id=messages]")))


try:
    driver.get("http://localhost:8080/")
    board = text("#board tbody")
    loaded()
    broken = js("return [...document.images].filter(i => !i.naturalWidth).map(i => i.src)")
    assert js("return document.images.length") >= 40 and not broken, "crests missing: %s" % broken
    try:
        WebDriverWait(driver, 15).until(lambda d: text("#board tbody") != board)  # the push patches the board
    except Exception:
        print("console:", driver.get_log("browser"))
        print("scripts:", driver.execute_script("return [...document.scripts].map(s => s.src)"))
        print("socket:", driver.execute_script("return document.getElementById('board').dataset.socket"))
        raise
    rows_stacked()
    play(10)
    assert driver.find_element(By.ID, "key").get_attribute("value") == "", "the slip was not cleared"
    play(50)  # a second bet with another stake must be a new bet
    # On a slow line, a price chosen right after "Gioca" must not get into the bet being placed, nor be lost.
    driver.set_network_conditions(offline=False, latency=1500, throughput=500 * 1024)
    placed = 0
    for attempt in range(12):
        time.sleep(3)
        first, second = js(PICK)
        clear()
        js("arguments[0].click()", first)
        if not value("key"):
            continue  # the first price closed in the meantime
        wanted = text("#slipText").rsplit(" a ", 1)[0]
        count = js(BETS)
        js("[...document.querySelectorAll('button')].find(b => b.textContent.includes('Gioca')).click()")
        time.sleep(0.2)
        ours = value("key")
        js("arguments[0].click()", second)
        if value("key") == ours:
            time.sleep(6)
            continue  # the second price closed in the meantime: nothing newer was chosen
        chosen = js("return document.querySelector('.pick:last-child span').textContent").rsplit(" a ", 1)[0]
        time.sleep(6)
        if js(BETS) == count:
            continue  # the price moved: nothing was placed
        newest = js("return document.querySelector('.bets li').textContent")
        match, label = wanted.split(" \u2014 ")
        assert " ".join(newest.split()).startswith("%s \u2014 %s a " % (match, label)), \
            "chose %r, placed %r" % (wanted, newest)
        assert "multipla" not in newest, "the later price got into the bet: %r" % newest
        left = text("#slipText")
        assert left.rsplit(" a ", 1)[0] == chosen and len(value("legs").split(",")) == 1, \
            "the slip should hold only the newer choice %r, it holds %r" % (chosen, left)
        placed += 1
        if placed == 3:
            break
    assert placed >= 3, "only %d bets were placed on the slow line" % placed
    driver.delete_network_conditions()
    slip_features()

    errors = [entry for entry in driver.get_log("browser") if entry["level"] == "SEVERE"]
    assert not errors, errors
    driver.save_screenshot("board.png")
    driver.switch_to.new_window("tab")
    blocked_storage()
    driver.switch_to.new_window("tab")
    wallet_without_the_poll()
    driver.switch_to.new_window("tab")
    first_visit()
    hanging_crests()
    print("browser checks passed")
finally:
    driver.quit()
