#!/usr/bin/env python3
"""Prints the range tables of UnicodeWidth.kt from Python's unicodedata.

Run: python3 terminal-core/scripts/unicode_width.py > /tmp/tables.txt, then paste the two arrays into
terminal-core/src/commonMain/kotlin/io/github/johnnycube/pock8s/terminal/UnicodeWidth.kt and update the version there.

Wide: East Asian Width W or F (emoji with emoji presentation are W since Unicode 9).
Zero: general categories Mn, Me and Cf (soft hyphen excepted), Hangul Jamo medial vowels and final consonants.
"""
import sys
import unicodedata


def ranges(predicate):
    out = []
    start = None
    for cp in range(0x110000):
        if predicate(cp):
            if start is None:
                start = cp
        elif start is not None:
            out.append((start, cp - 1))
            start = None
    if start is not None:
        out.append((start, 0x10FFFF))
    return out


def is_zero(cp):
    if cp == 0x00AD:
        return False
    if 0x1160 <= cp <= 0x11FF or 0xD7B0 <= cp <= 0xD7FF:
        return True
    return unicodedata.category(chr(cp)) in ("Mn", "Me", "Cf")


def is_wide(cp):
    if is_zero(cp):
        return False
    return unicodedata.east_asian_width(chr(cp)) in ("W", "F")


def emit(name, table):
    print(f"    // {len(table)} ranges")
    print(f"    private val {name} = intArrayOf(")
    line = "       "
    for start, end in table:
        item = f" 0x{start:X}, 0x{end:X},"
        if len(line) + len(item) > 120:
            print(line)
            line = "       "
        line += item
    print(line)
    print("    )")


print(f"// Unicode {unicodedata.unidata_version}", file=sys.stderr)
emit("ZERO", ranges(is_zero))
emit("WIDE", ranges(is_wide))
