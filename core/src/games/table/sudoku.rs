//! Sudoku: 4x4, 6x6 and 9x9 with a unique solution. Solo, or a race for 2-4 players in which
//! everybody fills their own copy of the same puzzle at the same time.
//! The solution never leaves the engine.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

#[derive(Clone, Copy)]
struct Shape {
    n: usize,
    /// box height and width
    br: usize,
    bc: usize,
}

impl Shape {
    fn boxed(&self, i: usize) -> usize {
        (i / self.n / self.br) * (self.n / self.bc) + (i % self.n) / self.bc
    }
    /// Bit mask (bit d-1) of the digits that may still go into cell `i`.
    fn candidates(&self, g: &[u8], i: usize) -> u16 {
        let (r, c, b) = (i / self.n, i % self.n, self.boxed(i));
        let mut used = 0u16;
        for (j, &d) in g.iter().enumerate() {
            if d != 0 && j != i && (j / self.n == r || j % self.n == c || self.boxed(j) == b) {
                used |= 1 << (d - 1);
            }
        }
        !used & ((1u16 << self.n) - 1)
    }
    /// Number of solutions, counting no further than `limit`.
    fn solutions(&self, g: &mut [u8], limit: u32) -> u32 {
        // the empty cell with the fewest choices keeps the search small
        let mut best: Option<(usize, u16)> = None;
        for i in 0..g.len() {
            if g[i] == 0 {
                let m = self.candidates(g, i);
                if best.is_none_or(|(_, b)| m.count_ones() < b.count_ones()) {
                    best = Some((i, m));
                    if m.count_ones() < 2 {
                        break;
                    }
                }
            }
        }
        let Some((i, mask)) = best else {
            return 1;
        };
        let mut found = 0;
        for d in 1..=self.n as u8 {
            if mask & (1 << (d - 1)) != 0 {
                g[i] = d;
                found += self.solutions(g, limit - found);
                g[i] = 0;
                if found >= limit {
                    break;
                }
            }
        }
        found
    }
}

fn shuffle<T>(v: &mut [T], rng: &mut Rng) {
    for i in (1..v.len()).rev() {
        v.swap(i, rng.below(i + 1));
    }
}

/// Rows (or columns) in a random order that keeps every block of `size` together.
fn order(n: usize, size: usize, rng: &mut Rng) -> Vec<usize> {
    let mut blocks: Vec<usize> = (0..n / size).collect();
    shuffle(&mut blocks, rng);
    let mut out = vec![];
    for b in blocks {
        let mut inner: Vec<usize> = (0..size).map(|k| b * size + k).collect();
        shuffle(&mut inner, rng);
        out.extend(inner);
    }
    out
}

/// A random full grid and a puzzle with `clues` givens (or a few more when the answer would stop
/// being unique).
fn generate(s: Shape, clues: usize, rng: &mut Rng) -> (Vec<u8>, Vec<u8>) {
    let rows = order(s.n, s.br, rng);
    let cols = order(s.n, s.bc, rng);
    let mut digits: Vec<u8> = (1..=s.n as u8).collect();
    shuffle(&mut digits, rng);
    let mut solved = vec![0u8; s.n * s.n];
    for r in 0..s.n {
        for c in 0..s.n {
            let (a, b) = (rows[r], cols[c]);
            solved[r * s.n + c] = digits[(s.bc * (a % s.br) + a / s.br + b) % s.n];
        }
    }
    let mut puzzle = solved.clone();
    let mut cells: Vec<usize> = (0..s.n * s.n).collect();
    shuffle(&mut cells, rng);
    let mut left = s.n * s.n;
    for i in cells {
        if left <= clues {
            break;
        }
        let keep = puzzle[i];
        puzzle[i] = 0;
        if s.solutions(&mut puzzle.clone(), 2) == 1 {
            left -= 1;
        } else {
            puzzle[i] = keep;
        }
    }
    (puzzle, solved)
}

#[derive(Clone)]
struct Player {
    cells: Vec<u8>,
    /// pencil marks, bit d-1
    notes: Vec<u16>,
    hist: Vec<(Vec<u8>, Vec<u16>)>,
    mistakes: u32,
    hints_used: u32,
    placed: u32,
    out: bool,
}

pub struct Sudoku {
    shape: Shape,
    level: usize,
    puzzle: Vec<u8>,
    solved: Vec<u8>,
    players: Vec<Player>,
    /// 0 = no limit
    limit: u32,
    hints: u32,
    check: bool,
    daily: bool,
    winner: Option<usize>,
}

const LEVELS: [&str; 4] = ["easy", "medium", "hard", "expert"];

impl Sudoku {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let n = super::opt_i64(cfg, "size", 9);
        let (br, bc) = match n {
            4 => (2, 2),
            6 => (2, 3),
            9 => (3, 3),
            _ => return Err("grid must be 4, 6 or 9".into()),
        };
        let shape = Shape {
            n: n as usize,
            br,
            bc,
        };
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(1);
        if !(1..=4).contains(&seats) {
            return Err("1 to 4 players".into());
        }
        let mode = cfg.get("mode").and_then(|x| x.as_str()).unwrap_or("easy");
        let level = LEVELS.iter().position(|&l| l == mode).unwrap_or(0);
        let clues = match n {
            4 => [9, 8, 7, 6][level],
            6 => [22, 18, 15, 13][level],
            _ => [42, 35, 30, 26][level],
        };
        let mut rng = Rng::new(super::seed(cfg));
        let (puzzle, solved) = generate(shape, clues, &mut rng);
        let player = Player {
            cells: puzzle.clone(),
            notes: vec![0; puzzle.len()],
            hist: vec![],
            mistakes: 0,
            hints_used: 0,
            placed: 0,
            out: false,
        };
        Ok(Sudoku {
            shape,
            level,
            puzzle,
            solved,
            players: vec![player; seats as usize],
            limit: super::opt_i64(cfg, "limit", 0).clamp(0, 99) as u32,
            hints: super::opt_i64(cfg, "hints", 0).clamp(0, 99) as u32,
            check: super::opt_bool(cfg, "check"),
            daily: super::opt_bool(cfg, "daily"),
            winner: None,
        })
    }

    fn shows_mistakes(&self) -> bool {
        self.check || self.limit > 0
    }

    fn correct(&self, seat: usize) -> usize {
        let p = &self.players[seat];
        (0..self.puzzle.len())
            .filter(|&i| self.puzzle[i] == 0 && p.cells[i] == self.solved[i])
            .count()
    }

    /// Writes digit `d` (0 = erase) and clears the pencil marks it rules out.
    fn put(&mut self, seat: usize, i: usize, d: u8) {
        let s = self.shape;
        let right = d != 0 && d == self.solved[i];
        let p = &mut self.players[seat];
        super::remember(&mut p.hist, &(p.cells.clone(), p.notes.clone()));
        p.cells[i] = d;
        p.notes[i] = 0;
        if right {
            p.placed += 1;
            for j in 0..p.cells.len() {
                if j / s.n == i / s.n || j % s.n == i % s.n || s.boxed(j) == s.boxed(i) {
                    p.notes[j] &= !(1 << (d - 1));
                }
            }
        } else if d != 0 {
            p.mistakes += 1;
            if self.limit > 0 && p.mistakes >= self.limit {
                p.out = true;
            }
        }
        if self.players[seat].cells == self.solved {
            self.winner = Some(seat);
        }
    }

    fn free_cell(&self, i: usize) -> Result<(), String> {
        if self.puzzle[i] != 0 {
            return Err("That number is given".into());
        }
        Ok(())
    }
}

impl Engine for Sudoku {
    fn id(&self) -> &'static str {
        "sudoku"
    }
    fn seats(&self) -> usize {
        self.players.len()
    }
    /// In a race everybody plays at once; this is just the first player still in.
    fn current(&self) -> Option<usize> {
        if self.winner.is_some() {
            return None;
        }
        self.players.iter().position(|p| !p.out)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.winner.is_some() || self.players.get(seat).is_none_or(|p| p.out) {
            return Err("Your puzzle is over".into());
        }
        let len = self.puzzle.len();
        let digit = |a: &Value| match a.get("d").and_then(|x| x.as_u64()) {
            Some(d) if d as usize <= self.shape.n => Ok(d as u8),
            _ => Err("bad number".to_string()),
        };
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "set" => {
                let i = super::arg_index(a, "i", len)?;
                self.free_cell(i)?;
                let d = digit(a)?;
                if self.players[seat].cells[i] == d {
                    return Err("Already there".into());
                }
                self.put(seat, i, d);
                Ok(vec![json!({"e": "place", "seat": seat, "i": i})])
            }
            "note" => {
                let i = super::arg_index(a, "i", len)?;
                self.free_cell(i)?;
                let d = digit(a)?;
                let p = &mut self.players[seat];
                if d == 0 || p.cells[i] != 0 {
                    return Err("Notes go into empty squares".into());
                }
                super::remember(&mut p.hist, &(p.cells.clone(), p.notes.clone()));
                p.notes[i] ^= 1 << (d - 1);
                Ok(vec![])
            }
            "auto" => {
                let s = self.shape;
                let p = &mut self.players[seat];
                super::remember(&mut p.hist, &(p.cells.clone(), p.notes.clone()));
                for i in 0..len {
                    p.notes[i] = if p.cells[i] == 0 {
                        s.candidates(&p.cells, i)
                    } else {
                        0
                    };
                }
                Ok(vec![])
            }
            "undo" => {
                let p = &mut self.players[seat];
                let (cells, notes) = p.hist.pop().ok_or("Nothing to undo")?;
                p.cells = cells;
                p.notes = notes;
                Ok(vec![json!({"e": "undo", "seat": seat})])
            }
            "hint" => {
                if self.players[seat].hints_used >= self.hints {
                    return Err("No hints left".into());
                }
                // the chosen square if it still needs a number, else the first one that does
                let wrong = |i: usize| self.players[seat].cells[i] != self.solved[i];
                let i = a
                    .get("i")
                    .and_then(|x| x.as_u64())
                    .map(|x| x as usize)
                    .filter(|&i| i < len && wrong(i))
                    .or_else(|| (0..len).find(|&i| wrong(i)))
                    .ok_or("Nothing to hint")?;
                self.players[seat].hints_used += 1;
                self.put(seat, i, self.solved[i]);
                Ok(vec![json!({"e": "place", "seat": seat, "i": i})])
            }
            "giveup" => {
                self.players[seat].out = true;
                Ok(vec![])
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, seat: i32) -> Value {
        let me = usize::try_from(seat).ok().and_then(|s| self.players.get(s));
        let cells = me.map_or(&self.puzzle, |p| &p.cells);
        let wrong: Vec<usize> = (0..cells.len())
            .filter(|&i| self.shows_mistakes() && cells[i] != 0 && cells[i] != self.solved[i])
            .collect();
        let over = self.current().is_none();
        let each = |f: &dyn Fn(usize) -> Value| (0..self.players.len()).map(f).collect::<Vec<_>>();
        json!({"game": "sudoku", "race": true, "seats": self.players.len(),
               "n": self.shape.n, "br": self.shape.br, "bc": self.shape.bc,
               "cells": cells, "given": self.puzzle,
               "notes": me.map_or_else(Vec::new, |p| p.notes.clone()), "wrong": wrong,
               "limit": self.limit, "check": self.shows_mistakes(),
               "hints": me.map_or(0, |p| self.hints.saturating_sub(p.hints_used)),
               "mistakes": each(&|s| json!(self.players[s].mistakes)),
               "out": each(&|s| json!(self.players[s].out)),
               "filled": each(&|s| json!(self.correct(s))),
               "total": self.puzzle.iter().filter(|&&d| d == 0).count(),
               "full": me.is_some_and(|p| !p.cells.contains(&0)), "daily": self.daily,
               "turn": self.current(), "winner": self.winner, "over": over,
               "draw": over && self.winner.is_none()})
    }
    /// Only for the tests and a stuck turn: writes one correct number. Never offered as a hint.
    fn ai(&mut self, _level: u8) -> Option<Value> {
        let seat = self.current()?;
        let p = &self.players[seat];
        let i = (0..self.puzzle.len()).find(|&i| p.cells[i] != self.solved[i])?;
        Some(json!({"t": "set", "i": i, "d": self.solved[i]}))
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let n = self.shape.n;
        let mut v = vec![
            format!("{n}x{n} {} puzzle with one solution", LEVELS[self.level]),
            format!("Each row, column and box holds 1 to {n} once"),
        ];
        if self.players.len() == 1 {
            v.push("Solo pays no coins; missions count".into());
        } else {
            v.push("Race: same puzzle, first to finish wins".into());
        }
        v.push(match self.limit {
            0 => "No mistake limit".into(),
            l => format!("{l} wrong numbers and you are out"),
        });
        v
    }
    fn stats(&self, seat: usize) -> Value {
        // the 4x4 puzzle is too quick to count as a mission win
        let won = self.winner == Some(seat) && self.shape.n > 4;
        let placed = self.players.get(seat).map_or(0, |p| p.placed);
        json!({"won": u8::from(won), "numbers": placed})
    }
    fn add_hints(&mut self, n: u32) {
        self.hints = self.hints.saturating_add(n);
    }
    fn assisted(&self) -> bool {
        self.players.iter().any(|p| p.hints_used > 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, size: u64, mode: &str, seed: u64, limit: u64) -> Sudoku {
        Sudoku::new(&json!({"seats": seats, "seed": seed, "mode": mode,
            "opts": {"size": size, "limit": limit, "hints": 2, "check": true}}))
        .unwrap()
    }

    #[test]
    fn every_puzzle_is_valid_and_has_one_solution() {
        for size in [4u64, 6, 9] {
            for mode in LEVELS {
                for seed in 0..8 {
                    let e = g(1, size, mode, seed, 0);
                    let s = e.shape;
                    for i in 0..e.solved.len() {
                        let d = e.solved[i];
                        assert!(s.candidates(&e.solved, i) & (1 << (d - 1)) != 0);
                        assert!(e.puzzle[i] == 0 || e.puzzle[i] == d);
                    }
                    assert_eq!(s.solutions(&mut e.puzzle.clone(), 2), 1, "{size} {mode}");
                }
            }
        }
    }

    #[test]
    fn same_seed_same_puzzle() {
        assert_eq!(g(1, 9, "hard", 5, 0).puzzle, g(3, 9, "hard", 5, 0).puzzle);
        assert_ne!(g(1, 9, "hard", 5, 0).puzzle, g(1, 9, "hard", 6, 0).puzzle);
    }

    #[test]
    fn race_keeps_boards_apart_and_mistakes_put_a_player_out() {
        let mut e = g(2, 4, "easy", 3, 2);
        let i = e.puzzle.iter().position(|&d| d == 0).unwrap();
        let bad = e.solved[i] % 4 + 1;
        let other = bad % 4 + 1;
        let other = if other == e.solved[i] {
            other % 4 + 1
        } else {
            other
        };
        e.act(1, &json!({"t": "set", "i": i, "d": bad})).unwrap();
        assert_eq!(e.view(0)["cells"][i], 0);
        assert_eq!(e.view(1)["wrong"], json!([i]));
        e.act(1, &json!({"t": "set", "i": i, "d": other})).unwrap();
        assert!(e.act(1, &json!({"t": "set", "i": i, "d": 0})).is_err());
        assert_eq!(e.current(), Some(0));
        // seat 0 finishes and wins
        while let Some(s) = e.current() {
            let a = e.ai(1).unwrap();
            e.act(s, &a).unwrap();
        }
        assert_eq!(e.winner(), Some(0));
    }

    #[test]
    fn givens_notes_undo_and_hints() {
        let mut e = g(1, 9, "easy", 9, 0);
        let given = e.puzzle.iter().position(|&d| d != 0).unwrap();
        assert!(e.act(0, &json!({"t": "set", "i": given, "d": 0})).is_err());
        let free = e.puzzle.iter().position(|&d| d == 0).unwrap();
        e.act(0, &json!({"t": "note", "i": free, "d": 4})).unwrap();
        assert_eq!(e.view(0)["notes"][free], 8);
        e.act(0, &json!({"t": "undo"})).unwrap();
        assert_eq!(e.view(0)["notes"][free], 0);
        assert!(!e.assisted());
        e.act(0, &json!({"t": "hint", "i": free})).unwrap();
        assert_eq!(e.view(0)["cells"][free], e.solved[free]);
        e.act(0, &json!({"t": "hint"})).unwrap();
        assert!(e.act(0, &json!({"t": "hint"})).is_err());
        assert!(e.assisted());
    }
}
