#!/usr/bin/env python3
"""Measures what one player costs: ajax requests a minute, and bytes a second on the odds sockets."""
import base64
import os
import pathlib
import socket
import sys
import threading
import time

from selenium import webdriver
from selenium.webdriver.support.ui import WebDriverWait

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from e2e import SALDO  # noqa: E402

SPORTS = ("football", "tennis", "basketball")
SECONDS = 40


def upgrade(path):
    """A handshake that offers compression: the socket, its stream, and what the server agreed to."""
    sock = socket.create_connection(("localhost", 8080), timeout=15)
    key = base64.b64encode(os.urandom(16)).decode()
    sock.sendall(("GET %s HTTP/1.1\r\nHost: localhost:8080\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                  "Sec-WebSocket-Key: %s\r\nSec-WebSocket-Version: 13\r\n"
                  "Sec-WebSocket-Extensions: permessage-deflate; client_max_window_bits\r\n\r\n" % (path, key)).encode())
    stream = sock.makefile("rb")
    status = stream.readline()
    headers = {}
    while (line := stream.readline()) not in (b"\r\n", b""):
        name, _, value = line.decode().partition(":")
        headers[name.strip().lower()] = value.strip()
    if b" 101 " not in status:
        sock.close()
        return None
    return sock, stream, headers.get("sec-websocket-extensions", "")


def count(connection, result):
    """Bytes of the frames, headers included, over the measuring time."""
    sock, stream, _ = connection
    end = time.monotonic() + SECONDS
    total = messages = 0
    with sock:
        while time.monotonic() < end:
            head = stream.read(2)
            length = head[1] & 0x7F
            extra = {126: 2, 127: 8}.get(length, 0)
            if extra:
                length = int.from_bytes(stream.read(extra), "big")
            stream.read(length)
            total += 2 + extra + length
            messages += 1
    result.append((total, messages))


def traffic(paths):
    connections = [upgrade(path) for path in paths]
    result = []
    threads = [threading.Thread(target=count, args=(c, result)) for c in connections]
    for thread in threads:
        thread.start()
    for thread in threads:
        thread.join()
    return sum(r[0] for r in result) // SECONDS, sum(r[1] for r in result), connections[0][2]


def sockets():
    one = upgrade("/ws/odds/football")
    if one:
        one[0].close()
        runs = {"all sports": ["/ws/odds/" + sport for sport in SPORTS], "football only": ["/ws/odds/football"]}
    else:
        runs = {"all sports": ["/ws/odds"]}
    for name, paths in runs.items():
        bytes_a_second, messages, extensions = traffic(paths)
        print("PROBE socket, %s: %d bytes/s, %d messages in %d s, extensions %r"
              % (name, bytes_a_second, messages, SECONDS, extensions))


def requests():
    options = webdriver.ChromeOptions()
    for argument in ("--headless=new", "--no-sandbox", "--window-size=1400,1000"):
        options.add_argument(argument)
    driver = webdriver.Chrome(options=options)
    try:
        js = driver.execute_script
        driver.execute_cdp_cmd("Page.addScriptToEvaluateOnNewDocument", {"source": """
            window.calls = 0;
            const send = XMLHttpRequest.prototype.send;
            XMLHttpRequest.prototype.send = function () { window.calls++; return send.apply(this, arguments); };
            const fetched = window.fetch;
            window.fetch = function () { window.calls++; return fetched.apply(this, arguments); };"""})

        def minute(name):
            js("window.calls = 0")
            time.sleep(60)
            print("PROBE ajax, %s: %d requests a minute" % (name, js("return window.calls")))

        driver.get("http://localhost:8080/")
        WebDriverWait(driver, 30).until(lambda d: SALDO in js(
            "return document.querySelector('[id=\"account:wallet\"]').innerText"))
        time.sleep(3)
        minute("idle page")
        # A match that has just started stays open for the whole measurement.
        for _ in range(20):
            js("""const row = [...document.querySelectorAll('#board tbody tr')].find(r =>
                    +r.querySelector('.minute').textContent < 40 && r.querySelector('button.price:not([disabled])'));
                  if (row) { row.querySelector('button.price:not([disabled])').click(); }""")
            time.sleep(0.3)
            js("document.getElementById('slip:place').click()")
            time.sleep(7)
            if js("return document.querySelectorAll('.bets li .p-tag-info').length"):
                break
            driver.refresh()
            time.sleep(3)
        assert js("return document.querySelectorAll('.bets li .p-tag-info').length"), "no bet stayed open"
        minute("a bet open")
    finally:
        driver.quit()


sockets()
requests()
