//! Mancala for two players.
//! `kalah`: 6 pits a side, sow into your own store, extra turn and capture.
//! `pallanguzhi`: South Indian style, 7 pits a side, relay sowing (one round; homes differ by place).
//!
//! Board layout: seat 0 pits `0..m`, store 0 at `m`, seat 1 pits `m+1..2m+1`, store 1 at `2m+1`.
//! Every change of a move is recorded as `[pit, delta]` so the UI can replay it seed by seed.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const TURN_LIMIT: u32 = 300;
/// Safety stop for an endless relay.
const DROP_LIMIT: usize = 400;

#[derive(Clone)]
struct Board {
    m: usize,
    relay: bool,
    pits: Vec<i32>,
    turn: usize,
    over: bool,
    plies: u32,
}

impl Board {
    fn store(&self, seat: usize) -> usize {
        self.m + seat * (self.m + 1)
    }
    fn pit(&self, seat: usize, k: usize) -> usize {
        seat * (self.m + 1) + k
    }
    fn is_store(&self, i: usize) -> bool {
        i == self.store(0) || i == self.store(1)
    }
    fn side_empty(&self, seat: usize) -> bool {
        (0..self.m).all(|k| self.pits[self.pit(seat, k)] == 0)
    }
    fn legal(&self) -> Vec<usize> {
        if self.over {
            return vec![];
        }
        (0..self.m)
            .filter(|&k| self.pits[self.pit(self.turn, k)] > 0)
            .collect()
    }
    fn change(&mut self, ops: &mut Vec<[i32; 2]>, i: usize, d: i32) {
        self.pits[i] += d;
        ops.push([i as i32, d]);
    }
    fn take(&mut self, ops: &mut Vec<[i32; 2]>, from: usize, to: usize) {
        let n = self.pits[from];
        if n > 0 {
            self.change(ops, from, -n);
            self.change(ops, to, n);
        }
    }
    fn finish(&mut self, ops: &mut Vec<[i32; 2]>) {
        for seat in 0..2 {
            for k in 0..self.m {
                let (from, to) = (self.pit(seat, k), self.store(seat));
                self.take(ops, from, to);
            }
        }
        self.over = true;
    }

    /// Plays pit `k` of the side to move; returns true when the same player moves again.
    fn sow(&mut self, k: usize, ops: &mut Vec<[i32; 2]>) -> bool {
        let seat = self.turn;
        let len = self.pits.len();
        let mut at = self.pit(seat, k);
        let mut hand = self.pits[at];
        self.change(ops, at, -hand);
        let mut again = false;
        let mut drops = 0;
        loop {
            while hand > 0 {
                at = (at + 1) % len;
                // Kalah skips the other store; Pallanguzhi never sows into a store.
                if (self.relay && self.is_store(at)) || at == self.store(1 - seat) {
                    continue;
                }
                self.change(ops, at, 1);
                hand -= 1;
                drops += 1;
                // "pasu": four seeds go to the owner of the pit (not on the very last seed)
                if self.relay && self.pits[at] == 4 && hand > 0 {
                    let owner = usize::from(at > self.store(0));
                    let home = self.store(owner);
                    self.take(ops, at, home);
                }
            }
            if !self.relay {
                if at == self.store(seat) {
                    again = true;
                } else if !self.is_store(at)
                    && self.pits[at] == 1
                    && usize::from(at > self.store(0)) == seat
                {
                    let across = 2 * self.m - at;
                    if self.pits[across] > 0 {
                        let home = self.store(seat);
                        self.take(ops, across, home);
                        self.take(ops, at, home);
                    }
                }
                break;
            }
            let mut next = (at + 1) % len;
            if self.is_store(next) {
                next = (next + 1) % len;
            }
            if self.pits[next] > 0 && drops < DROP_LIMIT {
                hand = self.pits[next];
                self.change(ops, next, -hand);
                at = next;
                continue;
            }
            if self.pits[next] == 0 {
                let mut after = (next + 1) % len;
                if self.is_store(after) {
                    after = (after + 1) % len;
                }
                let home = self.store(seat);
                self.take(ops, after, home);
            }
            break;
        }
        self.plies += 1;
        if !again {
            self.turn = 1 - seat;
        }
        let ended = if self.relay {
            self.side_empty(self.turn)
        } else {
            self.side_empty(0) || self.side_empty(1)
        };
        if ended || self.plies >= TURN_LIMIT {
            self.finish(ops);
        }
        again && !self.over
    }

    fn eval(&self, seat: usize) -> i32 {
        let d = self.pits[self.store(seat)] - self.pits[self.store(1 - seat)];
        if self.over {
            d.signum() * 10_000 + d
        } else {
            d * 10
        }
    }

    /// Value for `seat`; extra turns keep the same side maximising.
    fn search(&self, seat: usize, depth: u8, mut alpha: i32, mut beta: i32) -> i32 {
        if self.over || depth == 0 {
            return self.eval(seat);
        }
        let mine = self.turn == seat;
        let mut best = if mine { i32::MIN } else { i32::MAX };
        for k in self.legal() {
            let mut next = self.clone();
            next.sow(k, &mut Vec::new());
            let v = next.search(seat, depth - 1, alpha, beta);
            if mine {
                best = best.max(v);
                alpha = alpha.max(v);
            } else {
                best = best.min(v);
                beta = beta.min(v);
            }
            if alpha >= beta {
                break;
            }
        }
        best
    }
}

pub struct Mancala {
    b: Board,
    seeds: i32,
    last: Vec<usize>,
    rng: Rng,
}

impl Mancala {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let relay = cfg.get("mode").and_then(|x| x.as_str()) == Some("pallanguzhi");
        let m = if relay { 7 } else { 6 };
        let seeds = super::opt_i64(cfg, "seeds", if relay { 5 } else { 4 });
        if !(3..=6).contains(&seeds) {
            return Err("3 to 6 seeds per pit".into());
        }
        let seeds = seeds as i32;
        let mut pits = vec![seeds; 2 * m + 2];
        pits[m] = 0;
        pits[2 * m + 1] = 0;
        Ok(Mancala {
            b: Board {
                m,
                relay,
                pits,
                turn: 0,
                over: false,
                plies: 0,
            },
            seeds,
            last: vec![],
            rng: Rng::new(super::seed(cfg)),
        })
    }
}

impl Engine for Mancala {
    fn id(&self) -> &'static str {
        "mancala"
    }
    fn seats(&self) -> usize {
        2
    }
    fn current(&self) -> Option<usize> {
        (!self.b.over).then_some(self.b.turn)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        if a.get("t").and_then(|x| x.as_str()) != Some("sow") {
            return Err("unknown action".into());
        }
        let k = super::arg_index(a, "pit", self.b.m)?;
        let from = self.b.pit(seat, k);
        if self.b.pits[from] == 0 {
            return Err("That pit is empty".into());
        }
        let start = self.b.pits.clone();
        let mut ops = vec![];
        let again = self.b.sow(k, &mut ops);
        self.last = vec![from];
        let mut ev = vec![json!({"e": "sow", "seat": seat, "start": start, "ops": ops})];
        if again {
            ev.push(json!({"e": "home", "seat": seat}));
        }
        Ok(ev)
    }
    fn view(&self, _seat: i32) -> Value {
        json!({"game": "mancala", "seats": 2, "m": self.b.m, "pits": self.b.pits,
               "mode": if self.b.relay { "pallanguzhi" } else { "kalah" }, "turn": self.current(),
               "winner": self.winner(), "over": self.b.over, "last": self.last,
               "draw": self.b.over && self.winner().is_none()})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        let seat = self.current()?;
        let moves = self.b.legal();
        if moves.is_empty() {
            return None;
        }
        let depth = match level {
            1 => 0,
            2 => 3,
            _ => 6,
        };
        let mut pick = moves[self.rng.below(moves.len())];
        if level > 1 || self.rng.below(2) == 0 {
            let mut best = i32::MIN;
            for &k in &moves {
                let mut next = self.b.clone();
                next.sow(k, &mut Vec::new());
                let v = next.search(seat, depth, i32::MIN, i32::MAX);
                if v > best {
                    best = v;
                    pick = k;
                }
            }
        }
        Some(json!({"t": "sow", "pit": pick}))
    }
    fn winner(&self) -> Option<usize> {
        if !self.b.over {
            return None;
        }
        let a = self.b.pits[self.b.store(0)];
        let c = self.b.pits[self.b.store(1)];
        match a.cmp(&c) {
            std::cmp::Ordering::Greater => Some(0),
            std::cmp::Ordering::Less => Some(1),
            std::cmp::Ordering::Equal => None,
        }
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let mut v = vec![format!(
            "{} pits a side, {} seeds each",
            self.b.m, self.seeds
        )];
        if self.b.relay {
            v.push("Sow one seed per pit, then lift the next pit".into());
            v.push("Stop at an empty pit; win the pit after it".into());
            v.push("A pit reaching four goes to its owner".into());
            v.push("Round ends when you have no seeds to play".into());
        } else {
            v.push("Sow anticlockwise, also into your store".into());
            v.push("Last seed in your store = play again".into());
            v.push("Last seed in your empty pit takes across".into());
            v.push("One side empty ends the game".into());
        }
        v.push("More seeds in your store wins".into());
        v
    }
    fn stats(&self, seat: usize) -> Value {
        json!({"won": u8::from(self.winner() == Some(seat)),
               "seeds": self.b.pits[self.b.store(seat.min(1))]})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(mode: &str, seeds: i64) -> Mancala {
        Mancala::new(&json!({"mode": mode, "seed": 2, "opts": {"seeds": seeds}})).unwrap()
    }

    #[test]
    fn kalah_extra_turn_and_replay_matches_the_board() {
        let mut e = g("kalah", 4);
        let ev = e.act(0, &json!({"t": "sow", "pit": 2})).unwrap();
        assert_eq!(e.current(), Some(0));
        let mut p: Vec<i64> = serde_json::from_value(ev[0]["start"].clone()).unwrap();
        for op in ev[0]["ops"].as_array().unwrap() {
            p[op[0].as_u64().unwrap() as usize] += op[1].as_i64().unwrap();
        }
        assert_eq!(json!(p), e.view(0)["pits"]);
    }

    #[test]
    fn kalah_capture_takes_the_opposite_pit() {
        let mut e = g("kalah", 4);
        e.b.pits = vec![1, 0, 3, 3, 3, 3, 0, 3, 3, 3, 3, 5, 3, 0];
        e.act(0, &json!({"t": "sow", "pit": 0})).unwrap();
        assert_eq!(e.b.pits[6], 6);
        assert_eq!(e.b.pits[11], 0);
    }

    #[test]
    fn seeds_are_conserved_and_every_game_ends() {
        for (mode, m) in [("kalah", 6), ("pallanguzhi", 7)] {
            for seeds in 3..=6 {
                for level in 1..=3 {
                    let mut e = g(mode, seeds);
                    let mut steps = 0;
                    while let Some(s) = e.current() {
                        let a = e.ai(level).unwrap();
                        e.act(s, &a).unwrap();
                        assert_eq!(e.b.pits.iter().sum::<i32>(), 2 * m * seeds as i32);
                        assert!(e.b.pits.iter().all(|&x| x >= 0));
                        steps += 1;
                        assert!(steps <= TURN_LIMIT);
                    }
                }
            }
        }
    }
}
