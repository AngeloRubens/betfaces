#!/usr/bin/env python3
"""Measures what one player costs: ajax requests a minute, and bytes a second on the odds socket."""
import base64
import os
import pathlib
import socket
import sys
import time

from selenium import webdriver
from selenium.webdriver.support.ui import WebDriverWait

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from e2e import SALDO  # noqa: E402

SECONDS = 40
COUNTERS = """
    window.calls = 0; window.bytes = 0; window.messages = 0;
    const send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.send = function () { window.calls++; return send.apply(this, arguments); };
    const Real = window.WebSocket;
    window.WebSocket = class extends Real {
        constructor(url) {
            super(url);
            this.addEventListener('message', e => { window.bytes += new Blob([e.data]).size; window.messages++; });
        }
    };"""


def compression():
    """What the server agrees to when compression is offered."""
    with socket.create_connection(("localhost", 8080), timeout=15) as sock:
        key = base64.b64encode(os.urandom(16)).decode()
        sock.sendall(("GET /ws/odds HTTP/1.1\r\nHost: localhost:8080\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                      "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n"
                      "Sec-WebSocket-Extensions: permessage-deflate; client_max_window_bits\r\n\r\n" % key).encode())
        stream = sock.makefile("rb")
        assert b" 101 " in stream.readline()
        agreed = ""
        while (line := stream.readline()) not in (b"\r\n", b""):
            if line.lower().startswith(b"sec-websocket-extensions:"):
                agreed = line.split(b":", 1)[1].strip().decode()
        print("PROBE compression agreed: %r" % agreed)


def browser():
    options = webdriver.ChromeOptions()
    for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000"):
        options.add_argument(argument)
    driver = webdriver.Chrome(options=options)
    try:
        js = driver.execute_script
        driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": COUNTERS})

        def load():
            driver.get("http://localhost:8080/")
            WebDriverWait(driver, 30).until(lambda d: SALDO in js(
                "return document.querySelector('[id=\"account:wallet\"]').innerText"))
            time.sleep(5)

        def socket_bytes(name):
            js("window.bytes = 0; window.messages = 0")
            time.sleep(SECONDS)
            print("PROBE socket, %s: %d bytes/s, %d messages in %d s"
                  % (name, js("return window.bytes") // SECONDS, js("return window.messages"), SECONDS))

        def minute(name):
            js("window.calls = 0")
            time.sleep(60)
            print("PROBE ajax, %s: %d requests a minute" % (name, js("return window.calls")))

        load()
        socket_bytes("desktop 1400x1000")
        driver.execute_cdp_cmd("Emulation.setDeviceMetricsOverride",
                               {"width": 390, "height": 844, "deviceScaleFactor": 1, "mobile": True})
        load()
        socket_bytes("phone 390x844")
        js("""Object.defineProperty(document, 'hidden', {configurable: true, get: () => true});
              document.dispatchEvent(new Event('visibilitychange'));""")
        time.sleep(2)
        socket_bytes("phone, tab hidden")
        driver.execute_cdp_cmd("Emulation.clearDeviceMetricsOverride", {})
        load()
        minute("idle page")
        # A match that has just started stays open for the whole measurement.
        for _ in range(20):
            js("""const row = [...document.querySelectorAll('#board tbody tr')].find(r =>
                    +r.querySelector('.minute').textContent < 40 && r.querySelector('button.price:not([disabled])'));
                  if (row) { row.querySelector('button.price:not([disabled])').click(); }""")
            time.sleep(1)
            js("document.getElementById('slip:place').click()")
            time.sleep(7)
            if js("return document.querySelectorAll('.bets li .p-tag-info').length"):
                break
            load()
        assert js("return document.querySelectorAll('.bets li .p-tag-info').length"), "no bet stayed open"
        minute("a bet open")
    finally:
        driver.quit()


compression()
browser()
