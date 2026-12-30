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


def play(stake):
    """Chooses a price, bets the stake and waits for the wallet to show it."""
    for _ in range(15):
        before = balance()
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

    errors = [entry for entry in driver.get_log("browser") if entry["level"] == "SEVERE"]
    assert not errors, errors
    driver.save_screenshot("board.png")
    print("browser checks passed")
finally:
    driver.quit()
