#!/usr/bin/env python3
"""Read-only check of core/data/number_merge_suffixes.json (ascending thresholds, unique labels, 1K/1L/1B examples)."""
import json, pathlib, sys
p = pathlib.Path(__file__).resolve().parents[2] / "core/data/number_merge_suffixes.json"
data = json.loads(p.read_text())["suffixes"]
bad = []
last = 0
labels = set()
for s in data:
    if s["threshold"] <= last: bad.append(f"not ascending: {s}")
    if s["label"] in labels: bad.append(f"duplicate label {s['label']}")
    labels.add(s["label"]); last = s["threshold"]

def fmt(v):
    pick = [s for s in data if v >= s["threshold"]]
    if not pick: return str(v)
    s = pick[-1]; q, r = divmod(v, s["threshold"]); f = r * 10 // s["threshold"]
    return f"{q}{'.' + str(f) if f else ''}{s['label']}"

for v, want in [(999, "999"), (1000, "1K"), (1500, "1.5K"), (100000, "1L"), (10**9, "1B"), (99999, "99.9K"), (10**7, "1Cr")]:
    if fmt(v) != want: bad.append(f"{v} -> {fmt(v)} (want {want})")
print("suffix catalogue:", "OK" if not bad else bad)
sys.exit(1 if bad else 0)
