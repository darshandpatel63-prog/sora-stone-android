//! Shared-board / shared-table turn games (Ludo, ISTO, Snakes & Ladders, Color Cards, and the
//! board games such as Five in a Row).
//!
//! Every game is a pure, deterministic rules engine behind the `Engine` trait. The host phone owns the
//! one authoritative engine; other phones only send actions and render `view(seat)`.
//! The Android UI never contains rules.
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};

pub mod carrom;
pub mod checkers;
pub mod dots;
pub mod golf;
pub mod gomoku;
pub mod hockey;
pub mod isto;
pub mod ludo;
pub mod mancala;
pub mod memory;
pub mod pool;
pub mod snl;
pub mod sudoku;
pub mod sumo;
pub mod sumocarrom;
pub mod uno;
pub mod wordsearch;

pub trait Engine: Send {
    /// "ludo" | "isto" | "snl" | "uno"
    fn id(&self) -> &'static str;
    fn seats(&self) -> usize;
    /// Seat that must act now; None when the game is over.
    fn current(&self) -> Option<usize>;
    /// Apply one action of `seat`. Err(msg) when illegal / out of turn (state MUST stay unchanged).
    /// Ok(events) = ordered list of small JSON events the UI animates / plays sounds for.
    fn act(&mut self, seat: usize, action: &Value) -> Result<Vec<Value>, String>;
    /// JSON view for a seat. `seat < 0` = public / spectator view (never leaks hidden info such as UNO hands).
    fn view(&self, seat: i32) -> Value;
    /// The AI picks ONE action for the seat returned by `current()`. level 1 easy · 2 normal · 3 expert.
    /// Must always return a LEGAL action when the game is not over (so the host can loop `ai` → `act`).
    fn ai(&mut self, level: u8) -> Option<Value>;
    fn winner(&self) -> Option<usize>;
    /// Static drawing data (board cells, snakes, ladders ...). Cached by the UI. Must not depend on game state.
    fn geometry(&self) -> Value;
    /// Human readable rule lines shown BEFORE the match (profile summary). English, short, <= 60 chars each.
    fn rules(&self) -> Vec<String>;
    /// Per-seat counters for missions after the game ends, e.g. {"captures":2,"sixes":5,"won":1}.
    fn stats(&self, seat: usize) -> Value;
    /// True once a player took back a move; such a match pays only the loss reward.
    fn assisted(&self) -> bool {
        false
    }
    /// One frame of a game where everybody moves at once; None for the turn games.
    fn tick(&mut self, _dt: f64, _input: &Value) -> Option<Value> {
        None
    }
    /// Gives a puzzle more hints (board games count theirs in the session).
    fn add_hints(&mut self, _n: u32) {}
}

/// Puzzles write hints into the grid; the other games only point at a move.
pub fn is_puzzle(game: &str) -> bool {
    game == "sudoku" || game == "wordsearch"
}

/// Free hints per match; each rewarded ad adds the same number again.
pub fn hint_pack(game: &str) -> u32 {
    if is_puzzle(game) {
        3
    } else {
        1
    }
}

// ------------------------------------------------------------------ shared helpers of the board games

/// Integer option from `cfg.opts`.
pub(crate) fn opt_i64(cfg: &Value, key: &str, def: i64) -> i64 {
    cfg.get("opts")
        .and_then(|o| o.get(key))
        .and_then(|x| x.as_i64())
        .unwrap_or(def)
}

pub(crate) fn opt_bool(cfg: &Value, key: &str) -> bool {
    cfg.get("opts")
        .and_then(|o| o.get(key))
        .and_then(|x| x.as_bool())
        .unwrap_or(false)
}

pub(crate) fn seed(cfg: &Value) -> u32 {
    cfg.get("seed").and_then(|x| x.as_u64()).unwrap_or(1) as u32
}

/// A board index from an action, checked against the board length.
pub(crate) fn arg_index(a: &Value, key: &str, len: usize) -> Result<usize, String> {
    match a.get(key).and_then(|x| x.as_u64()) {
        Some(i) if (i as usize) < len => Ok(i as usize),
        _ => Err("bad move".into()),
    }
}

/// Keeps the last positions for undo.
pub(crate) fn remember<T: Clone>(hist: &mut Vec<T>, st: &T) {
    if hist.len() >= 60 {
        hist.remove(0);
    }
    hist.push(st.clone());
}

pub fn create(game: &str, cfg: &Value) -> Result<Box<dyn Engine>, String> {
    match game {
        "ludo" => Ok(Box::new(ludo::Ludo::new(cfg)?)),
        "isto" => Ok(Box::new(isto::Isto::new(cfg)?)),
        "snl" => Ok(Box::new(snl::Snl::new(cfg)?)),
        "uno" => Ok(Box::new(uno::Uno::new(cfg)?)),
        "gomoku" => Ok(Box::new(gomoku::Gomoku::new(cfg)?)),
        "dots" => Ok(Box::new(dots::Dots::new(cfg)?)),
        "memory" => Ok(Box::new(memory::Memory::new(cfg)?)),
        "checkers" => Ok(Box::new(checkers::Checkers::new(cfg)?)),
        "mancala" => Ok(Box::new(mancala::Mancala::new(cfg)?)),
        "sudoku" => Ok(Box::new(sudoku::Sudoku::new(cfg)?)),
        "wordsearch" => Ok(Box::new(wordsearch::WordSearch::new(cfg)?)),
        "carrom" => Ok(Box::new(carrom::Carrom::new(cfg)?)),
        "hockey" => Ok(Box::new(hockey::Hockey::new(cfg)?)),
        "pool" => Ok(Box::new(pool::Pool::new(cfg)?)),
        "sumo" => Ok(Box::new(sumo::Sumo::new(cfg)?)),
        "sumocarrom" => Ok(Box::new(sumocarrom::SumoCarrom::new(cfg)?)),
        "golf" => Ok(Box::new(golf::Golf::new(cfg)?)),
        _ => Err("unknown game".into()),
    }
}

// ------------------------------------------------------------------ cosmetics + save (shared by all table games)

pub const GAMES: &[&str] = &[
    "ludo",
    "isto",
    "snl",
    "uno",
    "gomoku",
    "dots",
    "memory",
    "checkers",
    "mancala",
    "sudoku",
    "wordsearch",
    "carrom",
    "hockey",
    "pool",
    "sumo",
    "sumocarrom",
    "golf",
];
/// Reward policy: tight. Win vs AI pays by level, a loss pays 1; capped per day. Rooms/pass-and-play pay nothing.
pub const DAILY_COIN_CAP: i64 = 100;

const CAT_NAMES: [[&str; 3]; 17] = [
    ["Tokens", "Boards", "Dice"],
    ["Tokens", "Boards", "Cowries"],
    ["Tokens", "Boards", "Dice"],
    ["Card backs", "Tables", "Avatars"],
    ["Stones", "Boards", "Highlights"],
    ["Markers", "Boards", "Highlights"],
    ["Card backs", "Tables", "Highlights"],
    ["Pieces", "Boards", "Highlights"],
    ["Seeds", "Boards", "Highlights"],
    ["Digits", "Boards", "Highlights"],
    ["Letters", "Boards", "Highlights"],
    ["Strikers", "Boards", "Coins"],
    ["Mallets", "Tables", "Pucks"],
    ["Cues", "Tables", "Cue balls"],
    ["Wrestlers", "Rings", "Dash glow"],
    ["Strikers", "Boards", "Coins"],
    ["Balls", "Courses", "Trails"],
];
const ITEM_NAMES: [[&str; 5]; 3] = [
    ["Classic", "Jungle", "Neon", "Royal", "Dragon"],
    ["Plain", "Wood", "Ocean", "Space", "Festival"],
    ["Bone", "Candy", "Ruby", "Gold", "Galaxy"],
];
const ITEM_COLORS: [[(&str, &str); 5]; 3] = [
    [
        ("#e8b04a", "#b8801e"),
        ("#58b368", "#2f7a43"),
        ("#33e0ff", "#a24dff"),
        ("#b5389b", "#ffcf4a"),
        ("#ff5d3a", "#ffb03a"),
    ],
    [
        ("#f1e6cc", "#d7c59a"),
        ("#b98a58", "#8a5f33"),
        ("#3aa7d6", "#1b6f99"),
        ("#241b4d", "#6c4bd8"),
        ("#ff8a3d", "#e0457b"),
    ],
    [
        ("#f4ecd8", "#cdbf9b"),
        ("#ff8fb3", "#ffd1e1"),
        ("#d6264b", "#ff7a93"),
        ("#e8b923", "#fff0a8"),
        ("#5a3fd6", "#35e0d0"),
    ],
];

pub struct Item {
    pub id: String,
    pub game: &'static str,
    pub cat: usize,
    pub idx: usize,
    pub name: String,
    pub rarity: u8,
    pub coins: i64,
    pub diamonds: i64,
    pub c1: &'static str,
    pub c2: &'static str,
}

pub fn items() -> Vec<Item> {
    let mut v = vec![];
    for (gi, g) in GAMES.iter().enumerate() {
        for cat in 0..3 {
            for idx in 0..5 {
                let (coins, diamonds) = match idx {
                    0 => (0, 0),
                    1 => (120, 0),
                    2 => (300, 0),
                    3 => (700, 0),
                    _ => (0, 40 + 10 * cat as i64),
                };
                v.push(Item {
                    id: format!("{}.{}.{}", g, cat, idx),
                    game: g,
                    cat,
                    idx,
                    name: format!("{} {}", ITEM_NAMES[cat][idx], CAT_NAMES[gi][cat]),
                    rarity: [0, 0, 1, 2, 3][idx],
                    coins,
                    diamonds,
                    c1: ITEM_COLORS[cat][idx].0,
                    c2: ITEM_COLORS[cat][idx].1,
                });
            }
        }
    }
    v
}

pub fn price(id: &str) -> Option<(i64, i64)> {
    items()
        .into_iter()
        .find(|i| i.id == id)
        .map(|i| (i.coins, i.diamonds))
}

pub fn catalog_json() -> Value {
    json!({
        "games": GAMES.iter().enumerate().map(|(gi, g)| json!({"id": g, "cats": CAT_NAMES[gi]})).collect::<Vec<_>>(),
        "items": items().iter().map(|i| json!({"id":i.id,"game":i.game,"cat":i.cat,"idx":i.idx,"name":i.name,
            "rarity":i.rarity,"coins":i.coins,"diamonds":i.diamonds,"c1":i.c1,"c2":i.c2})).collect::<Vec<_>>(),
    })
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct TableSave {
    pub owned: BTreeSet<String>,
    /// "ludo.0" -> equipped item index
    pub equipped: BTreeMap<String, usize>,
    /// game -> [played, won]
    pub stats: BTreeMap<String, [u32; 2]>,
    pub paid_date: String,
    pub paid_today: i64,
}

impl TableSave {
    pub fn from_json(s: &str) -> (TableSave, bool) {
        if s.trim().is_empty() {
            return (TableSave::default(), false);
        }
        match serde_json::from_str::<TableSave>(s) {
            Ok(t) => (t, false),
            Err(_) => (TableSave::default(), true),
        }
    }
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }
    pub fn owns(&self, id: &str) -> bool {
        id.ends_with(".0") || self.owned.contains(id)
    }
}

#[cfg(test)]
mod cosmetic_tests {
    use super::*;
    #[test]
    fn legendary_is_diamonds_only_and_ids_unique() {
        let it = items();
        let n = GAMES.len() * 15;
        assert_eq!(it.len(), n);
        let mut ids: Vec<_> = it.iter().map(|i| i.id.clone()).collect();
        ids.sort();
        ids.dedup();
        assert_eq!(ids.len(), n);
        for i in &it {
            if i.rarity == 3 {
                assert!(i.diamonds > 0 && i.coins == 0);
            } else {
                assert!(i.diamonds == 0);
            }
        }
        assert!(TableSave::default().owns("ludo.1.0"));
    }
}
