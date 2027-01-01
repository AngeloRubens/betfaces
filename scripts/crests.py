#!/usr/bin/env python3
"""Draws an original crest for each invented team: shape, colours and initial come from the city name.
With --check, fails when the committed files differ from what the feed's cities would give."""
import hashlib
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "src/main/webapp/resources/crests"
SHAPES = [
    "M4 4h56v30c0 14-12 22-28 28C16 56 4 48 4 34z",
    "M32 2a30 30 0 1 1 0 60a30 30 0 1 1 0-60z",
    "M32 2l28 14v32L32 62 4 48V16z",
    "M8 4h48l6 18-30 40L2 22z",
]
COLOURS = ["#0b5d3b", "#1d4ed8", "#b91c1c", "#7c2d12", "#6d28d9", "#0f766e", "#1f2937", "#a16207"]
BANDS = ["M28 0h8v64h-8z", "M0 28h64v8H0z", "M0 52L52 0h12v12L12 64H0z", "M0 0h32v64H0z"]


def crest(city):
    d = hashlib.sha256(city.encode()).digest()
    shape, colour = SHAPES[d[0] % len(SHAPES)], COLOURS[d[1] % len(COLOURS)]
    return ('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
            '<clipPath id="s"><path d="%s"/></clipPath>'
            '<g clip-path="url(#s)"><path fill="%s" d="M0 0h64v64H0z"/><path fill="#fff" opacity=".25" d="%s"/></g>'
            '<text x="32" y="43" text-anchor="middle" font-family="system-ui,sans-serif" font-size="30" '
            'font-weight="700" fill="#fff">%s</text></svg>\n') % (shape, colour, BANDS[d[2] % len(BANDS)], city[0])


def main():
    java = (ROOT / "src/main/java/it/betfaces/domain/feed/Teams.java").read_text()
    cities = re.findall(r'"(\w+)"', re.search(r"CITIES = List\.of\((.*?)\);", java, re.S).group(1))
    wanted = {city.lower() + ".svg": crest(city) for city in cities}
    if "--check" in sys.argv:
        found = {p.name: p.read_text() for p in OUT.glob("*.svg")}
        sys.exit(None if found == wanted else "crests differ from the feed's cities: run scripts/crests.py")
    OUT.mkdir(parents=True, exist_ok=True)
    for name, svg in wanted.items():
        (OUT / name).write_text(svg)


if __name__ == "__main__":
    main()
