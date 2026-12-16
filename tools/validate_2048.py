#!/usr/bin/env python3
"""Independent reference check of the 2048 slide/merge rules (fixtures). Run: python3 tools/validate_2048.py"""
import sys

def slide_row(row):
    tiles = [v for v in row if v]
    out, gained, i = [], 0, 0
    while i < len(tiles):
        if i + 1 < len(tiles) and tiles[i] == tiles[i + 1]:
            out.append(tiles[i] * 2); gained += tiles[i] * 2; i += 2
        else:
            out.append(tiles[i]); i += 1
    return out + [0] * (len(row) - len(out)), gained

FIX = [
    ([2, 2, 4, 0], [4, 4, 0, 0], 4),
    ([2, 2, 2, 2], [4, 4, 0, 0], 8),
    ([4, 2, 2, 0], [4, 4, 0, 0], 4),
    ([0, 0, 0, 2], [2, 0, 0, 0], 0),
    ([2, 4, 8, 16], [2, 4, 8, 16], 0),
    ([1024, 1024, 0, 0], [2048, 0, 0, 0], 2048),
]
bad = 0
for src, exp, g in FIX:
    got = slide_row(src)
    if got != (exp, g):
        print("FAIL", src, got, (exp, g)); bad += 1
print("2048 fixtures:", "OK" if not bad else f"{bad} failed")
sys.exit(1 if bad else 0)
