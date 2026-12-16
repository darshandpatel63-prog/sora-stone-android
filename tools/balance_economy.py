#!/usr/bin/env python3
"""Native-build economy balance. Rewrites tasks / ladders / login rewards / town in
core/data/catalog.json (idempotent). Run after tools/shape_catalog.py.

Design goals: early missions are quick and pay a little; rewards stay SMALL and targets grow
geometrically, so players cannot farm coins by playing long; diamonds are rare; rewarded ads
stay meaningful."""
import json, sys

path = sys.argv[1] if len(sys.argv) > 1 else "core/data/catalog.json"
cat = json.load(open(path))

def task(id, title, period, metric, target, coins, dia):
    return {"id": id, "title": title, "period": period, "metric": metric, "target": target,
            "progress": 0, "rewardCoins": coins, "rewardDiamonds": dia, "claimed": False}

cat["daily"] = [
    task("d_place_40", "Place 40 Blocks on the Board", "daily", "blocks_placed", 40, 12, 0),
    task("d_clear_10", "Clear 10 Rows, Columns or 3×3 Boxes", "daily", "lines_cleared", 10, 18, 0),
    task("d_combo_3", "Trigger 3 Multi-Line Combos", "daily", "multi_clears", 3, 22, 1),
    task("d_skill_2", "Use 2 Gameplay Skills (💣 / ⚡ / 🌈 / 🔨)", "daily", "skills_used", 2, 12, 0),
    task("d_score_1500", "Score 1,500 Points Today", "daily", "score_points", 1500, 22, 0),
]
cat["weekly"] = [
    task("w_clear_60", "Clear 60 Lines or Boxes", "weekly", "lines_cleared", 60, 70, 1),
    task("w_combos_15", "Trigger 15 Multi-Line Combos", "weekly", "multi_clears", 15, 70, 1),
    task("w_runs_8", "Finish 8 Runs", "weekly", "runs_completed", 8, 50, 0),
    task("w_login_5", "Log in on 5 Days", "weekly", "login_days", 5, 50, 1),
]
cat["monthly"] = [
    task("m_lines_400", "Clear 400 Lines This Month", "monthly", "lines_cleared", 400, 220, 2),
    task("m_runs_40", "Finish 40 Runs", "monthly", "runs_completed", 40, 180, 2),
    task("m_score_30000", "Score 30,000 Points", "monthly", "score_points", 30000, 260, 3),
]

def lad(id, title, metric, first, coins):
    return {"id": id, "title": title, "metric": metric, "lifetimeProgress": 0, "stage": 1,
            "baseTarget": first, "stepIncrement": max(1, first // 4), "nextMilestone": first,
            "baseCoinReward": coins, "diamondEveryStages": 5, "diamondReward": 1}

cat["milestones"] = [
    lad("lad_score", "Earn Gameplay Points", "score_points", 600, 10),
    lad("lad_blocks", "Place Puzzle Blocks", "blocks_placed", 120, 8),
    lad("lad_lines", "Clear Rows, Columns & Boxes", "lines_cleared", 30, 12),
    lad("lad_combos", "Master Multi-Line Combos", "multi_clears", 8, 14),
    lad("lad_skills", "Use Tactical Skills", "skills_used", 8, 10),
]

coins = [20, 25, 30, 35, 40, 50, 80]
dias = [0, 0, 1, 0, 1, 0, 2]
for i, d in enumerate(cat["login"]):
    d["coins"] = coins[i]
    d["diamonds"] = dias[i]
    d["decorationTokens"] = 0
    d["subtitle"] = d["subtitle"].split(" (cosmetic")[0]
    if d.get("trialTheme"):
        d["trialHours"] = 24
cat["login"][0]["subtitle"] = "Welcome gift"

cat.pop("town", None)  # the Village feature was removed in the native build
json.dump(cat, open(path, "w"), separators=(",", ":"))
print("economy balanced:", path)
