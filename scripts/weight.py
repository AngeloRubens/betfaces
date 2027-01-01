#!/usr/bin/env python3
"""Measures what a first visit downloads, and takes pictures of the page in both colour schemes."""
import pathlib
import sys
import time

from selenium import webdriver
from selenium.webdriver.support.ui import WebDriverWait

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from e2e import SALDO  # noqa: E402

# What the browser says it moved for each file, headers included: nothing is cached on a first visit.
WEIGHT = """return performance.getEntriesByType('navigation').concat(performance.getEntriesByType('resource'))
    .map(e => [e.entryType === 'navigation' ? 'page' : e.initiatorType, new URL(e.name).pathname, e.transferSize,
               e.decodedBodySize]);"""


def kind(initiator, path):
    if initiator == "page":
        return "page"
    for name, marks in (("scripts", (".js",)), ("styles", (".css",)), ("images", (".svg", ".png"))):
        if any(mark in path for mark in marks):
            return name
    return "other"


def visit(width, height, mobile, scheme):
    options = webdriver.ChromeOptions()
    for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000"):
        options.add_argument(argument)
    driver = webdriver.Chrome(options=options)
    driver.execute_cdp_cmd("Emulation.setDeviceMetricsOverride",
                           {"width": width, "height": height, "deviceScaleFactor": 1, "mobile": mobile})
    driver.execute_cdp_cmd("Emulation.setEmulatedMedia",
                           {"features": [{"name": "prefers-color-scheme", "value": scheme}]})
    driver.get("http://localhost:8080/")
    WebDriverWait(driver, 30).until(lambda d: SALDO in d.execute_script("return document.body.innerText")
                                    and d.execute_script("return document.readyState") == "complete")
    time.sleep(3)
    return driver


def weigh(driver, name):
    sums = {}
    for initiator, path, moved, size in driver.execute_script(WEIGHT):
        total = sums.setdefault(kind(initiator, path), [0, 0, 0])
        total[0] += 1
        total[1] += moved
        total[2] += size
    for what, (count, moved, size) in sorted(sums.items()):
        print("WEIGHT %s, %s: %d files, %d bytes transferred, %d decoded" % (name, what, count, moved, size))
    print("WEIGHT %s, total: %d bytes transferred" % (name, sum(total[1] for total in sums.values())))


# One pick on the slip, then the slip itself: a drawer or a part of the page, as the version at hand has it.
PICK = "document.querySelector('#board tbody button.price:not([disabled])').click()"
SLIP = """const bar = document.querySelector('.slipbar');
          (bar || document.querySelector('#nav .nav-slip a')).click();"""

for scheme in ("light", "dark"):
    for device, width, height, mobile in (("desktop", 1400, 1000, False), ("phone", 360, 800, True)):
        driver = visit(width, height, mobile, scheme)
        try:
            if scheme == "light":
                weigh(driver, device)
            driver.save_screenshot("shot-%s-%s.png" % (device, scheme))
            if mobile:
                driver.execute_script(PICK)
                time.sleep(1)
                driver.execute_script(SLIP)
                time.sleep(2)
                driver.save_screenshot("shot-phone-slip-%s.png" % scheme)
        finally:
            driver.quit()
