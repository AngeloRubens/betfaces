#!/usr/bin/env python3
"""Plays the page in a real Chrome: what an HTTP client cannot see, the page's own scripts."""
import json
import pathlib
import re
import socket
import sys
import time

from selenium import webdriver
from selenium.common.exceptions import TimeoutException
from selenium.webdriver.common.by import By
from selenium.webdriver.common.keys import Keys
from selenium.webdriver.support.ui import WebDriverWait

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from e2e import SALDO, t  # noqa: E402: the application's own wording

options = webdriver.ChromeOptions()
for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000"):
    options.add_argument(argument)
options.set_capability("goog:loggingPrefs", {"browser": "ALL"})
driver = webdriver.Chrome(options=options)


# Between the page and the real socket: what is asked and what arrives is recorded, and can be held back.
WIRE = """
    const Real = window.WebSocket;
    const wire = window.wire = {sent: [], got: [], hold: {}, drop: 0, made: [], opened: []};
    window.WebSocket = function (url) {
        wire.made.push(performance.now());
        let seen = {}; // per connection: one given up may still be delivering
        const socket = {
            onopen: null, onmessage: null, onclose: null, closed: false,
            get readyState() { return real ? real.readyState : 3; },
            send(data) {
                wire.sent.push(data);
                seen = {};
                real.send(data);
            },
            close() { socket.closed = true; if (real) { real.close(); } }
        };
        const real = wire.fail ? null : new Real(url);
        wire.last = socket;
        if (!real) {
            setTimeout(() => socket.onclose && socket.onclose(), 10);
            return socket;
        }
        real.onopen = () => socket.onopen && socket.onopen();
        real.onclose = () => socket.onclose && socket.onclose();
        real.onmessage = event => {
            if (wire.mute || wire.last !== socket) { return; }
            if (wire.drop > 0) { wire.drop--; return; }
            const message = JSON.parse(event.data);
            if (wire.noslip) { delete message.slip; }
            message.matches = message.matches.filter(m => !wire.hold[m.slot] && !(wire.freeze && seen[m.slot]));
            message.matches.forEach(m => { wire.got.push(m.slot); seen[m.slot] = m.home !== undefined; });
            if (socket.onmessage) { socket.onmessage({data: JSON.stringify(message)}); }
        };
        return socket;
    };"""


def text(selector):
    # In one step: an update may replace the element between finding it and reading it.
    return driver.execute_script("return document.querySelector(arguments[0]).innerText", selector)


js = driver.execute_script
BETS = "return document.querySelectorAll('.bets li').length"
# Two open prices on different matches.
PICK = """
const rows = [...document.querySelectorAll('#board tbody tr')]
    .map(r => r.querySelector('button.price:not([disabled])')).filter(b => b);
return [rows[0], rows[rows.length - 1]];
"""


def settle():
    """Until the server has said what the slip, as it is now, is worth."""
    WebDriverWait(driver, 5).until(lambda d: js("return document.getElementById('slip').dataset.quoted === 'true'"))


def sport(name):
    js("document.querySelector('.sports input[value=%s]').closest('.sports > div').click()" % name)


def balance():
    return int(re.search(re.escape(SALDO) + r" (\d+)", text("#chip")).group(1))


def clear():
    # The page asks first; the answer is a click too.
    js("""const r = document.getElementById('remove');
          if (!r.hidden) { r.click(); document.querySelector('.empty-yes').click(); }""")


def value(name):
    return js("return document.getElementById(arguments[0]).value", name)


def odds():
    """The price of the first pick, as the form would send it."""
    return int(value("slip:legs").split(",")[0].split(":")[2])


def live():
    return js("return document.getElementById('board').dataset.live") == "true"


def loaded():
    """The page, its live prices and the player's own wallet, which arrives by a call of its own."""
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete" and live()
                                    and SALDO in text("#chip"))


def reload():
    driver.refresh()
    loaded()


def rows_stacked():
    """Two teams on two lines, each beside its own crest, and no name broken over two lines."""
    wrong = js("""return [...document.querySelectorAll('#board tbody tr[data-id]')].filter(row => {
        const sides = [...row.querySelectorAll('.side')];
        if (sides.length !== 2) { return true; }
        const boxes = sides.map(side => {
            const img = side.querySelector('img, .avatar').getBoundingClientRect(), name = side.querySelector('.name');
            const text = name.getBoundingClientRect();
            return {img, text, one: name.getClientRects().length === 1 && text.height < 2 * parseFloat(getComputedStyle(name).fontSize)};
        });
        return boxes.some(b => !b.one || b.img.right > b.text.left + 1 || b.img.bottom < b.text.top || b.img.top > b.text.bottom)
            || boxes[1].text.top < boxes[0].text.bottom - 1;
    }).map(row => row.dataset.home)""")
    assert not wrong, "teams not stacked beside their crests: %s" % wrong[:3]


def navigation_is_whole():
    """Each label inside its own item, the badge not cut off, and the theme button over neither menu nor balance."""
    spilt = js("""return [...document.querySelectorAll('#nav .p-tabmenuitem')].filter(item => {
        const box = item.getBoundingClientRect(), label = item.querySelector('.p-menuitem-text').getBoundingClientRect();
        return label.left < box.left - 1 || label.right > box.right + 1;
    }).map(item => item.textContent.trim())""")
    assert not spilt, "labels spill out of their item: %s" % spilt
    assert js("""const badge = document.querySelector('#nav .nav-slip .p-badge').getBoundingClientRect();
        const menu = document.querySelector('#nav .p-tabmenu-nav').getBoundingClientRect();
        return badge.top >= menu.top - 1 && badge.right <= menu.right + 1"""), "the count of the slip is cut off"
    faint = js("""const header = getComputedStyle(document.querySelector('.brand')).color;
        return [...document.querySelectorAll('#nav a')].filter(a => getComputedStyle(a).color !== header)
            .map(a => a.textContent.trim())""")
    assert not faint, "menu entries not in the colour of the header: %s" % faint
    covered = js("""const button = document.querySelector('.p-themeconfigurator-toggle').getBoundingClientRect();
        return ['#chip', '#nav'].filter(s => { const b = document.querySelector(s).getBoundingClientRect();
            return b.left < button.right && button.left < b.right && b.top < button.bottom && button.top < b.bottom; })""")
    assert not covered, "the theme button covers %s" % covered


def layout():
    """Sports on the left, events in the middle, slip on the right; on a phone, one column that fits."""
    box = lambda selector: js("return document.querySelector(arguments[0]).getBoundingClientRect().toJSON()", selector)
    sports, events, player = box(".sports"), box("#events"), box("#player")
    assert sports["right"] <= events["left"] and events["right"] <= player["left"], (sports, events, player)
    assert text("#chip").startswith(SALDO), "no balance in the top bar: %r" % text("#chip")
    visible = "return [...document.querySelectorAll('.league')].filter(l => !l.hidden).length"
    leagues = js(visible)
    assert leagues == 5, leagues  # the featured match has a table of its own
    assert js("return [...document.querySelectorAll('.sports input')].map(i => i.value)") == [
        "all", "football", "tennis", "basketball"]
    assert js("return document.querySelectorAll('.sports svg').length") == 4, "the drawings of the sports are gone"
    stacked = js("""return [...document.querySelectorAll('.sports > div')].map(b =>
        [b.getBoundingClientRect().top, b.scrollWidth - b.clientWidth])""")
    assert [top for top, cut in stacked] == sorted({top for top, cut in stacked}) and all(cut <= 0 for top, cut in stacked), \
        "the sports are not a list with whole names: %s" % stacked
    buttons = driver.find_elements(By.CSS_SELECTOR, ".sports > div")
    buttons[1].click()
    assert js("return [...document.querySelectorAll('.league')].every(l => l.hidden === (l.dataset.sport !== 'football'))")
    assert "p-state-active" in buttons[1].get_attribute("class"), "the chosen sport is not marked"
    reload()
    assert js("return [...document.querySelectorAll('.league')].every(l => l.hidden === (l.dataset.sport !== 'football'))"), \
        "the sport was forgotten on reload"
    buttons = driver.find_elements(By.CSS_SELECTOR, ".sports > div")
    for button, name in zip(buttons[2:], ("tennis", "basketball")):
        button.click()
        shown = js("return [...document.querySelectorAll('.league')].filter(l => !l.hidden).map(l => l.dataset.sport)")
        assert shown == [name], shown
    buttons[0].click()
    assert js(visible) == leagues, "not every sport came back"
    driver.save_screenshot("desktop.png")
    sizes = js("""return [...document.querySelectorAll('#drawer, #drawer .p-sidebar-content, #drawer .p-tabs, '
        + '#drawer .p-tabs-nav, #drawer .p-tabs-header, #drawer .p-tabs-panels')].map(e => [e.className.split(' ')[0]
        || e.id, e.offsetTop, e.clientWidth, e.scrollWidth, getComputedStyle(e).paddingLeft])""")
    assert len({s[1] for s in sizes if s[0] == "p-tabs-header"}) == 1, "the tabs of the side wrap: %s" % sizes
    assert all(s[3] <= s[2] + 1 for s in sizes if s[2]), "the side does not fit its column: %s" % sizes
    navigation_is_whole()
    driver.execute_cdp_cmd("Emulation.setDeviceMetricsOverride",
                           {"width": 360, "height": 800, "deviceScaleFactor": 1, "mobile": True})
    time.sleep(1)
    assert js("return window.innerWidth") == 360, js("return window.innerWidth")
    wide = js("""return [...document.querySelectorAll('body *')].filter(e => !e.closest('.sports, .p-themeconfigurator-panel, #drawer'))
        .filter(e => e.getBoundingClientRect().right > 361 && getComputedStyle(e).position !== 'absolute')
        .map(e => e.tagName + '.' + e.className).slice(0, 5)""")
    assert js("return document.documentElement.scrollWidth") <= 360 and not wide, "wider than the phone: %s" % wide
    navigation_is_whole()
    cut = js("""return [...document.querySelectorAll('.sports > div')].filter(b =>
        b.scrollWidth > b.clientWidth || b.getBoundingClientRect().right > 360).map(b => b.textContent.trim())""")
    assert not cut, "sports cut off on the phone: %s" % cut
    driver.save_screenshot("phone.png")
    small = js("""return [...document.querySelectorAll('#board button.price:not([disabled]), #nav a')]
        .map(b => b.getBoundingClientRect().height).filter(h => h < 44)""")
    assert not small, "targets lower than 44 pixels: %s" % small[:5]
    assert box("#nav")["bottom"] >= 799, "the navigation is not at the bottom"
    assert not js("return PF('drawer').isVisible()"), "the drawer is open before anyone asked"
    js("document.querySelector('#nav .nav-slip a').click()")
    WebDriverWait(driver, 5).until(lambda d: box("#slipPanel")["left"] >= 0 and box("#slipPanel")["right"] <= 361
                                   and box("#slipPanel")["bottom"] <= box("#nav")["top"])
    assert js("return getComputedStyle(document.getElementById('drawer')).visibility") == "visible"
    assert js("""const badge = document.querySelector('#nav .nav-slip .p-badge').getBoundingClientRect();
        const entry = document.querySelector('#nav .nav-slip').getBoundingClientRect();
        return badge.top >= document.getElementById('drawer').getBoundingClientRect().bottom - 1
            && badge.left >= entry.left && badge.right <= entry.right"""), "the count of the slip is not within its entry"
    driver.save_screenshot("phone-slip.png")
    js("document.querySelector('#nav .p-tabmenuitem a').click()")  # back to the board
    assert not js("return PF('drawer').isVisible()"), "the drawer stays over the board"
    driver.execute_cdp_cmd("Emulation.clearDeviceMetricsOverride", {})
    WebDriverWait(driver, 5).until(lambda d: js("return PF('drawer').isVisible()"))
    js("window.scrollTo({top: 0, behavior: 'instant'})")


def promotions():
    """A coupon typed and redeemed once; a second click on it changes nothing."""
    js("PF('side').select(2)")
    before = balance()
    code = driver.find_element(By.CSS_SELECTOR, "[id='promo:code']")
    code.send_keys("faces25")
    driver.find_element(By.CSS_SELECTOR, "[id='promo:redeem']").click()
    WebDriverWait(driver, 10).until(lambda d: balance() == before + 25)
    assert t("outcome.GRANTED_AMOUNT", 25) in text("[id=messages]"), text("[id=messages]")
    # Not aimed at: the first answer's message is still pushing it down. Nor before it is a button again.
    WebDriverWait(driver, 10).until(lambda d: js("return !document.getElementById('promo:redeem').disabled"))
    js("document.getElementById('promo:redeem').click()")
    WebDriverWait(driver, 10).until(lambda d: t("outcome.ALREADY_CLAIMED") in text("[id=messages]"))
    assert balance() == before + 25, "a coupon was given twice"
    welcome = driver.find_element(By.CSS_SELECTOR, "[id='promo:welcome']")
    driver.execute_script("arguments[0].click(); arguments[0].click()", welcome)  # a double click
    WebDriverWait(driver, 10).until(lambda d: balance() > before + 25)
    time.sleep(2)
    assert balance() == before + 225, "the welcome bonus was not given exactly once: %d" % (balance() - before)
    driver.find_element(By.CSS_SELECTOR, "#promos").screenshot("promotions.png")
    js("PF('side').select(0)")


def offline():
    """Prices that stop arriving must block the slip, and their return must free it."""
    clear()
    js("document.querySelector('#board tbody button.price:not([disabled])').click()")
    js("window.wire.mute = true")
    WebDriverWait(driver, 10).until(lambda d: t("slip.stale") in text("#notice"))
    assert js("return document.getElementById('slip:place').classList.contains('blocked')"), "offline and playable"
    assert js("return betfacesReady()") is False, "offline and submittable"
    sockets = js("return window.wire.made.length")
    WebDriverWait(driver, 15).until(lambda d: js("return window.wire.made.length") > sockets)  # it was silent, not closed
    js("window.wire.mute = false")
    WebDriverWait(driver, 15).until(lambda d: live())
    assert t("slip.stale") not in js("return document.getElementById('noticeText').textContent")
    js("window.wire.last.onclose()")
    assert js("return betfacesReady()") is False, "a closed connection still looks live"
    WebDriverWait(driver, 20).until(lambda d: live())


PRICE = "document.querySelector('#board tbody tr[data-sport=\\'%s\\'] button.price:not([disabled])').click()"


ROW = "document.querySelector('#board tbody tr[data-slot=\\'%s\\']')"


def rows(condition):
    """The slots of the rows for which the condition on their box holds."""
    return js("""return [...document.querySelectorAll('#board tbody tr[data-slot]')]
        .filter(row => { const box = row.getBoundingClientRect(); return %s; }).map(row => +row.dataset.slot);""" % condition)


def asked():
    """The slots of the last subscription sent."""
    return json.loads(js('''return window.wire.sent.filter(d => d.startsWith('{"slots"')).pop()'''))["slots"]


def stale(slot):
    return js("const row = %s; return row.classList.contains('stale')"
              " && [...row.querySelectorAll('button.price')].every(b => b.disabled)" % (ROW % slot))


def eventually(holds, what):
    """Waits through a closed market for what is expected of the slip."""
    try:
        WebDriverWait(driver, 20).until(lambda d: holds())
    except TimeoutException:
        raise AssertionError("%s: %r %r" % (what, text("#notice"), value("slip:legs")))


def blocked():
    return js("return document.getElementById('slip:place').classList.contains('blocked')")


def only_what_is_seen():
    """Only the rows on screen and the slip's matches arrive, and no price is offered before it has."""
    reload()
    clear()
    time.sleep(2)
    seen, far = rows("box.bottom > 0 && box.top < innerHeight"), rows("box.top > innerHeight + 400")
    assert seen and far, (seen, far)
    got = set(js("return window.wire.got"))
    assert set(seen) <= got and not got & set(far), "asked %s, got %s" % (asked(), sorted(got))
    assert all(stale(slot) for slot in far), "a price is offered on a row that receives nothing"

    last = far[-1]
    js("window.wire.hold[%d] = true" % last)
    js("%s.scrollIntoView()" % (ROW % last))
    WebDriverWait(driver, 5).until(lambda d: last in asked())
    time.sleep(2)
    assert stale(last), "a row just shown offers the price of before"
    js("window.wire.hold = {}")
    WebDriverWait(driver, 15).until(lambda d: not stale(last))
    js("window.scrollTo({top: 0, behavior: 'instant'})")
    WebDriverWait(driver, 5).until(lambda d: last not in asked())

    # A match on the slip needs no row in sight: its price comes with the quote.
    first = seen[0]
    WebDriverWait(driver, 15).until(lambda d: not stale(first))
    first = [slot for slot in seen if js("return !!%s.querySelector('button.price:not([disabled])')" % (ROW % slot))][0]
    js("%s.querySelector('button.price:not([disabled])').click()" % (ROW % first))
    settle()
    js("%s.scrollIntoView()" % (ROW % far[-1]))
    WebDriverWait(driver, 5).until(lambda d: far[-1] in asked())
    assert first not in asked(), "a match out of sight is still received: %s" % asked()
    time.sleep(2)
    settle()
    assert t("slip.stale") not in text("#notice") and text("#slipText"), "the slip went stale out of sight"
    js("window.wire.mute = true")
    WebDriverWait(driver, 10).until(lambda d: t("slip.stale") in text("#notice"))
    assert blocked(), "a slip not heard from looks live"
    js("window.wire.mute = false")
    WebDriverWait(driver, 20).until(lambda d: t("slip.stale") not in text("#notice"))
    clear()
    js("window.scrollTo({top: 0, behavior: 'instant'})")
    time.sleep(1)

    wide = len(asked())
    driver.execute_cdp_cmd("Emulation.setDeviceMetricsOverride",
                           {"width": 360, "height": 640, "deviceScaleFactor": 1, "mobile": True})
    WebDriverWait(driver, 5).until(lambda d: len(asked()) < wide)
    driver.execute_cdp_cmd("Emulation.clearDeviceMetricsOverride", {})


def lost_message():
    """A hole in the numbers: nothing is trusted until it has arrived again."""
    reload()
    time.sleep(2)
    slot = rows("box.bottom > 0 && box.top < innerHeight")[0]
    js("window.wire.hold[%d] = true; window.wire.drop = 1" % slot)
    WebDriverWait(driver, 5).until(lambda d: js("return window.wire.sent.includes('resync')"))
    time.sleep(2)
    assert stale(slot), "a row not heard again since the hole still offers a price"
    others = [s for s in asked() if s != slot]
    assert not any(js("return %s.classList.contains('stale')" % (ROW % s)) for s in others), "not resynchronised"
    js("window.wire.hold = {}")


def hidden_tab():
    """A hidden tab has no connection; back in front it starts again from whole matches."""
    reload()
    time.sleep(2)
    slot = rows("box.bottom > 0 && box.top < innerHeight")[0]
    js("""Object.defineProperty(document, 'hidden', {configurable: true, get: () => true});
          document.dispatchEvent(new Event('visibilitychange'));""")
    assert js("return window.wire.last.closed"), "a hidden tab keeps its connection"
    made = js("return window.wire.made.length")
    time.sleep(3)
    assert js("return window.wire.made.length") == made and stale(slot), "a hidden tab reconnects, or looks live"
    js("window.wire.hold[%d] = true; delete document.hidden; document.dispatchEvent(new Event('visibilitychange'));" % slot)
    time.sleep(2)
    assert js("return window.wire.made.length") == made + 1 and stale(slot), "back with the price of before"
    js("window.wire.hold = {}")
    WebDriverWait(driver, 15).until(lambda d: not stale(slot))


def reconnects():
    """Attempts that fail are spaced further and further apart, and spread by chance."""
    reload()
    time.sleep(2)
    js("""window.random = Math.random; Math.random = () => 0;
          window.wire.fail = true; window.wire.made = []; window.wire.last.close();""")
    WebDriverWait(driver, 15).until(lambda d: js("return window.wire.made.length") >= 3)
    times = js("return window.wire.made")
    gaps = [b - a for a, b in zip(times, times[1:])]
    assert 800 < gaps[0] < 1500 and 1700 < gaps[1] < 2800, "with the least chance, the waits are %s" % gaps
    js("Math.random = window.random; window.wire.fail = false")
    WebDriverWait(driver, 20).until(lambda d: live())


def live_delivery():
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    driver.get("http://localhost:8080/")
    only_what_is_seen()
    lost_message()
    hidden_tab()
    reconnects()


COUNT = """window.calls = 0;
    if (!window.counting) {
        window.counting = true;
        const send = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.send = function () { window.calls++; return send.apply(this, arguments); };
    }"""
STATUS = "return [...document.querySelectorAll('.bets li')].filter(b => b.dataset.key === arguments[0])[0].dataset.status"


matches = {}  # the match of each bet placed by bet_on


def bet_on(condition):
    """Places a football bet on a row that satisfies the condition, waits until accepted, returns its key."""
    for _ in range(60):
        reload()
        clear()
        found = js("""const rows = [...document.querySelectorAll('#board tbody tr[data-sport=football]')];
            const open = rows.filter(r => { const m = +r.querySelector('.minute').textContent; return %s; })
                .flatMap(r => [...r.querySelectorAll('button.price:not([disabled])')])
                .sort((a, b) => a.dataset.odds - b.dataset.odds);
            if (open.length) { open[0].click(); return true; }
            return false;""" % condition)
        if not found:
            time.sleep(3)
            continue
        key = value("slip:key")
        settle()
        matches[key] = value("slip:legs").split(":")[0]
        js("document.getElementById('slip:place').click()")
        try:
            WebDriverWait(driver, 12).until(lambda d: js(
                "return [...document.querySelectorAll('.bets li')].some(b => b.dataset.key === arguments[0]"
                " && b.dataset.status === 'ACCEPTED')", key))
            return key
        except TimeoutException:
            pass  # refused: the price or the market moved
    raise AssertionError("no bet was accepted: %r" % text("[id=messages]"))


def quiet():
    """No request is made while there is nothing to wait for, nor while the tab is hidden."""
    driver.get("http://localhost:8080/")
    driver.delete_all_cookies()
    reload()
    clear()
    js(COUNT)
    time.sleep(12)
    assert js("return window.calls") == 0, "an idle page made %d requests" % js("return window.calls")
    key = None
    for _ in range(10):
        reload()
        clear()
        js(PRICE % "football")
        key = value("slip:key")
        settle()
        js("document.getElementById('slip:place').click()")
        time.sleep(1.5)
        if js("return [...document.querySelectorAll('.bets li')].some(b => b.dataset.key === arguments[0])", key):
            break
    assert js(STATUS, key) == "PENDING", js(STATUS, key)
    js("""Object.defineProperty(document, 'hidden', {configurable: true, get: () => true});
          document.dispatchEvent(new Event('visibilitychange'));""")
    js(COUNT)
    time.sleep(9)
    assert js("return window.calls") == 0, "a hidden tab made %d requests" % js("return window.calls")
    js("""delete document.hidden; document.dispatchEvent(new Event('visibilitychange'));""")
    WebDriverWait(driver, 10).until(lambda d: js(STATUS, key) != "PENDING")
    assert js("return window.calls") <= 2, "%d requests to catch up" % js("return window.calls")


def settles_unseen():
    """A bet on a match neither on screen nor on the slip settles without a poll, and without its odds."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    key = bet_on("m > 70 && m < 86")
    slot = int(matches[key].split("-")[0])
    sport("tennis")
    WebDriverWait(driver, 5).until(lambda d: slot not in asked())
    time.sleep(1.5)
    js("window.wire.got = []")
    js(COUNT)
    WebDriverWait(driver, 100).until(lambda d: js(STATUS, key) in ("WON", "LOST"))
    assert js("return window.calls") <= 2, "%d requests to settle one bet" % js("return window.calls")
    assert slot not in js("return window.wire.got"), "the match of the bet was received all the same"
    time.sleep(1)
    js("window.calls = 0")
    time.sleep(10)
    assert js("return window.calls") == 0, "still asking after the bet was settled"
    sport("all")


def accumulator():
    """Several matches in one bet."""
    clear()
    buttons = """const open = [...document.querySelectorAll('#board tbody tr')]
        .map(r => [...r.querySelectorAll('button.price:not([disabled])')]).filter(b => b.length > 1);"""
    js(buttons + "open[0][0].click(); open[1][0].click();")
    settle()
    assert len(value("slip:legs").split(",")) == 2 and t("slip.accumulator", 2, "").split(":")[0] in text("#total"), value("slip:legs")
    first = value("slip:legs").split(",")
    key = value("slip:key")
    js(buttons + "open[0][1].click()")  # another outcome of the same match takes its place
    settle()
    second = value("slip:legs").split(",")
    assert len(second) == 2 and second[1].split(":")[:2] == first[1].split(":")[:2] \
        and second[0].split(":")[:2] != first[0].split(":")[:2], (first, second)
    assert value("slip:key") != key, "a different bet under the same key"
    js("document.querySelector('.drop').click()")
    settle()
    assert value("slip:legs").split(":")[0] == first[1].split(":")[0] and js("return document.getElementById('total').hidden"), value("slip:legs")
    js(buttons + "open[0][0].click()")
    js("document.querySelector('button[data-stake=\\'10\\']').click()")
    settle()
    legs, win = js("return [document.getElementById('slip:legs').value, document.getElementById('win').innerText]")
    cents = [int(leg.split(":")[2]) for leg in legs.split(",")]
    assert win == t("slip.win", min(cents[0] * cents[1] * 10 // 10000, 100000)), (win, cents)
    for _ in range(10):  # the prices are those of the last load: a market may have moved or closed since
        reload()
        clear()
        js(buttons + "open[0][0].click(); open[1][0].click();")
        bets = js(BETS)
        settle()
        js("document.getElementById('slip:place').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
    else:
        raise AssertionError("no accumulator was placed: %r" % text("[id=messages]"))
    newest = js("return document.querySelector('.bets li')")
    assert len(newest.find_elements(By.CSS_SELECTOR, ".leg")) == 2 and t("wallet.accumulator", "").rstrip(" ,") in newest.get_attribute("textContent"), \
        newest.get_attribute("textContent")  # behind its tab, so it has no visible text
    WebDriverWait(driver, 5).until(lambda d: value("slip:key") == "")
    # Eight at most.
    js(buttons + "open.slice(0, 9).forEach(b => b[0].click())")
    settle()
    assert len(value("slip:legs").split(",")) == 8 and t("slip.full", 8) in text("#notice"), value("slip:legs")
    driver.find_element(By.ID, "player").screenshot("accumulator.png")
    clear()


def lost_answer():
    """The bet is placed but its answer never reaches the slip: the wallet must empty it."""
    for _ in range(10):
        reload()
        clear()
        js("window.betfacesClear = function () {}")
        bets = js(BETS)
        js("document.querySelector('#board tbody button.price:not([disabled])').click()")
        settle()
        js("document.getElementById('slip:place').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
    else:
        raise AssertionError("no bet to lose the answer of: %r" % text("[id=messages]"))
    WebDriverWait(driver, 5).until(lambda d: value("slip:key") == "")


def bet_again():
    """A bet already answered must not touch what is chosen next, but one lost over a reload must leave."""
    for _ in range(10):
        reload()
        clear()
        # Chosen again at the very moment the answer empties the slip.
        js("""const clear = window.betfacesClear, b = document.querySelector('#board tbody button.price:not([disabled])');
              window.betfacesClear = function (key) { clear(key); window.answered = key; b.click(); };
              b.click();""")
        settle()
        js("""document.getElementById('slip:place').click();
              window.before = [sessionStorage.getItem('betfaces.slip'), sessionStorage.getItem('betfaces.sent')];""")
        time.sleep(3.5)
        if js("return window.answered"):
            break
    else:
        raise AssertionError("no bet was placed: %r" % text("[id=messages]"))
    assert value("slip:legs"), "the same outcome chosen again was taken off the slip"
    # As if the answer had been lost after another choice: the bet is in the wallet, its pick still in the slip.
    slip, sent = js("return window.before")
    # The second time on a page still loading, whose slip is not restored yet when the wallet is first read.
    for script in ("", """const add = window.addEventListener;
            window.addEventListener = function (type, listener, options) {
                add.call(window, type, type === 'DOMContentLoaded' ? e => setTimeout(() => listener(e), 2500) : listener, options);
            };"""):
        js("""const s = JSON.parse(arguments[0]);
              s.key = '00000000-0000-4000-8000-000000000000';
              s.picks.push(Object.assign({}, s.picks[0], {matchId: '1-1'}));
              sessionStorage.setItem('betfaces.slip', JSON.stringify(s));
              sessionStorage.setItem('betfaces.sent', arguments[1] || '{}');""", slip, sent)
        added = driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": script})
        reload()
        WebDriverWait(driver, 8).until(lambda d: value("slip:legs").startswith("1-1:") and "," not in value("slip:legs"))
        driver.execute_cdp_cmd("Page.removeScriptToEvaluateOnNewDocument", added)
    clear()


def agreed_at(cents):
    """Reloads with the player having agreed to another price than the one on offer."""
    js("""const s = JSON.parse(sessionStorage.getItem('betfaces.slip')); s.picks[0].agreed = arguments[0];
          sessionStorage.setItem('betfaces.slip', JSON.stringify(s))""", cents)
    reload()
    settle()


def slip_features():
    """What the slip does on its own and what the server says of it."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    reload()
    clear()
    assert js("return document.getElementById('slip:higher_input').checked"), "better prices are not taken by default"
    js("document.getElementById('slip:higher_input').click()")  # first, what the slip does when it has to ask
    button = "document.querySelector('#board tbody button.price:not([disabled])')"
    js(button + ".click()")
    assert js("return " + button + ".classList.contains('picked')"), "the chosen price is not marked"
    field = driver.find_element(By.ID, "slip:stake_input")
    driver.execute_script("arguments[0].select()", field)
    field.send_keys("1000")
    assert js("return JSON.parse(sessionStorage.getItem('betfaces.slip')).stake") == 1000, "1,000 was read as 1"
    driver.execute_script("arguments[0].select()", field)
    field.send_keys(Keys.BACKSPACE)  # nothing staked: nothing to bet
    eventually(lambda: t("outcome.BAD_STAKE", 500) in text("#notice") and blocked(), "an empty stake can be bet")
    assert js("return betfacesReady()") is False and not text("#win"), text("#win")
    js("document.querySelector('button[data-stake=\\'50\\']').click()")
    settle()
    legs, win = js("return [document.getElementById('slip:legs').value, document.getElementById('win').innerText]")
    assert win == t("slip.win", 50 * int(legs.split(":")[2]) // 100), (win, legs)

    # Nothing is bet on a total of before: while the server has not spoken of this slip, Gioca stands still.
    js("window.wire.noslip = true")
    js("""[...document.querySelectorAll('#board tbody tr')].filter(r => !r.querySelector('button.picked'))
        .map(r => r.querySelector('button.price:not([disabled])')).filter(b => b)[0].click()""")
    time.sleep(1)
    assert blocked() and js("return betfacesReady()") is False and value("slip:legs") == "", "a slip nobody priced can be bet"
    js("window.wire.noslip = false")
    js("document.querySelector('button[data-stake=\\'10\\']').click()")
    settle()
    # Priced again; the box is unticked here, so a price that has moved meanwhile may still stop it.
    assert value("slip:legs"), text("#notice")
    # What the server said on a connection that is gone is no longer its word, though the slip is the same.
    made = js("window.wire.noslip = true; return window.wire.made.length")
    js("window.wire.last.close()")
    WebDriverWait(driver, 15).until(lambda d: js("return window.wire.made.length") > made and live())
    assert js("return betfacesReady()") is False and value("slip:legs") == "", "a quote of a lost connection can be bet"
    js("window.wire.noslip = false")
    assert not any('"slots"' not in m and '"slip"' not in m and m != "resync" for m in js("return window.wire.sent"))
    clear()
    js(button + ".click()")
    settle()

    agreed_at(99999)
    says = lambda key: t(key).split(":")[0] in text("#notice")
    eventually(lambda: says("slip.changed") and blocked(), "a lower price went unnoticed")
    driver.find_element(By.ID, "player").screenshot("slip.png")
    js("""window.sent = 0;
          const send = XMLHttpRequest.prototype.send;
          XMLHttpRequest.prototype.send = function (body) {
              if (String(body).includes("faces.source=slip%3Aplace")) { window.sent++; }
              return send.apply(this, arguments);
          };""")
    js("document.getElementById('slip:place').click()")
    time.sleep(1.5)
    assert js("return window.sent") == 0, "a blocked slip was sent"
    js("document.getElementById('acceptOdds').click()")
    settle()
    assert odds() < 99999, "the new price was not accepted"
    agreed_at(1)  # no price is lower
    eventually(lambda: says("slip.changed") and blocked(), "a higher price went unnoticed")
    js("document.getElementById('slip:higher_input').click()")
    settle()
    eventually(lambda: odds() > 1 and not blocked() and says("slip.up"), "the better price was not taken")
    before = (value("slip:key"), js("return document.querySelector('.pick span').textContent").rsplit(" a ", 1)[0])
    reload()
    settle()
    assert value("slip:key") == before[0] and text("#slipText").startswith(before[1]), "the slip was lost on reload"
    assert js("return document.getElementById('slip:higher_input').checked"), "the preference was lost on reload"
    WebDriverWait(driver, 5).until(lambda d: value("slip:stake_input") == "10")  # the stake comes back too
    js("document.getElementById('slip:higher_input').click()")
    reload()
    assert not js("return document.getElementById('slip:higher_input').checked"), "unticking was lost on reload"
    js("document.getElementById('slip:higher_input').click()")
    # With the box ticked the server itself takes the higher price, at the quote and at the bet.
    for _ in range(5):
        clear()
        bets = js(BETS)
        js(button + ".click()")
        agreed_at(1)  # no price is lower
        js("document.getElementById('slip:place').click()")
        time.sleep(1.5)
        if js(BETS) == bets + 1:
            break
        reload()  # the market closed in the meantime
    else:
        raise AssertionError("the box did not reach the server: %r" % text("[id=messages]"))
    js("sessionStorage.setItem('betfaces.slip', '{}')")
    reload()
    assert text("#slipText") == t("slip.empty"), "a slip this page did not write was restored"
    js(button + ".click()")
    js("""const s = JSON.parse(sessionStorage.getItem('betfaces.slip')); s.picks[0].matchId = '0-1';
          sessionStorage.setItem('betfaces.slip', JSON.stringify(s))""")
    reload()
    settle()
    assert t("slip.finished") in text("#notice") and blocked(), "a finished match looks open"
    js("document.getElementById('remove').click(); document.querySelector('.empty-no').click()")
    assert value("slip:key") != "", "the slip was emptied although the answer was no"
    clear()
    assert value("slip:key") == "" and text("#slipText") == t("slip.empty"), "the slip was not emptied"
    assert not js("return document.getElementById('remove').offsetParent"), "a hidden button still shows"
    js(button + ".click()")
    js(button + ".click()")
    assert value("slip:key") == "", "a second click did not take the price off"
    js("""wire.last.onmessage({data: JSON.stringify({full: false, matches: [{slot: 0, id: '0-x',
          home: 'Real Marinella', away: 'Dinamo Valchiara', clock: '1', score: '0 - 0', finished: false, suspended: false,
          odds: {HOME: 200}}]})})""")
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
    assert value("slip:key") and text("#slipText") != t("slip.empty"), "no slip without storage"


def first_visit():
    """Until the first answer has brought an identity, a bet would go to a player who is then lost."""
    new_player()
    # The first call is held back, longer than a click takes.
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": """
        const send = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.send = function () {
            const wait = window.asked ? 0 : 8000;
            window.asked = true;
            setTimeout(() => send.apply(this, arguments), wait);
        };"""})
    driver.get("http://localhost:8080/")
    WebDriverWait(driver, 10).until(lambda d: live())
    print("live %.1f s after the page started" % (js("return performance.now()") / 1000))
    assert t("wallet.loading") in text("[id='account:wallet']"), "the wallet came before the check"
    js("document.querySelector('#board tbody button.price:not([disabled])').click()")
    assert js("return betfacesReady()") is False, "a bet can be sent before the player has an identity"
    loaded()


# What happens to the requests from now on: they are never answered, or fail.
ANSWERS = """
    window.sendBefore = window.sendBefore || XMLHttpRequest.prototype.send;
    window.attempts = 0;
    XMLHttpRequest.prototype.send = function () {
        window.attempts++;
        window.bodies = (window.bodies || []).concat([[Math.round(performance.now()),
            decodeURIComponent(String(arguments[0])).split('&').filter(p => /faces[.]source|behavior|partial[.]ajax/.test(p))]]);
        if (arguments[0] !== undefined && window.answers === 'never') { return; }
        if (window.answers === 'fail') { const me = this; setTimeout(() => me.onerror && me.onerror(), 10); return; }
        return window.sendBefore.apply(this, arguments);
    };"""
HIDE = """Object.defineProperty(document, 'hidden', {configurable: true, get: () => true});
          document.dispatchEvent(new Event('visibilitychange'));"""
SHOW = "delete document.hidden; document.dispatchEvent(new Event('visibilitychange'));"


def new_player():
    """Forgets who is playing. Cookies are deleted for the page shown, and a new tab shows none."""
    driver.get("http://localhost:8080/")
    loaded()
    driver.delete_all_cookies()
    assert not driver.get_cookies(), driver.get_cookies()


def wallet_survives_trouble():
    """A server that fails or hangs is asked again, one request at a time, and the wallet then comes."""
    new_player()  # a bet of an earlier check would have its own timer asking
    driver.get("http://localhost:8080/")
    loaded()
    js(ANSWERS)
    js(HIDE)
    js("window.answers = 'fail'")
    js(SHOW)
    time.sleep(1)
    assert js("return window.attempts") == 1, js("return [window.attempts, window.bodies, document.hidden]")
    WebDriverWait(driver, 8).until(lambda d: js("return window.attempts") == 2)  # no open bet, and yet it asks again
    assert js("return !!document.getElementById('board')"), "a failed request takes the player away from the board"
    js("window.answers = ''")
    time.sleep(7)
    calm = js("return window.attempts")
    time.sleep(7)
    assert js("return window.attempts") == calm, "still asking after an answer"

    for _ in range(10):  # a bet still pending is the one that asks most often
        reload()
        clear()
        js(ANSWERS)
        js(PRICE % "football")
        settle()
        js("document.getElementById('slip:place').click()")
        time.sleep(1)
        if js("return document.querySelectorAll('.bets li[data-status=PENDING]').length"):
            break
    js("window.answers = 'never'; window.attempts = 0")
    time.sleep(30)
    waiting = js("return PrimeFaces.ajax.Queue.requests.length")
    assert waiting <= 1 and 1 <= js("return window.attempts") <= 4, \
        "%d requests wait for a silent server, %d were sent" % (waiting, js("return window.attempts"))
    js("window.answers = ''")
    WebDriverWait(driver, 20).until(lambda d: not js("return document.querySelectorAll('.bets li[data-status=PENDING]').length"))


def clock_put_back():
    """With the computer's clock an hour back, prices that stop coming must still be seen as old."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    driver.get("http://localhost:8080/")
    loaded()
    js("const now = Date.now; window.wire.mute = true; Date.now = () => now() - 3600000;")
    time.sleep(3)
    assert not live(), "prices of before the clock changed look live"


def wallet_without_timers():
    """The wallet must arrive with the page, not with some later timer."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument",
                           {"source": "window.setInterval = function () { return 0; };"})
    driver.get("http://localhost:8080/")
    WebDriverWait(driver, 15).until(lambda d: SALDO in text("#chip"))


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
            legs = "const legs = document.getElementById('slip:legs'); return legs && !window.old ? legs.value : ''"
            WebDriverWait(other, 15).until(lambda d: d.execute_script(
                "const b = document.getElementById('board'); return b && b.dataset.live === 'true'"))
            other.execute_script("document.querySelector('#board tbody button.price:not([disabled])').click()")
            WebDriverWait(other, 5).until(lambda d: d.execute_script(legs), "nothing was chosen")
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
        field = driver.find_element(By.CSS_SELECTOR, "input[id$='stake_input']")
        driver.execute_script("arguments[0].select()", field)
        field.send_keys(str(stake) + "\t")
        settle()
        driver.find_element(By.XPATH, "//button[contains(.,'%s')]" % t("slip.play")).click()
        time.sleep(1.5)
        if t("outcome.PLACED") in text("[id=messages]") and balance() == before - stake:
            return
    raise AssertionError("no bet of %d was placed: %r" % (stake, text("[id=messages]")))


def overridden(name, value):
    """The page as if the server had given it another limit, before its script reads it."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE + """
        document.addEventListener('readystatechange', () => {
            if (document.readyState === 'interactive') {
                document.getElementById('limits').dataset.%s = '%s';
            }
        });""" % (name, value)})
    driver.get("http://localhost:8080/")
    loaded()


def limits_follow_java():
    """The limits the script works by are the ones the Java sources state, and it has no others of its own."""
    sources = pathlib.Path(__file__).resolve().parent.parent / "src/main/java/it/betfaces"
    constant = lambda file, name: int(re.search(r"\b%s = ([0-9_]+);" % name, (sources / file).read_text())
                                      .group(1).replace("_", ""))
    driver.get("http://localhost:8080/")
    loaded()
    given = js("return {...document.getElementById('limits').dataset}")
    assert [int(given[k]) for k in ("maxPicks", "maxSlots", "maxNumber", "pushMillis")] == [
        constant("domain/betting/Bet.java", "MAX_LEGS"), constant("web/Protocol.java", "MAX_SLOTS"),
        constant("domain/betting/Pick.java", "MAX_ODDS"), constant("web/Protocol.java", "PUSH_MILLIS")], given
    driver.switch_to.new_window("tab")
    overridden("maxSlots", 3)
    asked = js("return window.wire.sent.filter(m => m.includes('\"slots\"')).map(m => JSON.parse(m).slots.length)")
    assert asked and max(asked) == 3, asked
    driver.switch_to.new_window("tab")
    overridden("maxPicks", 2)
    js("""[...document.querySelectorAll('#board tbody tr')].map(r => r.querySelector('button.price:not([disabled])'))
        .filter(b => b).slice(0, 3).forEach(b => b.click())""")
    assert js("return document.querySelectorAll('.pick').length") == 2, text("#slipText")
    assert t("slip.full", 2) in text("#notice"), text("#notice")


def stored_rubbish():
    """A stored slip the server would refuse is dropped: sent, it would close every connection in turn."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    driver.get("http://localhost:8080/")
    loaded()
    good = {"matchId": "0-1", "selection": "HOME", "agreed": 200}
    for picks in ([dict(good, matchId="x")], [dict(good, selection="NONE")], [dict(good, agreed=1000000)],
                  [dict(good, matchId="%d-1" % slot) for slot in range(9)],
                  [good, dict(good, selection="AWAY")], [dict(good, matchId=["0-1"])]):
        js("sessionStorage.setItem('betfaces.slip', arguments[0])",
           json.dumps({"key": "k", "stake": 10, "picks": picks}))
        reload()
        time.sleep(3)  # a refused connection would have been opened again by now
        WebDriverWait(driver, 5).until(lambda d: live())  # a row that has just changed is not, for a moment
        assert text("#slipText") == t("slip.empty") and js("return window.wire.made.length") == 1, \
            (picks[0], text("#slipText"), js("return window.wire.made.length"))
    # Prices no match has, and yet a slip the server must answer: a silent one would be given up again and again.
    js("sessionStorage.setItem('betfaces.slip', arguments[0])", json.dumps(
        {"key": "k", "stake": 10, "picks": [dict(good, matchId="%d-1" % slot, agreed=999999) for slot in range(8)]}))
    reload()
    settle()
    js("sessionStorage.setItem('betfaces.slip', arguments[0])", json.dumps({"key": "k", "stake": 0, "picks": [good]}))
    reload()
    settle()
    assert value("slip:stake_input") == "", "a stake left empty came back as %s" % value("slip:stake_input")
    clear()


def held_key():
    """Enter held down on a price clicks it some thirty times a second: the server must not take it for a flood."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": WIRE})
    driver.get("http://localhost:8080/")
    loaded()
    js("""const button = document.querySelector('#board tbody button.price:not([disabled])');
          window.clicks = 0;
          const timer = setInterval(() => { button.click(); if (++window.clicks >= 91) { clearInterval(timer); } }, 33);""")
    WebDriverWait(driver, 20).until(lambda d: js("return window.clicks") >= 91)
    time.sleep(1)
    assert js("return window.wire.made.length") == 1, "the connection was closed for too many changes"
    settle()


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
    layout()
    promotions()
    driver.set_window_size(1400, 6000)  # every row is in sight: the checks below pick prices anywhere
    play(10)
    assert driver.find_element(By.ID, "slip:key").get_attribute("value") == "", "the slip was not cleared"
    play(50)  # a second bet with another stake must be a new bet
    # On a slow line, a price chosen right after "Gioca" must not get into the bet being placed, nor be lost.
    driver.set_network_conditions(offline=False, latency=1500, throughput=500 * 1024)
    placed = 0
    for attempt in range(12):
        time.sleep(3)
        first, second = js(PICK)
        clear()
        js("arguments[0].click()", first)
        if not value("slip:key"):
            continue  # the first price closed in the meantime
        settle()
        wanted = text("#slipText").rsplit(" a ", 1)[0]
        count = js(BETS)
        js("[...document.querySelectorAll('button')].find(b => b.textContent.includes(arguments[0])).click()", t("slip.play"))
        time.sleep(0.2)
        ours = value("slip:key")
        js("arguments[0].click()", second)
        if value("slip:key") == ours:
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
        assert t("wallet.accumulator").split()[0] not in newest, "the later price got into the bet: %r" % newest
        left = text("#slipText")
        assert left.rsplit(" a ", 1)[0] == chosen and len(value("slip:legs").split(",")) == 1, \
            "the slip should hold only the newer choice %r, it holds %r" % (chosen, left)
        placed += 1
        if placed == 3:
            break
    assert placed >= 3, "only %d bets were placed on the slow line" % placed
    driver.delete_network_conditions()
    slip_features()
    driver.set_window_size(1400, 1000)
    driver.switch_to.new_window("tab")
    quiet()
    settles_unseen()
    driver.switch_to.new_window("tab")
    live_delivery()

    errors = [entry for entry in driver.get_log("browser") if entry["level"] == "SEVERE"]
    assert not errors, errors
    driver.save_screenshot("board.png")
    driver.switch_to.new_window("tab")
    wallet_survives_trouble()
    driver.switch_to.new_window("tab")
    clock_put_back()
    driver.switch_to.new_window("tab")
    blocked_storage()
    driver.switch_to.new_window("tab")
    limits_follow_java()
    driver.switch_to.new_window("tab")
    stored_rubbish()
    driver.switch_to.new_window("tab")
    held_key()
    driver.switch_to.new_window("tab")
    wallet_without_timers()
    driver.switch_to.new_window("tab")
    first_visit()
    hanging_crests()
    print("browser checks passed")
finally:
    driver.quit()
