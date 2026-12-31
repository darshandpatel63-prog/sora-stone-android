//! Memory Match: 4x4, 6x6 or 8x8 cards, solo or 2-4 players.
//! A pair scores and keeps the turn. Face-down cards never leave the engine.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

pub struct Memory {
    n: usize,
    seats: usize,
    cards: Vec<u8>,
    owner: Vec<u8>,
    first: Option<usize>,
    /// The last two cards that did not match; visible until the next flip.
    missed: Vec<usize>,
    /// All cards are shown until the first "hide" (optional study time).
    study: bool,
    /// How memorable each seen card is (None = never seen). Bots of a level recall part of them.
    seen: Vec<Option<f64>>,
    scores: Vec<u32>,
    turn: usize,
    moves: u32,
    mode: String,
    rng: Rng,
}

impl Memory {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let n = super::opt_i64(cfg, "size", 4);
        if ![4, 6, 8].contains(&n) {
            return Err("grid must be 4, 6 or 8".into());
        }
        let n = n as usize;
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(1);
        if !(1..=4).contains(&seats) {
            return Err("1 to 4 players".into());
        }
        let mode = cfg.get("mode").and_then(|x| x.as_str()).unwrap_or("emoji");
        let mode = if ["emoji", "shapes", "numbers"].contains(&mode) {
            mode
        } else {
            "emoji"
        };
        let mut rng = Rng::new(super::seed(cfg));
        let mut cards: Vec<u8> = (0..n * n).map(|i| (i / 2) as u8).collect();
        for i in (1..cards.len()).rev() {
            let j = rng.below(i + 1);
            cards.swap(i, j);
        }
        Ok(Memory {
            n,
            seats: seats as usize,
            owner: vec![0; n * n],
            seen: vec![None; n * n],
            cards,
            first: None,
            missed: vec![],
            study: super::opt_i64(cfg, "peek", 0) > 0,
            scores: vec![0; seats as usize],
            turn: 0,
            moves: 0,
            mode: mode.to_string(),
            rng,
        })
    }

    fn over(&self) -> bool {
        self.owner.iter().all(|&o| o != 0)
    }

    fn leader(&self) -> Option<usize> {
        let top = *self.scores.iter().max()?;
        let who: Vec<usize> = (0..self.seats).filter(|&s| self.scores[s] == top).collect();
        (who.len() == 1).then(|| who[0])
    }
}

impl Engine for Memory {
    fn id(&self) -> &'static str {
        "memory"
    }
    fn seats(&self) -> usize {
        self.seats
    }
    fn current(&self) -> Option<usize> {
        (!self.over()).then_some(self.turn)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "hide" if self.study => {
                self.study = false;
                Ok(vec![json!({"e": "play", "seat": seat})])
            }
            "flip" => {
                if self.study {
                    return Err("Study time: tap Start first".into());
                }
                let i = super::arg_index(a, "i", self.cards.len())?;
                if self.owner[i] != 0 || self.first == Some(i) {
                    return Err("Pick a face-down card".into());
                }
                self.missed.clear();
                if self.seen[i].is_none() {
                    self.seen[i] = Some(self.rng.next());
                }
                let mut ev = vec![json!({"e": "play", "seat": seat, "i": i})];
                match self.first.take() {
                    None => self.first = Some(i),
                    Some(f) => {
                        self.moves += 1;
                        if self.cards[f] == self.cards[i] {
                            self.owner[f] = seat as u8 + 1;
                            self.owner[i] = seat as u8 + 1;
                            self.scores[seat] += 1;
                            ev.push(json!({"e": "home", "seat": seat}));
                        } else {
                            self.missed = vec![f, i];
                            self.turn = (seat + 1) % self.seats;
                        }
                    }
                }
                Ok(ev)
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, _seat: i32) -> Value {
        let cards: Vec<i32> = (0..self.cards.len())
            .map(|i| {
                let up = self.study
                    || self.owner[i] != 0
                    || self.first == Some(i)
                    || self.missed.contains(&i);
                if up {
                    self.cards[i] as i32
                } else {
                    -1
                }
            })
            .collect();
        let over = self.over();
        json!({"game": "memory", "seats": self.seats, "n": self.n, "mode": self.mode,
               "cards": cards, "owner": self.owner, "missed": self.missed, "study": self.study,
               "scores": self.scores, "moves": self.moves, "turn": self.current(),
               "winner": self.winner(), "over": over,
               "draw": over && self.seats > 1 && self.leader().is_none()})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        self.current()?;
        if self.study {
            return Some(json!({"t": "hide"}));
        }
        let recall = match level {
            1 => 0.25,
            2 => 0.6,
            _ => 1.0,
        };
        let hidden: Vec<usize> = (0..self.cards.len())
            .filter(|&i| self.owner[i] == 0 && self.first != Some(i))
            .collect();
        let known: Vec<usize> = hidden
            .iter()
            .copied()
            .filter(|&i| self.seen[i].is_some_and(|r| r < recall))
            .collect();
        let unseen: Vec<usize> = hidden
            .iter()
            .copied()
            .filter(|&i| self.seen[i].is_none())
            .collect();
        let pick = match self.first {
            Some(f) => known
                .iter()
                .copied()
                .find(|&i| self.cards[i] == self.cards[f]),
            None => known.iter().copied().find(|&i| {
                known
                    .iter()
                    .any(|&j| j != i && self.cards[i] == self.cards[j])
            }),
        };
        let pick = pick.unwrap_or_else(|| {
            let pool = if unseen.is_empty() { &hidden } else { &unseen };
            pool[self.rng.below(pool.len())]
        });
        Some(json!({"t": "flip", "i": pick}))
    }
    fn winner(&self) -> Option<usize> {
        if self.over() {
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
            format!("{0}x{0} cards, find all the pairs", self.n),
            "Turn over two cards each turn".to_string(),
        ];
        if self.seats == 1 {
            v.push("Solo: finish in as few tries as you can".into());
        } else {
            v.push("A pair scores and you play again".into());
            v.push("Most pairs wins; equal top score is a draw".into());
        }
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let pairs = self.scores.get(seat).copied().unwrap_or(0);
        json!({"won": u8::from(self.seats > 1 && self.winner() == Some(seat)), "pairs": pairs})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, n: u64, peek: u64) -> Memory {
        Memory::new(&json!({"seats": seats, "seed": 3, "opts": {"size": n, "peek": peek}})).unwrap()
    }

    #[test]
    fn face_down_cards_are_never_in_the_view() {
        let mut e = g(2, 4, 0);
        assert!(e.view(0)["cards"]
            .as_array()
            .unwrap()
            .iter()
            .all(|c| c == -1));
        e.act(0, &json!({"t": "flip", "i": 0})).unwrap();
        let v = e.view(1);
        let up = v["cards"]
            .as_array()
            .unwrap()
            .iter()
            .filter(|c| **c != -1)
            .count();
        assert_eq!(up, 1);
        assert!(e.act(0, &json!({"t": "flip", "i": 0})).is_err());
    }

    #[test]
    fn study_time_blocks_flips_until_hidden() {
        let mut e = g(1, 4, 3);
        assert!(e.act(0, &json!({"t": "flip", "i": 1})).is_err());
        e.act(0, &json!({"t": "hide"})).unwrap();
        e.act(0, &json!({"t": "flip", "i": 1})).unwrap();
    }

    #[test]
    fn every_size_finishes_at_every_level() {
        for n in [4, 6, 8] {
            for seats in 1..=4 {
                for level in 1..=3 {
                    let mut e = g(seats, n, 0);
                    let mut steps = 0;
                    while let Some(s) = e.current() {
                        let a = e.ai(level).unwrap();
                        e.act(s, &a).unwrap();
                        steps += 1;
                        assert!(steps < 20_000);
                    }
                    assert_eq!(e.scores.iter().sum::<u32>() as usize, e.cards.len() / 2);
                }
            }
        }
    }
}
