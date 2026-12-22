//! ISTO engine — **Ashta Chamma–inspired profile** (local ISTO rules vary; the user has not confirmed exact
//! Gujarat rules) plus a `custom` profile with toggles. Cowrie race on a 5x5 board.
//!
//! # CFG
//! `{"seats":2..=4 (default 4), "mode":"ashta"|"custom" (default ashta), "seed":u32, "opts":{...}}`
//! `opts` (only read in "custom"; "ashta" always = defaults): `tokens` 1..=4 (4), `needs_kill` bool (true),
//! `enter_on` "any"|"four_eight" ("four_eight"), `extra_on_kill` bool (true), `extra_on_home` bool (true).
//! Wrong-typed / out-of-range opts → Err. Corners: 4 seats → 0,1,2,3 · 3 seats → 0,1,2 · 2 seats → 0 and 2.
//!
//! # ACTIONS
//! * `{"t":"throw"}` – phase "throw", own turn. Four cowries, each mouth-up with p=1/2 (engine RNG).
//!   ups 1,2,3 → value 1,2,3 · 4 ups → 4 ("chamma", extra throw) · 0 ups → 8 ("ashta", extra throw).
//! * `{"t":"move","tok":i}` – phase "move"; `i` must be in `view.legal`.
//!   Base token enters on its start cell (p=0) when `enter_on`=="any" or value is 4/8. Board token moves p+value
//!   and needs an exact finish (p=24 = centre). While `needs_kill` and the seat has no kill yet, tokens on the outer
//!   ring (p<16) wrap: p=(p+value)%16 and never enter the inner ring.
//! * No legal move → engine auto-passes (event `nomove`); a 4/8 still grants the extra throw.
//!
//! # EVENTS
//! `throw{seat,ups:[b;4],value,extra}` · `nomove{seat}` · `enter{seat,tok}` · `move{seat,tok,from,to,value}` ·
//! `kill{seat(victim),tok,by,at:[r,c]}` · `home{seat,tok}` · `extra{seat}` (same seat throws again) ·
//! `turn{seat}` · `win{seat}`
//!
//! # VIEW(seat)  (no hidden info)
//! `over, winner, turn, seats, phase("throw"|"move"|"over"), mode, tokens, corner[seat], pos[seat][tok]` (-1 base,
//! 0..=23 path, 24 home), `cell[seat][tok]` (`[r,c]` absolute, null in base, `[2,2]` at home), `killed[seat]`,
//! `throw` (`{ups,value}` of the last throw | null), `legal` (token ids; only seat==turn in phase "move"),
//! `acts` (verbs allowed now), `opts` (effective options), `log` (<=6 strings).
//!
//! # GEOMETRY
//! `{"size":5,"outer":[[r,c]*16 corner 0],"inner":[[r,c]*8],"centre":[2,2],"safe":[[r,c]*8],"corners":[start cell
//! per corner],"paths":[[[r,c]*25] per corner 0..3]}`. Seat s with corner c walks `paths[c][p]`.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const HOME: i32 = 24;
const OUTER: [(i32, i32); 16] = [
    (4, 2),
    (4, 3),
    (4, 4),
    (3, 4),
    (2, 4),
    (1, 4),
    (0, 4),
    (0, 3),
    (0, 2),
    (0, 1),
    (0, 0),
    (1, 0),
    (2, 0),
    (3, 0),
    (4, 0),
    (4, 1),
];
const INNER: [(i32, i32); 8] = [
    (3, 1),
    (2, 1),
    (1, 1),
    (1, 2),
    (1, 3),
    (2, 3),
    (3, 3),
    (3, 2),
];
const CENTRE: (i32, i32) = (2, 2);

fn rot(cell: (i32, i32), times: usize) -> (i32, i32) {
    let mut c = cell;
    for _ in 0..times {
        c = (4 - c.1, c.0);
    }
    c
}

fn path_cell(corner: usize, p: i32) -> (i32, i32) {
    let base = match p {
        0..=15 => OUTER[p as usize],
        16..=23 => INNER[(p - 16) as usize],
        _ => CENTRE,
    };
    rot(base, corner % 4)
}

fn is_safe_cell(c: (i32, i32)) -> bool {
    (0..8).any(|i| OUTER[i * 2] == c)
}

/// (ups -> value) mapping.
fn value_of(ups: usize) -> u8 {
    match ups {
        0 => 8,
        n => n as u8,
    }
}

/// Probability (out of 16) of each throw value.
fn weight(v: u8) -> f64 {
    match v {
        1 | 3 => 4.0,
        2 => 6.0,
        4 | 8 => 1.0,
        _ => 0.0,
    }
}

const VALUES: [u8; 5] = [1, 2, 3, 4, 8];

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Phase {
    Throw,
    Move,
}

#[derive(Clone, Default, Debug)]
struct Stat {
    kills: i64,
    extra_throws: i64,
    moves: i64,
    throws: i64,
    killed_times: i64,
}

#[derive(Clone, Copy, Debug)]
struct Opts {
    tokens: usize,
    needs_kill: bool,
    enter_any: bool,
    extra_kill: bool,
    extra_home: bool,
}

pub struct Isto {
    n: usize,
    custom: bool,
    o: Opts,
    corners: Vec<usize>,
    pos: Vec<Vec<i32>>,
    killed: Vec<bool>,
    turn: usize,
    phase: Phase,
    last: Option<([bool; 4], u8)>,
    extra_pending: bool,
    rng: Rng,
    winner: Option<usize>,
    log: Vec<String>,
    st: Vec<Stat>,
}

fn opt_bool(o: Option<&Value>, key: &str, def: bool) -> Result<bool, String> {
    match o.and_then(|m| m.get(key)) {
        None | Some(Value::Null) => Ok(def),
        Some(v) => v
            .as_bool()
            .ok_or_else(|| format!("opts.{key} must be bool")),
    }
}

impl Isto {
    pub fn new(cfg: &Value) -> Result<Isto, String> {
        let n = match cfg.get("seats") {
            None | Some(Value::Null) => 4,
            Some(v) => v.as_u64().ok_or("bad seats")? as usize,
        };
        if !(2..=4).contains(&n) {
            return Err("seats must be 2..=4".into());
        }
        let custom = match cfg.get("mode") {
            None | Some(Value::Null) => false,
            Some(v) => match v.as_str() {
                Some("ashta") => false,
                Some("custom") => true,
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
        let mut o = Opts {
            tokens: 4,
            needs_kill: true,
            enter_any: false,
            extra_kill: true,
            extra_home: true,
        };
        if custom {
            let opts = cfg.get("opts").filter(|v| !v.is_null());
            if let Some(v) = opts {
                if !v.is_object() {
                    return Err("opts must be an object".into());
                }
            }
            if let Some(t) = opts.and_then(|m| m.get("tokens")).filter(|v| !v.is_null()) {
                let t = t.as_u64().ok_or("opts.tokens must be a number")?;
                if !(1..=4).contains(&t) {
                    return Err("opts.tokens must be 1..=4".into());
                }
                o.tokens = t as usize;
            }
            o.needs_kill = opt_bool(opts, "needs_kill", true)?;
            o.extra_kill = opt_bool(opts, "extra_on_kill", true)?;
            o.extra_home = opt_bool(opts, "extra_on_home", true)?;
            if let Some(e) = opts
                .and_then(|m| m.get("enter_on"))
                .filter(|v| !v.is_null())
            {
                match e.as_str() {
                    Some("any") => o.enter_any = true,
                    Some("four_eight") => o.enter_any = false,
                    _ => return Err("opts.enter_on must be \"any\" or \"four_eight\"".into()),
                }
            }
        }
        let corners = match n {
            2 => vec![0, 2],
            3 => vec![0, 1, 2],
            _ => vec![0, 1, 2, 3],
        };
        Ok(Isto {
            n,
            custom,
            o,
            corners,
            pos: vec![vec![-1; o.tokens]; n],
            killed: vec![false; n],
            turn: 0,
            phase: Phase::Throw,
            last: None,
            extra_pending: false,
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
        ["South", "East", "North", "West"][self.corners[seat] % 4]
    }

    /// Destination progress for a token of `seat` at `p` with throw `v` (None = cannot move).
    fn dest(&self, seat: usize, p: i32, v: u8) -> Option<i32> {
        if p < 0 {
            return if self.o.enter_any || v == 4 || v == 8 {
                Some(0)
            } else {
                None
            };
        }
        if p >= HOME {
            return None;
        }
        let v = v as i32;
        if self.o.needs_kill && !self.killed[seat] && p < 16 {
            return Some((p + v) % 16);
        }
        if p + v <= HOME {
            Some(p + v)
        } else {
            None
        }
    }

    fn cell(&self, seat: usize, p: i32) -> (i32, i32) {
        path_cell(self.corners[seat], p)
    }

    fn legal_for(&self, seat: usize, v: u8) -> Vec<usize> {
        (0..self.o.tokens)
            .filter(|&t| self.dest(seat, self.pos[seat][t], v).is_some())
            .collect()
    }

    fn legal_now(&self) -> Vec<usize> {
        if self.over() || self.phase != Phase::Move {
            return vec![];
        }
        match self.last {
            Some((_, v)) => self.legal_for(self.turn, v),
            None => vec![],
        }
    }

    /// Opponent tokens on a (non-home) absolute cell.
    fn on_cell(&self, except: usize, c: (i32, i32)) -> Vec<(usize, usize)> {
        let mut v = Vec::new();
        for s in 0..self.n {
            if s == except {
                continue;
            }
            for t in 0..self.o.tokens {
                let p = self.pos[s][t];
                if (0..HOME).contains(&p) && self.cell(s, p) == c {
                    v.push((s, t));
                }
            }
        }
        v
    }

    /// Chance (0..~1) that some opponent token hits `c` with its next throw.
    fn danger(&self, seat: usize, c: (i32, i32)) -> f64 {
        if is_safe_cell(c) {
            return 0.0;
        }
        let mut pr = 0.0;
        for s in 0..self.n {
            if s == seat {
                continue;
            }
            for &v in &VALUES {
                let hit = (0..self.o.tokens).any(|t| {
                    let p = self.pos[s][t];
                    p >= 0
                        && self
                            .dest(s, p, v)
                            .map_or(false, |d| d < HOME && self.cell(s, d) == c)
                });
                if hit {
                    pr += weight(v) / 16.0;
                }
            }
        }
        pr.min(1.0)
    }

    fn end_turn(&mut self, ev: &mut Vec<Value>) {
        self.turn = (self.turn + 1) % self.n;
        self.phase = Phase::Throw;
        self.extra_pending = false;
        ev.push(json!({"e":"turn","seat":self.turn}));
    }

    fn grant_extra(&mut self, ev: &mut Vec<Value>) {
        self.phase = Phase::Throw;
        self.extra_pending = false;
        self.st[self.turn].extra_throws += 1;
        ev.push(json!({"e":"extra","seat":self.turn}));
    }

    fn apply_throw(&mut self, ups: [bool; 4]) -> Vec<Value> {
        let seat = self.turn;
        let cnt = ups.iter().filter(|&&b| b).count();
        let v = value_of(cnt);
        let extra = v == 4 || v == 8;
        self.last = Some((ups, v));
        self.extra_pending = extra;
        self.st[seat].throws += 1;
        let mut ev = vec![json!({"e":"throw","seat":seat,"ups":ups,"value":v,"extra":extra})];
        self.push_log(format!("{} threw {}", self.name(seat), v));
        if self.legal_for(seat, v).is_empty() {
            ev.push(json!({"e":"nomove","seat":seat}));
            if extra {
                self.grant_extra(&mut ev);
            } else {
                self.end_turn(&mut ev);
            }
        } else {
            self.phase = Phase::Move;
        }
        ev
    }

    fn do_throw(&mut self) -> Vec<Value> {
        let mut ups = [false; 4];
        for u in ups.iter_mut() {
            *u = self.rng.next() < 0.5;
        }
        self.apply_throw(ups)
    }

    fn do_move(&mut self, tok: usize) -> Vec<Value> {
        let seat = self.turn;
        let v = self.last.map(|l| l.1).unwrap_or(0);
        let from = self.pos[seat][tok];
        let to = self.dest(seat, from, v).unwrap_or(from);
        self.pos[seat][tok] = to;
        self.st[seat].moves += 1;
        let mut ev = Vec::new();
        if from < 0 {
            ev.push(json!({"e":"enter","seat":seat,"tok":tok}));
        }
        ev.push(json!({"e":"move","seat":seat,"tok":tok,"from":from,"to":to,"value":v}));
        let mut extra = self.extra_pending;
        if to < HOME {
            let c = self.cell(seat, to);
            if !is_safe_cell(c) {
                let mut hit = false;
                for (s, t) in self.on_cell(seat, c) {
                    self.pos[s][t] = -1;
                    self.st[s].killed_times += 1;
                    self.st[seat].kills += 1;
                    hit = true;
                    ev.push(json!({"e":"kill","seat":s,"tok":t,"by":seat,"at":[c.0,c.1]}));
                    self.push_log(format!("{} killed {}", self.name(seat), self.name(s)));
                }
                if hit {
                    self.killed[seat] = true;
                    if self.o.extra_kill {
                        extra = true;
                    }
                }
            }
        } else {
            ev.push(json!({"e":"home","seat":seat,"tok":tok}));
            self.push_log(format!("{} token home", self.name(seat)));
            if self.o.extra_home {
                extra = true;
            }
            if self.pos[seat].iter().all(|&p| p == HOME) {
                self.winner = Some(seat);
                ev.push(json!({"e":"win","seat":seat}));
                self.push_log(format!("{} wins!", self.name(seat)));
                return ev;
            }
        }
        if extra {
            self.grant_extra(&mut ev);
        } else {
            self.end_turn(&mut ev);
        }
        ev
    }

    // ---------- AI ----------
    /// Number of own tokens (excluding `skip`) that could kill with a 1..=4 next throw, capped at 1.
    fn kill_ready(&self, seat: usize, pos: &[i32], skip: usize) -> f64 {
        for (t, &p) in pos.iter().enumerate() {
            if t == skip || p < 0 {
                continue;
            }
            for v in 1..=4u8 {
                if let Some(d) = self.dest(seat, p, v) {
                    if d < HOME {
                        let c = self.cell(seat, d);
                        if !is_safe_cell(c) && !self.on_cell(seat, c).is_empty() {
                            return 1.0;
                        }
                    }
                }
            }
        }
        0.0
    }

    fn kill_victims(&self, seat: usize, to: i32) -> usize {
        if !(0..HOME).contains(&to) {
            return 0;
        }
        let c = self.cell(seat, to);
        if is_safe_cell(c) {
            0
        } else {
            self.on_cell(seat, c).len()
        }
    }

    fn score_move(&self, seat: usize, tok: usize, v: u8) -> f64 {
        let from = self.pos[seat][tok];
        let Some(to) = self.dest(seat, from, v) else {
            return f64::MIN;
        };
        let mut s = 0.0;
        let kv = self.kill_victims(seat, to);
        if kv > 0 {
            s += 100.0 + 25.0 * kv as f64;
        }
        if to == HOME {
            s += 90.0;
        }
        if from < 0 {
            s += 35.0;
        }
        if to > from {
            s += (to - from) as f64;
        }
        if to < HOME {
            let c = self.cell(seat, to);
            if is_safe_cell(c) {
                s += 20.0;
            } else if kv == 0 {
                s -= self.danger(seat, c) * (40.0 + to as f64);
            }
        }
        if (0..HOME).contains(&from) {
            let c0 = self.cell(seat, from);
            s += self.danger(seat, c0) * (15.0 + from as f64 * 0.5);
        }
        let mut np = self.pos[seat].clone();
        np[tok] = to;
        s += 6.0 * self.kill_ready(seat, &np, tok);
        s
    }

    fn pick_move(&mut self, level: u8) -> usize {
        let seat = self.turn;
        let v = self.last.map(|l| l.1).unwrap_or(1);
        let legal = self.legal_for(seat, v);
        if legal.len() <= 1 {
            return legal.first().copied().unwrap_or(0);
        }
        match level {
            0 | 1 => legal[self.rng.below(legal.len())],
            2 => {
                let dst = |t: usize| self.dest(seat, self.pos[seat][t], v).unwrap_or(-1);
                if let Some(&t) = legal.iter().find(|&&t| self.kill_victims(seat, dst(t)) > 0) {
                    return t;
                }
                if let Some(&t) = legal.iter().find(|&&t| dst(t) == HOME) {
                    return t;
                }
                if let Some(&t) = legal.iter().find(|&&t| self.pos[seat][t] < 0) {
                    return t;
                }
                // furthest token not standing on a dangerous cell after the move
                let mut cand: Vec<usize> = legal
                    .iter()
                    .copied()
                    .filter(|&t| {
                        let d = dst(t);
                        d >= HOME || self.danger(seat, self.cell(seat, d)) == 0.0
                    })
                    .collect();
                if cand.is_empty() {
                    cand = legal.clone();
                }
                *cand
                    .iter()
                    .max_by_key(|&&t| self.pos[seat][t])
                    .unwrap_or(&legal[0])
            }
            _ => {
                let mut best = legal[0];
                let mut bs = f64::MIN;
                for &t in &legal {
                    let sc = self.score_move(seat, t, v);
                    if sc > bs {
                        bs = sc;
                        best = t;
                    }
                }
                best
            }
        }
    }
}

impl Engine for Isto {
    fn id(&self) -> &'static str {
        "isto"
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
            "throw" => {
                if self.phase != Phase::Throw {
                    return Err("not in throw phase".into());
                }
                Ok(self.do_throw())
            }
            "move" => {
                if self.phase != Phase::Move {
                    return Err("not in move phase".into());
                }
                let tok = obj
                    .get("tok")
                    .and_then(|v| v.as_u64())
                    .ok_or("missing tok")? as usize;
                if !self.legal_now().contains(&tok) {
                    return Err("illegal move".into());
                }
                Ok(self.do_move(tok))
            }
            _ => Err("unknown action".into()),
        }
    }

    fn view(&self, seat: i32) -> Value {
        let phase = if self.over() {
            "over"
        } else if self.phase == Phase::Throw {
            "throw"
        } else {
            "move"
        };
        let mine = seat >= 0 && !self.over() && seat as usize == self.turn;
        let legal = if mine { self.legal_now() } else { vec![] };
        let acts: Vec<&str> = if !mine {
            vec![]
        } else if self.phase == Phase::Throw {
            vec!["throw"]
        } else {
            vec!["move"]
        };
        let cell: Vec<Vec<Value>> = (0..self.n)
            .map(|s| {
                self.pos[s]
                    .iter()
                    .map(|&p| {
                        if p < 0 {
                            Value::Null
                        } else {
                            let c = self.cell(s, p);
                            json!([c.0, c.1])
                        }
                    })
                    .collect()
            })
            .collect();
        let throw = self
            .last
            .map(|(u, v)| json!({"ups":u,"value":v}))
            .unwrap_or(Value::Null);
        json!({
            "over": self.over(),
            "winner": self.winner,
            "turn": self.current(),
            "seats": self.n,
            "phase": phase,
            "mode": if self.custom { "custom" } else { "ashta" },
            "tokens": self.o.tokens,
            "corner": self.corners,
            "pos": self.pos,
            "cell": cell,
            "killed": self.killed,
            "throw": throw,
            "legal": legal,
            "acts": acts,
            "opts": {
                "tokens": self.o.tokens,
                "needs_kill": self.o.needs_kill,
                "enter_on": if self.o.enter_any { "any" } else { "four_eight" },
                "extra_on_kill": self.o.extra_kill,
                "extra_on_home": self.o.extra_home,
            },
            "log": self.log,
        })
    }

    fn ai(&mut self, level: u8) -> Option<Value> {
        if self.over() {
            return None;
        }
        let level = level.clamp(1, 3);
        match self.phase {
            Phase::Throw => Some(json!({"t":"throw"})),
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
        let cv = |c: (i32, i32)| json!([c.0, c.1]);
        let outer: Vec<Value> = OUTER.iter().map(|&c| cv(c)).collect();
        let inner: Vec<Value> = INNER.iter().map(|&c| cv(c)).collect();
        let safe: Vec<Value> = (0..8).map(|i| cv(OUTER[i * 2])).collect();
        let corners: Vec<Value> = (0..4).map(|k| cv(path_cell(k, 0))).collect();
        let paths: Vec<Value> = (0..4)
            .map(|k| Value::Array((0..=HOME).map(|p| cv(path_cell(k, p))).collect()))
            .collect();
        json!({
            "size": 5,
            "outer": outer,
            "inner": inner,
            "centre": [2, 2],
            "safe": safe,
            "corners": corners,
            "paths": paths,
        })
    }

    fn rules(&self) -> Vec<String> {
        let mut v = vec![
            "Ashta Chamma–inspired profile (local ISTO rules vary)".to_string(),
            "4 cowries: 1,2,3 up = 1,2,3 · 4 up = 4 · 0 up = 8".to_string(),
            "A 4 or an 8 gives an extra throw".to_string(),
        ];
        v.push(
            if self.o.enter_any {
                "Any throw brings a token onto the board"
            } else {
                "Only a 4 or an 8 brings a token onto the board"
            }
            .to_string(),
        );
        if self.o.needs_kill {
            v.push("Kill first: no kill yet = keep circling outer ring".to_string());
        } else {
            v.push("Tokens may enter the inner ring without a kill".to_string());
        }
        v.push("Landing on a lone or shared enemy cell kills them all".to_string());
        v.push("8 outer cells (starts, even cells) are safe".to_string());
        let mut ex = String::from("Extra throw also after");
        if self.o.extra_kill {
            ex.push_str(" a kill");
        }
        if self.o.extra_home {
            ex.push_str(" a token home");
        }
        if self.o.extra_kill || self.o.extra_home {
            v.push(ex);
        }
        v.push("Exact throw needed to reach the centre (home)".to_string());
        v.push(format!(
            "{} tokens each; first to bring all home wins",
            self.o.tokens
        ));
        v
    }

    fn stats(&self, seat: usize) -> Value {
        if seat >= self.n {
            return json!({});
        }
        let s = &self.st[seat];
        json!({
            "kills": s.kills,
            "extra_throws": s.extra_throws,
            "home_tokens": self.pos[seat].iter().filter(|&&p| p == HOME).count(),
            "moves": s.moves,
            "throws": s.throws,
            "killed_times": s.killed_times,
            "won": (self.winner == Some(seat)) as i32,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk(seats: usize, mode: &str, seed: u32) -> Isto {
        Isto::new(&json!({"seats":seats,"mode":mode,"seed":seed})).unwrap()
    }
    fn cust(seats: usize, opts: Value, seed: u32) -> Isto {
        Isto::new(&json!({"seats":seats,"mode":"custom","seed":seed,"opts":opts})).unwrap()
    }
    fn force(g: &mut Isto, v: u8) {
        g.last = Some(([false; 4], v));
        g.phase = Phase::Move;
        g.extra_pending = v == 4 || v == 8;
    }

    #[test]
    fn geometry_paths() {
        let mut seen = std::collections::HashSet::new();
        for k in 0..4 {
            let cells: Vec<(i32, i32)> = (0..=24).map(|p| path_cell(k, p)).collect();
            let mut s = std::collections::HashSet::new();
            for c in &cells {
                assert!(s.insert(*c));
                assert!((0..5).contains(&c.0) && (0..5).contains(&c.1));
            }
            for w in cells.windows(2) {
                let d = (w[0].0 - w[1].0).abs() + (w[0].1 - w[1].1).abs();
                assert_eq!(d, 1, "corner {k} {:?}->{:?}", w[0], w[1]);
            }
            assert_eq!(cells[24], (2, 2));
            assert!(seen.insert(cells.clone()), "paths must differ");
            // outer 16 closes
            let a = cells[15];
            let b = cells[0];
            assert_eq!((a.0 - b.0).abs() + (a.1 - b.1).abs(), 1);
        }
        assert_eq!(path_cell(0, 0), (4, 2));
        assert_eq!(path_cell(1, 0), (2, 4));
        assert_eq!(path_cell(2, 0), (0, 2));
        assert_eq!(path_cell(3, 0), (2, 0));
        let safe: Vec<(i32, i32)> = (0..8).map(|i| OUTER[i * 2]).collect();
        assert_eq!(safe.len(), 8);
        for k in 0..4 {
            assert!(is_safe_cell(path_cell(k, 0)));
        }
        assert!(is_safe_cell((0, 0)) && is_safe_cell((4, 4)));
        assert!(!is_safe_cell((4, 3)) && !is_safe_cell((3, 1)) && !is_safe_cell((2, 2)));
        // rotation covers outer ring: corner 1 p=4 is outer index 8 -> (0,2)... check relation
        let g = mk(4, "ashta", 1).geometry();
        assert_eq!(g["paths"].as_array().map(|a| a.len()), Some(4));
        assert_eq!(g["paths"][2].as_array().map(|a| a.len()), Some(25));
        assert_eq!(g["safe"].as_array().map(|a| a.len()), Some(8));
        assert_eq!(g["outer"].as_array().map(|a| a.len()), Some(16));
    }

    #[test]
    fn cowrie_values() {
        assert_eq!(value_of(0), 8);
        assert_eq!(value_of(1), 1);
        assert_eq!(value_of(2), 2);
        assert_eq!(value_of(3), 3);
        assert_eq!(value_of(4), 4);
        let mut g = mk(2, "ashta", 11);
        let mut counts = [0u32; 9];
        for _ in 0..8000 {
            let mut ups = [false; 4];
            for u in ups.iter_mut() {
                *u = g.rng.next() < 0.5;
            }
            counts[value_of(ups.iter().filter(|&&b| b).count()) as usize] += 1;
        }
        // 8 and 4 each ~ 1/16 of 8000 = 500
        assert!(counts[8] > 350 && counts[8] < 650, "{:?}", counts);
        assert!(counts[4] > 350 && counts[4] < 650, "{:?}", counts);
        assert!(counts[2] > 2700 && counts[2] < 3300);
    }

    #[test]
    fn throw_event_and_extra() {
        let mut g = mk(2, "ashta", 1);
        let ev = g.apply_throw([true, true, true, true]);
        assert_eq!(ev[0]["value"], 4);
        assert_eq!(ev[0]["extra"], true);
        // no tokens out, 4 enters
        assert_eq!(g.phase, Phase::Move);
        // 8: all down
        let mut g = mk(2, "ashta", 1);
        let ev = g.apply_throw([false; 4]);
        assert_eq!(ev[0]["value"], 8);
        // nomove with 3 -> pass
        let mut g = mk(2, "ashta", 1);
        let ev = g.apply_throw([true, true, true, false]);
        assert!(ev.iter().any(|e| e["e"] == "nomove"));
        assert_eq!(g.turn, 1);
    }

    #[test]
    fn entry_rules() {
        let g = mk(2, "ashta", 1);
        for v in [1u8, 2, 3] {
            assert!(g.legal_for(0, v).is_empty());
        }
        assert_eq!(g.legal_for(0, 4).len(), 4);
        assert_eq!(g.legal_for(0, 8).len(), 4);
        let g = cust(2, json!({"enter_on":"any"}), 1);
        assert_eq!(g.legal_for(0, 1).len(), 4);
        let g = cust(2, json!({"tokens":2}), 1);
        assert_eq!(g.legal_for(0, 4).len(), 2);
        // ashta ignores custom opts
        let g = Isto::new(&json!({"mode":"ashta","opts":{"tokens":1,"enter_on":"any"}})).unwrap();
        assert_eq!(g.o.tokens, 4);
        assert!(!g.o.enter_any);
    }

    #[test]
    fn nomove_with_extra_keeps_turn() {
        // exactly: all in base, throw 8 is enterable; use custom needing... all tokens home except none
        let mut g = mk(2, "ashta", 1);
        // token at 23, throw 8 can't move (overshoot) & others? make all tokens at 23 -> but kill needed wrap
        g.killed[0] = true;
        for t in 0..4 {
            g.pos[0][t] = 23;
        }
        let ev = g.apply_throw([false; 4]); // 8
        assert!(ev.iter().any(|e| e["e"] == "nomove"));
        assert!(ev.iter().any(|e| e["e"] == "extra"));
        assert_eq!(g.turn, 0);
        assert_eq!(g.phase, Phase::Throw);
    }

    #[test]
    fn outer_wrap_without_kill() {
        let mut g = mk(2, "ashta", 1);
        g.pos[0][0] = 14;
        force(&mut g, 3);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.pos[0][0], 1); // (14+3)%16
                                    // after kill moves normally
        let mut g = mk(2, "ashta", 1);
        g.killed[0] = true;
        g.pos[0][0] = 14;
        force(&mut g, 3);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.pos[0][0], 17);
        // needs_kill off
        let mut g = cust(2, json!({"needs_kill":false}), 1);
        g.pos[0][0] = 14;
        force(&mut g, 3);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.pos[0][0], 17);
    }

    #[test]
    fn exact_home() {
        let mut g = mk(2, "ashta", 1);
        g.killed[0] = true;
        g.pos[0][0] = 22;
        g.pos[0][1] = 5;
        assert_eq!(g.legal_for(0, 3), vec![1]);
        assert_eq!(g.legal_for(0, 2), vec![0, 1]);
        // inner token overshoot
        g.pos[0][1] = 23;
        assert_eq!(g.legal_for(0, 2), vec![0]);
        assert!(g.dest(0, 23, 2).is_none());
        assert_eq!(g.dest(0, 23, 1), Some(24));
    }

    #[test]
    fn kill_and_extra_and_killed_flag() {
        let mut g = mk(2, "ashta", 1);
        // seat0 corner0 p=1 -> (4,3); target p=2 -> (4,4)? (4,4) is safe. Use p=3->(3,4): corner0 path p3=O3=(3,4)
        g.pos[0][0] = 2;
        // seat1 corner2 : find p with cell (3,4): rot2 of (r,c)->(4-r,4-c) => base (1,0) = O11 -> p=11
        g.pos[1][0] = 11;
        assert_eq!(g.cell(1, 11), (3, 4));
        force(&mut g, 1);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "kill"));
        assert_eq!(g.pos[1][0], -1);
        assert!(g.killed[0]);
        assert_eq!(g.turn, 0);
        assert_eq!(g.phase, Phase::Throw);
        assert_eq!(g.stats(0)["kills"], 1);
        assert_eq!(g.stats(0)["extra_throws"], 1);
        // without extra_on_kill: passes
        let mut g = cust(2, json!({"extra_on_kill":false}), 1);
        g.pos[0][0] = 2;
        g.pos[1][0] = 11;
        force(&mut g, 1);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.turn, 1);
        assert!(g.killed[0]);
    }

    #[test]
    fn no_kill_on_safe_cells_and_multi_kill() {
        let mut g = mk(2, "ashta", 1);
        // seat0 p=1 -> p=2 = (4,4) safe. opponent on (4,4): corner2 base cell (0,0)=O10 -> p=10
        g.pos[0][0] = 1;
        g.pos[1][0] = 10;
        assert_eq!(g.cell(1, 10), (4, 4));
        force(&mut g, 1);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(!ev.iter().any(|e| e["e"] == "kill"));
        assert_eq!(g.pos[1][0], 10);
        assert!(!g.killed[0]);
        assert_eq!(g.turn, 1);
        // multi kill on (3,4)
        let mut g = mk(2, "ashta", 1);
        g.pos[0][0] = 2;
        g.pos[1][0] = 11;
        g.pos[1][1] = 11;
        force(&mut g, 1);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.pos[1][0], -1);
        assert_eq!(g.pos[1][1], -1);
        assert_eq!(g.st[0].kills, 2);
    }

    #[test]
    fn inner_cells_capturable_and_home_extra() {
        let mut g = mk(2, "ashta", 1);
        g.killed[0] = true;
        g.killed[1] = true;
        // seat0 at p=16 (3,1); move 1 -> p17 (2,1). seat1 token: corner2 cell (2,1) = rot2 of (2,3) = I5 -> p=21
        g.pos[0][0] = 16;
        g.pos[1][0] = 21;
        assert_eq!(g.cell(1, 21), (2, 1));
        force(&mut g, 1);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "kill"));
        // home gives extra
        let mut g = mk(2, "ashta", 1);
        g.killed[0] = true;
        g.pos[0][0] = 23;
        force(&mut g, 1);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "home"));
        assert!(ev.iter().any(|e| e["e"] == "extra"));
        let mut g = cust(2, json!({"extra_on_home":false}), 1);
        g.killed[0] = true;
        g.pos[0][0] = 23;
        force(&mut g, 1);
        g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert_eq!(g.turn, 1);
    }

    #[test]
    fn win_detection() {
        let mut g = cust(3, json!({"tokens":1}), 1);
        g.killed[0] = true;
        g.pos[0][0] = 23;
        force(&mut g, 1);
        let ev = g.act(0, &json!({"t":"move","tok":0})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "win"));
        assert_eq!(g.winner(), Some(0));
        assert_eq!(g.stats(0)["won"], 1);
        assert!(g.act(0, &json!({"t":"throw"})).is_err());
        assert!(g.ai(3).is_none());
        assert_eq!(g.view(0)["phase"], "over");
    }

    #[test]
    fn config_validation() {
        assert!(Isto::new(&json!({"seats":1})).is_err());
        assert!(Isto::new(&json!({"seats":5})).is_err());
        assert!(Isto::new(&json!({"mode":"x"})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":{"tokens":0}})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":{"tokens":5}})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":{"tokens":"a"}})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":{"enter_on":"x"}})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":{"needs_kill":3}})).is_err());
        assert!(Isto::new(&json!({"mode":"custom","opts":5})).is_err());
        assert!(Isto::new(&json!({})).is_ok());
        assert_eq!(mk(2, "ashta", 1).corners, vec![0, 2]);
        assert_eq!(mk(3, "ashta", 1).corners, vec![0, 1, 2]);
    }

    #[test]
    fn rules_text() {
        let g = mk(4, "ashta", 1);
        let r = g.rules();
        assert_eq!(
            r[0],
            "Ashta Chamma–inspired profile (local ISTO rules vary)"
        );
        assert!(r.iter().all(|s| s.chars().count() <= 60), "{:?}", r);
        let g = cust(2, json!({"enter_on":"any","needs_kill":false}), 1);
        assert!(g.rules().iter().all(|s| s.chars().count() <= 60));
        assert_eq!(
            g.rules()[0],
            "Ashta Chamma–inspired profile (local ISTO rules vary)"
        );
    }

    #[test]
    fn illegal_actions_leave_state() {
        let mut g = mk(3, "ashta", 7);
        let before = g.view(0);
        let bad = [
            json!(null),
            json!("throw"),
            json!({}),
            json!({"t":1}),
            json!({"t":"roll"}),
            json!({"t":"move","tok":0}),
            json!({"t":"move"}),
        ];
        for a in &bad {
            assert!(g.act(0, a).is_err(), "{a}");
        }
        assert!(g.act(1, &json!({"t":"throw"})).is_err());
        assert!(g.act(7, &json!({"t":"throw"})).is_err());
        assert_eq!(before, g.view(0));
        g.pos[0][0] = 3;
        g.killed[0] = true;
        force(&mut g, 2);
        let before = g.view(0);
        assert!(g.act(0, &json!({"t":"move","tok":1})).is_err()); // base, needs 4/8
        assert!(g.act(0, &json!({"t":"move","tok":9})).is_err());
        assert!(g.act(0, &json!({"t":"move","tok":-1})).is_err());
        assert!(g.act(0, &json!({"t":"move","tok":"x"})).is_err());
        assert!(g.act(0, &json!({"t":"throw"})).is_err());
        assert_eq!(before, g.view(0));
    }

    #[test]
    fn view_fields() {
        let g = mk(2, "ashta", 3);
        let v = g.view(0);
        assert_eq!(v["phase"], "throw");
        assert_eq!(v["turn"], 0);
        assert!(v["throw"].is_null());
        assert!(v["cell"][0][0].is_null());
        assert_eq!(g.view(1)["acts"].as_array().map(|a| a.len()), Some(0));
        assert_eq!(g.view(-1)["acts"].as_array().map(|a| a.len()), Some(0));
        assert_eq!(v["opts"]["needs_kill"], true);
    }

    #[test]
    fn determinism() {
        let run = |seed: u32| {
            let mut g = mk(4, "ashta", seed);
            let mut all = Vec::new();
            for _ in 0..500 {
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
        let optsets = [
            json!({}),
            json!({"enter_on":"any"}),
            json!({"needs_kill":false}),
            json!({"tokens":1,"enter_on":"any","extra_on_kill":false}),
            json!({"tokens":2,"extra_on_home":false,"needs_kill":false}),
            json!({"tokens":3,"enter_on":"any","needs_kill":false,"extra_on_kill":false,"extra_on_home":false}),
        ];
        let mut done = 0;
        for i in 0..252u32 {
            let seats = 2 + (i as usize % 3);
            let level = 1 + (i % 3) as u8;
            let mut g = if i % 7 == 0 {
                mk(seats, "ashta", i * 31 + 5)
            } else {
                cust(
                    seats,
                    optsets[i as usize % optsets.len()].clone(),
                    i * 31 + 5,
                )
            };
            let mut steps = 0;
            while let Some(s) = g.current() {
                steps += 1;
                assert!(steps < 60000, "no end seed {i}");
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
                for seat in 0..seats {
                    assert_eq!(g.pos[seat].len(), g.o.tokens);
                    for &p in &g.pos[seat] {
                        assert!((-1..=24).contains(&p));
                        if !g.o.needs_kill || g.killed[seat] {
                            continue;
                        }
                        assert!(p < 16, "inner ring without kill");
                    }
                }
                if !g.over() && g.phase == Phase::Move {
                    assert!(!g.legal_now().is_empty());
                }
            }
            let w = g.winner().expect("winner");
            assert!(g.pos[w].iter().all(|&p| p == 24));
            assert_eq!(g.view(-1)["over"], true);
            done += 1;
        }
        assert!(done >= 200);
    }
}
