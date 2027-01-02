//! Sumo Arena: push the others off the ring. Everybody moves at once with a stick and a dash
//! button. The host steps the arena every frame; phones only send their stick.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};
use std::f64::consts::TAU;

const SIZE: f64 = 1000.0;
const C: f64 = SIZE / 2.0;
const DT: f64 = 1.0 / 120.0;
const ACC: f64 = 1350.0;
const FRICTION: f64 = 2.5;
const DASH_SPEED: f64 = 760.0;
const DASH_TIME: f64 = 0.24;
const DASH_COOL: f64 = 2.0;
const R_BODY: f64 = 42.0;
const R_BIG: f64 = 60.0;
const START_WAIT: f64 = 3.0;
const RESPAWN: f64 = 1.5;
const SHIELD: f64 = 1.5;
const SHRINK_AFTER: f64 = 15.0;
const SHRINK_SPEED: f64 = 6.0;
const R_START: f64 = 450.0;
const R_MIN: f64 = 180.0;
const BOOST: f64 = 6.0;
const POWER_EVERY: f64 = 7.0;

#[derive(Clone, Copy, Default)]
struct Wrestler {
    x: f64,
    y: f64,
    vx: f64,
    vy: f64,
    stick: (f64, f64),
    /// the way it last steered: where a dash goes with the stick let go
    face: (f64, f64),
    lives: u32,
    /// seconds until it comes back; 0 = on the ring
    away: f64,
    shield: f64,
    cool: f64,
    dash: f64,
    dash_seen: u64,
    wants_dash: bool,
    big: f64,
    speed: f64,
    quick: f64,
    kos: u32,
    last_hit: Option<usize>,
    hit_age: f64,
}

impl Wrestler {
    fn up(&self) -> bool {
        self.lives > 0 && self.away <= 0.0
    }
    fn r(&self) -> f64 {
        if self.big > 0.0 {
            R_BIG
        } else {
            R_BODY
        }
    }
    fn mass(&self) -> f64 {
        let m = if self.big > 0.0 { 2.2 } else { 1.0 };
        m * if self.dash > 0.0 { 1.8 } else { 1.0 }
    }
}

pub struct Sumo {
    f: Vec<Wrestler>,
    humans: usize,
    level: u8,
    square: bool,
    shrink: bool,
    power: bool,
    radius: f64,
    wait: f64,
    played: f64,
    limit: f64,
    /// (x, y, kind): 0 big, 1 speed, 2 quick dash
    pickup: Option<(f64, f64, u8)>,
    pickup_in: f64,
    plan: Vec<(f64, f64, bool)>,
    plan_in: Vec<f64>,
    over: bool,
    winner: Option<usize>,
    clock: f64,
    rng: Rng,
}

impl Sumo {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2) as usize;
        if !(2..=8).contains(&seats) {
            return Err("Sumo Arena is for 2 to 8 wrestlers".into());
        }
        let lives = super::opt_i64(cfg, "lives", 3);
        if ![1, 3, 5].contains(&lives) {
            return Err("1, 3 or 5 lives".into());
        }
        let limit = super::opt_i64(cfg, "time", 120);
        if ![60, 120, 180].contains(&limit) {
            return Err("1, 2 or 3 minutes".into());
        }
        let mut s = Sumo {
            f: vec![
                Wrestler {
                    lives: lives as u32,
                    ..Wrestler::default()
                };
                seats
            ],
            humans: super::opt_i64(cfg, "humans", 1).clamp(0, seats as i64) as usize,
            level: super::opt_i64(cfg, "bot", 2).clamp(1, 3) as u8,
            square: cfg.get("mode").and_then(|x| x.as_str()) == Some("square"),
            shrink: cfg["opts"]["shrink"].as_bool().unwrap_or(true),
            power: cfg["opts"]["power"].as_bool().unwrap_or(true),
            radius: R_START,
            wait: START_WAIT,
            played: 0.0,
            limit: limit as f64,
            pickup: None,
            pickup_in: POWER_EVERY,
            plan: vec![(0.0, 0.0, false); seats],
            plan_in: vec![0.0; seats],
            over: false,
            winner: None,
            clock: 0.0,
            rng: Rng::new(super::seed(cfg)),
        };
        for (i, w) in s.f.iter_mut().enumerate() {
            let a = TAU * i as f64 / seats as f64 + TAU / 4.0;
            (w.x, w.y) = (C + a.cos() * 270.0, C + a.sin() * 270.0);
            w.face = (-a.cos(), -a.sin());
        }
        Ok(s)
    }

    /// How far outside the edge a point is (negative = inside).
    fn outside(&self, x: f64, y: f64) -> f64 {
        let (dx, dy) = (x - C, y - C);
        if self.square {
            dx.abs().max(dy.abs()) - self.radius
        } else {
            dx.hypot(dy) - self.radius
        }
    }

    fn set_input(&mut self, seat: usize, x: f64, y: f64, dashes: u64) {
        if seat >= self.f.len() || !x.is_finite() || !y.is_finite() {
            return;
        }
        let len = x.hypot(y).max(1.0);
        let w = &mut self.f[seat];
        w.stick = (x / len, y / len);
        if dashes > w.dash_seen {
            w.dash_seen = dashes;
            w.wants_dash = true;
        }
    }

    fn think(&mut self, i: usize) -> (f64, f64, bool) {
        let me = self.f[i];
        let unit = |x: f64, y: f64| {
            let d = x.hypot(y).max(1e-6);
            (x / d, y / d)
        };
        let home = unit(C - me.x, C - me.y);
        // look ahead: would the present speed carry me off?
        let ahead = self.outside(me.x + me.vx * 0.35, me.y + me.vy * 0.35);
        let margin = [0.0, 40.0, 75.0, 100.0][usize::from(self.level)];
        if self.outside(me.x, me.y) > -margin || ahead > -margin * 0.5 {
            return (home.0, home.1, self.level == 3 && ahead > 0.0);
        }
        // the nearest prey, preferring one close to the edge
        let prey = (0..self.f.len())
            .filter(|&j| j != i && self.f[j].up())
            .min_by(|&a, &b| {
                let score = |j: usize| {
                    let o = &self.f[j];
                    (o.x - me.x).hypot(o.y - me.y) - (self.outside(o.x, o.y) + self.radius) * 0.6
                };
                score(a).total_cmp(&score(b))
            });
        if self.level > 1 {
            if let Some((px, py, _)) = self.pickup {
                let mine = (px - me.x).hypot(py - me.y);
                if mine < 220.0 {
                    let d = unit(px - me.x, py - me.y);
                    return (d.0, d.1, false);
                }
            }
        }
        let Some(j) = prey else {
            return (home.0, home.1, false);
        };
        let o = self.f[j];
        let dist = (o.x - me.x).hypot(o.y - me.y);
        // get to the centre side of the prey, then drive through it
        let out = unit(o.x - C, o.y - C);
        let behind = (o.x - out.0 * 95.0, o.y - out.1 * 95.0);
        let line = unit(o.x - me.x, o.y - me.y);
        let lined = line.0 * out.0 + line.1 * out.1;
        let mut dir = if self.level == 1 || lined > 0.4 || dist < 100.0 {
            line
        } else {
            unit(behind.0 - me.x, behind.1 - me.y)
        };
        // the expert steps out of the way of a dash
        if self.level == 3 && o.dash > 0.0 && dist < 220.0 {
            dir = (-line.1, line.0);
        }
        let dash = me.cool <= 0.0
            && dist < [0.0, 120.0, 190.0, 210.0][usize::from(self.level)]
            && match self.level {
                1 => self.rng.next() < 0.15,
                2 => lined > 0.2,
                _ => lined > 0.35,
            };
        if self.level == 1 {
            let a = (self.rng.next() - 0.5) * 1.6;
            dir = (
                dir.0 * a.cos() - dir.1 * a.sin(),
                dir.0 * a.sin() + dir.1 * a.cos(),
            );
        }
        (dir.0, dir.1, dash)
    }

    fn tick_once(&mut self, bots: &[usize], ev: &mut Vec<Value>) {
        if self.wait > 0.0 {
            self.wait -= DT;
            return;
        }
        self.played += DT;
        if self.shrink && self.played > SHRINK_AFTER {
            self.radius = (self.radius - SHRINK_SPEED * DT).max(R_MIN);
        }
        for &i in bots {
            self.plan_in[i] -= DT;
            if self.plan_in[i] <= 0.0 {
                self.plan_in[i] = [0.0, 0.34, 0.17, 0.07][usize::from(self.level)];
                self.plan[i] = self.think(i);
                if self.plan[i].2 {
                    self.f[i].wants_dash = true;
                }
            }
            let strength = [0.0, 0.65, 0.85, 1.0][usize::from(self.level)];
            self.f[i].stick = (self.plan[i].0 * strength, self.plan[i].1 * strength);
        }
        for i in 0..self.f.len() {
            let w = &mut self.f[i];
            if w.lives == 0 {
                continue;
            }
            if w.away > 0.0 {
                w.away -= DT;
                if w.away <= 0.0 {
                    let a = self.rng.next() * TAU;
                    let d = self.rng.next() * self.radius * 0.4;
                    (w.x, w.y) = (C + a.cos() * d, C + a.sin() * d);
                    w.shield = SHIELD;
                }
                continue;
            }
            for t in [
                &mut w.shield,
                &mut w.cool,
                &mut w.dash,
                &mut w.big,
                &mut w.speed,
                &mut w.quick,
            ] {
                *t = (*t - DT).max(0.0);
            }
            w.hit_age += DT;
            let len = w.stick.0.hypot(w.stick.1);
            if len > 0.1 {
                w.face = (w.stick.0 / len, w.stick.1 / len);
            }
            if std::mem::take(&mut w.wants_dash) && w.cool <= 0.0 {
                w.dash = DASH_TIME;
                w.cool = if w.quick > 0.0 { 0.8 } else { DASH_COOL };
                w.vx = w.face.0 * DASH_SPEED;
                w.vy = w.face.1 * DASH_SPEED;
                ev.push(json!({"e": "su_dash", "seat": i}));
            }
            let acc = ACC * if w.speed > 0.0 { 1.5 } else { 1.0 };
            w.vx += w.stick.0 * acc * DT;
            w.vy += w.stick.1 * acc * DT;
            let keep = 1.0 - FRICTION * DT * if w.dash > 0.0 { 0.2 } else { 1.0 };
            w.vx *= keep;
            w.vy *= keep;
            w.x += w.vx * DT;
            w.y += w.vy * DT;
        }
        self.bumps(ev);
        self.pickups(ev);
        self.fall(ev);
        self.judge();
    }

    fn bumps(&mut self, ev: &mut Vec<Value>) {
        for i in 0..self.f.len() {
            for j in i + 1..self.f.len() {
                let (a, b) = (self.f[i], self.f[j]);
                if !a.up() || !b.up() {
                    continue;
                }
                let (dx, dy) = (b.x - a.x, b.y - a.y);
                let d2 = dx * dx + dy * dy;
                let min = a.r() + b.r();
                if d2 >= min * min {
                    continue;
                }
                let d = d2.sqrt();
                let (nx, ny) = if d > 1e-6 {
                    (dx / d, dy / d)
                } else {
                    (1.0, 0.0)
                };
                // a wrestler just back cannot be pushed for a moment
                let ia = if a.shield > 0.0 { 0.0 } else { 1.0 / a.mass() };
                let ib = if b.shield > 0.0 { 0.0 } else { 1.0 / b.mass() };
                let sum = ia + ib;
                if sum == 0.0 {
                    continue;
                }
                let push = min - d;
                self.f[i].x -= nx * push * ia / sum;
                self.f[i].y -= ny * push * ia / sum;
                self.f[j].x += nx * push * ib / sum;
                self.f[j].y += ny * push * ib / sum;
                let closing = (a.vx - b.vx) * nx + (a.vy - b.vy) * ny;
                if closing <= 0.0 {
                    continue;
                }
                // bouncier than life, so a good hit sends the other flying
                let imp = 2.15 * closing / sum;
                self.f[i].vx -= nx * imp * ia;
                self.f[i].vy -= ny * imp * ia;
                self.f[j].vx += nx * imp * ib;
                self.f[j].vy += ny * imp * ib;
                (self.f[i].last_hit, self.f[i].hit_age) = (Some(j), 0.0);
                (self.f[j].last_hit, self.f[j].hit_age) = (Some(i), 0.0);
                if closing > 180.0 {
                    ev.push(json!({"e": "su_bump", "seat": i}));
                }
            }
        }
    }

    fn pickups(&mut self, ev: &mut Vec<Value>) {
        if !self.power {
            return;
        }
        match self.pickup {
            None => {
                self.pickup_in -= DT;
                if self.pickup_in <= 0.0 {
                    let a = self.rng.next() * TAU;
                    let d = self.rng.next() * self.radius * 0.7;
                    self.pickup = Some((C + a.cos() * d, C + a.sin() * d, self.rng.below(3) as u8));
                }
            }
            Some((px, py, kind)) => {
                let got = self
                    .f
                    .iter()
                    .position(|w| w.up() && (w.x - px).hypot(w.y - py) < w.r() + 24.0);
                if let Some(i) = got {
                    let w = &mut self.f[i];
                    match kind {
                        0 => w.big = BOOST,
                        1 => w.speed = BOOST,
                        _ => {
                            w.quick = BOOST;
                            w.cool = 0.0;
                        }
                    }
                    ev.push(json!({"e": "su_pow", "seat": i, "kind": kind}));
                }
                // taken, or the ring shrank away from under it
                if got.is_some() || self.outside(px, py) > -20.0 {
                    self.pickup = None;
                    self.pickup_in = POWER_EVERY;
                }
            }
        }
    }

    fn fall(&mut self, ev: &mut Vec<Value>) {
        for i in 0..self.f.len() {
            let w = self.f[i];
            if !w.up() || self.outside(w.x, w.y) <= 0.0 {
                continue;
            }
            let by = w.last_hit.filter(|_| w.hit_age < 3.0);
            if let Some(k) = by {
                self.f[k].kos += 1;
            }
            let w = &mut self.f[i];
            w.lives -= 1;
            w.away = RESPAWN;
            (w.vx, w.vy) = (0.0, 0.0);
            (w.big, w.speed, w.quick, w.dash, w.cool) = (0.0, 0.0, 0.0, 0.0, 0.0);
            w.last_hit = None;
            ev.push(json!({"e": "su_out", "seat": i, "by": by}));
        }
    }

    /// Last one standing; at the bell, or once no person is left, most lives then most pushes.
    fn judge(&mut self) {
        let alive: Vec<usize> = (0..self.f.len()).filter(|&i| self.f[i].lives > 0).collect();
        let people_out = self.humans > 0 && alive.iter().all(|&i| i >= self.humans);
        if alive.len() > 1 && !people_out && self.played < self.limit {
            return;
        }
        self.over = true;
        let key = |i: usize| (self.f[i].lives, self.f[i].kos);
        let best = alive.iter().copied().map(key).max();
        let top: Vec<usize> = alive
            .into_iter()
            .filter(|&i| Some(key(i)) == best)
            .collect();
        self.winner = (top.len() == 1).then(|| top[0]);
    }

    fn run(&mut self, dt: f64, bots: &[usize]) -> Vec<Value> {
        let mut ev = vec![];
        self.clock += dt.clamp(0.0, 0.05);
        while self.clock >= DT && !self.over {
            self.clock -= DT;
            self.tick_once(bots, &mut ev);
        }
        ev
    }
}

impl Engine for Sumo {
    fn id(&self) -> &'static str {
        "sumo"
    }
    fn seats(&self) -> usize {
        self.f.len()
    }
    fn current(&self) -> Option<usize> {
        // everybody moves at once
        (!self.over).then_some(0)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.over {
            return Err("The match is over".into());
        }
        match (a["t"].as_str(), a["x"].as_f64(), a["y"].as_f64()) {
            (Some("move"), Some(x), Some(y)) if seat < self.f.len() => {
                self.set_input(seat, x, y, a["d"].as_u64().unwrap_or(0));
                Ok(vec![])
            }
            _ => Err("bad move".into()),
        }
    }
    fn tick(&mut self, dt: f64, input: &Value) -> Option<Value> {
        for a in input["a"].as_array().into_iter().flatten().take(8) {
            if let (Some(s), Some(x), Some(y)) = (a[0].as_u64(), a[1].as_f64(), a[2].as_f64()) {
                if (s as usize) < self.humans {
                    self.set_input(s as usize, x, y, a[3].as_u64().unwrap_or(0));
                }
            }
        }
        // the spare places, and friends who lost the connection, are played by bots
        let gone: Vec<u64> = input["gone"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|x| x.as_u64())
            .collect();
        let bots: Vec<usize> = (0..self.f.len())
            .filter(|&i| i >= self.humans || gone.contains(&(i as u64)))
            .collect();
        let ev = self.run(dt, &bots);
        let mut v = self.view(0);
        v["ev"] = json!(ev);
        Some(v)
    }
    fn view(&self, _seat: i32) -> Value {
        let f: Vec<Value> = self
            .f
            .iter()
            .map(|w| {
                let flags = u8::from(w.dash > 0.0)
                    | u8::from(w.shield > 0.0) << 1
                    | u8::from(w.big > 0.0) << 2
                    | u8::from(w.speed > 0.0) << 3
                    | u8::from(!w.up()) << 4
                    | u8::from(w.quick > 0.0) << 5;
                let full = if w.quick > 0.0 { 0.8 } else { DASH_COOL };
                let ready = 100.0 - (w.cool / full * 100.0).clamp(0.0, 100.0);
                json!([
                    w.x.round(),
                    w.y.round(),
                    w.lives,
                    flags,
                    ready.round(),
                    w.kos,
                    (w.face.0 * 100.0).round(),
                    (w.face.1 * 100.0).round()
                ])
            })
            .collect();
        json!({"game": "sumo", "race": true, "seats": self.f.len(), "humans": self.humans,
               "square": self.square, "r": self.radius.round(), "f": f,
               "p": self.pickup.map(|(x, y, k)| json!([x.round(), y.round(), k])),
               "time": (self.limit - self.played).max(0.0).ceil(),
               "wait": (self.wait.max(0.0) * 1000.0).round(),
               "turn": self.current(), "winner": self.winner, "over": self.over,
               "draw": self.over && self.winner.is_none(),
               "botwin": self.winner.is_some_and(|w| w >= self.humans)})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        if self.over {
            return None;
        }
        let was = std::mem::replace(&mut self.level, level.clamp(1, 3));
        let (x, y, _) = self.think(0);
        self.level = was;
        Some(json!({"t": "move", "x": x, "y": y}))
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        vec![
            "Push the others off the ring".into(),
            "Drag to move; DASH for a hard shove".into(),
            format!(
                "Last one standing wins, or most lives after {} minute(s)",
                (self.limit / 60.0) as u32
            ),
        ]
    }
    fn stats(&self, seat: usize) -> Value {
        let kos = self.f.get(seat).map_or(0, |w| w.kos);
        json!({"won": u8::from(self.winner == Some(seat)), "points": kos})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn game(seats: usize, humans: usize, level: u8, seed: u32) -> Sumo {
        Sumo::new(
            &json!({"seats": seats, "humans": humans, "bot": level, "seed": seed,
                          "opts": {"humans": humans, "bot": level}}),
        )
        .unwrap()
    }

    fn play(s: &mut Sumo, input: &Value) -> u32 {
        let mut n = 0;
        while !s.over && n < 60 * 200 {
            s.tick(1.0 / 60.0, input);
            n += 1;
        }
        n
    }

    #[test]
    fn bot_matches_end_and_everyone_stays_sane() {
        for seats in [2, 4, 8] {
            let mut s = game(seats, 0, 3, 5);
            play(&mut s, &Value::Null);
            assert!(s.over, "{seats}");
            for w in &s.f {
                assert!(w.x.is_finite() && w.y.is_finite() && w.vx.is_finite());
            }
            assert!(
                s.f.iter().any(|w| w.kos > 0),
                "{seats}: nobody pushed anybody"
            );
        }
        assert!(Sumo::new(&json!({"seats": 9})).is_err());
    }

    #[test]
    fn standing_still_loses_to_the_bot() {
        let mut wins = 0;
        for seed in 1..6 {
            let mut s = game(2, 1, 2, seed);
            play(&mut s, &Value::Null);
            wins += u32::from(s.winner == Some(1));
        }
        assert!(wins >= 4, "{wins}");
    }

    #[test]
    fn stronger_bots_usually_beat_weaker_ones() {
        let mut strong = 0;
        for seed in 1..21 {
            let mut s = game(2, 0, 1, seed);
            // seat 1 plays level 1 inside the engine, seat 0 is steered by the level 3 brain
            s.humans = 1;
            s.level = 1;
            let mut dashes = 0;
            let mut n = 0;
            while !s.over && n < 60 * 200 {
                s.level = 3;
                let (x, y, dash) = s.think(0);
                s.level = 1;
                dashes += u64::from(dash && s.f[0].cool <= 0.0);
                s.tick(1.0 / 60.0, &json!({"a": [[0, x, y, dashes]]}));
                n += 1;
            }
            strong += u32::from(s.winner == Some(0));
        }
        assert!(strong >= 13, "level 3 won only {strong} of 20");
    }

    #[test]
    fn dash_counts_once_and_bad_input_is_ignored() {
        let mut s = game(2, 1, 1, 3);
        s.wait = 0.0;
        let go = json!({"a": [[0, 0.0, -1.0, 1], [1, 1.0, 1.0, 9], [0, "x", 0]]});
        s.tick(1.0 / 60.0, &go);
        assert!(s.f[0].cool > 1.9);
        s.f[0].cool = 0.0;
        s.tick(1.0 / 60.0, &go);
        assert_eq!(s.f[0].cool, 0.0, "the same press must not dash again");
        assert!(s.act(5, &json!({"t": "move", "x": 1, "y": 0})).is_err());
    }

    #[test]
    fn a_push_off_the_edge_costs_a_life_and_credits_the_pusher() {
        let mut s = game(2, 2, 1, 1);
        s.wait = 0.0;
        (s.f[1].x, s.f[1].y) = (C + 430.0, C);
        (s.f[0].x, s.f[0].y) = (C + 320.0, C);
        s.tick(1.0 / 60.0, &json!({"a": [[0, 1.0, 0.0, 1]]}));
        for _ in 0..60 {
            s.tick(1.0 / 60.0, &json!({"a": [[0, -1.0, 0.0, 1]]}));
        }
        assert_eq!((s.f[1].lives, s.f[0].kos), (2, 1));
    }
}
