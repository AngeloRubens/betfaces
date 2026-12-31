#!/usr/bin/env python3
"""Plays the page in a real Chrome: what an HTTP client cannot see, the page's own scripts."""
import re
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


def slip_features():
    """What the slip does on its own, with the live push stopped so that the test sets the prices."""
    driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument",
                           {"source": "window.WebSocket = function () { return {}; };"})
    driver.refresh()
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
    clear()
    assert js("return document.getElementById('higher').checked"), "better prices are not taken by default"
    js("document.getElementById('higher').click()")  # first, what the slip does when it has to ask
    button = "document.querySelector('#board tbody button.price:not([disabled])')"
    js(button + ".click()")
    assert js("return " + button + ".classList.contains('picked')"), "the chosen price is not marked"
    agreed = int(value("odds"))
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
    assert int(value("odds")) == agreed - 1 and not blocked(), "the new price was not accepted"
    move(agreed + 20)
    assert "Quota cambiata" in text("#notice") and blocked(), "a higher price went unnoticed"
    js("document.getElementById('higher').click()")
    assert int(value("odds")) == agreed + 20 and not blocked(), "the better price was not taken"
    assert "Quota salita" in text("#notice"), text("#notice")
    move(agreed + 5)
    assert int(value("odds")) == agreed + 5 and not blocked(), "a price above the agreed one was refused"
    move(agreed - 2)
    assert int(value("odds")) == agreed + 5 and blocked(), "the box took a price below the agreed one"
    js("document.getElementById('acceptOdds').click()")
    move(agreed - 1)
    assert int(value("odds")) == agreed - 1 and not blocked(), "the accepted price is not the agreed one"
    move(None)
    assert "sospeso" in text("#notice") and blocked(), "a suspended market looks open"
    move(agreed + 20)
    before = (value("key"), text("#slipText"))
    driver.refresh()
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
    assert value("key") == before[0], "the slip was lost on reload"
    assert js("return document.getElementById('higher').checked"), "the preference was lost on reload"
    WebDriverWait(driver, 5).until(lambda d: value("stake_input") == "50")  # the stake comes back too
    js("document.getElementById('higher').click()")
    driver.refresh()
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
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
        driver.refresh()  # the market closed in the meantime
        WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
    else:
        raise AssertionError("the box did not reach the server: %r" % text("[id=messages]"))
    js("sessionStorage.setItem('quotaviva.slip', '{}')")
    driver.refresh()
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
    assert text("#slipText") == "Scegli una quota.", "a slip this page did not write was restored"
    js(button + ".click()")
    js("""const s = JSON.parse(sessionStorage.getItem('quotaviva.slip')); s.matchId = 'gone';
          sessionStorage.setItem('quotaviva.slip', JSON.stringify(s))""")
    driver.refresh()
    WebDriverWait(driver, 15).until(lambda d: js("return document.readyState") == "complete")
    assert "terminata" in text("#notice") and blocked(), "a finished match looks open"
    js("document.getElementById('remove').click()")
    assert value("key") == "" and text("#slipText") == "Scegli una quota.", "the slip was not emptied"
    assert not js("return document.getElementById('remove').offsetParent"), "a hidden button still shows"
    js(button + ".click()")
    js(button + ".click()")
    assert value("key") == "", "a second click did not take the price off"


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
    try:
        WebDriverWait(driver, 15).until(lambda d: text("#board tbody") != board)  # the push patches the board
    except Exception:
        print("console:", driver.get_log("browser"))
        print("scripts:", driver.execute_script("return [...document.scripts].map(s => s.src)"))
        print("socket:", driver.execute_script("return document.getElementById('board').dataset.socket"))
        raise
    play(10)
    assert driver.find_element(By.ID, "key").get_attribute("value") == "", "the slip was not cleared"
    play(50)  # a second bet with another stake must be a new bet
    # On a slow line, choosing another price right after "Gioca" must not change the bet being placed.
    driver.set_network_conditions(offline=False, latency=1500, throughput=500 * 1024)
    placed = 0
    for attempt in range(12):
        time.sleep(3)
        first, second = js(PICK)
        js("window.quotavivaClear(document.getElementById('key').value); arguments[0].click()", first)
        if not js("return document.getElementById('key').value"):
            continue  # the first price closed in the meantime
        wanted = js("return document.getElementById('matchId').value + ' ' + document.getElementById('selection').value")
        wanted_text = text("#slipText").rsplit(" a ", 1)[0]
        count = js(BETS)
        js("[...document.querySelectorAll('button')].find(b => b.textContent.includes('Gioca')).click()")
        time.sleep(0.2)
        ours = js("return document.getElementById('key').value")
        js("arguments[0].click()", second)
        if js("return document.getElementById('key').value") == ours:
            time.sleep(6)
            continue  # the second price closed in the meantime: nothing newer was chosen
        chosen = text("#slipText")
        time.sleep(6)
        if js(BETS) == count:
            continue  # the price moved: nothing was placed
        newest = js("return document.querySelector('.bets li').textContent")
        match, label = wanted_text.split(" \u2014 ")
        assert " ".join(newest.split()).startswith("%s \u2014 %s a " % (match, label)), \
            "chose %r (%s), placed %r" % (wanted_text, wanted, newest)
        assert text("#slipText").rsplit(" a ", 1)[0] == chosen.rsplit(" a ", 1)[0], "the newer choice was wiped"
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
    print("browser checks passed")
finally:
    driver.quit()
