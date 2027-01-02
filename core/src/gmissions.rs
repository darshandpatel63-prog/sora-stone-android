//! Per-game missions (daily / weekly / monthly), per-game daily challenge and "collect all".
//! Block puzzle keeps its own older mission system in `profile.rs`; everything else lives here.
//! State is small (`GameMissions`, stored inside the profile with `#[serde(default)]`).
//! Metrics starting with `max_` keep the best value, all others add up.
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};

/// (game id, display name)
pub const GAMES: &[(&str, &str)] = &[
    ("2048", "2048"),
    ("nm", "Number Merge"),
    ("chess", "Chess"),
    ("aero", "AeroFlock"),
    ("ludo", "Ludo"),
    ("isto", "ISTO"),
    ("snl", "Snakes & Ladders"),
    ("uno", "Color Cards"),
    ("bottle", "Bottle Flip"),
    ("gravity", "Gravity Flip"),
    ("runner", "Sora Runner 3D"),
    ("combat", "Combat Arena"),
    ("gomoku", "Five in a Row"),
    ("dots", "Dots & Boxes"),
    ("memory", "Memory Match"),
    ("checkers", "Checkers"),
    ("mancala", "Mancala"),
    ("sudoku", "Sudoku"),
    ("wordsearch", "Word Search"),
    ("carrom", "Carrom"),
    ("hockey", "Air Hockey"),
    ("pool", "Pool & Snooker"),
    ("sumo", "Sumo Arena"),
    ("sumocarrom", "Sumo Carrom"),
    ("golf", "Orbit Golf"),
];

/// period: 0 daily, 1 weekly, 2 monthly
struct Def {
    game: &'static str,
    period: u8,
    title: &'static str,
    metric: &'static str,
    target: i64,
    coins: i64,
    dia: i64,
}

macro_rules! d {
    ($g:expr, $p:expr, $t:expr, $m:expr, $n:expr, $c:expr, $d:expr) => {
        Def {
            game: $g,
            period: $p,
            title: $t,
            metric: $m,
            target: $n,
            coins: $c,
            dia: $d,
        }
    };
}

const DEFS: &[Def] = &[
    d!("2048", 0, "Play 2 rounds", "games", 2, 6, 0),
    d!("2048", 0, "Reach the 256 tile", "max_tile", 256, 8, 0),
    d!("2048", 0, "Score 2,500", "max_score", 2500, 10, 0),
    d!("2048", 1, "Play 10 rounds", "games", 10, 25, 0),
    d!("2048", 1, "Reach the 1024 tile", "max_tile", 1024, 35, 0),
    d!("2048", 2, "Reach the 2048 tile", "max_tile", 2048, 80, 1),
    d!("nm", 0, "Play 2 rounds", "games", 2, 6, 0),
    d!("nm", 0, "Score 1,000", "max_score", 1000, 8, 0),
    d!("nm", 0, "Make 30 merges", "merges", 30, 10, 0),
    d!("nm", 1, "Play 10 rounds", "games", 10, 25, 0),
    d!("nm", 1, "Score 10,000", "max_score", 10000, 35, 0),
    d!("nm", 2, "Score 50,000", "max_score", 50000, 80, 1),
    d!("chess", 0, "Finish 1 game", "games", 1, 6, 0),
    d!("chess", 0, "Win 1 game vs the bot", "wins", 1, 10, 0),
    d!("chess", 0, "Play 30 moves", "moves", 30, 8, 0),
    d!("chess", 1, "Win 4 games", "wins", 4, 35, 0),
    d!("chess", 1, "Finish 8 games", "games", 8, 25, 0),
    d!("chess", 2, "Win 15 games", "wins", 15, 90, 1),
    d!("aero", 0, "Fly 3 runs", "games", 3, 6, 0),
    d!("aero", 0, "Fly 300 m in one run", "max_dist", 300, 8, 0),
    d!("aero", 0, "Collect 40 coins", "coins", 40, 10, 0),
    d!("aero", 1, "Fly 15 runs", "games", 15, 25, 0),
    d!("aero", 1, "Fly 1,000 m in one run", "max_dist", 1000, 40, 0),
    d!("aero", 2, "Fly 2,500 m in one run", "max_dist", 2500, 90, 1),
    d!("ludo", 0, "Play 1 match", "games", 1, 6, 0),
    d!("ludo", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("ludo", 0, "Capture 3 tokens", "captures", 3, 8, 0),
    d!("ludo", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("ludo", 1, "Roll 20 sixes", "sixes", 20, 25, 0),
    d!("ludo", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("isto", 0, "Play 1 match", "games", 1, 6, 0),
    d!("isto", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("isto", 0, "Get 2 kills", "kills", 2, 8, 0),
    d!("isto", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("isto", 1, "Bring 12 tokens home", "home_tokens", 12, 25, 0),
    d!("isto", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("snl", 0, "Play 2 matches", "games", 2, 6, 0),
    d!("snl", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("snl", 0, "Climb 3 ladders", "ladders", 3, 8, 0),
    d!("snl", 1, "Win 6 matches", "wins", 6, 35, 0),
    d!("snl", 1, "Climb 25 ladders", "ladders", 25, 25, 0),
    d!("snl", 2, "Win 25 matches", "wins", 25, 90, 1),
    d!("uno", 0, "Play 1 round", "games", 1, 6, 0),
    d!("uno", 0, "Win 1 round", "wins", 1, 10, 0),
    d!("uno", 0, "Play 25 cards", "cards_played", 25, 8, 0),
    d!("uno", 1, "Win 5 rounds", "wins", 5, 35, 0),
    d!("uno", 1, "Call Last Card 5 times", "uno_calls", 5, 25, 0),
    d!("uno", 2, "Win 20 rounds", "wins", 20, 90, 1),
    d!("bottle", 0, "Land 5 flips", "landings", 5, 6, 0),
    d!("bottle", 0, "Get a 3 streak", "max_streak", 3, 8, 0),
    d!("bottle", 0, "Land 1 perfect flip", "perfects", 1, 10, 0),
    d!("bottle", 1, "Land 40 flips", "landings", 40, 30, 0),
    d!("bottle", 1, "Get an 8 streak", "max_streak", 8, 40, 0),
    d!("bottle", 2, "Get a 20 streak", "max_streak", 20, 90, 1),
    d!("gravity", 0, "Run 3 times", "games", 3, 6, 0),
    d!("gravity", 0, "Run 400 m in one go", "max_dist", 400, 8, 0),
    d!("gravity", 0, "Collect 30 coins", "coins", 30, 10, 0),
    d!("gravity", 1, "Run 15 times", "games", 15, 25, 0),
    d!(
        "gravity",
        1,
        "Run 1,500 m in one go",
        "max_dist",
        1500,
        40,
        0
    ),
    d!(
        "gravity",
        2,
        "Run 4,000 m in one go",
        "max_dist",
        4000,
        90,
        1
    ),
    d!("runner", 0, "Run 3 times", "games", 3, 6, 0),
    d!("runner", 0, "Run 500 m in one go", "max_dist", 500, 8, 0),
    d!(
        "runner",
        0,
        "Make 6 branch transfers",
        "transfers",
        6,
        10,
        0
    ),
    d!("runner", 1, "Run 15 times", "games", 15, 25, 0),
    d!(
        "runner",
        1,
        "Run 1,500 m in one go",
        "max_dist",
        1500,
        35,
        0
    ),
    d!(
        "runner",
        2,
        "Run 3,500 m in one go",
        "max_dist",
        3500,
        80,
        1
    ),
    d!("combat", 0, "Play 2 matches", "games", 2, 6, 0),
    d!("combat", 0, "Defeat 10 fighters", "kills", 10, 8, 0),
    d!("combat", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("combat", 1, "Defeat 80 fighters", "kills", 80, 30, 0),
    d!("combat", 1, "Win 6 matches", "wins", 6, 35, 0),
    d!(
        "combat",
        2,
        "Defeat 20 in one match",
        "max_kills",
        20,
        80,
        1
    ),
    d!("gomoku", 0, "Play 1 match", "games", 1, 6, 0),
    d!("gomoku", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("gomoku", 0, "Place 40 stones", "stones", 40, 8, 0),
    d!("gomoku", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!(
        "gomoku",
        1,
        "Win in 15 moves or less",
        "quick_wins",
        1,
        25,
        0
    ),
    d!("gomoku", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("dots", 0, "Play 1 match", "games", 1, 6, 0),
    d!("dots", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("dots", 0, "Claim 10 boxes", "boxes", 10, 8, 0),
    d!("dots", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("dots", 1, "Claim 80 boxes", "boxes", 80, 25, 0),
    d!("dots", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("memory", 0, "Play 1 match", "games", 1, 6, 0),
    d!("memory", 0, "Find 8 pairs", "pairs", 8, 8, 0),
    d!("memory", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("memory", 1, "Find 80 pairs", "pairs", 80, 25, 0),
    d!("memory", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("memory", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("checkers", 0, "Play 1 match", "games", 1, 6, 0),
    d!("checkers", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("checkers", 0, "Capture 8 pieces", "captures", 8, 8, 0),
    d!("checkers", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("checkers", 1, "Crown 10 kings", "kings", 10, 25, 0),
    d!("checkers", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("mancala", 0, "Play 1 match", "games", 1, 6, 0),
    d!("mancala", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("mancala", 0, "Collect 30 seeds", "seeds", 30, 8, 0),
    d!("mancala", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("mancala", 1, "Collect 250 seeds", "seeds", 250, 25, 0),
    d!("mancala", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("sudoku", 0, "Play 1 puzzle", "games", 1, 6, 0),
    d!("sudoku", 0, "Place 30 correct numbers", "numbers", 30, 8, 0),
    d!("sudoku", 0, "Solve a 6x6 or 9x9 puzzle", "wins", 1, 10, 0),
    d!(
        "sudoku",
        1,
        "Place 300 correct numbers",
        "numbers",
        300,
        25,
        0
    ),
    d!("sudoku", 1, "Solve 5 puzzles", "wins", 5, 35, 0),
    d!("sudoku", 2, "Solve 20 puzzles", "wins", 20, 90, 1),
    d!("wordsearch", 0, "Play 1 puzzle", "games", 1, 6, 0),
    d!("wordsearch", 0, "Find 15 words", "words", 15, 8, 0),
    d!(
        "wordsearch",
        0,
        "Finish a 10x10 or bigger grid",
        "wins",
        1,
        10,
        0
    ),
    d!("wordsearch", 1, "Find 200 words", "words", 200, 25, 0),
    d!("wordsearch", 1, "Finish 5 big grids", "wins", 5, 35, 0),
    d!("wordsearch", 2, "Finish 20 big grids", "wins", 20, 90, 1),
    d!("carrom", 0, "Play 1 match", "games", 1, 6, 0),
    d!("carrom", 0, "Score 10 points", "points", 10, 8, 0),
    d!("carrom", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("carrom", 1, "Score 120 points", "points", 120, 25, 0),
    d!("carrom", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("carrom", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("hockey", 0, "Play 1 match", "games", 1, 6, 0),
    d!("hockey", 0, "Score 5 goals", "points", 5, 8, 0),
    d!("hockey", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("hockey", 1, "Score 60 goals", "points", 60, 25, 0),
    d!("hockey", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("hockey", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("pool", 0, "Play 1 match", "games", 1, 6, 0),
    d!("pool", 0, "Pot or score 10", "points", 10, 8, 0),
    d!("pool", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("pool", 1, "Pot or score 120", "points", 120, 25, 0),
    d!("pool", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("pool", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("sumo", 0, "Play 1 match", "games", 1, 6, 0),
    d!("sumo", 0, "Push out 3 wrestlers", "points", 3, 8, 0),
    d!("sumo", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("sumo", 1, "Push out 40 wrestlers", "points", 40, 25, 0),
    d!("sumo", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("sumo", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("sumocarrom", 0, "Play 1 match", "games", 1, 6, 0),
    d!("sumocarrom", 0, "Knock off 3 coins", "points", 3, 8, 0),
    d!("sumocarrom", 0, "Win 1 match", "wins", 1, 10, 0),
    d!("sumocarrom", 1, "Knock off 40 coins", "points", 40, 25, 0),
    d!("sumocarrom", 1, "Win 5 matches", "wins", 5, 35, 0),
    d!("sumocarrom", 2, "Win 20 matches", "wins", 20, 90, 1),
    d!("golf", 0, "Play 1 round", "games", 1, 6, 0),
    d!("golf", 0, "Sink 5 holes", "points", 5, 8, 0),
    d!("golf", 0, "Win 1 round", "wins", 1, 10, 0),
    d!("golf", 1, "Sink 100 holes", "points", 100, 25, 0),
    d!("golf", 1, "Win 5 rounds", "wins", 5, 35, 0),
    d!("golf", 2, "Win 20 rounds", "wins", 20, 90, 1),
];

/// Daily challenge: (game, text, metric, base target, per-weekday step).
const DAILY: &[(&str, &str, &str, i64, i64)] = &[
    ("2048", "Reach the {} tile", "max_tile", 256, 256),
    ("nm", "Score {} in one round", "max_score", 800, 400),
    ("chess", "Win {} game vs the bot", "wins", 1, 0),
    ("aero", "Fly {} m in one run", "max_dist", 200, 60),
    ("ludo", "Win {} match", "wins", 1, 0),
    ("isto", "Win {} match", "wins", 1, 0),
    ("snl", "Win {} match", "wins", 1, 0),
    ("uno", "Win {} round", "wins", 1, 0),
    ("bottle", "Get a streak of {}", "max_streak", 3, 1),
    ("gravity", "Run {} m in one go", "max_dist", 300, 100),
    ("runner", "Run {} m in one go", "max_dist", 400, 100),
    (
        "combat",
        "Defeat {} fighters in one match",
        "max_kills",
        4,
        1,
    ),
    ("gomoku", "Win {} match", "wins", 1, 0),
    ("dots", "Win {} match", "wins", 1, 0),
    ("memory", "Win {} match", "wins", 1, 0),
    ("checkers", "Win {} match", "wins", 1, 0),
    ("mancala", "Win {} match", "wins", 1, 0),
    ("sudoku", "Win {} match", "wins", 1, 0),
    ("wordsearch", "Win {} match", "wins", 1, 0),
    ("carrom", "Win {} match", "wins", 1, 0),
    ("hockey", "Win {} match", "wins", 1, 0),
    ("pool", "Win {} match", "wins", 1, 0),
    ("sumo", "Win {} match", "wins", 1, 0),
    ("sumocarrom", "Win {} match", "wins", 1, 0),
    ("golf", "Win {} match", "wins", 1, 0),
];
pub const DAILY_COINS: i64 = 12;

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct GameMissions {
    keys: [String; 3],
    prog: BTreeMap<String, i64>,
    claimed: BTreeSet<String>,
    daily_done: BTreeSet<String>,
    daily_date: String,
    pub daily_streak: u32,
    daily_last: String,
}

fn civil_days(date: &str) -> i64 {
    let p: Vec<i64> = date.split('-').filter_map(|x| x.parse().ok()).collect();
    if p.len() != 3 {
        return 0;
    }
    let (mut y, m, d) = (p[0], p[1], p[2]);
    if m <= 2 {
        y -= 1;
    }
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let mp = (m + 9) % 12;
    let doy = (153 * mp + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn period_key(date: &str, p: u8) -> String {
    match p {
        0 => date.to_string(),
        1 => format!("w{}", (civil_days(date) + 3).div_euclid(7)),
        _ => date.get(..7).unwrap_or(date).to_string(),
    }
}

fn pc(p: u8) -> &'static str {
    ["d", "w", "m"][(p as usize).min(2)]
}

fn task_id(d: &Def, idx: usize) -> String {
    format!("{}.{}", d.game, idx)
}

impl GameMissions {
    pub fn rollover(&mut self, date: &str) {
        for p in 0..3u8 {
            let k = period_key(date, p);
            if self.keys[p as usize] != k {
                self.keys[p as usize] = k;
                let pre = format!("{}:", pc(p));
                self.prog.retain(|key, _| !key.starts_with(&pre));
                self.claimed.retain(|key| !key.starts_with(&pre));
            }
        }
        if self.daily_date != date {
            self.daily_date = date.to_string();
            self.daily_done.clear();
            self.prog.retain(|k, _| !k.starts_with("dm:"));
        }
    }

    /// Adds `n` to a metric of `game` (or keeps the max for `max_*` metrics) for all three periods.
    pub fn event(&mut self, game: &str, metric: &str, n: i64) {
        if n <= 0 {
            return;
        }
        let is_max = metric.starts_with("max_");
        for (idx, d) in DEFS.iter().enumerate() {
            if d.game == game && d.metric == metric {
                let k = format!("{}:{}", pc(d.period), task_id(d, idx));
                let e = self.prog.entry(k).or_insert(0);
                *e = if is_max { (*e).max(n) } else { *e + n };
            }
        }
        let dk = format!("dm:{}.{}", game, metric);
        let e = self.prog.entry(dk).or_insert(0);
        *e = if is_max { (*e).max(n) } else { *e + n };
    }

    fn daily_target(&self, g: &(&str, &str, &str, i64, i64), date: &str) -> i64 {
        let wd = (civil_days(date) + 4).rem_euclid(7);
        g.3 + g.4 * (wd % 4)
    }

    /// Checks daily challenges; returns coins to pay for newly completed ones (game ids).
    pub fn check_daily(&mut self, date: &str) -> Vec<String> {
        let mut done = vec![];
        for g in DAILY {
            if self.daily_done.contains(g.0) {
                continue;
            }
            let have = self
                .prog
                .get(&format!("dm:{}.{}", g.0, g.2))
                .copied()
                .unwrap_or(0);
            if have >= self.daily_target(g, date) {
                self.daily_done.insert(g.0.to_string());
                done.push(g.0.to_string());
            }
        }
        if !done.is_empty() && self.daily_last != date {
            let yesterday = {
                let dd = civil_days(date) - 1;
                dd == civil_days(&self.daily_last)
            };
            self.daily_streak = if yesterday { self.daily_streak + 1 } else { 1 };
            self.daily_last = date.to_string();
        }
        done
    }

    pub fn clear_daily_metrics(&mut self) {
        self.prog.retain(|k, _| !k.starts_with("dm:"));
    }

    fn claimable(&self, game: &str, period: Option<u8>) -> Vec<(String, i64, i64)> {
        let mut out = vec![];
        for (idx, d) in DEFS.iter().enumerate() {
            if (game != "all" && d.game != game) || period.is_some_and(|p| p != d.period) {
                continue;
            }
            let k = format!("{}:{}", pc(d.period), task_id(d, idx));
            let have = self.prog.get(&k).copied().unwrap_or(0);
            if have >= d.target && !self.claimed.contains(&k) {
                out.push((k, d.coins, d.dia));
            }
        }
        out
    }

    /// Claims everything claimable for `game` ("all" = every game) and period (None = every period).
    pub fn claim(&mut self, game: &str, period: Option<u8>, id: Option<&str>) -> (i64, i64, u32) {
        let (mut c, mut dm, mut n) = (0, 0, 0);
        for (k, coins, dia) in self.claimable(game, period) {
            if id.is_some_and(|i| !k.ends_with(&format!(":{}", i))) {
                continue;
            }
            self.claimed.insert(k);
            c += coins;
            dm += dia;
            n += 1;
        }
        (c, dm, n)
    }

    pub fn view(&self, date: &str) -> Value {
        let mut tasks = vec![];
        for (idx, d) in DEFS.iter().enumerate() {
            let k = format!("{}:{}", pc(d.period), task_id(d, idx));
            let have = self.prog.get(&k).copied().unwrap_or(0).min(d.target);
            tasks.push(json!({
                "id": task_id(d, idx), "game": d.game, "period": d.period, "title": d.title,
                "progress": have, "target": d.target, "coins": d.coins, "dia": d.dia,
                "claimed": self.claimed.contains(&k),
            }));
        }
        let daily: Vec<Value> = DAILY
            .iter()
            .map(|g| {
                let t = self.daily_target(g, date);
                let have = self
                    .prog
                    .get(&format!("dm:{}.{}", g.0, g.2))
                    .copied()
                    .unwrap_or(0)
                    .min(t);
                json!({"game": g.0, "text": g.1.replace("{}", &t.to_string()), "progress": have,
                       "target": t, "done": self.daily_done.contains(g.0), "coins": DAILY_COINS})
            })
            .collect();
        let games: Vec<Value> = GAMES
            .iter()
            .map(|(id, name)| {
                json!({"id": id, "name": name, "claimable": self.claimable(id, None).len()})
            })
            .collect();
        json!({"tasks": tasks, "daily": daily, "games": games, "streak": self.daily_streak,
               "claimableAll": self.claimable("all", None).len()})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn events_claim_and_rollover() {
        let mut m = GameMissions::default();
        m.rollover("2026-12-21");
        m.event("ludo", "wins", 1);
        m.event("ludo", "games", 1);
        let (c, _, n) = m.claim("ludo", None, None);
        assert!(n >= 2 && c >= 16);
        assert_eq!(m.claim("ludo", None, None).2, 0);
        m.rollover("2026-12-22");
        m.event("ludo", "wins", 1);
        assert!(m.claim("ludo", Some(0), None).2 >= 1);
    }

    #[test]
    fn max_metrics_keep_best_and_daily_completes() {
        let mut m = GameMissions::default();
        m.rollover("2026-12-21");
        m.event("bottle", "max_streak", 2);
        m.event("bottle", "max_streak", 9);
        m.event("bottle", "max_streak", 4);
        assert_eq!(m.prog.get("dm:bottle.max_streak"), Some(&9));
        assert!(m.check_daily("2026-12-21").contains(&"bottle".to_string()));
        assert!(m.check_daily("2026-12-21").is_empty());
        assert_eq!(m.daily_streak, 1);
    }

    #[test]
    fn week_keys_change_weekly() {
        assert_ne!(period_key("2026-12-21", 1), period_key("2026-12-28", 1));
        assert_eq!(period_key("2026-12-21", 1), period_key("2026-12-22", 1));
    }
}
