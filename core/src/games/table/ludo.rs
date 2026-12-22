//! Ludo engine (classic / quick / power).
//!
//! # CFG
//! `{"seats":2..=4 (default 4), "mode":"classic"|"quick"|"power" (default classic), "seed":u32, "opts":{}}`
//! Corners (clockwise): 0 red (top-left), 1 green (top-right), 2 yellow (bottom-right), 3 blue (bottom-left).
//! 4 seats → corners 0,1,2,3 · 3 seats → 0,1,2 · 2 seats → 0 and 2. Tokens: 4 (classic/power) or 2 (quick).
//!
//! # ACTIONS  (`act(seat, {"t":...})`)
//! * `{"t":"roll"}`                      – phase "roll", own turn.
//! * `{"t":"move","tok":i}`              – phase "move", `i` must be in `view.legal`.
//! * `{"t":"power","k":"shield","tok":i}`– power mode only; own turn, phase "roll" or "move"; token on the ring,
//!   not on a safe cell, not already shielded. Costs the seat's single shield charge. Shield blocks the NEXT capture.
//! * `{"t":"power","k":"bonus"}`         – power mode only; phase "roll" only; one charge. After this turn's move
//!   the seat rolls once more (does not stack with six/capture/home extras – they share ONE extra roll).
//!   If the turn is voided by a triple six the bonus charge is refunded.
//!
//! # EVENTS  (ordered; all carry seat numbers, not corners)
//! `roll{seat,value}` · `nomove{seat}` · `triple_six{seat}` · `enter{seat,tok}` ·
//! `move{seat,tok,from,to,value}` (progress values -1..=56) · `capture{seat(victim),tok,by,at}` (at = ring index) ·
//! `shield_block{seat(victim),tok,by}` · `shield{seat,tok}` · `bonus{seat}` · `home{seat,tok}` ·
//! `extra{seat}` (same seat rolls again) · `turn{seat}` (turn passed) · `win{seat}`
//!
//! # VIEW(seat)  (same for every seat; Ludo has no hidden information)
//! `over, winner, turn, seats, phase("roll"|"move"|"over"), mode, tokens, corner[seat], pos[seat][tok]` (progress
//! -1 base, 0..=50 ring, 51..=55 lane, 56 home), `xy[seat][tok]` = `[row,col]` in grid units (floats for base slots),
//! `dice` (last roll|null), `sixes` (sixes in a row this turn), `legal` (token ids, only for seat==turn in phase
//! "move"), `acts` (verbs the seat may send now, e.g. `["roll","power:shield","power:bonus"]`), `powers[seat]`
//! `{shield,bonus}` charges left, `shielded[seat][tok]`, `bonus_pending`, `captured[seat]` (captures made),
//! `rolls[seat]`, `log` (<=6 strings).
//!
//! # GEOMETRY
//! `{"size":15,"ring":[[r,c]*52],"lanes":[[[r,c]*5]*4],"centre":[7,7],"safe":[ring idx...],"stars":[..],
//!   "starts":[ring idx per corner],"base":[[[r,c]*4]*4],"colors":["red","green","yellow","blue"]}`
//! Token cell: progress p of a seat on corner k → ring idx `(k*13+p)%52` for p in 0..=50, `lanes[k][p-51]` for
//! 51..=55, centre for 56, `base[k][tok]` for -1.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

pub const RING: usize = 52;
const HOME: i32 = 56;
const SAFE: [usize; 8] = [0, 8, 13, 21, 26, 34, 39, 47];
const COLORS: [&str; 4] = ["red", "green", "yellow", "blue"];

fn ring_cells() -> Vec<(i32, i32)> {
    let mut v: Vec<(i32, i32)> = Vec::with_capacity(RING);
    for c in 1..=5 {
        v.push((6, c));
    }
    for r in (0..=5).rev() {
        v.push((r, 6));
    }
    v.push((0, 7));
    v.push((0, 8));
    for r in 1..=5 {
        v.push((r, 8));
    }
    for c in 9..=14 {
        v.push((6, c));
    }
    v.push((7, 14));
    v.push((8, 14));
    for c in (9..=13).rev() {
        v.push((8, c));
    }
    for r in 9..=14 {
        v.push((r, 8));
    }
    v.push((14, 7));
    v.push((14, 6));
    for r in (9..=13).rev() {
        v.push((r, 6));
    }
    for c in (0..=5).rev() {
        v.push((8, c));
    }
    v.push((7, 0));
    v.push((6, 0));
    v
}

fn lane_cells(corner: usize) -> [(i32, i32); 5] {
    let mut a = [(0, 0); 5];
    for (i, cell) in a.iter_mut().enumerate() {
        let i = i as i32;
        *cell = match corner {
            0 => (7, 1 + i),
            1 => (1 + i, 7),
            2 => (7, 13 - i),
            _ => (13 - i, 7),
        };
    }
    a
}

fn base_slot(corner: usize, tok: usize) -> (f64, f64) {
    let r = if tok < 2 { 1.8 } else { 3.2 };
    let c = if tok & 1 == 0 { 1.8 } else { 3.2 };
    let (dr, dc) = match corner {
        0 => (0.0, 0.0),
        1 => (0.0, 9.0),
        2 => (9.0, 9.0),
        _ => (9.0, 0.0),
    };
    (r + dr, c + dc)
}

fn is_safe(abs: usize) -> bool {
    SAFE.contains(&abs)
}

fn abs_of(corner: usize, p: i32) -> usize {
    (corner * 13 + p.max(0) as usize) % RING
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Mode {
    Classic,
    Quick,
    Power,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Phase {
    Roll,
    Move,
}

#[derive(Clone, Default, Debug)]
struct Stat {
    captures: i64,
    sixes: i64,
    moves: i64,
    captured_times: i64,
    rolls: i64,
}

pub struct Ludo {
    n: usize,
    mode: Mode,
    ntok: usize,
    corners: Vec<usize>,
    pos: Vec<Vec<i32>>,
    shielded: Vec<Vec<bool>>,
    shield_left: Vec<u8>,
    bonus_left: Vec<u8>,
    bonus_pending: bool,
    turn: usize,
    phase: Phase,
    dice: Option<u8>,
    sixes: u8,
    rng: Rng,
    winner: Option<usize>,
    log: Vec<String>,
    st: Vec<Stat>,
}

fn dest(p: i32, d: u8) -> Option<i32> {
    let d = d as i32;
    if p < 0 {
        if d == 6 {
            Some(0)
        } else {
            None
        }
    } else if p + d <= HOME {
        Some(p + d)
    } else {
        None
    }
}

impl Ludo {
    pub fn new(cfg: &Value) -> Result<Ludo, String> {
        let n = match cfg.get("seats") {
            None | Some(Value::Null) => 4,
            Some(v) => v.as_u64().ok_or("bad seats")? as usize,
        };
        if !(2..=4).contains(&n) {
            return Err("seats must be 2..=4".into());
        }
        let mode = match cfg.get("mode") {
            None | Some(Value::Null) => Mode::Classic,
            Some(v) => match v.as_str() {
                Some("classic") => Mode::Classic,
                Some("quick") => Mode::Quick,
                Some("power") => Mode::Power,
                _ => return Err("unknown mode".into()),
            },
        };
        let seed = match cfg.get("seed") {
            None | Some(Value::Null) => 1u32,
            Some(v) => v
                .as_u64()
                .map(|x| x as u32)
                .or_else(|| v.as_i64().map(|x| x as u32))
                .ok_or("bad seed")?,
        };
        let corners = match n {
            2 => vec![0, 2],
            3 => vec![0, 1, 2],
            _ => vec![0, 1, 2, 3],
        };
        let ntok = if mode == Mode::Quick { 2 } else { 4 };
        let pw = if mode == Mode::Power { 1 } else { 0 };
        Ok(Ludo {
            n,
            mode,
            ntok,
            corners,
            pos: vec![vec![-1; ntok]; n],
            shielded: vec![vec![false; ntok]; n],
            shield_left: vec![pw; n],
            bonus_left: vec![pw; n],
            bonus_pending: false,
            turn: 0,
            phase: Phase::Roll,
            dice: None,
            sixes: 0,
            rng: Rng::new(seed),
            winner: None,
            log: Vec::new(),
            st: vec![Stat::default(); n],
        })
    }

    fn over(&self) -> bool {
        self.winner.is_some()
    }

    fn push_log(&mut self, s: String) {
        self.log.push(s);
        if self.log.len() > 6 {
            self.log.remove(0);
        }
    }

    fn name(&self, seat: usize) -> &'static str {
        COLORS[self.corners[seat] % 4]
    }

    fn legal_for(&self, seat: usize, d: u8) -> Vec<usize> {
        (0..self.ntok)
            .filter(|&t| dest(self.pos[seat][t], d).is_some())
            .collect()
    }

    fn legal_now(&self) -> Vec<usize> {
        if self.over() || self.phase != Phase::Move {
            return vec![];
        }
        match self.dice {
            Some(d) => self.legal_for(self.turn, d),
            None => vec![],
        }
    }

    /// Opponent tokens (by (seat,tok)) sitting on ring cell `abs`.
    fn on_cell(&self, except: usize, abs: usize) -> Vec<(usize, usize)> {
        let mut v = Vec::new();
        for s in 0..self.n {
            if s == except {
                continue;
            }
            for t in 0..self.ntok {
                let p = self.pos[s][t];
                if (0..=50).contains(&p) && abs_of(self.corners[s], p) == abs {
                    v.push((s, t));
                }
            }
        }
        v
    }

    /// How many opponent tokens could hit ring cell `abs` with a roll of 1..=6 next turn.
    fn threat(&self, seat: usize, abs: usize) -> usize {
        let mut cnt = 0;
        for s in 0..self.n {
            if s == seat {
                continue;
            }
            for t in 0..self.ntok {
                let p = self.pos[s][t];
                if !(0..=50).contains(&p) {
                    continue;
                }
                let from = abs_of(self.corners[s], p);
                let dist = (abs + RING - from) % RING;
                if (1..=6).contains(&dist) && p + dist as i32 <= 50 {
                    cnt += 1;
                }
            }
        }
        cnt
    }

    fn end_turn(&mut self, ev: &mut Vec<Value>) {
        self.turn = (self.turn + 1) % self.n;
        self.phase = Phase::Roll;
        self.sixes = 0;
        self.bonus_pending = false;
        ev.push(json!({"e":"turn","seat":self.turn}));
    }

    fn grant_extra(&mut self, ev: &mut Vec<Value>) {
        self.phase = Phase::Roll;
        self.bonus_pending = false;
        ev.push(json!({"e":"extra","seat":self.turn}));
    }

    fn do_roll(&mut self) -> Vec<Value> {
        let seat = self.turn;
        let d = (self.rng.below(6) + 1) as u8;
        self.dice = Some(d);
        self.st[seat].rolls += 1;
        let mut ev = vec![json!({"e":"roll","seat":seat,"value":d})];
        self.push_log(format!("{} rolled {}", self.name(seat), d));
        if d == 6 {
            self.st[seat].sixes += 1;
            self.sixes += 1;
            if self.sixes >= 3 {
                ev.push(json!({"e":"triple_six","seat":seat}));
                self.push_log(format!("{}: three sixes, turn lost", self.name(seat)));
                if self.bonus_pending {
                    self.bonus_left[seat] += 1; // refund
                }
                self.end_turn(&mut ev);
                return ev;
            }
        }
        if self.legal_for(seat, d).is_empty() {
            ev.push(json!({"e":"nomove","seat":seat}));
            if d == 6 || self.bonus_pending {
                self.grant_extra(&mut ev);
            } else {
                self.end_turn(&mut ev);
            }
        } else {
            self.phase = Phase::Move;
        }
        ev
    }

    fn do_move(&mut self, tok: usize) -> Vec<Value> {
        let seat = self.turn;
        let d = self.dice.unwrap_or(0);
        let from = self.pos[seat][tok];
        let to = dest(from, d).unwrap_or(from);
        self.pos[seat][tok] = to;
        self.st[seat].moves += 1;
        let mut ev = Vec::new();
        if from < 0 {
            ev.push(json!({"e":"enter","seat":seat,"tok":tok}));
        }
        ev.push(json!({"e":"move","seat":seat,"tok":tok,"from":from,"to":to,"value":d}));
        if to > 50 {
            self.shielded[seat][tok] = false;
        }
        let mut extra = d == 6;
        if (0..=50).contains(&to) {
            let a = abs_of(self.corners[seat], to);
            if !is_safe(a) {
                let mut hit = false;
                for (s, t) in self.on_cell(seat, a) {
                    if self.shielded[s][t] {
                        self.shielded[s][t] = false;
                        ev.push(json!({"e":"shield_block","seat":s,"tok":t,"by":seat}));
                        self.push_log(format!(
                            "{}'s shield blocked {}",
                            self.name(s),
                            self.name(seat)
                        ));
                    } else {
                        self.pos[s][t] = -1;
                        self.st[s].captured_times += 1;
                        self.st[seat].captures += 1;
                        ev.push(json!({"e":"capture","seat":s,"tok":t,"by":seat,"at":a}));
                        self.push_log(format!("{} captured {}", self.name(seat), self.name(s)));
                        hit = true;
                    }
                }
                if hit {
                    extra = true;
                }
            }
        }
        if to == HOME {
            ev.push(json!({"e":"home","seat":seat,"tok":tok}));
            self.push_log(format!("{} token home", self.name(seat)));
            extra = true;
            if self.pos[seat].iter().all(|&p| p == HOME) {
                self.winner = Some(seat);
                self.dice = None;
                ev.push(json!({"e":"win","seat":seat}));
                self.push_log(format!("{} wins!", self.name(seat)));
                return ev;
            }
        }
        if self.bonus_pending {
            extra = true;
        }
        if extra {
            self.grant_extra(&mut ev);
        } else {
            self.end_turn(&mut ev);
        }
        ev
    }

    fn do_power(&mut self, k: &str, tok: Option<usize>) -> Vec<Value> {
        let seat = self.turn;
        if k == "shield" {
            if let Some(t) = tok {
                self.shield_left[seat] -= 1;
                self.shielded[seat][t] = true;
                self.push_log(format!("{} shielded a token", self.name(seat)));
                return vec![json!({"e":"shield","seat":seat,"tok":t})];
            }
        } else {
            self.bonus_left[seat] -= 1;
            self.bonus_pending = true;
            self.push_log(format!("{} plays bonus roll", self.name(seat)));
            return vec![json!({"e":"bonus","seat":seat})];
        }
        vec![]
    }

    fn parse_tok(&self, action: &Value) -> Result<usize, String> {
        let t = action
            .get("tok")
            .and_then(|v| v.as_u64())
            .ok_or("missing tok")? as usize;
        if t >= self.ntok {
            return Err("bad tok".into());
        }
        Ok(t)
    }

    fn can_shield(&self, seat: usize, t: usize) -> bool {
        let p = self.pos[seat][t];
        self.shield_left[seat] > 0
            && !self.shielded[seat][t]
            && (0..=50).contains(&p)
            && !is_safe(abs_of(self.corners[seat], p))
    }

    fn xy(&self, seat: usize, tok: usize) -> Value {
        let p = self.pos[seat][tok];
        let k = self.corners[seat];
        if p < 0 {
            let (r, c) = base_slot(k, tok);
            json!([r, c])
        } else if p <= 50 {
            let (r, c) = ring_cells()[abs_of(k, p)];
            json!([r, c])
        } else if p < HOME {
            let (r, c) = lane_cells(k)[(p - 51) as usize];
            json!([r, c])
        } else {
            json!([7, 7])
        }
    }

    // ---------- AI ----------
    fn score_move(&self, seat: usize, tok: usize, d: u8) -> f64 {
        let from = self.pos[seat][tok];
        let Some(to) = dest(from, d) else {
            return f64::MIN;
        };
        let k = self.corners[seat];
        let mut s = to as f64 * 0.5;
        if from < 0 {
            s += 40.0;
        }
        if to == HOME {
            s += 80.0;
        }
        if to > 50 {
            s += 25.0; // lanes are safe
        }
        if (0..=50).contains(&to) {
            let a = abs_of(k, to);
            let victims: Vec<(usize, usize)> = self
                .on_cell(seat, a)
                .into_iter()
                .filter(|&(s2, t2)| !self.shielded[s2][t2])
                .collect();
            if !is_safe(a) && !victims.is_empty() {
                s += 100.0;
                for (s2, t2) in &victims {
                    s += self.pos[*s2][*t2] as f64;
                }
            }
            if is_safe(a) {
                s += 25.0;
            } else {
                let th = self.threat(seat, a) as f64;
                s -= th * (30.0 + to as f64 * 0.3);
            }
        }
        if (0..=50).contains(&from) {
            let a0 = abs_of(k, from);
            if !is_safe(a0) && !self.shielded[seat][tok] {
                let th = self.threat(seat, a0) as f64;
                s += th * (12.0 + from as f64 * 0.2); // escaping danger
            }
        }
        s
    }

    fn pick_move(&mut self, level: u8) -> usize {
        let seat = self.turn;
        let d = self.dice.unwrap_or(1);
        let legal = self.legal_for(seat, d);
        if legal.len() <= 1 {
            return legal.first().copied().unwrap_or(0);
        }
        match level {
            0 | 1 => legal[self.rng.below(legal.len())],
            2 => {
                let k = self.corners[seat];
                let capt = |me: &Ludo, t: usize| -> bool {
                    match dest(me.pos[seat][t], d) {
                        Some(to) if (0..=50).contains(&to) => {
                            let a = abs_of(k, to);
                            !is_safe(a)
                                && me
                                    .on_cell(seat, a)
                                    .iter()
                                    .any(|&(s2, t2)| !me.shielded[s2][t2])
                        }
                        _ => false,
                    }
                };
                if let Some(&t) = legal.iter().find(|&&t| capt(self, t)) {
                    return t;
                }
                if let Some(&t) = legal
                    .iter()
                    .find(|&&t| dest(self.pos[seat][t], d) == Some(HOME))
                {
                    return t;
                }
                if let Some(&t) = legal.iter().find(|&&t| self.pos[seat][t] < 0) {
                    return t;
                }
                // furthest-back token on the board
                *legal
                    .iter()
                    .min_by_key(|&&t| self.pos[seat][t])
                    .unwrap_or(&legal[0])
            }
            _ => {
                let mut best = legal[0];
                let mut bs = f64::MIN;
                for &t in &legal {
                    let sc = self.score_move(seat, t, d);
                    if sc > bs {
                        bs = sc;
                        best = t;
                    }
                }
                best
            }
        }
    }

    /// Token the expert AI would like to shield (on ring, unsafe, threatened), most advanced first.
    fn shield_target(&self, seat: usize) -> Option<usize> {
        let k = self.corners[seat];
        let mut best: Option<(usize, i32)> = None;
        for t in 0..self.ntok {
            if !self.can_shield(seat, t) {
                continue;
            }
            let p = self.pos[seat][t];
            if self.threat(seat, abs_of(k, p)) > 0 && best.map_or(true, |(_, bp)| p > bp) {
                best = Some((t, p));
            }
        }
        best.map(|(t, _)| t)
    }
}

impl Engine for Ludo {
    fn id(&self) -> &'static str {
        "ludo"
    }
    fn seats(&self) -> usize {
        self.n
    }
    fn current(&self) -> Option<usize> {
        if self.over() {
            None
        } else {
            Some(self.turn)
        }
    }

    fn act(&mut self, seat: usize, action: &Value) -> Result<Vec<Value>, String> {
        let obj = action.as_object().ok_or("action must be an object")?;
        let t = obj.get("t").and_then(|v| v.as_str()).ok_or("missing t")?;
        if self.over() {
            return Err("game over".into());
        }
        if seat >= self.n || seat != self.turn {
            return Err("not your turn".into());
        }
        match t {
            "roll" => {
                if self.phase != Phase::Roll {
                    return Err("not in roll phase".into());
                }
                Ok(self.do_roll())
            }
            "move" => {
                if self.phase != Phase::Move {
                    return Err("not in move phase".into());
                }
                let tok = self.parse_tok(action)?;
                if !self.legal_now().contains(&tok) {
                    return Err("illegal move".into());
                }
                Ok(self.do_move(tok))
            }
            "power" => {
                if self.mode != Mode::Power {
                    return Err("powers disabled".into());
                }
                match obj.get("k").and_then(|v| v.as_str()) {
                    Some("shield") => {
                        let tok = self.parse_tok(action)?;
                        if !self.can_shield(seat, tok) {
                            return Err("cannot shield".into());
                        }
                        Ok(self.do_power("shield", Some(tok)))
                    }
                    Some("bonus") => {
                        if self.phase != Phase::Roll {
                            return Err("bonus only before rolling".into());
                        }
                        if self.bonus_left[seat] == 0 || self.bonus_pending {
                            return Err("no bonus charge".into());
                        }
                        Ok(self.do_power("bonus", None))
                    }
                    _ => Err("unknown power".into()),
                }
            }
            _ => Err("unknown action".into()),
        }
    }

    fn view(&self, seat: i32) -> Value {
        let phase = if self.over() {
            "over"
        } else if self.phase == Phase::Roll {
            "roll"
        } else {
            "move"
        };
        let mine = seat >= 0 && !self.over() && seat as usize == self.turn;
        let legal = if mine { self.legal_now() } else { vec![] };
        let mut acts: Vec<String> = Vec::new();
        if mine {
            if self.phase == Phase::Roll {
                acts.push("roll".into());
            } else {
                acts.push("move".into());
            }
            if self.mode == Mode::Power {
                let s = self.turn;
                if (0..self.ntok).any(|t| self.can_shield(s, t)) {
                    acts.push("power:shield".into());
                }
                if self.phase == Phase::Roll && self.bonus_left[s] > 0 && !self.bonus_pending {
                    acts.push("power:bonus".into());
                }
            }
        }
        let xy: Vec<Vec<Value>> = (0..self.n)
            .map(|s| (0..self.ntok).map(|t| self.xy(s, t)).collect())
            .collect();
        json!({
            "over": self.over(),
            "winner": self.winner,
            "turn": self.current(),
            "seats": self.n,
            "phase": phase,
            "mode": match self.mode { Mode::Classic => "classic", Mode::Quick => "quick", Mode::Power => "power" },
            "tokens": self.ntok,
            "corner": self.corners,
            "pos": self.pos,
            "xy": xy,
            "dice": self.dice,
            "sixes": self.sixes,
            "legal": legal,
            "acts": acts,
            "powers": (0..self.n).map(|s| json!({"shield":self.shield_left[s],"bonus":self.bonus_left[s]})).collect::<Vec<_>>(),
            "shielded": self.shielded,
            "bonus_pending": self.bonus_pending,
            "captured": self.st.iter().map(|s| s.captures).collect::<Vec<_>>(),
            "rolls": self.st.iter().map(|s| s.rolls).collect::<Vec<_>>(),
            "log": self.log,
        })
    }

    fn ai(&mut self, level: u8) -> Option<Value> {
        if self.over() {
            return None;
        }
        let seat = self.turn;
        let level = level.clamp(1, 3);
        if self.mode == Mode::Power && level == 3 {
            if let Some(t) = self.shield_target(seat) {
                return Some(json!({"t":"power","k":"shield","tok":t}));
            }
            if self.phase == Phase::Roll
                && self.bonus_left[seat] > 0
                && !self.bonus_pending
                && self.sixes == 0
                && self.pos[seat].iter().any(|&p| p >= 0)
            {
                return Some(json!({"t":"power","k":"bonus"}));
            }
        }
        match self.phase {
            Phase::Roll => Some(json!({"t":"roll"})),
            Phase::Move => {
                let t = self.pick_move(level);
                Some(json!({"t":"move","tok":t}))
            }
        }
    }

    fn winner(&self) -> Option<usize> {
        self.winner
    }

    fn geometry(&self) -> Value {
        let ring: Vec<Value> = ring_cells().iter().map(|&(r, c)| json!([r, c])).collect();
        let lanes: Vec<Value> = (0..4)
            .map(|k| Value::Array(lane_cells(k).iter().map(|&(r, c)| json!([r, c])).collect()))
            .collect();
        let base: Vec<Value> = (0..4)
            .map(|k| {
                Value::Array(
                    (0..4)
                        .map(|t| {
                            let (r, c) = base_slot(k, t);
                            json!([r, c])
                        })
                        .collect(),
                )
            })
            .collect();
        json!({
            "size": 15,
            "ring": ring,
            "lanes": lanes,
            "centre": [7, 7],
            "safe": SAFE,
            "stars": [8, 21, 34, 47],
            "starts": [0, 13, 26, 39],
            "base": base,
            "colors": COLORS,
        })
    }

    fn rules(&self) -> Vec<String> {
        let mut v = vec![
            format!("{} tokens each; first to bring all home wins", self.ntok),
            "Roll a 6 to bring a token out of base".to_string(),
            "Exact roll needed to reach home".to_string(),
            "Extra roll: a six, a capture, or a token home".to_string(),
            "Three sixes in a row: third six is void, turn ends".to_string(),
            "Land on an opponent (not on a safe cell) to capture it".to_string(),
            "Safe cells: starts and stars; tokens may share them".to_string(),
        ];
        if self.mode == Mode::Power {
            v.push("Power: 1 Shield (blocks next capture), 1 Bonus roll".to_string());
        }
        v
    }

    fn stats(&self, seat: usize) -> Value {
        if seat >= self.n {
            return json!({});
        }
        let s = &self.st[seat];
        json!({
            "captures": s.captures,
            "sixes": s.sixes,
            "home_tokens": self.pos[seat].iter().filter(|&&p| p == HOME).count(),
            "moves": s.moves,
            "captured_times": s.captured_times,
            "rolls": s.rolls,
            "won": (self.winner == Some(seat)) as i32,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk(seats: usize, mode: &str, seed: u32) -> Ludo {
        Ludo::new(&json!({"seats":seats,"mode":mode,"seed":seed})).unwrap()
    }

    fn roll_val(g: &mut Ludo, seat: usize, d: u8) -> Vec<Value> {
        // force a specific die by setting state then emulating do_roll's tail
        g.dice = Some(d);
        let _ = seat;
        g.phase = Phase::Move;
        vec![]
    }

    #[test]
    fn ring_geometry() {
        let r = ring_cells();
        assert_eq!(r.len(), 52);
        let mut set = std::collections::HashSet::new();
        for c in &r {
            assert!(set.insert(*c), "dup {:?}", c);
            assert!((0..15).contains(&c.0) && (0..15).contains(&c.1));
        }
        for i in 0..52 {
            let a = r[i];
            let b = r[(i + 1) % 52];
            assert!(
                (a.0 - b.0).abs() <= 1 && (a.1 - b.1).abs() <= 1 && a != b,
                "ring {} {:?}->{:?}",
                i,
                a,
                b
            );
        }
        // starts
        assert_eq!(r[0], (6, 1));
        assert_eq!(r[13], (1, 8));
        assert_eq!(r[26], (8, 13));
        assert_eq!(r[39], (13, 6));
        // stars
        assert_eq!(r[8], (2, 6));
        assert_eq!(r[21], (6, 12));
        assert_eq!(r[34], (12, 8));
        assert_eq!(r[47], (8, 2));
    }

    #[test]
    fn lanes_connect_to_ring_and_centre() {
        let r = ring_cells();
        for k in 0..4 {
            let l = lane_cells(k);
            // lane entry is adjacent to ring cell at p=50 of that corner (abs = k*13+50)
            let last = r[abs_of(k, 50)];
            let first = l[0];
            assert!(
                (last.0 - first.0).abs() <= 1 && (last.1 - first.1).abs() <= 1,
                "corner {}",
                k
            );
            for i in 0..4 {
                let d = (l[i].0 - l[i + 1].0).abs() + (l[i].1 - l[i + 1].1).abs();
                assert_eq!(d, 1);
            }
            let end = l[4];
            assert_eq!((end.0 - 7).abs() + (end.1 - 7).abs(), 2);
        }
        // geometry value shape
        let g = mk(4, "classic", 1).geometry();
        assert_eq!(g["ring"].as_array().map(|a| a.len()), Some(52));
        assert_eq!(g["safe"].as_array().map(|a| a.len()), Some(8));
    }

    #[test]
    fn config_validation() {
        assert!(Ludo::new(&json!({"seats":1})).is_err());
        assert!(Ludo::new(&json!({"seats":5})).is_err());
        assert!(Ludo::new(&json!({"mode":"zzz"})).is_err());
        assert!(Ludo::new(&json!({"seats":"x"})).is_err());
        assert!(Ludo::new(&json!({})).is_ok());
        assert_eq!(mk(2, "classic", 1).corners, vec![0, 2]);
        assert_eq!(mk(3, "classic", 1).corners, vec![0, 1, 2]);
        assert_eq!(mk(2, "quick", 1).ntok, 2);
    }

    #[test]
    fn six_needed_to_leave_base() {
        let g = mk(2, "classic", 1);
        for d in 1..=5 {
            assert!(g.legal_for(0, d).is_empty());
        }
        assert_eq!(g.legal_for(0, 6).len(), 4);
    }

    #[test]
    fn exact_finish() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 53;
        assert_eq!(g.legal_for(0, 3), vec![0]);
        assert!(g.legal_for(0, 4).is_empty());
        assert_eq!(dest(55, 1), Some(56));
        assert_eq!(dest(55, 2), None);
    }

    #[test]
    fn capture_on_unsafe_gives_extra() {
        let mut g = mk(2, "classic", 1);
        // seat0 corner0 p=3 -> abs3 ; seat1 corner2 token at abs 6 = p (6-26+52)%52=32
        g.pos[0][0] = 3;
        g.pos[1][0] = 32;
        roll_val(&mut g, 0, 3);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "capture"));
        assert_eq!(g.pos[1][0], -1);
        assert_eq!(g.turn, 0);
        assert_eq!(g.phase, Phase::Roll);
        assert_eq!(g.stats(0)["captures"], 1);
        assert_eq!(g.stats(1)["captured_times"], 1);
    }

    #[test]
    fn no_capture_on_safe_cell() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 5;
        // abs 8 is a star; seat1 token there: p=(8+52-26)%52=34
        g.pos[1][0] = 34;
        roll_val(&mut g, 0, 3);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(!ev.iter().any(|e| e["e"] == "capture"));
        assert_eq!(g.pos[1][0], 34);
        assert_eq!(g.turn, 1); // no extra
    }

    #[test]
    fn capture_all_tokens_on_cell() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 3;
        g.pos[1][0] = 32;
        g.pos[1][1] = 32;
        roll_val(&mut g, 0, 3);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.pos[1][0], -1);
        assert_eq!(g.pos[1][1], -1);
        assert_eq!(g.st[0].captures, 2);
    }

    #[test]
    fn own_tokens_share_cell_no_capture() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 3;
        g.pos[0][1] = 6;
        roll_val(&mut g, 0, 3);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(!ev.iter().any(|e| e["e"] == "capture"));
        assert_eq!(g.pos[0][1], 6);
    }

    #[test]
    fn lane_tokens_not_capturable() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 10;
        g.pos[1][0] = 51; // in lane
        assert!(g.on_cell(0, abs_of(2, 51)).is_empty());
    }

    #[test]
    fn six_gives_extra_and_triple_void() {
        let mut g = mk(2, "classic", 1);
        g.pos[0][0] = 5;
        // simulate: roll six manually
        g.sixes = 0;
        g.dice = Some(6);
        g.phase = Phase::Move;
        g.sixes = 1;
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "extra"));
        assert_eq!(g.turn, 0);
        assert_eq!(g.sixes, 1);
        // third six voids: find a seed that rolls six; force by loop on rng clone
        let mut g = mk(2, "classic", 1);
        g.sixes = 2;
        let mut found = false;
        for _ in 0..200 {
            let mut probe = g.rng.clone();
            if probe.below(6) == 5 {
                found = true;
                break;
            }
            let _ = g.rng.next();
        }
        assert!(found);
        let ev = g.act(0, &json!({"t":"roll"})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "triple_six"));
        assert_eq!(g.turn, 1);
        assert_eq!(g.sixes, 0);
    }

    #[test]
    fn home_gives_extra_and_win() {
        let mut g = mk(2, "quick", 1);
        g.pos[0][0] = 56;
        g.pos[0][1] = 54;
        g.dice = Some(2);
        g.phase = Phase::Move;
        let ev = g.act(0, &json!({"t":"move","tok":1})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "home"));
        assert!(ev.iter().any(|e| e["e"] == "win"));
        assert_eq!(g.winner(), Some(0));
        assert!(g.current().is_none());
        assert_eq!(g.stats(0)["won"], 1);
        assert_eq!(g.stats(0)["home_tokens"], 2);
        assert!(g.act(0, &json!({"t":"roll"})).is_err());
        assert!(g.ai(2).is_none());
    }

    #[test]
    fn nomove_passes_turn() {
        // find a seed where first roll is not a six
        for seed in 0..50 {
            let mut g = mk(2, "classic", seed);
            let mut probe = g.rng.clone();
            if probe.below(6) != 5 {
                let ev = g.act(0, &json!({"t":"roll"})).unwrap();
                assert!(ev.iter().any(|e| e["e"] == "nomove"));
                assert_eq!(g.turn, 1);
                return;
            }
        }
        panic!("no seed");
    }

    #[test]
    fn power_rules() {
        let mut c = mk(2, "classic", 1);
        assert!(c.act(0, &json!({"t":"power","k":"bonus"})).is_err());
        assert!(c
            .act(0, &json!({"t":"power","k":"shield","tok":0}))
            .is_err());

        let mut g = mk(2, "power", 1);
        // shield needs ring token not on safe cell
        assert!(g
            .act(0, &json!({"t":"power","k":"shield","tok":0}))
            .is_err());
        g.pos[0][0] = 0; // safe start
        assert!(g
            .act(0, &json!({"t":"power","k":"shield","tok":0}))
            .is_err());
        g.pos[0][0] = 3;
        g.act(0, &json!({"t":"power","k":"shield","tok":0}))
            .unwrap();
        assert!(g
            .act(0, &json!({"t":"power","k":"shield","tok":0}))
            .is_err()); // charge used
        assert_eq!(g.view(0)["powers"][0]["shield"], 0);
        // opponent lands on shielded token: blocked, shares cell
        g.pos[1][0] = 28; // abs 2, 1 behind
        g.turn = 1;
        g.phase = Phase::Move;
        g.dice = Some(1);
        let ev = g.act(1, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "shield_block"));
        assert_eq!(g.pos[0][0], 3);
        assert_eq!(g.pos[1][0], 29);
        assert!(!g.shielded[0][0]);
        assert_eq!(g.turn, 0); // no extra on a block
    }

    #[test]
    fn bonus_gives_one_extra_roll() {
        let mut g = mk(2, "power", 1);
        g.pos[0][0] = 3;
        g.act(0, &json!({"t":"power","k":"bonus"})).unwrap();
        assert!(g.act(0, &json!({"t":"power","k":"bonus"})).is_err());
        g.dice = Some(2);
        g.phase = Phase::Move;
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "extra"));
        assert_eq!(g.turn, 0);
        assert!(!g.bonus_pending);
        // bonus not allowed mid move phase
        let mut g = mk(2, "power", 1);
        g.pos[0][0] = 3;
        g.dice = Some(2);
        g.phase = Phase::Move;
        assert!(g.act(0, &json!({"t":"power","k":"bonus"})).is_err());
    }

    #[test]
    fn illegal_actions_leave_state() {
        let mut g = mk(3, "power", 7);
        let before = g.view(0);
        let bad = [
            json!(null),
            json!("roll"),
            json!([1]),
            json!({}),
            json!({"t":5}),
            json!({"t":"fly"}),
            json!({"t":"move","tok":0}),
            json!({"t":"move"}),
            json!({"t":"power"}),
            json!({"t":"power","k":"shield"}),
            json!({"t":"power","k":"shield","tok":99}),
            json!({"t":"power","k":"zap"}),
        ];
        for a in &bad {
            assert!(g.act(0, a).is_err(), "{a}");
        }
        assert!(g.act(1, &json!({"t":"roll"})).is_err()); // out of turn
        assert!(g.act(9, &json!({"t":"roll"})).is_err());
        assert_eq!(before, g.view(0));
        // move phase: illegal token
        g.dice = Some(3);
        g.phase = Phase::Move;
        g.pos[0][0] = 5;
        let before = g.view(0);
        assert!(g.act(0, &json!({"t":"move","tok":1})).is_err());
        assert!(g.act(0, &json!({"t":"move","tok":-1})).is_err());
        assert!(g.act(0, &json!({"t":"move","tok":"a"})).is_err());
        assert!(g.act(0, &json!({"t":"roll"})).is_err());
        assert_eq!(before, g.view(0));
    }

    #[test]
    fn view_fields() {
        let g = mk(4, "classic", 3);
        let v = g.view(0);
        assert_eq!(v["turn"], 0);
        assert_eq!(v["phase"], "roll");
        assert_eq!(v["seats"], 4);
        assert!(v["legal"].as_array().map(|a| a.is_empty()).unwrap_or(false));
        assert_eq!(g.view(1)["acts"].as_array().map(|a| a.len()), Some(0));
        assert_eq!(g.view(-1)["turn"], 0);
        assert!(g.view(0)["xy"][0][0][0].as_f64().is_some());
        assert!(!g.rules().is_empty());
        assert!(g.rules().iter().all(|s| s.len() <= 60));
        let p = mk(2, "power", 1);
        assert!(p.rules().iter().all(|s| s.len() <= 60));
    }

    #[test]
    fn determinism() {
        let run = |seed: u32| {
            let mut g = mk(4, "power", seed);
            let mut all = Vec::new();
            for _ in 0..400 {
                let Some(a) = g.ai(3) else { break };
                let s = g.current().unwrap();
                all.push(g.act(s, &a).unwrap());
            }
            (g.view(-1), all)
        };
        assert_eq!(run(5), run(5));
        assert_ne!(run(5).0, run(6).0);
    }

    #[test]
    fn random_playouts() {
        let mut done = 0;
        for i in 0..240u32 {
            let seats = 2 + (i as usize % 3);
            let mode = ["classic", "quick", "power"][(i as usize / 3) % 3];
            let level = 1 + (i % 3) as u8;
            let mut g = mk(seats, mode, i * 7919 + 13);
            let mut steps = 0;
            while let Some(s) = g.current() {
                steps += 1;
                assert!(steps < 20000, "no end seed {i}");
                // mixed levels per seat
                let lv = if (s + i as usize) & 1 == 0 {
                    level
                } else {
                    1 + ((level + 1) % 3)
                };
                let a = g.ai(lv).expect("ai action");
                let ev = g
                    .act(s, &a)
                    .unwrap_or_else(|e| panic!("ai illegal {a}: {e}"));
                assert!(!ev.is_empty());
                // invariants
                for seat in 0..seats {
                    assert_eq!(g.pos[seat].len(), g.ntok);
                    for &p in &g.pos[seat] {
                        assert!((-1..=56).contains(&p));
                    }
                }
                let v = g.view(s as i32);
                assert!(v["log"].as_array().map(|l| l.len() <= 6).unwrap_or(false));
                if !g.over() && g.phase == Phase::Move {
                    assert!(!g.legal_now().is_empty());
                }
            }
            let w = g.winner().expect("winner");
            assert!(g.pos[w].iter().all(|&p| p == 56));
            assert_eq!(g.stats(w)["won"], 1);
            assert_eq!(g.view(-1)["over"], true);
            done += 1;
        }
        assert!(done >= 200);
    }
}
