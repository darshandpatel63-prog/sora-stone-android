#!/usr/bin/env python3
"""Turns the raw TypeScript export into the compact catalog.json / pieces.json used by Rust."""
import json, sys

raw = json.load(open(sys.argv[1]))
out_dir = sys.argv[2]

def tiles(t):
    return [{k: x[k] for k in ("base", "top", "shadow", "rim", "spark")} for x in t]

themes = []
for t in raw["themes"]:
    keys = ("id name subtitle rarity coinCost isDark pageBg surfaceBg surfaceBorder textPrimary textMuted "
            "accentBg accentText boardFrameOuter boardFrameInner cellLight cellAlt cellStroke subgridDivider "
            "hintOutline blossomCore blossomPetal ghostValidFill ghostValidStroke ghostInvalidFill clearPreviewGlow").split()
    o = {k: t[k] for k in keys}
    o["diamondCost"] = t.get("diamondCost")
    o["tiles"] = tiles(t["tiles"])
    themes.append(o)

palettes = [{"id": p["id"], "name": p["name"], "subtitle": p["subtitle"], "rarity": p["rarity"],
             "coinCost": p["coinCost"], "diamondCost": p.get("diamondCost"),
             "tiles": tiles(p["tiles"]) if p["tiles"] else None} for p in raw["palettes"]]
frames = [{"id": f["id"], "name": f["name"], "subtitle": f["subtitle"], "rarity": f["rarity"],
           "coinCost": f.get("coinCost"), "diamondCost": f.get("diamondCost"), "previewHex": f["previewHex"]}
          for f in raw["frames"]]

login = []
for l in raw["login"]:
    o = {"day": l["day"], "title": l["title"], "subtitle": l["subtitle"], "coins": l["coins"],
         "diamonds": l["diamonds"], "decorationTokens": l.get("decorationTokens", 0),
         "trialTheme": None, "trialHours": 0}
    ti = l.get("trialItem")
    if ti:
        if ti["category"] == "theme":
            o["trialTheme"], o["trialHours"] = ti["id"], ti["hours"]
        else:  # cosmetics not ported to the native build -> compensate with coins
            o["coins"] += 100
            o["subtitle"] += " (cosmetic trial -> +100 coins in mobile build)"
    login.append(o)

town = [{k: t.get(k) for k in ("id name tagline maxLevel upgradeCosts diamondCost coinsPerLevel "
                               "xpPerUpgrade roofColor wallColor category").split()} for t in raw["town"]]

json.dump({"themes": themes, "palettes": palettes, "frames": frames, "login": login, "town": town,
           "daily": raw["daily"], "weekly": raw["weekly"], "monthly": raw["monthly"],
           "milestones": raw["milestones"]}, open(out_dir + "/catalog.json", "w"), separators=(",", ":"))
json.dump(raw["pieces"], open(out_dir + "/pieces.json", "w"), separators=(",", ":"))
