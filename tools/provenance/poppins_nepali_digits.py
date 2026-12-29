#!/usr/bin/env python3
"""Remove the Devanagari digit mappings (U+0966..U+096F) from Poppins font files, in place.

Poppins v4.004 draws the Devanagari digits with the outlines of the Latin digits, so Nepali
numbers cannot be told apart from English ones. Without the ten mappings, text renderers take
these characters from the next font (Noto Sans Devanagari). Nothing else in the font changes.

Needs fontTools (`pip install fonttools`). Running it again on a processed file changes nothing.
Usage: poppins_nepali_digits.py FONT.ttf [FONT.ttf ...]
"""
import hashlib
import sys

from fontTools.ttLib import TTFont

DIGITS = range(0x0966, 0x0970)


def main(paths):
    for path in paths:
        font = TTFont(path, recalcTimestamp=False)
        removed = 0
        for table in font["cmap"].tables:
            for code in DIGITS:
                removed += table.cmap.pop(code, None) is not None
        if removed:
            font.save(path)
        with open(path, "rb") as handle:
            print(hashlib.sha256(handle.read()).hexdigest(), path, f"({removed} mappings removed)")


if __name__ == "__main__":
    main(sys.argv[1:])
