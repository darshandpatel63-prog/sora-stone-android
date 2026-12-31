//! Five in a Row (Gomoku): 9x9 / 13x13 / 15x15.
//! Modes: `free` (five or more wins), `renju` (black may not make a double open three),
//! `swap` (pie rule: the second player may take over black after the first stone).
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const DIRS: [(i32, i32); 4] = [(0, 1), (1, 0), (1, 1), (1, -1)];

#[derive(Clone)]
struct State {
    cells: Vec<u8>,
    /// colour (1 black, 2 white) of each seat
    colour: [u8; 2],
    turn: usize,
    moves: usize,
    last: Option<usize>,
    win: Vec<usize>,
    winner: Option<usize>,
    draw: bool,
}

pub struct Gomoku {
    n: usize,
    mode: String,
    undo_on: bool,
    used_undo: bool,
    st: State,
    hist: Vec<State>,
    rng: Rng,
}

impl Gomoku {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let mode = cfg.get("mode").and_then(|x| x.as_str()).unwrap_or("free");
        let mode = if ["free", "renju", "swap"].contains(&mode) {
            mode
        } else {
            "free"
        };
        let n = super::opt_i64(cfg, "size", 15);
        if ![9, 13, 15].contains(&n) {
            return Err("board size must be 9, 13 or 15".into());
        }
        let n = n as usize;
        Ok(Gomoku {
            n,
            mode: mode.to_string(),
            undo_on: super::opt_bool(cfg, "undo"),
            used_undo: false,
            st: State {
                cells: vec![0; n * n],
                colour: [1, 2],
                turn: 0,
                moves: 0,
                last: None,
                win: vec![],
                winner: None,
                draw: false,
            },
            hist: vec![],
            rng: Rng::new(super::seed(cfg)),
        })
    }

    fn at(&self, r: i32, c: i32) -> Option<u8> {
        let n = self.n as i32;
        if r < 0 || c < 0 || r >= n || c >= n {
            None
        } else {
            Some(self.st.cells[(r * n + c) as usize])
        }
    }

    /// Cells of the line of `col` through `i` in direction `d` (the cell `i` counts as `col`).
    fn run(&self, i: usize, col: u8, d: (i32, i32)) -> (Vec<usize>, u8) {
        let n = self.n as i32;
        let (r, c) = ((i as i32) / n, (i as i32) % n);
        let mut cells = vec![i];
        let mut open = 0;
        for sign in [1, -1] {
            let mut k = 1;
            loop {
                let (rr, cc) = (r + d.0 * k * sign, c + d.1 * k * sign);
                match self.at(rr, cc) {
                    Some(v) if v == col => cells.push((rr * n + cc) as usize),
                    v => {
                        if v == Some(0) {
                            open += 1;
                        }
                        break;
                    }
                }
                k += 1;
            }
        }
        (cells, open)
    }

    fn five_at(&self, i: usize, col: u8) -> Option<Vec<usize>> {
        DIRS.iter()
            .map(|d| self.run(i, col, *d).0)
            .find(|v| v.len() >= 5)
    }

    /// Would a `col` stone at empty `i` form an "open three" along `d`? A three is open when one
    /// more stone can turn it into a four with both ends free (broken threes included).
    fn open_three(&mut self, i: usize, col: u8, d: (i32, i32)) -> bool {
        let n = self.n as i32;
        let (r, c) = ((i as i32) / n, (i as i32) % n);
        self.st.cells[i] = col;
        let mut found = false;
        for k in -4..=4 {
            let (rr, cc) = (r + d.0 * k, c + d.1 * k);
            if self.at(rr, cc) != Some(0) {
                continue;
            }
            let j = (rr * n + cc) as usize;
            self.st.cells[j] = col;
            let (line, open) = self.run(j, col, d);
            self.st.cells[j] = 0;
            if line.len() == 4 && open == 2 && line.contains(&i) {
                found = true;
                break;
            }
        }
        self.st.cells[i] = 0;
        found
    }

    fn forbidden(&mut self, i: usize, col: u8) -> bool {
        if self.mode != "renju" || col != 1 || self.five_at(i, col).is_some() {
            return false;
        }
        DIRS.iter().filter(|d| self.open_three(i, col, **d)).count() >= 2
    }

    fn can_swap(&self) -> bool {
        self.mode == "swap" && self.st.moves == 1 && self.st.turn == 1 && self.st.colour == [1, 2]
    }

    /// How good an empty cell is for `col` (line lengths and open ends).
    fn score(&self, i: usize, col: u8) -> i64 {
        DIRS.iter()
            .map(|d| {
                let (line, open) = self.run(i, col, *d);
                match (line.len(), open) {
                    (l, _) if l >= 5 => 1_000_000,
                    (4, 2) => 100_000,
                    (4, 1) => 12_000,
                    (3, 2) => 8_000,
                    (3, 1) => 600,
                    (2, 2) => 400,
                    (2, 1) => 50,
                    (1, 2) => 10,
                    _ => 1,
                }
            })
            .sum()
    }

    fn near(&self) -> Vec<usize> {
        let n = self.n as i32;
        let mut v: Vec<usize> = (0..self.st.cells.len())
            .filter(|&i| {
                if self.st.cells[i] != 0 {
                    return false;
                }
                let (r, c) = ((i as i32) / n, (i as i32) % n);
                (-2..=2).any(|a| (-2..=2).any(|b| self.at(r + a, c + b).unwrap_or(0) != 0))
            })
            .collect();
        if v.is_empty() {
            let mid = self.n / 2 * self.n + self.n / 2;
            v = if self.st.cells[mid] == 0 {
                vec![mid]
            } else {
                (0..self.st.cells.len())
                    .filter(|&i| self.st.cells[i] == 0)
                    .collect()
            };
        }
        v
    }

    /// Candidate moves of `col`, best first, with the attack + defence score.
    fn ranked(&mut self, col: u8) -> Vec<(i64, usize)> {
        let mut v = vec![];
        for i in self.near() {
            if self.forbidden(i, col) {
                continue;
            }
            let s = self.score(i, col) * 11 / 10 + self.score(i, 3 - col);
            v.push((s, i));
        }
        v.sort_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)));
        v
    }
}

impl Engine for Gomoku {
    fn id(&self) -> &'static str {
        "gomoku"
    }
    fn seats(&self) -> usize {
        2
    }
    fn current(&self) -> Option<usize> {
        if self.st.winner.is_some() || self.st.draw {
            None
        } else {
            Some(self.st.turn)
        }
    }

    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "place" => {
                let i = super::arg_index(a, "i", self.st.cells.len())?;
                if self.st.cells[i] != 0 {
                    return Err("That point is taken".into());
                }
                let col = self.st.colour[seat];
                if self.forbidden(i, col) {
                    return Err("Black may not make two open threes".into());
                }
                super::remember(&mut self.hist, &self.st);
                self.st.cells[i] = col;
                self.st.moves += 1;
                self.st.last = Some(i);
                if let Some(line) = self.five_at(i, col) {
                    self.st.win = line;
                    self.st.winner = Some(seat);
                } else if self.st.cells.iter().all(|&c| c != 0) {
                    self.st.draw = true;
                } else {
                    self.st.turn = 1 - seat;
                }
                Ok(vec![json!({"e": "place", "seat": seat, "i": i})])
            }
            "swap" => {
                if !self.can_swap() {
                    return Err("Swap is not allowed now".into());
                }
                self.st.colour = [2, 1];
                self.st.turn = 0;
                // The pie rule is a one-time decision; it cannot be undone.
                self.hist.clear();
                Ok(vec![json!({"e": "swap", "seat": seat})])
            }
            "undo" => {
                if !self.undo_on {
                    return Err("Undo is off".into());
                }
                let k = self
                    .hist
                    .iter()
                    .rposition(|s| s.turn == seat)
                    .ok_or("Nothing to undo")?;
                self.st = self.hist[k].clone();
                self.hist.truncate(k);
                self.used_undo = true;
                Ok(vec![json!({"e": "undo", "seat": seat})])
            }
            _ => Err("unknown action".into()),
        }
    }

    fn view(&self, seat: i32) -> Value {
        let can_undo = self.undo_on
            && self.current().map(|c| c as i32) == Some(seat)
            && self.hist.iter().any(|s| s.turn as i32 == seat);
        json!({"game": "gomoku", "seats": 2, "n": self.n, "mode": self.mode, "cells": self.st.cells,
               "colour": self.st.colour, "turn": self.current(), "winner": self.st.winner,
               "over": self.current().is_none(), "draw": self.st.draw, "last": self.st.last,
               "win": self.st.win, "can_swap": self.can_swap(), "can_undo": can_undo})
    }

    fn ai(&mut self, level: u8) -> Option<Value> {
        let seat = self.current()?;
        let col = self.st.colour[seat];
        if self.can_swap() && level >= 2 {
            // A first stone near the centre is worth taking over.
            let n = self.n;
            let i = self.st.last?;
            let d = (i / n).abs_diff(n / 2).max((i % n).abs_diff(n / 2));
            if d <= n / 5 {
                return Some(json!({"t": "swap"}));
            }
        }
        let list = self.ranked(col);
        let first = *list.first()?;
        // Every level takes a win and blocks an immediate one.
        for who in [col, 3 - col] {
            for &(_, i) in &list {
                if self.five_at(i, who).is_some() {
                    return Some(json!({"t": "place", "i": i}));
                }
            }
        }
        let pick = match level {
            1 => list[self.rng.below(list.len().min(8))].1,
            2 => {
                if list.len() > 1 && first.0 < 8_000 && self.rng.below(4) == 0 {
                    list[1].1
                } else {
                    first.1
                }
            }
            _ => {
                // Two ply: my move, then the opponent's strongest reply.
                let mut best = (i64::MIN, first.1);
                for &(s, i) in list.iter().take(10) {
                    let attack = self.score(i, col);
                    self.st.cells[i] = col;
                    let reply = self
                        .near()
                        .into_iter()
                        .map(|j| self.score(j, 3 - col))
                        .max()
                        .unwrap_or(0);
                    self.st.cells[i] = 0;
                    // My own four forces the answer, so the reply cannot come first.
                    let reply = if attack >= 12_000 { 0 } else { reply };
                    let v = s + attack - reply / 2;
                    if v > best.0 {
                        best = (v, i);
                    }
                }
                best.1
            }
        };
        Some(json!({"t": "place", "i": pick}))
    }

    fn winner(&self) -> Option<usize> {
        self.st.winner
    }
    fn assisted(&self) -> bool {
        self.used_undo
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let mut v = vec![
            format!("{0}x{0} board, black moves first", self.n),
            "Line up five stones in any direction to win".to_string(),
            "A full board with no five is a draw".to_string(),
        ];
        if self.mode == "renju" {
            v.push("Black may not make two open threes at once".into());
        }
        if self.mode == "swap" {
            v.push("After stone 1, player 2 may take black".into());
        }
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let col = self.st.colour[seat.min(1)];
        let stones = self.st.cells.iter().filter(|&&c| c == col).count();
        let won = self.st.winner == Some(seat);
        json!({"won": u8::from(won), "stones": stones, "quick_wins": u8::from(won && stones <= 15)})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(mode: &str) -> Gomoku {
        Gomoku::new(&json!({"mode": mode, "seed": 5, "opts": {"size": 15, "undo": true}})).unwrap()
    }
    fn put(e: &mut Gomoku, seat: usize, r: usize, c: usize) -> Result<Vec<Value>, String> {
        e.act(seat, &json!({"t": "place", "i": r * 15 + c}))
    }

    #[test]
    fn five_in_a_row_wins_and_turns_are_enforced() {
        let mut e = g("free");
        for k in 0..4 {
            put(&mut e, 0, 7, k).unwrap();
            assert!(put(&mut e, 0, 9, k).is_err());
            put(&mut e, 1, 8, k).unwrap();
        }
        put(&mut e, 0, 7, 4).unwrap();
        assert_eq!(e.winner(), Some(0));
        assert_eq!(e.current(), None);
        assert_eq!(e.view(0)["win"].as_array().unwrap().len(), 5);
    }

    #[test]
    fn renju_forbids_a_double_three_for_black_only() {
        let mut e = g("renju");
        for (b, w) in [
            ((7, 5), (0, 0)),
            ((7, 6), (0, 2)),
            ((5, 7), (0, 4)),
            ((6, 7), (0, 6)),
        ] {
            put(&mut e, 0, b.0, b.1).unwrap();
            put(&mut e, 1, w.0, w.1).unwrap();
        }
        assert!(put(&mut e, 0, 7, 7).is_err());
        assert_eq!(e.st.cells[7 * 15 + 7], 0);
        put(&mut e, 0, 10, 10).unwrap();
    }

    #[test]
    fn swap_hands_black_to_the_second_player() {
        let mut e = g("swap");
        put(&mut e, 0, 7, 7).unwrap();
        e.act(1, &json!({"t": "swap"})).unwrap();
        assert_eq!(e.current(), Some(0));
        assert_eq!(e.st.colour, [2, 1]);
    }

    #[test]
    fn undo_returns_to_my_previous_turn() {
        let mut e = g("free");
        put(&mut e, 0, 7, 7).unwrap();
        put(&mut e, 1, 8, 8).unwrap();
        e.act(0, &json!({"t": "undo"})).unwrap();
        assert!(e.st.cells.iter().all(|&c| c == 0));
        assert!(e.assisted());
    }

    #[test]
    fn expert_blocks_an_open_four() {
        let mut e = g("free");
        for k in 3..7 {
            put(&mut e, 0, 7, k).unwrap();
            if k < 6 {
                put(&mut e, 1, 0, k).unwrap();
            }
        }
        let a = e.ai(3).unwrap();
        let i = a["i"].as_u64().unwrap() as usize;
        assert!(i == 7 * 15 + 2 || i == 7 * 15 + 7, "{i}");
    }
}
