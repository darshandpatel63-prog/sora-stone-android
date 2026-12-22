//! Snakes & Ladders engine (`id() == "snl"`).
//!
//! # CFG
//! `{"seats":2..=4 (default 4), "mode":"classic"|"power" (default "classic"), "seed":u32,
//!   "opts":{"finish":"exact"|"bounce" (default "exact"), "six_extra":bool (default false)}}`
//! * `six_extra = true`  -> a rolled six gives the same seat another roll (3rd six in a row: no move, turn passes).
//! * `six_extra = false` -> a six is an ordinary roll.
//!
//! # ACTIONS  (`{"t":..}`, only by the seat returned by `current()`)
//! * `{"t":"roll"}`   phase "roll". classic: rolls AND moves at once. power: only rolls -> phase "decide".
//! * `{"t":"go"}`     power, phase "decide": apply the pending roll.
//! * `{"t":"reroll"}` power, phase "decide", needs a Lucky-Roll charge, once per roll: discards the value, rolls again.
//! * `{"t":"shield"}` power, phase "decide", needs a Safe-Step charge: arms the shield for the rest of this turn.
//!   The charge is only consumed when a snake would really bite (then the snake is ignored).
//!
//! # VIEW(seat)  (identical for every seat; nothing is hidden in this game)
//! `over, winner, turn, seats, phase ("roll"|"decide"|"over"), mode, finish, six_extra,
//!  pos[seat] (0 = off board), dice (last rolled value or null), pending (rolled value awaiting go/reroll or null),
//!  powers [{"reroll":n,"shield":n}], armed (shield armed), streak (sixes in a row this turn),
//!  preview {to, via:"ladder"|"snake"|null, final, blocked, bounce, shielded, three_sixes} | null (only phase "decide"),
//!  legal ["roll"] | ["go","reroll","shield"] (subset; only when seat == turn, else []), log (<= 6 strings)`
//!
//! # EVENTS (ordered, each `{"e":name,"seat":s,...}`)
//! `roll{value,reroll?}`, `move{from,to}`, `bounce{from,at:100,to}` (replaces `move` on overshoot),
//! `blocked{reason:"exact"|"three_sixes"}`, `ladder{from,to}`, `snake{from,to}`, `shield{at}` (snake ignored),
//! `shield_armed`, `extra` (same seat rolls again), `win`.
//!
//! # GEOMETRY (static)
//! `{"cells":100,"cols":10,"snakes":[[from,to]..],"ladders":[[from,to]..],"xy":[[col,row]..100 entries for squares 1..100]}`
//! with row 0 = bottom row. Square 1 = bottom-left, boustrophedon, 100 = top-left.
//!
//! See `NOTES.md` for rule decisions.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Map, Value};

pub const LADDERS: [(usize, usize); 9] = [
    (1, 38),
    (4, 14),
    (9, 31),
    (21, 42),
    (28, 84),
    (36, 44),
    (51, 67),
    (71, 91),
    (80, 100),
];
pub const SNAKES: [(usize, usize); 10] = [
    (16, 6),
    (47, 26),
    (49, 11),
    (56, 53),
    (62, 19),
    (64, 60),
    (87, 24),
    (93, 73),
    (95, 75),
    (98, 78),
];
const MAX_LOG: usize = 6;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Phase {
    Roll,
    Decide,
}

#[derive(Clone, Default, Debug)]
struct St {
    ladders: i64,
    snakes: i64,
    sixes: i64,
    moves: i64,
    won: i64,
    rerolls: i64,
    shields: i64,
}

struct Step {
    landing: usize,
    via: Option<&'static str>,
    fin: usize,
    bounced: bool,
    blocked: bool,
    shielded: bool,
}

pub struct Snl {
    n: usize,
    power: bool,
    bounce: bool,
    six_extra: bool,
    pos: Vec<usize>,
    turn: usize,
    phase: Phase,
    dice: Option<u8>,
    pending: Option<u8>,
    streak: u8,
    reroll: Vec<u8>,
    shield: Vec<u8>,
    armed: bool,
    rerolled: bool,
    over: bool,
    winner: Option<usize>,
    rng: Rng,
    log: Vec<String>,
    st: Vec<St>,
}

fn ladder_at(p: usize) -> Option<usize> {
    LADDERS.iter().find(|l| l.0 == p).map(|l| l.1)
}
fn snake_at(p: usize) -> Option<usize> {
    SNAKES.iter().find(|s| s.0 == p).map(|s| s.1)
}

pub(crate) fn cfg_seed(cfg: &Value) -> Result<u32, String> {
    match cfg.get("seed") {
        None | Some(Value::Null) => Ok(1),
        Some(v) => {
            if let Some(u) = v.as_u64() {
                Ok(u as u32)
            } else if let Some(i) = v.as_i64() {
                Ok(i as u32)
            } else if let Some(f) = v.as_f64() {
                Ok(f as u32)
            } else {
                Err("seed must be a number".into())
            }
        }
    }
}

fn opt_bool(opts: &Map<String, Value>, key: &str, def: bool) -> Result<bool, String> {
    match opts.get(key) {
        None | Some(Value::Null) => Ok(def),
        Some(Value::Bool(b)) => Ok(*b),
        _ => Err(format!("opts.{key} must be a boolean")),
    }
}

impl Snl {
    pub fn new(cfg: &Value) -> Result<Snl, String> {
        if !cfg.is_object() && !cfg.is_null() {
            return Err("cfg must be an object".into());
        }
        let n = match cfg.get("seats") {
            None | Some(Value::Null) => 4,
            Some(v) => v.as_u64().ok_or("seats must be a number")? as usize,
        };
        if !(2..=4).contains(&n) {
            return Err("seats must be 2..=4".into());
        }
        let power = match cfg.get("mode") {
            None | Some(Value::Null) => false,
            Some(Value::String(s)) if s == "classic" => false,
            Some(Value::String(s)) if s == "power" => true,
            _ => return Err("unknown mode".into()),
        };
        let seed = cfg_seed(cfg)?;
        let empty = Map::new();
        let opts = match cfg.get("opts") {
            None | Some(Value::Null) => &empty,
            Some(Value::Object(m)) => m,
            _ => return Err("opts must be an object".into()),
        };
        let bounce = match opts.get("finish") {
            None | Some(Value::Null) => false,
            Some(Value::String(s)) if s == "exact" => false,
            Some(Value::String(s)) if s == "bounce" => true,
            _ => return Err("opts.finish must be \"exact\" or \"bounce\"".into()),
        };
        let six_extra = opt_bool(opts, "six_extra", false)?;
        Ok(Snl {
            n,
            power,
            bounce,
            six_extra,
            pos: vec![0; n],
            turn: 0,
            phase: Phase::Roll,
            dice: None,
            pending: None,
            streak: 0,
            reroll: vec![if power { 1 } else { 0 }; n],
            shield: vec![if power { 1 } else { 0 }; n],
            armed: false,
            rerolled: false,
            over: false,
            winner: None,
            rng: Rng::new(seed),
            log: Vec::new(),
            st: vec![St::default(); n],
        })
    }

    fn push_log(&mut self, s: String) {
        self.log.push(s);
        if self.log.len() > MAX_LOG {
            self.log.remove(0);
        }
    }

    /// Pure move planning for seat `seat` rolling `v` (armed shield considered).
    fn plan(&self, seat: usize, v: u8, armed: bool) -> Step {
        let p = self.pos.get(seat).copied().unwrap_or(0);
        let t = p + v as usize;
        let (landing, bounced, blocked) = if t > 100 {
            if self.bounce {
                (200 - t, true, false)
            } else {
                (p, false, true)
            }
        } else {
            (t, false, false)
        };
        let mut step = Step {
            landing,
            via: None,
            fin: landing,
            bounced,
            blocked,
            shielded: false,
        };
        if blocked {
            return step;
        }
        if let Some(top) = ladder_at(landing) {
            step.via = Some("ladder");
            step.fin = top;
        } else if let Some(tail) = snake_at(landing) {
            step.via = Some("snake");
            if armed && self.shield.get(seat).copied().unwrap_or(0) > 0 {
                step.shielded = true;
            } else {
                step.fin = tail;
            }
        }
        step
    }

    fn end_turn(&mut self) {
        self.turn = (self.turn + 1) % self.n;
        self.streak = 0;
        self.armed = false;
        self.rerolled = false;
        self.pending = None;
        self.phase = Phase::Roll;
    }

    fn apply_roll(&mut self, v: u8) -> Vec<Value> {
        let seat = self.turn;
        let mut ev = Vec::new();
        self.pending = None;
        self.rerolled = false;
        self.st[seat].moves += 1;
        if v == 6 {
            self.st[seat].sixes += 1;
        }
        if self.six_extra {
            if v == 6 {
                self.streak += 1;
            } else {
                self.streak = 0;
            }
            if self.streak >= 3 {
                ev.push(json!({"e":"blocked","seat":seat,"reason":"three_sixes"}));
                self.push_log(format!("P{} rolled a third 6: no move", seat + 1));
                self.end_turn();
                return ev;
            }
        }
        let from = self.pos[seat];
        let step = self.plan(seat, v, self.armed);
        if step.blocked {
            ev.push(json!({"e":"blocked","seat":seat,"reason":"exact"}));
            self.push_log(format!("P{} needs the exact roll", seat + 1));
        } else if step.bounced {
            ev.push(json!({"e":"bounce","seat":seat,"from":from,"at":100,"to":step.landing}));
            self.push_log(format!("P{} bounces back to {}", seat + 1, step.landing));
        } else if from != step.landing {
            ev.push(json!({"e":"move","seat":seat,"from":from,"to":step.landing}));
            self.push_log(format!("P{} moves to {}", seat + 1, step.landing));
        }
        if !step.blocked {
            self.pos[seat] = step.landing;
            match step.via {
                Some("ladder") => {
                    ev.push(json!({"e":"ladder","seat":seat,"from":step.landing,"to":step.fin}));
                    self.st[seat].ladders += 1;
                    self.push_log(format!("P{} climbs to {}", seat + 1, step.fin));
                    self.pos[seat] = step.fin;
                }
                Some("snake") => {
                    if step.shielded {
                        self.shield[seat] = self.shield[seat].saturating_sub(1);
                        self.st[seat].shields += 1;
                        ev.push(json!({"e":"shield","seat":seat,"at":step.landing}));
                        self.push_log(format!("P{}'s shield blocks a snake", seat + 1));
                        self.armed = false;
                    } else {
                        ev.push(json!({"e":"snake","seat":seat,"from":step.landing,"to":step.fin}));
                        self.st[seat].snakes += 1;
                        self.push_log(format!("P{} slides to {}", seat + 1, step.fin));
                        self.pos[seat] = step.fin;
                    }
                }
                _ => {}
            }
        }
        if self.pos[seat] == 100 {
            self.over = true;
            self.winner = Some(seat);
            self.st[seat].won = 1;
            self.pending = None;
            ev.push(json!({"e":"win","seat":seat}));
            self.push_log(format!("P{} wins!", seat + 1));
            return ev;
        }
        if self.six_extra && v == 6 {
            ev.push(json!({"e":"extra","seat":seat}));
            self.phase = Phase::Roll;
        } else {
            self.end_turn();
        }
        ev
    }

    fn legal(&self) -> Vec<&'static str> {
        if self.over {
            return vec![];
        }
        match self.phase {
            Phase::Roll => vec!["roll"],
            Phase::Decide => {
                let mut l = vec!["go"];
                if self.reroll[self.turn] > 0 && !self.rerolled {
                    l.push("reroll");
                }
                if self.shield[self.turn] > 0 && !self.armed {
                    l.push("shield");
                }
                l
            }
        }
    }

    fn preview(&self) -> Value {
        match (self.phase, self.pending) {
            (Phase::Decide, Some(v)) if !self.over => {
                let s = self.plan(self.turn, v, self.armed);
                let three = self.six_extra && v == 6 && self.streak + 1 >= 3;
                json!({"to":s.landing,"via":s.via,"final":s.fin,"blocked":s.blocked,
                       "bounce":s.bounced,"shielded":s.shielded,"three_sixes":three})
            }
            _ => Value::Null,
        }
    }
}

impl Engine for Snl {
    fn id(&self) -> &'static str {
        "snl"
    }
    fn seats(&self) -> usize {
        self.n
    }
    fn current(&self) -> Option<usize> {
        if self.over {
            None
        } else {
            Some(self.turn)
        }
    }

    fn act(&mut self, seat: usize, action: &Value) -> Result<Vec<Value>, String> {
        if !action.is_object() {
            return Err("action must be an object".into());
        }
        let t = action
            .get("t")
            .and_then(|v| v.as_str())
            .ok_or("missing action type")?;
        if self.over {
            return Err("game is over".into());
        }
        if seat >= self.n {
            return Err("bad seat".into());
        }
        if seat != self.turn {
            return Err("not your turn".into());
        }
        match (t, self.phase) {
            ("roll", Phase::Roll) => {
                let v = (self.rng.below(6) + 1) as u8;
                self.dice = Some(v);
                let mut ev = vec![json!({"e":"roll","seat":seat,"value":v})];
                if self.power {
                    self.pending = Some(v);
                    self.rerolled = false;
                    self.phase = Phase::Decide;
                } else {
                    ev.extend(self.apply_roll(v));
                }
                Ok(ev)
            }
            ("go", Phase::Decide) => {
                let v = self.pending.ok_or("nothing to apply")?;
                Ok(self.apply_roll(v))
            }
            ("reroll", Phase::Decide) => {
                if self.reroll[seat] == 0 {
                    return Err("no Lucky Roll left".into());
                }
                if self.rerolled {
                    return Err("already rerolled this roll".into());
                }
                self.reroll[seat] -= 1;
                self.st[seat].rerolls += 1;
                self.rerolled = true;
                let v = (self.rng.below(6) + 1) as u8;
                self.dice = Some(v);
                self.pending = Some(v);
                Ok(vec![
                    json!({"e":"roll","seat":seat,"value":v,"reroll":true}),
                ])
            }
            ("shield", Phase::Decide) => {
                if self.shield[seat] == 0 {
                    return Err("no Safe Step left".into());
                }
                if self.armed {
                    return Err("shield already armed".into());
                }
                self.armed = true;
                Ok(vec![json!({"e":"shield_armed","seat":seat})])
            }
            ("roll" | "go" | "reroll" | "shield", _) => Err("not allowed in this phase".into()),
            _ => Err("unknown action".into()),
        }
    }

    fn view(&self, _seat: i32) -> Value {
        let seat = _seat;
        let legal: Vec<&str> = if seat >= 0 && seat as usize == self.turn {
            self.legal()
        } else {
            vec![]
        };
        let phase = if self.over {
            "over"
        } else if self.phase == Phase::Roll {
            "roll"
        } else {
            "decide"
        };
        let powers: Vec<Value> = (0..self.n)
            .map(|s| json!({"reroll":self.reroll[s],"shield":self.shield[s]}))
            .collect();
        json!({
            "over": self.over,
            "winner": self.winner,
            "turn": self.current(),
            "seats": self.n,
            "phase": phase,
            "mode": if self.power {"power"} else {"classic"},
            "finish": if self.bounce {"bounce"} else {"exact"},
            "six_extra": self.six_extra,
            "pos": self.pos,
            "dice": self.dice,
            "pending": self.pending,
            "powers": powers,
            "armed": self.armed,
            "streak": self.streak,
            "preview": self.preview(),
            "legal": legal,
            "log": self.log,
        })
    }

    fn ai(&mut self, level: u8) -> Option<Value> {
        if self.over {
            return None;
        }
        let seat = self.turn;
        if self.phase == Phase::Roll {
            return Some(json!({"t":"roll"}));
        }
        if level <= 1 {
            return Some(json!({"t":"go"}));
        }
        let v = self.pending?;
        let s = self.plan(seat, v, self.armed);
        let can_reroll = self.reroll[seat] > 0 && !self.rerolled;
        let can_shield = self.shield[seat] > 0 && !self.armed;
        let bites = s.via == Some("snake") && !s.shielded;
        let three = self.six_extra && v == 6 && self.streak + 1 >= 3;
        if level == 2 {
            if bites {
                if can_shield {
                    return Some(json!({"t":"shield"}));
                }
                if can_reroll {
                    return Some(json!({"t":"reroll"}));
                }
            }
            return Some(json!({"t":"go"}));
        }
        // level 3: a snake bite is answered by the shield first (certain save, keeps the reroll),
        // otherwise a reroll. A roll that gives no move at all (exact-finish overshoot or a third six)
        // is rerolled. Charges are never spent on rolls that do not hurt.
        if bites {
            if can_shield {
                return Some(json!({"t":"shield"}));
            }
            if can_reroll {
                return Some(json!({"t":"reroll"}));
            }
        } else if (s.blocked || three) && can_reroll {
            return Some(json!({"t":"reroll"}));
        }
        Some(json!({"t":"go"}))
    }

    fn winner(&self) -> Option<usize> {
        self.winner
    }

    fn geometry(&self) -> Value {
        let xy: Vec<Value> = (1..=100usize)
            .map(|s| {
                let idx = s - 1;
                let row = idx / 10;
                let c = idx % 10;
                let col = if row % 2 == 0 { c } else { 9 - c };
                json!([col, row])
            })
            .collect();
        json!({
            "cells": 100,
            "cols": 10,
            "snakes": SNAKES.iter().map(|s| json!([s.0, s.1])).collect::<Vec<_>>(),
            "ladders": LADDERS.iter().map(|s| json!([s.0, s.1])).collect::<Vec<_>>(),
            "xy": xy,
        })
    }

    fn rules(&self) -> Vec<String> {
        let mut r = vec![
            "Board: 100 squares, start off-board at 0.".to_string(),
            "9 ladders climb up, 10 snakes slide you down.".to_string(),
        ];
        r.push(if self.bounce {
            "Finish: overshooting 100 bounces you back.".into()
        } else {
            "Finish: exact roll to 100, otherwise stay.".into()
        });
        r.push(if self.six_extra {
            "A six rolls again; a third six in a row: no move.".into()
        } else {
            "A six is an ordinary roll.".into()
        });
        if self.power {
            r.push("Lucky Roll x1: discard a roll and roll again.".into());
            r.push("Safe Step x1: ignore one snake bite.".into());
            r.push("Roll first, then choose: go, reroll or shield.".into());
        } else {
            r.push("First to reach 100 wins.".into());
        }
        r
    }

    fn stats(&self, seat: usize) -> Value {
        match self.st.get(seat) {
            Some(s) => json!({"ladders":s.ladders,"snakes":s.snakes,"sixes":s.sixes,
                "moves":s.moves,"won":s.won,"rerolls":s.rerolls,"shields":s.shields}),
            None => json!({}),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mk(cfg: Value) -> Snl {
        Snl::new(&cfg).unwrap()
    }

    #[test]
    fn layout_has_no_chains() {
        for (b, t) in LADDERS {
            assert!(t > b);
            assert!(ladder_at(t).is_none() && snake_at(t).is_none() || t == 100);
            assert!(snake_at(b).is_none());
        }
        for (h, t) in SNAKES {
            assert!(t < h);
            assert!(ladder_at(t).is_none() && snake_at(t).is_none());
            assert!(ladder_at(h).is_none());
        }
        assert!(snake_at(100).is_none());
    }

    #[test]
    fn geometry_boustrophedon() {
        let g = mk(json!({})).geometry();
        let xy = g["xy"].as_array().unwrap();
        assert_eq!(xy.len(), 100);
        assert_eq!(xy[0], json!([0, 0]));
        assert_eq!(xy[9], json!([9, 0]));
        assert_eq!(xy[10], json!([9, 1]));
        assert_eq!(xy[99], json!([0, 9]));
    }

    #[test]
    fn ladder_snake_and_exact_finish() {
        let mut g = mk(json!({"seats":2,"seed":3}));
        g.pos[0] = 3;
        let s = g.plan(0, 1, false); // 4 -> 14
        assert_eq!((s.landing, s.fin, s.via), (4, 14, Some("ladder")));
        g.pos[0] = 10;
        let s = g.plan(0, 6, false); // 16 -> 6
        assert_eq!((s.landing, s.fin, s.via), (16, 6, Some("snake")));
        g.pos[0] = 98;
        assert!(g.plan(0, 3, false).blocked);
        assert_eq!(g.plan(0, 2, false).fin, 100);
        let mut b = mk(json!({"opts":{"finish":"bounce"}}));
        b.pos[0] = 98;
        let s = b.plan(0, 6, false); // 104 -> 96
        assert!(s.bounced && s.landing == 96);
        b.pos[0] = 99;
        assert_eq!(b.plan(0, 2, false).landing, 99);
    }

    #[test]
    fn win_by_ladder_to_100() {
        let mut g = mk(json!({"seats":2}));
        g.pos[0] = 79;
        let ev = g.apply_roll(1);
        assert!(ev.iter().any(|e| e["e"] == "win"));
        assert_eq!(g.winner(), Some(0));
        assert!(g.current().is_none());
    }

    #[test]
    fn six_rules() {
        let mut g = mk(json!({"seats":2,"opts":{"six_extra":true}}));
        let ev = g.apply_roll(6);
        assert!(ev.iter().any(|e| e["e"] == "extra"));
        assert_eq!(g.turn, 0);
        g.apply_roll(6);
        assert_eq!(g.turn, 0);
        let p = g.pos[0];
        let ev = g.apply_roll(6);
        assert_eq!(g.pos[0], p);
        assert_eq!(g.turn, 1);
        assert!(ev.iter().any(|e| e["e"] == "blocked"));
        let mut h = mk(json!({"seats":2}));
        h.apply_roll(6);
        assert_eq!(h.turn, 1);
    }

    #[test]
    fn power_flow() {
        let mut g = mk(json!({"seats":2,"mode":"power","seed":5}));
        assert!(g.act(0, &json!({"t":"go"})).is_err());
        g.act(0, &json!({"t":"roll"})).unwrap();
        assert_eq!(g.view(0)["phase"], "decide");
        assert_eq!(g.pos[0], 0);
        assert!(g.view(0)["preview"].is_object());
        assert_eq!(g.view(1)["legal"], json!([]));
        g.act(0, &json!({"t":"reroll"})).unwrap();
        assert!(g.act(0, &json!({"t":"reroll"})).is_err());
        g.act(0, &json!({"t":"go"})).unwrap();
        assert_eq!(g.turn, 1);
        assert_eq!(g.reroll[0], 0);
    }

    #[test]
    fn shield_only_consumed_when_snake_bites() {
        let mut g = mk(json!({"seats":2,"mode":"power"}));
        g.phase = Phase::Decide;
        g.pending = Some(3);
        g.pos[0] = 5; // 8: nothing
        g.act(0, &json!({"t":"shield"})).unwrap();
        assert!(g.act(0, &json!({"t":"shield"})).is_err());
        g.act(0, &json!({"t":"go"})).unwrap();
        assert_eq!(g.shield[0], 1);
        // now a snake
        let mut g = mk(json!({"seats":2,"mode":"power"}));
        g.phase = Phase::Decide;
        g.pending = Some(6);
        g.pos[0] = 10; // 16 snake
        g.act(0, &json!({"t":"shield"})).unwrap();
        assert_eq!(g.view(0)["preview"]["shielded"], true);
        let ev = g.act(0, &json!({"t":"go"})).unwrap();
        assert!(ev.iter().any(|e| e["e"] == "shield"));
        assert_eq!(g.pos[0], 16);
        assert_eq!(g.shield[0], 0);
    }

    #[test]
    fn classic_rejects_power_actions() {
        let mut g = mk(json!({"seats":3}));
        for t in ["go", "reroll", "shield", "bogus"] {
            assert!(g.act(0, &json!({ "t": t })).is_err());
        }
    }

    #[test]
    fn garbage_and_out_of_turn_do_not_change_state() {
        let mut g = mk(json!({"seats":3,"mode":"power","seed":9}));
        let before = g.view(0);
        let bad = [
            json!(null),
            json!("roll"),
            json!([]),
            json!({}),
            json!({"t":5}),
            json!({"t":null}),
            json!({"t":"go"}),
        ];
        for a in bad.iter() {
            assert!(g.act(0, a).is_err(), "{a}");
        }
        assert!(g.act(1, &json!({"t":"roll"})).is_err());
        assert!(g.act(9, &json!({"t":"roll"})).is_err());
        assert_eq!(before, g.view(0));
    }

    #[test]
    fn bad_cfg() {
        assert!(Snl::new(&json!({"seats":1})).is_err());
        assert!(Snl::new(&json!({"seats":5})).is_err());
        assert!(Snl::new(&json!({"mode":"x"})).is_err());
        assert!(Snl::new(&json!({"opts":{"finish":"x"}})).is_err());
        assert!(Snl::new(&json!({"opts":{"six_extra":"yes"}})).is_err());
        assert!(Snl::new(&json!({"seed":"a"})).is_err());
        assert!(Snl::new(&json!({})).is_ok());
    }

    fn playout(cfg: Value, levels: [u8; 4]) -> (Vec<Value>, Snl) {
        let mut g = Snl::new(&cfg).unwrap();
        let mut all = Vec::new();
        for step in 0..30_000 {
            let Some(seat) = g.current() else {
                return (all, g);
            };
            let lvl = levels[seat];
            let a = g.ai(lvl).expect("ai action");
            let ev = g
                .act(seat, &a)
                .unwrap_or_else(|e| panic!("ai illegal {a}: {e} step {step}"));
            all.extend(ev);
            for s in 0..g.n {
                assert!(g.pos[s] <= 100);
            }
        }
        panic!("no termination {cfg}");
    }

    #[test]
    fn random_playouts() {
        let mut count = 0;
        for seats in 2..=4 {
            for mode in ["classic", "power"] {
                for fin in ["exact", "bounce"] {
                    for six in [false, true] {
                        for seed in 0..10u32 {
                            let cfg = json!({"seats":seats,"mode":mode,"seed":seed*7919+seats,
                                "opts":{"finish":fin,"six_extra":six}});
                            let lv = [
                                (seed % 3 + 1) as u8,
                                ((seed + 1) % 3 + 1) as u8,
                                ((seed + 2) % 3 + 1) as u8,
                                3,
                            ];
                            let (ev, g) = playout(cfg, lv);
                            assert!(g.winner().is_some());
                            assert!(ev.last().unwrap()["e"] == "win");
                            let w = g.winner().unwrap();
                            assert_eq!(g.stats(w)["won"], 1);
                            assert_eq!(g.view(0)["pos"][w], 100);
                            count += 1;
                        }
                    }
                }
            }
        }
        assert!(count >= 200, "{count}");
    }

    #[test]
    fn deterministic() {
        let cfg = json!({"seats":3,"mode":"power","seed":42,"opts":{"six_extra":true}});
        let (e1, g1) = playout(cfg.clone(), [2, 3, 1, 1]);
        let (e2, g2) = playout(cfg, [2, 3, 1, 1]);
        assert_eq!(e1, e2);
        assert_eq!(g1.view(0), g2.view(0));
    }

    #[test]
    fn ai_shield_used_on_snake() {
        let mut g = mk(json!({"seats":2,"mode":"power"}));
        g.phase = Phase::Decide;
        g.pending = Some(6);
        g.pos[0] = 10;
        assert_eq!(g.ai(3).unwrap()["t"], "shield");
        assert_eq!(g.ai(1).unwrap()["t"], "go");
        g.armed = true;
        g.shield[0] = 1;
        assert_eq!(g.ai(2).unwrap()["t"], "go");
    }
}
