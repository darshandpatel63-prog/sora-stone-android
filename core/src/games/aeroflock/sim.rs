//! Deterministic AeroFlock flight simulation. World is 100×100 units, y-up, bird fixed at x = BIRD_X.
//! Time advances in fixed 1/60 s ticks; the same seed + inputs always give the same run (needed for Wi-Fi rooms).
use super::*;
use crate::rng::Rng;
use serde_json::{json, Value};

pub const BIRD_X: f64 = 24.0;
pub const R: f64 = 2.6;
pub const PIPE_W: f64 = 8.0;
pub const TICK: f64 = 1.0 / 60.0;
const GRAVITY: f64 = 170.0;
const FLAP_V: f64 = 56.0;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Phase {
    Normal,
    RushIn,
    Rush,
    RushOut,
}
impl Phase {
    pub fn as_str(self) -> &'static str {
        match self {
            Phase::Normal => "normal",
            Phase::RushIn => "rush_in",
            Phase::Rush => "rush",
            Phase::RushOut => "rush_out",
        }
    }
}

#[derive(Clone, Copy, Default)]
pub struct Input {
    pub flap: bool,
    pub active: bool,
    /// Finger target height (0..100) used only during Coin Rush.
    pub target: f64,
}

#[derive(Clone)]
struct Obs {
    x: f64,
    base_y: f64,
    base_h: f64,
    kind: u8,
    ph: f64,
    passed: bool,
    min_clear: f64,
}
impl Obs {
    fn gap(&self) -> (f64, f64) {
        match self.kind {
            1 => (
                (self.base_y + 10.0 * self.ph.sin())
                    .clamp(self.base_h / 2.0 + 6.0, 94.0 - self.base_h / 2.0),
                self.base_h,
            ),
            2 => (self.base_y, self.base_h + 4.5 * (self.ph * 1.6).sin()),
            _ => (self.base_y, self.base_h),
        }
    }
}

#[derive(Clone)]
struct Coin {
    x: f64,
    y: f64,
}

pub struct Run {
    rng: Rng,
    /// Separate stream for Coin Rush waves so the obstacle layout depends on the seed only.
    rush_rng: Rng,
    pub seed: u32,
    skills: Vec<&'static str>,
    chirp_coin_mul: f64,
    chirp_magnet: f64,
    chirp_near: i64,
    chirp_cd: f64,
    chirp_coin_score: i64,

    pub y: f64,
    pub vy: f64,
    pub dist: f64,
    pub elapsed: f64,
    pts: i64,
    pub coin_value: f64,
    pub coins_picked: i64,
    pub near_misses: i64,
    pub over: bool,
    pub reason: &'static str,
    pub revived: bool,

    obs: Vec<Obs>,
    coins: Vec<Coin>,
    since_spawn: f64,
    spacing: f64,
    last_gap_y: f64,
    n_spawned: u32,

    pub phase: Phase,
    phase_t: f64,
    rush_len: f64,
    pub next_rush: i64,
    pub rushes: u32,
    rush_coin_t: f64,
    target: f64,

    invuln: f64,
    dash_t: f64,
    glide_t: f64,
    slow_t: f64,
    act_cd: f64,
    act_cd_max: f64,
    near_cd: f64,
    shield_ready: bool,
    shield_cd: f64,
    phoenix_ready: bool,

    acc: f64,
    flap_pending: bool,
    active_pending: bool,
    events: Vec<&'static str>,
}

impl Run {
    pub fn new(save: &AeroSave, seed: u32) -> Run {
        let skills = save.loadout_skills();
        let ch = chirp(&save.chirp);
        let cdm = ch.map_or(1.0, |c| c.cd_mul);
        let act = skills
            .iter()
            .filter_map(|s| skill(s))
            .find(|s| s.kind == Kind::Active)
            .map_or(0.0, |s| s.cd * cdm);
        Run {
            rng: Rng::new(seed ^ 0xa3e0_f10c),
            rush_rng: Rng::new(seed ^ 0x51ed_270b),
            seed,
            chirp_coin_mul: ch.map_or(0.0, |c| c.coin_mul),
            chirp_magnet: ch.map_or(0.0, |c| c.magnet),
            chirp_near: ch.map_or(0, |c| c.near_score),
            chirp_cd: cdm,
            chirp_coin_score: ch.map_or(0, |c| c.coin_score),
            shield_ready: skills.contains(&"shield"),
            phoenix_ready: skills.contains(&"phoenix_flame"),
            skills,
            y: 50.0,
            vy: 0.0,
            dist: 0.0,
            elapsed: 0.0,
            pts: 0,
            coin_value: 0.0,
            coins_picked: 0,
            near_misses: 0,
            over: false,
            reason: "",
            revived: false,
            obs: vec![],
            coins: vec![],
            since_spawn: 0.0,
            spacing: 60.0,
            last_gap_y: 50.0,
            n_spawned: 0,
            phase: Phase::Normal,
            phase_t: 0.0,
            rush_len: 9.0,
            next_rush: 400,
            rushes: 0,
            rush_coin_t: 0.0,
            target: 50.0,
            invuln: 0.0,
            dash_t: 0.0,
            glide_t: 0.0,
            slow_t: 0.0,
            act_cd: 0.0,
            act_cd_max: act,
            near_cd: 0.0,
            shield_cd: 0.0,
            acc: 0.0,
            flap_pending: false,
            active_pending: false,
            events: vec![],
        }
    }

    fn has(&self, s: &str) -> bool {
        self.skills.contains(&s)
    }
    pub fn score(&self) -> i64 {
        self.pts + (self.dist / 5.0) as i64
    }
    pub fn coins(&self) -> i64 {
        self.coin_value as i64
    }
    pub fn world_index(&self) -> usize {
        ((self.dist / WORLD_LEN) as usize) % WORLDS.len()
    }
    fn world(&self) -> &'static WorldDef {
        &WORLDS[self.world_index()]
    }

    /// Advance by `dt` real seconds (any size; internally fixed ticks).
    pub fn step(&mut self, dt: f64, inp: &Input) {
        self.events.clear();
        if self.over {
            return;
        }
        self.flap_pending |= inp.flap;
        self.active_pending |= inp.active;
        self.target = inp.target.clamp(R, 100.0 - R);
        self.acc += dt.clamp(0.0, 0.1);
        let mut n = 0;
        while self.acc >= TICK && n < 6 && !self.over {
            self.acc -= TICK;
            n += 1;
            self.tick();
        }
    }

    fn tick(&mut self) {
        let real = TICK;
        // cooldowns run on real time
        self.act_cd = (self.act_cd - real).max(0.0);
        self.near_cd = (self.near_cd - real).max(0.0);
        self.invuln = (self.invuln - real).max(0.0);
        self.dash_t = (self.dash_t - real).max(0.0);
        self.glide_t = (self.glide_t - real).max(0.0);
        self.slow_t = (self.slow_t - real).max(0.0);
        if !self.shield_ready && self.has("shield") {
            self.shield_cd -= real;
            if self.shield_cd <= 0.0 {
                self.shield_ready = true;
                self.events.push("shield_back");
            }
        }
        let ts = if self.slow_t > 0.0 { 0.6 } else { 1.0 };
        let dt = real * ts;
        self.elapsed += dt;

        // active skill
        if self.active_pending {
            self.active_pending = false;
            if self.act_cd <= 0.0 && self.phase == Phase::Normal {
                if self.has("dash") {
                    self.dash_t = 0.6;
                    self.act_cd = self.act_cd_max;
                    self.events.push("dash");
                } else if self.has("glide") {
                    self.glide_t = 2.5;
                    self.act_cd = self.act_cd_max;
                    self.events.push("glide");
                }
            }
        }

        let w = self.world();
        let dash = if self.dash_t > 0.0 { 1.8 } else { 1.0 };
        let speed = (30.0 + (self.dist * 0.004).min(14.0)) * w.speed * dash;
        let ds = speed * dt;
        self.dist += ds;

        match self.phase {
            Phase::Normal => {
                let mut g = GRAVITY * w.gravity;
                if self.has("featherfall") {
                    g *= 0.85;
                }
                if self.glide_t > 0.0 {
                    g *= 0.2;
                }
                if self.flap_pending {
                    self.vy = FLAP_V * w.flap;
                    self.events.push("flap");
                }
                self.flap_pending = false;
                self.vy -= g * dt;
                self.vy = self.vy.max(-90.0);
                self.y += self.vy * dt;
                if self.y > 100.0 - R {
                    self.y = 100.0 - R;
                    self.vy = self.vy.min(0.0);
                }
            }
            _ => {
                self.flap_pending = false;
                // Coin Rush: gravity off, bird holds height and follows the finger.
                self.vy = 0.0;
                if self.phase == Phase::RushOut && self.phase_t < 0.5 {
                    // last half second: hand control back smoothly
                    self.vy = 0.0;
                }
                self.y += (self.target - self.y) * (9.0 * dt).min(1.0);
                self.y = self.y.clamp(R, 100.0 - R);
            }
        }

        // move world
        for o in self.obs.iter_mut() {
            o.x -= ds;
            o.ph += 1.6 * dt;
        }
        for c in self.coins.iter_mut() {
            c.x -= ds;
        }
        self.obs.retain(|o| o.x > -PIPE_W - 6.0);
        self.coins.retain(|c| c.x > -8.0);

        self.run_phase(dt);
        if self.phase == Phase::Normal {
            self.spawn(ds);
        }
        self.pickups(dt);
        if self.phase == Phase::Normal {
            self.collide();
        }
    }

    fn run_phase(&mut self, dt: f64) {
        match self.phase {
            Phase::Normal => {
                if self.score() >= self.next_rush && self.invuln <= 0.0 {
                    self.phase = Phase::RushIn;
                    self.phase_t = 1.2;
                    self.obs.clear();
                    self.coins.clear();
                    self.invuln = 99.0; // hazards are off for the whole rush
                    self.rush_len = 9.0 + if self.has("rush_extend") { 2.0 } else { 0.0 };
                    self.events.push("rush_in");
                }
            }
            Phase::RushIn => {
                self.phase_t -= dt;
                if self.phase_t <= 0.0 {
                    self.phase = Phase::Rush;
                    self.phase_t = self.rush_len;
                    self.rush_coin_t = 0.0;
                    self.events.push("rush_start");
                }
            }
            Phase::Rush => {
                self.phase_t -= dt;
                self.rush_coin_t -= dt;
                if self.phase_t > 0.5 && self.rush_coin_t <= 0.0 {
                    self.rush_coin_t = 0.9;
                    self.rush_wave();
                }
                if self.phase_t <= 0.0 {
                    self.phase = Phase::RushOut;
                    self.phase_t = 1.5;
                    self.events.push("rush_out");
                }
            }
            Phase::RushOut => {
                self.phase_t -= dt;
                if self.phase_t <= 0.0 {
                    self.phase = Phase::Normal;
                    self.rushes += 1;
                    self.next_rush = self.score() + 500 + 150 * self.rushes.min(6) as i64;
                    self.since_spawn = 0.0;
                    self.spacing = 74.0; // safe return: first obstacle is far away
                    self.invuln = 1.0;
                    self.vy = 0.0;
                    self.events.push("rush_end");
                }
            }
        }
    }

    fn rush_wave(&mut self) {
        let pat = self.rush_rng.below(3);
        let cy = 25.0 + self.rush_rng.next() * 50.0;
        match pat {
            0 => {
                for k in 0..8 {
                    self.coins.push(Coin {
                        x: 108.0 + k as f64 * 5.0,
                        y: (cy + 20.0 * (k as f64 * 0.8).sin()).clamp(8.0, 92.0),
                    });
                }
            }
            1 => {
                for k in 0..6 {
                    self.coins.push(Coin {
                        x: 108.0,
                        y: (cy - 15.0 + k as f64 * 6.0).clamp(8.0, 92.0),
                    });
                }
            }
            _ => {
                for k in 0..8 {
                    self.coins.push(Coin {
                        x: 108.0 + k as f64 * 5.0,
                        y: if k % 2 == 0 {
                            (cy - 14.0).max(8.0)
                        } else {
                            (cy + 14.0).min(92.0)
                        },
                    });
                }
            }
        }
    }

    fn spawn(&mut self, ds: f64) {
        self.since_spawn += ds;
        if self.since_spawn < self.spacing {
            return;
        }
        self.since_spawn = 0.0;
        self.spacing = 44.0 + self.rng.next() * 10.0;
        self.n_spawned += 1;
        let d = self.dist;
        let w = self.world();
        let soft = if w.gravity < 0.9 { 4.0 } else { 0.0 };
        let h = (32.0 - d * 0.004).max(23.0) + soft;
        let kind = {
            let r = self.rng.next();
            if d > 300.0 && r < 0.2 {
                2
            } else if d > 150.0 && r < 0.45 {
                1
            } else {
                0
            }
        };
        let lo = h / 2.0 + 10.0;
        let hi = 90.0 - h / 2.0;
        let mut y = lo + self.rng.next() * (hi - lo);
        y = y
            .clamp(self.last_gap_y - 28.0, self.last_gap_y + 28.0)
            .clamp(lo, hi);
        self.last_gap_y = y;
        self.obs.push(Obs {
            x: 106.0,
            base_y: y,
            base_h: h,
            kind,
            ph: 0.0,
            passed: false,
            min_clear: 99.0,
        });
        if self.rng.next() < 0.75 {
            for k in 0..3 {
                self.coins.push(Coin {
                    x: 106.0 + PIPE_W / 2.0 - 5.0 + k as f64 * 5.0,
                    y,
                });
            }
        }
        if self.n_spawned.is_multiple_of(4) {
            for k in 0..5 {
                let a = k as f64 / 4.0 * std::f64::consts::PI;
                self.coins.push(Coin {
                    x: 106.0 - 24.0 + k as f64 * 4.5,
                    y: (y + 9.0 * a.sin()).clamp(8.0, 92.0),
                });
            }
        }
    }

    fn pickups(&mut self, dt: f64) {
        let mag = (if self.has("magnet") { 14.0 } else { 0.0 }) + self.chirp_magnet;
        let by = self.y;
        let mut got = 0i64;
        for c in self.coins.iter_mut() {
            let dx = BIRD_X - c.x;
            let dy = by - c.y;
            let d = (dx * dx + dy * dy).sqrt();
            if mag > 0.0 && d < mag && d > 0.001 {
                let step = (80.0 * dt).min(d);
                c.x += dx / d * step;
                c.y += dy / d * step;
            }
        }
        let mut keep = Vec::with_capacity(self.coins.len());
        for c in self.coins.drain(..) {
            let dx = BIRD_X - c.x;
            let dy = by - c.y;
            if dx * dx + dy * dy < (R + 2.2) * (R + 2.2) {
                got += 1;
            } else {
                keep.push(c);
            }
        }
        self.coins = keep;
        if got > 0 {
            let mut mul = 1.0 + self.chirp_coin_mul;
            if self.has("lucky_coins") {
                mul += 0.15;
            }
            self.coin_value += got as f64 * mul;
            self.coins_picked += got;
            self.pts += got * (2 + self.chirp_coin_score);
            self.events.push("coin");
        }
    }

    fn collide(&mut self) {
        let by = self.y;
        let mut hit = false;
        let mut near_events = 0;
        let mut pass_pts = 0;
        for o in self.obs.iter_mut() {
            let (gy, gh) = o.gap();
            let (top0, bot1) = (gy + gh / 2.0, gy - gh / 2.0);
            let overlap_x = BIRD_X + R > o.x && BIRD_X - R < o.x + PIPE_W;
            if overlap_x {
                let r = R * 0.9;
                let cx = BIRD_X.clamp(o.x, o.x + PIPE_W);
                let dx = BIRD_X - cx;
                // clearance to the nearer rect (positive = safe)
                let c_top = rect_dist(dx, by, top0, 100.0);
                let c_bot = rect_dist(dx, by, 0.0, bot1);
                let clear = c_top.min(c_bot) - r;
                o.min_clear = o.min_clear.min(clear);
                if clear < 0.0 {
                    hit = true;
                }
            }
            if !o.passed && o.x + PIPE_W < BIRD_X - R {
                o.passed = true;
                pass_pts += 10;
                if o.min_clear < 1.6 && o.min_clear >= 0.0 {
                    near_events += 1;
                }
            }
        }
        self.pts += pass_pts;
        for _ in 0..near_events {
            self.near_misses += 1;
            self.pts += 5 + self.chirp_near;
            self.events.push("near");
            if self.has("near_miss_slow") && self.near_cd <= 0.0 {
                self.slow_t = 0.7;
                self.near_cd = 6.0 * self.chirp_cd;
            }
        }
        if self.y <= R {
            hit = true;
        }
        if hit && self.invuln <= 0.0 && self.dash_t <= 0.0 {
            self.on_hit();
        } else if hit && self.y <= R {
            self.y = R;
            self.vy = 40.0;
        }
    }

    fn on_hit(&mut self) {
        if self.shield_ready {
            self.shield_ready = false;
            self.shield_cd = 20.0 * self.chirp_cd;
            self.invuln = 0.9;
            self.events.push("shield_break");
            if self.y <= R + 0.5 {
                self.y = R + 6.0;
                self.vy = 40.0;
            }
            return;
        }
        if self.phoenix_ready {
            self.phoenix_ready = false;
            self.safe_reset(1.6);
            self.events.push("phoenix");
            return;
        }
        self.over = true;
        self.reason = "crash";
        self.events.push("die");
    }

    fn safe_reset(&mut self, inv: f64) {
        self.obs.retain(|o| o.x > BIRD_X + 60.0);
        self.coins.retain(|c| c.x > BIRD_X + 4.0);
        self.y = 50.0;
        self.vy = 0.0;
        self.invuln = inv;
        self.since_spawn = 0.0;
        self.spacing = self.spacing.max(40.0);
    }

    /// Start-of-match protection (rooms): the bird cannot crash for `s` seconds.
    pub fn set_grace(&mut self, s: f64) {
        self.invuln = s.clamp(0.0, 3.0);
    }

    /// One revival (rewarded ad, or room consent + ad). Returns false if not allowed.
    pub fn revive(&mut self) -> bool {
        if !self.over || self.revived {
            return false;
        }
        self.over = false;
        self.revived = true;
        self.reason = "";
        self.phase = Phase::Normal;
        self.safe_reset(2.0);
        self.events.push("revive");
        true
    }

    pub fn reward_coins(&self) -> i64 {
        (self.coins() / 3 + self.score() / 250).min(RUN_COIN_CAP)
    }

    pub fn view(&self) -> Value {
        let w = self.world_index();
        let sk_cd = if self.act_cd_max > 0.0 {
            self.act_cd / self.act_cd_max
        } else {
            0.0
        };
        json!({
            "y": r2(self.y), "vy": r2(self.vy), "score": self.score(), "coins": self.coins(),
            "dist": self.dist as i64, "over": self.over, "reason": self.reason,
            "phase": self.phase.as_str(), "left": r2(self.phase_t.max(0.0)), "rushLen": self.rush_len,
            "world": w, "nextRush": self.next_rush, "rushes": self.rushes,
            "inv": self.invuln > 0.0 && self.invuln < 50.0, "dash": self.dash_t > 0.0, "glide": self.glide_t > 0.0, "slow": self.slow_t > 0.0,
            "actCd": r2(sk_cd), "shield": self.shield_ready, "phoenix": self.phoenix_ready,
            "revived": self.revived, "near": self.near_misses,
            "obs": self.obs.iter().map(|o| { let (g, h) = o.gap(); json!([r2(o.x), r2(g), r2(h), o.kind]) }).collect::<Vec<_>>(),
            "pick": self.coins.iter().map(|c| json!([r2(c.x), r2(c.y)])).collect::<Vec<_>>(),
            "ev": self.events,
        })
    }

    pub fn skills(&self) -> &[&'static str] {
        &self.skills
    }
}

fn r2(v: f64) -> f64 {
    (v * 100.0).round() / 100.0
}

/// Distance from the point (dx from rect edge column, y) to a rect spanning y in [lo, hi], with horizontal offset dx.
fn rect_dist(dx: f64, y: f64, lo: f64, hi: f64) -> f64 {
    let dy = if y < lo {
        lo - y
    } else if y > hi {
        y - hi
    } else {
        0.0
    };
    (dx * dx + dy * dy).sqrt()
}
