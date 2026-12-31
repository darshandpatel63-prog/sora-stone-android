//! Dots & Boxes for 2-4 players on a 4x4 .. 7x7 dot grid.
//! Completing a box gives another turn. `handicap` gives the first seat free points.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

pub struct Dots {
    n: usize,
    seats: usize,
    /// 0 = free, else seat + 1. Horizontal lines first, then vertical lines.
    lines: Vec<u8>,
    boxes: Vec<u8>,
    scores: Vec<u32>,
    turn: usize,
    last: Option<usize>,
    over: bool,
    rng: Rng,
}

impl Dots {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let n = super::opt_i64(cfg, "size", 5);
        if !(4..=7).contains(&n) {
            return Err("grid must be 4 to 7 dots".into());
        }
        let n = n as usize;
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2);
        if !(2..=4).contains(&seats) {
            return Err("2 to 4 players".into());
        }
        let seats = seats as usize;
        let mut scores = vec![0; seats];
        scores[0] = super::opt_i64(cfg, "handicap", 0).clamp(0, 2) as u32;
        Ok(Dots {
            n,
            seats,
            lines: vec![0; 2 * n * (n - 1)],
            boxes: vec![0; (n - 1) * (n - 1)],
            scores,
            turn: 0,
            last: None,
            over: false,
            rng: Rng::new(super::seed(cfg)),
        })
    }

    /// The four lines around box `b`: top, bottom, left, right.
    fn sides(&self, b: usize) -> [usize; 4] {
        let k = self.n - 1;
        let (r, c) = (b / k, b % k);
        let h = self.n * k;
        [
            r * k + c,
            (r + 1) * k + c,
            h + r * self.n + c,
            h + r * self.n + c + 1,
        ]
    }

    fn boxes_of(&self, line: usize) -> Vec<usize> {
        (0..self.boxes.len())
            .filter(|&b| self.sides(b).contains(&line))
            .collect()
    }

    fn drawn(&self, lines: &[u8], b: usize) -> usize {
        self.sides(b).iter().filter(|&&l| lines[l] != 0).count()
    }

    fn free(&self) -> Vec<usize> {
        (0..self.lines.len())
            .filter(|&l| self.lines[l] == 0)
            .collect()
    }

    fn completes(&self, l: usize) -> bool {
        self.boxes_of(l)
            .iter()
            .any(|&b| self.drawn(&self.lines, b) == 3)
    }

    /// Drawing `l` does not hand the next player a box.
    fn safe(&self, l: usize) -> bool {
        self.boxes_of(l)
            .iter()
            .all(|&b| self.drawn(&self.lines, b) < 2)
    }

    /// How many boxes can be taken one after another from the position `lines`.
    fn harvest(&self, mut lines: Vec<u8>) -> usize {
        let mut got = 0;
        loop {
            let mut moved = false;
            for b in 0..self.boxes.len() {
                if self.drawn(&lines, b) == 3 {
                    for l in self.sides(b) {
                        if lines[l] == 0 {
                            lines[l] = 1;
                            got += self
                                .boxes_of(l)
                                .iter()
                                .filter(|&&x| self.drawn(&lines, x) == 4)
                                .count();
                            moved = true;
                        }
                    }
                }
            }
            if !moved {
                return got;
            }
        }
    }

    /// Expert "double cross": with two boxes left to take and nothing safe, give those two back
    /// so that the opponent has to open the next chain.
    fn double_cross(&self) -> Option<usize> {
        if self.seats != 2
            || self
                .free()
                .iter()
                .any(|&l| self.safe(l) && !self.completes(l))
        {
            return None;
        }
        if self.harvest(self.lines.clone()) != 2 {
            return None;
        }
        let left = self.boxes.iter().filter(|&&b| b == 0).count();
        if left <= 2 {
            return None;
        }
        let first = (0..self.boxes.len()).find(|&b| self.drawn(&self.lines, b) == 3)?;
        let join = *self.sides(first).iter().find(|&&l| self.lines[l] == 0)?;
        let next = *self
            .boxes_of(join)
            .iter()
            .find(|&&b| b != first && self.drawn(&self.lines, b) == 2)?;
        self.sides(next)
            .into_iter()
            .find(|&l| l != join && self.lines[l] == 0 && !self.completes(l))
    }

    fn leader(&self) -> Option<usize> {
        let top = *self.scores.iter().max()?;
        let who: Vec<usize> = (0..self.seats).filter(|&s| self.scores[s] == top).collect();
        if who.len() == 1 {
            Some(who[0])
        } else {
            None
        }
    }
}

impl Engine for Dots {
    fn id(&self) -> &'static str {
        "dots"
    }
    fn seats(&self) -> usize {
        self.seats
    }
    fn current(&self) -> Option<usize> {
        if self.over {
            None
        } else {
            Some(self.turn)
        }
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        if a.get("t").and_then(|x| x.as_str()) != Some("line") {
            return Err("unknown action".into());
        }
        let l = super::arg_index(a, "i", self.lines.len())?;
        if self.lines[l] != 0 {
            return Err("That line is drawn".into());
        }
        self.lines[l] = seat as u8 + 1;
        self.last = Some(l);
        let mut won = 0;
        for b in self.boxes_of(l) {
            if self.drawn(&self.lines, b) == 4 {
                self.boxes[b] = seat as u8 + 1;
                self.scores[seat] += 1;
                won += 1;
            }
        }
        if self.lines.iter().all(|&x| x != 0) {
            self.over = true;
        } else if won == 0 {
            self.turn = (seat + 1) % self.seats;
        }
        let mut ev = vec![json!({"e": "place", "seat": seat, "i": l})];
        if won > 0 {
            ev.push(json!({"e": "home", "seat": seat, "n": won}));
        }
        Ok(ev)
    }
    fn view(&self, _seat: i32) -> Value {
        json!({"game": "dots", "seats": self.seats, "n": self.n, "lines": self.lines,
               "boxes": self.boxes, "scores": self.scores, "turn": self.current(),
               "winner": self.winner(), "over": self.over,
               "draw": self.over && self.leader().is_none(), "last": self.last})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        self.current()?;
        let free = self.free();
        if free.is_empty() {
            return None;
        }
        let take: Vec<usize> = free
            .iter()
            .copied()
            .filter(|&l| self.completes(l))
            .collect();
        let safe: Vec<usize> = free.iter().copied().filter(|&l| self.safe(l)).collect();
        let pick = if level == 1 {
            if !take.is_empty() && self.rng.below(10) < 7 {
                take[0]
            } else {
                free[self.rng.below(free.len())]
            }
        } else if let Some(l) = if level >= 3 {
            self.double_cross()
        } else {
            None
        } {
            l
        } else if !take.is_empty() {
            take[0]
        } else if !safe.is_empty() {
            safe[self.rng.below(safe.len())]
        } else {
            // Every move gives something away: give the shortest chain.
            let mut best = (usize::MAX, free[0]);
            for &l in &free {
                let mut after = self.lines.clone();
                after[l] = 1;
                let cost = self.harvest(after);
                if cost < best.0 {
                    best = (cost, l);
                }
            }
            best.1
        };
        Some(json!({"t": "line", "i": pick}))
    }
    fn winner(&self) -> Option<usize> {
        if self.over {
            self.leader()
        } else {
            None
        }
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let mut v = vec![
            format!("{0}x{0} dots; draw one line per turn", self.n),
            "Close a box to own it and play again".to_string(),
            "Most boxes wins; equal top score is a draw".to_string(),
        ];
        if self.scores[0] > 0 && self.lines.iter().all(|&l| l == 0) {
            v.push(format!("Handicap: player 1 starts with {}", self.scores[0]));
        }
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let boxes = self
            .boxes
            .iter()
            .filter(|&&b| b as usize == seat + 1)
            .count();
        json!({"won": u8::from(self.winner() == Some(seat)), "boxes": boxes})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, n: u64) -> Dots {
        Dots::new(&json!({"seats": seats, "seed": 9, "opts": {"size": n}})).unwrap()
    }
    fn line(e: &mut Dots, s: usize, l: usize) {
        e.act(s, &json!({"t": "line", "i": l})).unwrap();
    }

    #[test]
    fn closing_a_box_scores_and_keeps_the_turn() {
        let mut e = g(2, 4);
        let [a, b, c, d] = e.sides(0);
        line(&mut e, 0, a);
        line(&mut e, 1, b);
        line(&mut e, 0, c);
        line(&mut e, 1, d);
        assert_eq!(e.scores, vec![0, 1]);
        assert_eq!(e.current(), Some(1));
        assert!(e.act(1, &json!({"t": "line", "i": d})).is_err());
    }

    #[test]
    fn every_size_and_level_finishes_with_all_boxes_owned() {
        for n in 4..=7 {
            for level in 1..=3 {
                for seats in 2..=4 {
                    let mut e = g(seats, n);
                    while let Some(s) = e.current() {
                        let a = e.ai(level).unwrap();
                        e.act(s, &a).unwrap();
                    }
                    assert!(e.boxes.iter().all(|&b| b != 0));
                    assert_eq!(e.scores.iter().sum::<u32>() as usize, e.boxes.len());
                }
            }
        }
    }
}
