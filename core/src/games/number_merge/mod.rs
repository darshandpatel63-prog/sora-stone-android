//! Number Merge Chain (EVEN numbers only) – trace a path over equal neighbouring numbers (8 directions), release to
//! merge them into ONE tile holding their sum. Gravity + refill follow. No A–F stages: values grow
//! only through play and are displayed with data-driven unit suffixes (K, L, M, Cr, B …).
//!
//! State is persisted in its own versioned namespace (`sora_stone_numbermerge_v1`).

pub mod board;
pub mod format;
#[cfg(test)]
mod tests;

use crate::rng::Rng;
use board::*;
use format::format_value;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

pub const SAVE_VERSION: u32 = 2;
pub const MAX_UNDO: usize = 10;
pub const THEMES: u32 = 6;
pub const PALETTES: u32 = 3;
pub const STICKERS: u32 = 6;
pub const EFFECTS: u32 = 4;
/// A new record tile at or above this value triggers one interstitial (natural break after the merge).
pub const BIG_BLOCK_INTERSTITIAL_MIN: u64 = 1000;

/// Target ladder (raw values). Numeric milestones only – never letters.
const TARGETS: [u64; 21] = [
    8,
    16,
    32,
    64,
    128,
    256,
    512,
    1_000,
    2_000,
    5_000,
    10_000,
    50_000,
    100_000,
    500_000,
    1_000_000,
    10_000_000,
    100_000_000,
    1_000_000_000,
    10_000_000_000,
    100_000_000_000,
    1_000_000_000_000,
];

pub fn target_value(idx: usize) -> u64 {
    if idx < TARGETS.len() {
        TARGETS[idx]
    } else {
        let mut v = TARGETS[TARGETS.len() - 1];
        for _ in TARGETS.len()..=idx {
            v = v.saturating_mul(10);
        }
        v
    }
}

/// Spawn weights by the highest tile the player has reached. One table, easy to tune.
pub fn spawn_weights(highest: u64) -> &'static [(u64, u32)] {
    // EVEN numbers only: odd tiles are hard to combine, so the board never contains them.
    match highest {
        0..=15 => &[(2, 80), (4, 20)],
        16..=63 => &[(2, 65), (4, 30), (8, 5)],
        64..=255 => &[(2, 50), (4, 35), (8, 12), (16, 3)],
        256..=999 => &[(2, 35), (4, 35), (8, 20), (16, 8), (32, 2)],
        1_000..=99_999 => &[(2, 25), (4, 30), (8, 22), (16, 13), (32, 7), (64, 3)],
        _ => &[
            (2, 15),
            (4, 25),
            (8, 22),
            (16, 16),
            (32, 12),
            (64, 7),
            (128, 3),
        ],
    }
}

/// Score multiplier by group size (kept in one place).
pub fn combo_multiplier(size: usize) -> u64 {
    match size {
        0..=2 => 1,
        3 => 2,
        4 => 3,
        5 => 4,
        6 => 6,
        7 => 8,
        8 => 10,
        n => 10 + (n as u64 - 8) * 2,
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Settings {
    pub theme: u32,
    pub palette: u32,
    pub sticker: u32,
    pub effect: u32,
    pub sound: bool,
    pub haptics: bool,
    pub reduced_motion: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            theme: 0,
            palette: 0,
            sticker: 0,
            effect: 0,
            sound: true,
            haptics: true,
            reduced_motion: false,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Charges {
    pub undo: u32,
    pub hint: u32,
    pub shuffle: u32,
    pub remove: u32,
    pub bomb: u32,
    pub swap2: u32,
    pub swap4: u32,
}

impl Default for Charges {
    fn default() -> Self {
        Charges {
            undo: 2,
            hint: 3,
            shuffle: 1,
            remove: 1,
            bomb: 1,
            swap2: 2,
            swap4: 2,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
pub struct Snap {
    board: Vec<u64>,
    score: u64,
    merges: u32,
    run_max: u64,
    target_idx: usize,
    rng: u32,
}

/// What happened when the board settled (for animation).
#[derive(Clone, Debug, Default)]
pub struct Settled {
    pub before: Vec<u64>,
    pub removed: Vec<usize>,
    pub falls: Vec<(usize, usize, u64)>,
    /// (cell, value, drop distance in rows)
    pub spawns: Vec<(usize, u64, usize)>,
}

#[derive(Clone, Debug)]
pub struct Commit {
    pub settled: Settled,
    pub anchor: usize,
    pub value: u64,
    pub size: usize,
    pub gained: u64,
    pub new_max: bool,
    pub targets: Vec<u64>,
    pub suffix_intro: Option<String>,
    pub over: bool,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct NumberMerge {
    pub version: u32,
    pub board: Vec<u64>,
    pub score: u64,
    pub best_score: u64,
    pub merges: u32,
    pub run_max: u64,
    pub best_max: u64,
    pub target_idx: usize,
    pub targets_done: u32,
    pub over: bool,
    pub rng: u32,
    pub undo: Vec<Snap>,
    pub charges: Charges,
    pub largest_group: u32,
    pub best_combo: u32,
    pub rounds: u32,
    pub seen_suffixes: Vec<String>,
    pub settings: Settings,
    #[serde(skip)]
    pub hint: Option<Vec<usize>>,
    #[serde(skip)]
    pub tool: String,
    #[serde(skip)]
    pub sel: Vec<usize>,
}

impl Default for NumberMerge {
    fn default() -> Self {
        let mut g = NumberMerge {
            version: SAVE_VERSION,
            board: vec![0; CELLS],
            score: 0,
            best_score: 0,
            merges: 0,
            run_max: 0,
            best_max: 0,
            target_idx: 0,
            targets_done: 0,
            over: false,
            rng: 0x4e4d_0001,
            undo: Vec::new(),
            charges: Charges::default(),
            largest_group: 0,
            best_combo: 0,
            rounds: 0,
            seen_suffixes: Vec::new(),
            settings: Settings::default(),
            hint: None,
            tool: String::new(),
            sel: Vec::new(),
        };
        g.new_game(0x4e4d_0001);
        g
    }
}

pub fn board_of(v: &[u64]) -> Board {
    let mut b = [0u64; CELLS];
    for (i, x) in v.iter().take(CELLS).enumerate() {
        b[i] = *x;
    }
    b
}

impl NumberMerge {
    /// Corrupt or invalid data falls back to a fresh game (second value = recovery happened).
    pub fn from_json(saved: &str, seed: u32) -> (NumberMerge, bool) {
        if saved.trim().is_empty() {
            let mut g = NumberMerge::default();
            g.new_game(seed);
            return (g, false);
        }
        match serde_json::from_str::<NumberMerge>(saved) {
            Ok(mut g)
                if g.board.len() == CELLS
                    && g.board.iter().any(|&v| v != 0)
                    && g.undo.iter().all(|u| u.board.len() == CELLS) =>
            {
                if g.version < SAVE_VERSION || g.board.iter().any(|v| v % 2 == 1) {
                    // older builds had odd tiles: start a fresh even-only board, keep records/settings
                    g.new_game(seed);
                }
                g.version = SAVE_VERSION;
                g.undo.truncate(MAX_UNDO);
                g.settings.theme %= THEMES;
                g.settings.palette %= PALETTES;
                g.settings.sticker %= STICKERS;
                g.settings.effect %= EFFECTS;
                (g, false)
            }
            _ => {
                let mut g = NumberMerge::default();
                g.new_game(seed);
                (g, true)
            }
        }
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    pub fn cells(&self) -> Board {
        board_of(&self.board)
    }

    /// Fresh round: ONLY 2s (80%) and 4s (20%), arranged so several groups exist. Records, settings
    /// and seen suffixes are kept.
    pub fn new_game(&mut self, seed: u32) {
        let mut s = seed;
        loop {
            let mut rng = Rng::new(s);
            let mut b = [0u64; CELLS];
            for c in b.iter_mut() {
                *c = if rng.next() < 0.8 { 2 } else { 4 };
            }
            if playable_tiles(&b) >= 14 {
                self.board = b.to_vec();
                self.rng = rng.state();
                break;
            }
            s = s.wrapping_add(0x9e37_79b9);
        }
        self.score = 0;
        self.merges = 0;
        self.run_max = 4;
        self.best_max = self.best_max.max(4);
        self.target_idx = 0;
        self.over = false;
        self.undo.clear();
        self.charges = Charges::default();
        self.hint = None;
        self.tool.clear();
        self.sel.clear();
    }

    /// Wipes everything including personal bests (settings are kept).
    pub fn reset_all(&mut self, seed: u32) {
        let settings = self.settings.clone();
        *self = NumberMerge::default();
        self.settings = settings;
        self.new_game(seed);
    }

    fn snap(&mut self) {
        if self.undo.len() >= MAX_UNDO {
            self.undo.remove(0);
        }
        self.undo.push(Snap {
            board: self.board.clone(),
            score: self.score,
            merges: self.merges,
            run_max: self.run_max,
            target_idx: self.target_idx,
            rng: self.rng,
        });
    }

    fn reference_max(&self) -> u64 {
        self.best_max
            .max(self.run_max)
            .max(self.cells().iter().copied().max().unwrap_or(0))
    }

    fn pick_spawn(&mut self, rng: &mut Rng, highest: u64) -> u64 {
        let table = spawn_weights(highest);
        let total: u32 = table.iter().map(|t| t.1).sum();
        let mut roll = rng.below(total as usize) as u32;
        for &(v, w) in table {
            if roll < w {
                return v.min(highest.max(2));
            }
            roll -= w;
        }
        2
    }

    /// Gravity then refill every empty cell from the top. Never overwrites a tile.
    fn settle(&mut self, before: Vec<u64>, removed: Vec<usize>) -> Settled {
        let mut b = self.cells();
        let falls = gravity(&mut b);
        let highest = self.reference_max();
        let mut rng = Rng::new(self.rng);
        let mut spawns = Vec::new();
        for c in 0..COLS {
            let empties = (0..ROWS).filter(|&r| b[r * COLS + c] == 0).count();
            for r in 0..empties {
                let i = r * COLS + c;
                let v = self.pick_spawn(&mut rng, highest);
                b[i] = v;
                spawns.push((i, v, empties));
            }
        }
        self.rng = rng.state();
        self.board = b.to_vec();
        self.update_over();
        Settled {
            before,
            removed,
            falls,
            spawns,
        }
    }

    fn update_over(&mut self) {
        let over = !has_valid_group(&self.cells());
        if over && !self.over {
            self.rounds += 1;
        }
        self.over = over;
    }

    /// Commits a traced path. An invalid path changes NOTHING (board, score, RNG, records).
    pub fn commit(&mut self, path: &[usize]) -> Result<Commit, PathError> {
        if self.over {
            return Err(PathError::TooShort);
        }
        let b = self.cells();
        let sum = validate_path(&b, path)?;
        self.snap();
        self.hint = None;
        self.tool.clear();
        let before = self.board.clone();
        let anchor = path[0];
        for &c in path {
            self.board[c] = 0;
        }
        self.board[anchor] = sum;
        let settled = self.settle(
            before,
            path.iter().copied().filter(|&c| c != anchor).collect(),
        );

        let size = path.len();
        let gained = sum.saturating_mul(combo_multiplier(size));
        self.score = self.score.saturating_add(gained);
        self.best_score = self.best_score.max(self.score);
        self.merges += 1;
        self.largest_group = self.largest_group.max(size as u32);
        self.best_combo = self.best_combo.max(size as u32);
        let new_max = sum > self.run_max;
        if new_max {
            self.run_max = sum;
        }
        self.best_max = self.best_max.max(sum);
        let mut targets = Vec::new();
        while self.run_max >= target_value(self.target_idx) {
            targets.push(target_value(self.target_idx));
            self.target_idx += 1;
            self.targets_done += 1;
        }
        let mut suffix_intro = None;
        if let Some(label) = format::suffix_of(sum) {
            if !self.seen_suffixes.iter().any(|s| s == label) {
                self.seen_suffixes.push(label.to_string());
                let th = format::suffix_threshold(sum).unwrap_or(sum);
                suffix_intro = Some(format!("{} = {}", format_value(th), group_digits(th)));
            }
        }
        Ok(Commit {
            settled,
            anchor,
            value: sum,
            size,
            gained,
            new_max,
            targets,
            suffix_intro,
            over: self.over,
        })
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    pub fn undo_move(&mut self) -> bool {
        let Some(s) = self.undo.pop() else {
            return false;
        };
        self.board = s.board;
        self.score = s.score;
        self.merges = s.merges;
        self.run_max = s.run_max;
        self.target_idx = s.target_idx;
        self.rng = s.rng;
        self.over = false;
        self.hint = None;
        self.update_over();
        true
    }

    /// Removes `cells` (hammer / bomb) and settles the board.
    pub fn remove_cells(&mut self, cells: &[usize]) -> Option<Settled> {
        let cells: Vec<usize> = cells
            .iter()
            .copied()
            .filter(|&c| c < CELLS && self.board[c] != 0)
            .collect();
        if cells.is_empty() {
            return None;
        }
        self.snap();
        self.hint = None;
        let before = self.board.clone();
        for &c in &cells {
            self.board[c] = 0;
        }
        Some(self.settle(before, cells))
    }

    /// Explicit shuffle power-up: same multiset of tiles, new arrangement with at least one group.
    /// Multiplayer "extra life": reshuffle; if no group can exist at all, make the first two cells equal.
    pub fn revive(&mut self) {
        self.shuffle();
        if self.over && self.board.len() > 1 {
            self.board[1] = self.board[0];
            self.over = false;
            self.update_over();
        }
    }

    pub fn shuffle(&mut self) -> bool {
        self.snap();
        self.hint = None;
        let mut rng = Rng::new(self.rng);
        let original = self.board.clone();
        let mut best = original.clone();
        for _ in 0..60 {
            let mut v = original.clone();
            for i in (1..v.len()).rev() {
                let j = rng.below(i + 1);
                v.swap(i, j);
            }
            if has_valid_group(&board_of(&v)) {
                best = v;
                break;
            }
        }
        self.rng = rng.state();
        let changed = best != original;
        self.board = best;
        self.over = false;
        self.update_over();
        changed
    }

    /// Swap tool: `cells` = [a, b] (adjacent pair) or [a, b, c, d] (any four: a<->b and c<->d).
    /// Pure rearrangement – no merge, no refill. Returns the (from, to) moves, or None if nothing changes.
    pub fn swap_cells(&mut self, cells: &[usize]) -> Option<Vec<(usize, usize)>> {
        if !(cells.len() == 2 || cells.len() == 4) || cells.iter().any(|&c| c >= CELLS) {
            return None;
        }
        let mut uniq = cells.to_vec();
        uniq.sort_unstable();
        uniq.dedup();
        if uniq.len() != cells.len() {
            return None;
        }
        if cells.len() == 2 && !adjacent(cells[0], cells[1]) {
            return None;
        }
        let mut moves = Vec::new();
        for pair in cells.chunks(2) {
            if self.board[pair[0]] != self.board[pair[1]] {
                moves.push((pair[0], pair[1]));
                moves.push((pair[1], pair[0]));
            }
        }
        if moves.is_empty() {
            return None;
        }
        self.snap();
        self.hint = None;
        for pair in cells.chunks(2) {
            self.board.swap(pair[0], pair[1]);
        }
        self.over = false;
        self.update_over();
        Some(moves)
    }

    pub fn find_hint(&mut self) -> bool {
        self.hint = hint_path(&self.cells());
        self.hint.is_some()
    }

    pub fn view(&self) -> Value {
        let b = self.cells();
        let labels: Vec<String> = b.iter().map(|&v| format_value(v)).collect();
        let target = target_value(self.target_idx);
        json!({
            "cols": COLS, "rows": ROWS,
            "board": self.board, "labels": labels,
            "score": self.score, "best": self.best_score,
            "scoreLabel": format_value(self.score),
            "maxTile": self.run_max, "maxLabel": format_value(self.run_max),
            "bestMax": self.best_max, "bestMaxLabel": format_value(self.best_max),
            "target": target, "targetLabel": format_value(target),
            "targetsDone": self.targets_done,
            "over": self.over, "merges": self.merges,
            "largestGroup": self.largest_group, "bestCombo": self.best_combo, "rounds": self.rounds,
            "canUndo": self.can_undo(),
            "charges": {"undo": self.charges.undo, "hint": self.charges.hint, "shuffle": self.charges.shuffle,
                        "remove": self.charges.remove, "bomb": self.charges.bomb,
                        "swap2": self.charges.swap2, "swap4": self.charges.swap4},
            "sel": self.sel,
            "tool": self.tool,
            "hint": self.hint,
            "settings": {"theme": self.settings.theme, "palette": self.settings.palette, "sticker": self.settings.sticker,
                         "effect": self.settings.effect, "sound": self.settings.sound, "haptics": self.settings.haptics,
                         "reducedMotion": self.settings.reduced_motion},
        })
    }
}

fn group_digits(v: u64) -> String {
    let s = v.to_string();
    let mut out = String::new();
    for (i, ch) in s.chars().enumerate() {
        if i > 0 && (s.len() - i).is_multiple_of(3) {
            out.push(',');
        }
        out.push(ch);
    }
    out
}
