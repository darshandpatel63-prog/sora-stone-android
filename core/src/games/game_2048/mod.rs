//! 2048 – standalone number-merging puzzle. Endless: after reaching 2048 the player may keep
//! going (4096, 8192 …) until the board is full and no merge remains.
//!
//! State is persisted separately from the block puzzle (see `Game2048::to_json`/`from_json`).

pub mod board;
pub mod movement;
pub mod spawn;
#[cfg(test)]
mod tests;

use crate::rng::Rng;
use board::*;
use movement::*;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

pub const SAVE_VERSION: u32 = 1;
pub const MAX_UNDO_HISTORY: usize = 20;
pub const FREE_UNDOS: u32 = 3;
pub const FREE_HINTS: u32 = 2;
pub const MAX_REVIVES: u32 = 3;
pub const THEME_COUNT: u32 = 6;

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct Settings2048 {
    pub theme: u32,
    pub sound: bool,
    pub haptics: bool,
    pub reduced_motion: bool,
}

impl Default for Settings2048 {
    fn default() -> Self {
        Settings2048 {
            theme: 0,
            sound: true,
            haptics: true,
            reduced_motion: false,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
pub struct UndoRec {
    pub board: Vec<u32>,
    pub score: u64,
    pub moves: u32,
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct Game2048 {
    pub version: u32,
    pub board: Vec<u32>,
    pub score: u64,
    pub best: u64,
    pub moves: u32,
    pub won_pending: bool,
    pub keep_playing: bool,
    pub won_shown: bool,
    pub over: bool,
    pub rng: u32,
    pub undo: Vec<UndoRec>,
    pub undo_charges: u32,
    pub hint_charges: u32,
    pub revives_used: u32,
    pub rounds_completed: u32,
    pub settings: Settings2048,
}

impl Default for Game2048 {
    fn default() -> Self {
        let mut g = Game2048 {
            version: SAVE_VERSION,
            board: vec![0; CELLS],
            score: 0,
            best: 0,
            moves: 0,
            won_pending: false,
            keep_playing: false,
            won_shown: false,
            over: false,
            rng: 0x2048_2048,
            undo: Vec::new(),
            undo_charges: FREE_UNDOS,
            hint_charges: FREE_HINTS,
            revives_used: 0,
            rounds_completed: 0,
            settings: Settings2048::default(),
        };
        g.new_game(0x2048_2048);
        g
    }
}

pub fn cells_of(v: &[u32]) -> Cells {
    let mut c = [0u32; CELLS];
    for (i, x) in v.iter().take(CELLS).enumerate() {
        c[i] = *x;
    }
    c
}

/// Result of a successful swipe, used by the UI for animation.
pub struct StepResult {
    pub outcome: MoveOutcome,
    pub spawned: Option<(usize, u32)>,
    pub won: bool,
    pub over: bool,
}

impl Game2048 {
    /// Loads a saved game. Corrupt / invalid data silently falls back to a fresh game
    /// (second tuple value tells the caller that recovery happened).
    pub fn from_json(saved: &str, seed: u32) -> (Game2048, bool) {
        if saved.trim().is_empty() {
            let mut g = Game2048::default();
            g.new_game(seed);
            return (g, false);
        }
        match serde_json::from_str::<Game2048>(saved) {
            Ok(mut g) if g.is_sane() => {
                g.version = SAVE_VERSION;
                g.undo.truncate(MAX_UNDO_HISTORY);
                g.settings.theme %= THEME_COUNT;
                (g, false)
            }
            _ => {
                let mut g = Game2048::default();
                g.new_game(seed);
                (g, true)
            }
        }
    }

    fn is_sane(&self) -> bool {
        self.board.len() == CELLS
            && self.board.iter().all(|&v| is_valid_cell(v))
            && self
                .undo
                .iter()
                .all(|u| u.board.len() == CELLS && u.board.iter().all(|&v| is_valid_cell(v)))
            && self.board.iter().any(|&v| v != 0)
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    pub fn cells(&self) -> Cells {
        cells_of(&self.board)
    }

    /// Starts a fresh round (best score, settings and round counter are kept).
    pub fn new_game(&mut self, seed: u32) {
        let mut rng = Rng::new(seed);
        let mut b = [0u32; CELLS];
        spawn::spawn(&mut b, &mut rng);
        spawn::spawn(&mut b, &mut rng);
        self.board = b.to_vec();
        self.rng = rng.state();
        self.score = 0;
        self.moves = 0;
        self.won_pending = false;
        self.keep_playing = false;
        self.won_shown = false;
        self.over = false;
        self.undo.clear();
        self.undo_charges = FREE_UNDOS;
        self.hint_charges = FREE_HINTS;
        self.revives_used = 0;
    }

    pub fn max_tile(&self) -> u32 {
        max_tile(&self.cells())
    }

    /// Applies one swipe. `None` = no-op (no change, no spawn, no score, no undo record) or the
    /// game is not accepting moves right now.
    pub fn step(&mut self, dir: Dir) -> Option<StepResult> {
        if self.over || self.won_pending {
            return None;
        }
        let before = self.cells();
        let outcome = slide(&before, dir);
        if !outcome.changed {
            return None;
        }
        if self.undo.len() >= MAX_UNDO_HISTORY {
            self.undo.remove(0);
        }
        self.undo.push(UndoRec {
            board: self.board.clone(),
            score: self.score,
            moves: self.moves,
        });

        let mut next = outcome.board;
        let mut rng = Rng::new(self.rng);
        let spawned = spawn::spawn(&mut next, &mut rng);
        self.rng = rng.state();

        self.board = next.to_vec();
        self.score = self.score.saturating_add(outcome.gained);
        self.best = self.best.max(self.score);
        self.moves += 1;

        let mut won = false;
        if !self.keep_playing && !self.won_shown && max_tile(&next) >= 2048 {
            self.won_pending = true;
            self.won_shown = true;
            won = true;
        }
        let over = is_game_over(&next);
        if over {
            self.over = true;
            self.rounds_completed += 1;
        }
        Some(StepResult {
            outcome,
            spawned,
            won,
            over,
        })
    }

    pub fn can_undo(&self) -> bool {
        !self.undo.is_empty()
    }

    /// Restores board, score and move count of the previous valid move.
    pub fn undo_move(&mut self) -> bool {
        match self.undo.pop() {
            None => false,
            Some(u) => {
                self.board = u.board;
                self.score = u.score;
                self.moves = u.moves;
                if self.over {
                    self.over = false;
                    self.rounds_completed = self.rounds_completed.saturating_sub(1);
                }
                true
            }
        }
    }

    pub fn continue_playing(&mut self) {
        self.won_pending = false;
        self.keep_playing = true;
    }

    /// Hint: pure heuristic over a copy of the board – never changes state or RNG.
    pub fn best_direction(&self) -> Option<Dir> {
        best_direction(&self.cells())
    }

    pub fn revives_left(&self) -> u32 {
        MAX_REVIVES.saturating_sub(self.revives_used)
    }

    /// "Extra life": clears the smallest tiles (never the biggest) so play can continue.
    pub fn revive(&mut self) -> bool {
        if !self.over || self.revives_used >= MAX_REVIVES {
            return false;
        }
        let mut cells = self.board.clone();
        let mut order: Vec<usize> = (0..CELLS).filter(|&i| cells[i] != 0).collect();
        order.sort_by_key(|&i| (cells[i], i));
        let max = cells.iter().copied().max().unwrap_or(0);
        let remove = (order.len() / 3).max(4).min(order.len().saturating_sub(1));
        let mut removed = 0;
        for &i in &order {
            if removed >= remove {
                break;
            }
            if cells[i] == max {
                continue;
            }
            cells[i] = 0;
            removed += 1;
        }
        self.board = cells;
        self.over = false;
        self.revives_used += 1;
        self.rounds_completed = self.rounds_completed.saturating_sub(1);
        self.undo.clear();
        true
    }

    pub fn view(&self) -> Value {
        json!({
            "board": self.board,
            "score": self.score,
            "best": self.best,
            "moves": self.moves,
            "maxTile": self.max_tile(),
            "over": self.over,
            "wonPending": self.won_pending,
            "keepPlaying": self.keep_playing,
            "undoCharges": self.undo_charges,
            "hintCharges": self.hint_charges,
            "revivesLeft": self.revives_left(),
            "canUndo": self.can_undo(),
            "rounds": self.rounds_completed,
            "settings": {
                "theme": self.settings.theme,
                "sound": self.settings.sound,
                "haptics": self.settings.haptics,
                "reducedMotion": self.settings.reduced_motion,
            },
        })
    }
}

/// Heuristic direction recommendation: merges first, then free space, then keeping the largest
/// tile in a corner. Not a guaranteed winning strategy.
pub fn best_direction(b: &Cells) -> Option<Dir> {
    let mut best: Option<(i64, Dir)> = None;
    let max = max_tile(b);
    for dir in Dir::ALL {
        let o = slide(b, dir);
        if !o.changed {
            continue;
        }
        let empties = empty_cells(&o.board).len() as i64;
        let corner = [0, SIZE - 1, CELLS - SIZE, CELLS - 1]
            .iter()
            .any(|&i| o.board[i] == max && max > 0);
        let score = o.gained as i64 * 4
            + o.merged.len() as i64 * 8
            + empties * 6
            + if corner { 20 } else { 0 };
        if best.map_or(true, |(s, _)| score > s) {
            best = Some((score, dir));
        }
    }
    best.map(|(_, d)| d)
}
