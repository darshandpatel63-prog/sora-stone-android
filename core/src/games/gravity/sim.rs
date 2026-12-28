//! Gravity Flip simulation. Corridor: floor y = 0, ceiling y = `H` = 10, y-up, 1 unit = 1 m.
//!
//! # API
//! * `Run::new(&GravitySave, &cfg) -> Result<Run, String>`; cfg =
//!   `{"mode":"endless|daily|coin_rush|time|practice","seed":u32,"ranked":bool,"character":"id","extra":"ability_id"}`
//!   (`character`/`extra` default to the save's equipped loadout; `ranked` = Nova stats for everyone, no abilities).
//! * `Run::step(dt, &Input{tap, target_y, skill})` (dt clamped to 0..0.05, internal fixed 60 Hz ticks; `tap` and
//!   `skill` are one-shot presses consumed by the next tick), `Run::tick(&Input)` (exactly one tick),
//!   `Input::from_json(&Value)` (strict, for network/UI), `revive()`, `reward_coins()`, `view()`,
//!   `plan(horizon_ticks, budget)` (lookahead planner used by Echo's ghost path and by the tests' perfect bot).
//! * Constants: `RUSH_MILESTONES`, speeds, timings below.
//!
//! # VIEW fields
//! `state ("run"|"over"), mode, ranked, seed, character, abilities[], hero{x,y,vy,g(+1 floor/−1 ceiling),w,h,
//! grounded}` (x = world x of the hero centre, y = centre), `obstacles[{k,x,y,w,h,top,ph,...}]` only those within
//! [hero.x−6, hero.x+30] (x,y,w,h = bounding box, y = bottom; k = spike|gap|blade|barrier|laser|crusher; `ph` =
//! idle|warn|on|off|fade; blade has r and ang, barrier has cy (current centre), crusher has ext{floor,ceil}),
//! `coins[[x,y]]` (same window), `phase` (normal|rush_in|rush|rush_out), `left` (seconds left in rush_*),
//! `dist, score, coins_got, world (id), world_idx, speed, shield (ready), shield_cd, inv, skill_cd, slow,
//! warn[] (hazard_sense: {k,x,top,t} within 1.2 s), ghost[] (ghost_path: suggested flip x positions), reason,
//! revived, rushes, next_rush (score), time_left (time mode, else null), over, ev[]`.
//!
//! # Rules
//! * Hero runs right at v = 6 → 12 u/s (linear over the first 3000 m). `tap` flips gravity instantly if the hero
//!   is on a surface; a tap while airborne is remembered for 0.1 s and applied at the next landing. A flip takes
//!   ≈0.55 s (g = 60).
//! * Hitbox 0.8 (small_body 0.68), shrunk by 0.06 per side for fairness. Death on overlap with a hazard.
//! * Hazards are lane blockers (floor/ceiling) or no-flip zones (mid-air blade/barrier), assembled from hand-made
//!   chunks (`CHUNKS`) picked by a seeded RNG with a difficulty ramp; gaps between hazards ≥ 10 units.
//!   Lasers and crushers are timer-driven (clock starts when the hero reaches their trigger distance, so the
//!   telegraph is always exactly 0.8 s for lasers and the crusher phase is known).
//! * Score = dist + 5·coins + combo (each coin picked within 0.6 s of the previous one adds min(chain−1, 5)).
//! * Coin Rush at score milestones: rush_in 1 s (no new hazards) → rush 7 s (hazards removed, hero follows
//!   `target_y` at ≤ 18 u/s, coin waves) → rush_out 1.5 s (gravity returns, hero settles on the nearest surface)
//!   → normal; the first hazard after a rush is ≥ 36 units ahead (never < 14).
//! * `revive()` once per run (after a hit): clears hazards in the next 12 units, 1.5 s invulnerability.
//! * Ranked: Nova stats, abilities off, no revive restrictions change; practice/ranked pay 0 coins.
use super::*;
use crate::rng::Rng;
use serde_json::{json, Value};

pub const TICK: f64 = 1.0 / 60.0;
pub const H: f64 = 10.0;
pub const GRAV: f64 = 60.0;
pub const V_MIN: f64 = 6.0;
/// Speed climbs quickly at first (noticeable inside one run), then more slowly up to `V_MAX`.
pub const V_MID: f64 = 10.0;
pub const V_MAX: f64 = 16.0;
pub const V_MID_DIST: f64 = 600.0;
pub const V_RAMP_DIST: f64 = 3000.0;
pub const BUFFER: f64 = 0.1;
pub const HERO_SIZE: f64 = 0.8;
pub const SMALL_SIZE: f64 = 0.68;
pub const RUSH_IN: f64 = 1.0;
pub const RUSH_LEN: f64 = 7.0;
pub const RUSH_OUT: f64 = 1.5;
pub const RUSH_SPEED: f64 = 18.0;
pub const RESUME_GAP: f64 = 36.0;
pub const RESUME_MIN_CLEAR: f64 = 14.0;
pub const RUSH_MILESTONES: &[i64] = &[1000, 2500, 4500, 7000, 10000, 14000, 19000, 25000];
pub const TIME_LIMIT: f64 = 90.0;
const SLOW: f64 = 0.7;
const SPAWN_AHEAD: f64 = 48.0;
const COIN_R: f64 = 0.35;
const FADE: f64 = 0.4;
const CR_NORMAL_DIST: f64 = 180.0;
const REVIVE_CLEAR: f64 = 12.0;
const PLAN_STEP: i32 = 3;

pub fn speed_at(dist: f64) -> f64 {
    let early = (dist / V_MID_DIST).clamp(0.0, 1.0);
    let late = ((dist - V_MID_DIST) / (V_RAMP_DIST - V_MID_DIST)).clamp(0.0, 1.0);
    V_MIN + (V_MID - V_MIN) * early + (V_MAX - V_MID) * late
}

/// Rush trigger score for the i-th rush (table, then +6000 each).
pub fn rush_milestone(i: usize) -> i64 {
    match RUSH_MILESTONES.get(i) {
        Some(v) => *v,
        None => {
            let last = RUSH_MILESTONES.last().copied().unwrap_or(1000);
            last + 6000 * (i + 1 - RUSH_MILESTONES.len()) as i64
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    Endless,
    Daily,
    CoinRush,
    Time,
    Practice,
}
impl Mode {
    pub fn parse(s: &str) -> Option<Mode> {
        Some(match s {
            "endless" => Mode::Endless,
            "daily" => Mode::Daily,
            "coin_rush" => Mode::CoinRush,
            "time" => Mode::Time,
            "practice" => Mode::Practice,
            _ => return None,
        })
    }
    pub fn as_str(self) -> &'static str {
        match self {
            Mode::Endless => "endless",
            Mode::Daily => "daily",
            Mode::CoinRush => "coin_rush",
            Mode::Time => "time",
            Mode::Practice => "practice",
        }
    }
}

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

#[derive(Clone, Copy, Debug, Default)]
pub struct Input {
    pub tap: bool,
    /// Finger height 0..H, used only during Coin Rush.
    pub target_y: f64,
    pub skill: bool,
}
impl Input {
    pub fn from_json(v: &Value) -> Result<Input, String> {
        let o = v.as_object().ok_or("input must be an object")?;
        let mut i = Input {
            target_y: H / 2.0,
            ..Input::default()
        };
        for (k, val) in o {
            match k.as_str() {
                "tap" => i.tap = val.as_bool().ok_or("tap must be a bool")?,
                "skill" => i.skill = val.as_bool().ok_or("skill must be a bool")?,
                "target_y" => {
                    let f = val.as_f64().ok_or("target_y must be a number")?;
                    if !f.is_finite() {
                        return Err("target_y must be finite".into());
                    }
                    i.target_y = f.clamp(0.0, H);
                }
                _ => return Err("Unknown input field".into()),
            }
        }
        Ok(i)
    }
}

// ---------------------------------------------------------------- chunks

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Pk {
    Spike,
    Gap,
    /// blade resting on the floor/ceiling lane
    Blade,
    /// blade in the middle of the corridor (no-flip zone)
    BladeMid,
    Barrier,
    Laser,
    Crusher,
}

#[derive(Clone, Copy, Debug)]
pub struct Piece {
    pub k: Pk,
    pub dx: f64,
    pub w: f64,
    pub top: bool,
}
const fn pc(k: Pk, dx: f64, w: f64) -> Piece {
    Piece {
        k,
        dx,
        w,
        top: false,
    }
}
const fn pt(k: Pk, dx: f64, w: f64) -> Piece {
    Piece {
        k,
        dx,
        w,
        top: true,
    }
}

pub struct Chunk {
    pub id: &'static str,
    /// earliest distance (m) at which the chunk may appear
    pub min_dist: f64,
    pub len: f64,
    pub rest: bool,
    pub pieces: &'static [Piece],
}

/// Hand-designed chunks (floor versions; each may be mirrored at random). Invariants checked by tests:
/// first piece ≥ 9 units after the start, ≥ 8 units of tail after the last piece.
pub const CHUNKS: &[Chunk] = &[
    Chunk {
        id: "rest",
        min_dist: 0.0,
        len: 16.0,
        rest: true,
        pieces: &[],
    },
    Chunk {
        id: "spike",
        min_dist: 0.0,
        len: 20.0,
        rest: false,
        pieces: &[pc(Pk::Spike, 10.0, 1.2)],
    },
    Chunk {
        id: "spikes3",
        min_dist: 0.0,
        len: 22.0,
        rest: false,
        pieces: &[pc(Pk::Spike, 10.0, 3.0)],
    },
    Chunk {
        id: "gap",
        min_dist: 40.0,
        len: 22.0,
        rest: false,
        pieces: &[pc(Pk::Gap, 10.0, 3.5)],
    },
    Chunk {
        id: "blade_lane",
        min_dist: 100.0,
        len: 21.0,
        rest: false,
        pieces: &[pc(Pk::Blade, 10.0, 1.8)],
    },
    Chunk {
        id: "pair",
        min_dist: 150.0,
        len: 31.0,
        rest: false,
        pieces: &[pc(Pk::Spike, 9.0, 1.2), pt(Pk::Spike, 21.0, 1.2)],
    },
    Chunk {
        id: "laser",
        min_dist: 200.0,
        len: 22.0,
        rest: false,
        pieces: &[pc(Pk::Laser, 10.0, 4.0)],
    },
    Chunk {
        id: "blade_mid",
        min_dist: 300.0,
        len: 24.0,
        rest: false,
        pieces: &[pc(Pk::BladeMid, 12.0, 1.8)],
    },
    Chunk {
        id: "barrier",
        min_dist: 400.0,
        len: 24.0,
        rest: false,
        pieces: &[pc(Pk::Barrier, 12.0, 0.7)],
    },
    Chunk {
        id: "crusher",
        min_dist: 500.0,
        len: 24.0,
        rest: false,
        pieces: &[pc(Pk::Crusher, 12.0, 1.6)],
    },
    Chunk {
        id: "gap_spike",
        min_dist: 600.0,
        len: 32.0,
        rest: false,
        pieces: &[pc(Pk::Gap, 9.0, 3.0), pt(Pk::Spike, 22.0, 1.2)],
    },
    Chunk {
        id: "zigzag",
        min_dist: 700.0,
        len: 43.0,
        rest: false,
        pieces: &[
            pc(Pk::Spike, 9.0, 1.2),
            pt(Pk::Spike, 21.0, 1.2),
            pc(Pk::Spike, 33.0, 1.2),
        ],
    },
    Chunk {
        id: "blade_pair",
        min_dist: 800.0,
        len: 32.0,
        rest: false,
        pieces: &[pc(Pk::Blade, 10.0, 1.8), pt(Pk::Blade, 22.0, 1.8)],
    },
    Chunk {
        id: "barrier_spike",
        min_dist: 900.0,
        len: 34.0,
        rest: false,
        pieces: &[pc(Pk::Barrier, 10.0, 0.7), pc(Pk::Spike, 24.0, 1.2)],
    },
    Chunk {
        id: "laser_spike",
        min_dist: 1000.0,
        len: 35.0,
        rest: false,
        pieces: &[pc(Pk::Laser, 10.0, 4.0), pt(Pk::Spike, 25.0, 1.2)],
    },
    Chunk {
        id: "crusher_gap",
        min_dist: 1200.0,
        len: 38.0,
        rest: false,
        pieces: &[pc(Pk::Crusher, 12.0, 1.6), pc(Pk::Gap, 26.0, 3.0)],
    },
    Chunk {
        id: "mid_pair",
        min_dist: 1400.0,
        len: 38.0,
        rest: false,
        pieces: &[pc(Pk::BladeMid, 10.0, 1.8), pc(Pk::Spike, 24.0, 1.2)],
    },
];

// ---------------------------------------------------------------- obstacles

#[derive(Clone, Copy)]
enum Shape {
    Rect(f64, f64, f64, f64),
    Circle(f64, f64, f64),
}

#[derive(Clone)]
struct Obs {
    k: Pk,
    x: f64,
    w: f64,
    top: bool,
    /// blade centre y
    y: f64,
    /// barrier period / crusher unused
    p: f64,
    /// barrier phase / crusher parity (0 or 1)
    q: f64,
    trig: f64,
    t0: f64,
    /// -1 = alive, >= 0 = fading out (no collision), -2 = dead (removed)
    fade: f64,
    min_d: f64,
    near: bool,
}

impl Obs {
    fn kname(&self) -> &'static str {
        match self.k {
            Pk::Spike => "spike",
            Pk::Gap => "gap",
            Pk::Blade | Pk::BladeMid => "blade",
            Pk::Barrier => "barrier",
            Pk::Laser => "laser",
            Pk::Crusher => "crusher",
        }
    }

    fn lane_rect(&self, x0: f64, x1: f64, h: f64) -> Shape {
        if self.top {
            Shape::Rect(x0, H - h, x1, H)
        } else {
            Shape::Rect(x0, 0.0, x1, h)
        }
    }

    fn barrier_c(&self, t: f64) -> f64 {
        5.0 + 1.8 * (std::f64::consts::TAU * t / self.p + self.q).sin()
    }

    /// Crusher: (floor_ext, ceil_ext) at world time t.
    fn crusher_ext(&self, t: f64) -> (f64, f64) {
        if self.t0 < 0.0 {
            return (0.0, 0.0);
        }
        let el = (t - self.t0).max(0.0);
        let n = el.floor();
        let fr = el - n;
        let ramp = (fr / 0.15).min((1.0 - fr) / 0.15).clamp(0.0, 1.0);
        let ext = 3.0 * ramp;
        let floor_active = ((n as i64) % 2 == 0) == (self.q < 0.5);
        if floor_active {
            (ext, 0.0)
        } else {
            (0.0, ext)
        }
    }

    fn phase_name(&self, t: f64) -> &'static str {
        if self.fade >= 0.0 {
            return "fade";
        }
        match self.k {
            Pk::Laser => {
                if self.t0 < 0.0 {
                    "idle"
                } else {
                    let el = t - self.t0;
                    if el < 0.8 {
                        "warn"
                    } else if el < 2.6 {
                        "on"
                    } else {
                        "off"
                    }
                }
            }
            Pk::Crusher => {
                if self.t0 < 0.0 {
                    "idle"
                } else {
                    "on"
                }
            }
            _ => "on",
        }
    }

    fn shapes(&self, t: f64) -> [Option<Shape>; 2] {
        if self.fade >= 0.0 {
            return [None, None];
        }
        match self.k {
            Pk::Spike => [
                Some(self.lane_rect(self.x + 0.12, self.x + self.w - 0.12, 0.95)),
                None,
            ],
            Pk::Gap => {
                let (x0, x1) = (self.x + 0.3, self.x + self.w - 0.3);
                let s = if self.top {
                    Shape::Rect(x0, H - 0.6, x1, H + 5.0)
                } else {
                    Shape::Rect(x0, -5.0, x1, 0.6)
                };
                [Some(s), None]
            }
            Pk::Blade | Pk::BladeMid => [
                Some(Shape::Circle(self.x + self.w * 0.5, self.y, 0.85)),
                None,
            ],
            Pk::Barrier => {
                let c = self.barrier_c(t);
                [
                    Some(Shape::Rect(
                        self.x + 0.05,
                        c - 1.5,
                        self.x + self.w - 0.05,
                        c + 1.5,
                    )),
                    None,
                ]
            }
            Pk::Laser => {
                if self.t0 < 0.0 {
                    return [None, None];
                }
                let el = t - self.t0;
                if (0.8..2.6).contains(&el) {
                    [Some(self.lane_rect(self.x, self.x + self.w, 0.6)), None]
                } else {
                    [None, None]
                }
            }
            Pk::Crusher => {
                let (f, c) = self.crusher_ext(t);
                let fl = if f > 0.0 {
                    Some(Shape::Rect(self.x, 0.0, self.x + self.w, f))
                } else {
                    None
                };
                let ce = if c > 0.0 {
                    Some(Shape::Rect(self.x, H - c, self.x + self.w, H))
                } else {
                    None
                };
                [fl, ce]
            }
        }
    }

    fn bbox(&self, t: f64) -> (f64, f64, f64, f64) {
        // x, y(bottom), w, h
        match self.k {
            Pk::Spike | Pk::Laser => (self.x, if self.top { H - 1.0 } else { 0.0 }, self.w, 1.0),
            Pk::Gap => (self.x, if self.top { H - 0.6 } else { 0.0 }, self.w, 0.6),
            Pk::Blade | Pk::BladeMid => (self.x, self.y - 0.9, self.w, 1.8),
            Pk::Barrier => {
                let c = self.barrier_c(t);
                (self.x, c - 1.5, self.w, 3.0)
            }
            Pk::Crusher => (self.x, 0.0, self.w, H),
        }
    }
}

fn rect_hit(a: (f64, f64, f64, f64), s: &Shape) -> bool {
    match *s {
        Shape::Rect(x0, y0, x1, y1) => a.0 < x1 && a.2 > x0 && a.1 < y1 && a.3 > y0,
        Shape::Circle(cx, cy, r) => rect_circle_dist(a, cx, cy) < r,
    }
}

fn rect_circle_dist(a: (f64, f64, f64, f64), cx: f64, cy: f64) -> f64 {
    let dx = (a.0 - cx).max(0.0).max(cx - a.2);
    let dy = (a.1 - cy).max(0.0).max(cy - a.3);
    (dx * dx + dy * dy).sqrt()
}

fn shape_dist(a: (f64, f64, f64, f64), s: &Shape) -> f64 {
    match *s {
        Shape::Rect(x0, y0, x1, y1) => {
            let dx = (a.0 - x1).max(0.0).max(x0 - a.2);
            let dy = (a.1 - y1).max(0.0).max(y0 - a.3);
            (dx * dx + dy * dy).sqrt()
        }
        Shape::Circle(cx, cy, r) => (rect_circle_dist(a, cx, cy) - r).max(0.0),
    }
}

// ---------------------------------------------------------------- run

#[derive(Clone)]
pub struct Run {
    pub seed: u32,
    pub mode: Mode,
    pub ranked: bool,
    pub character: &'static str,
    abilities: Vec<&'static str>,
    rush_rng: Rng,

    hx: f64,
    hy: f64,
    hvy: f64,
    g: f64,
    grounded: bool,
    size: f64,
    tap_buf: f64,

    world_t: f64,
    pub elapsed: f64,
    pub dist: f64,
    pub coins_got: i64,
    combo_pts: i64,
    chain: i64,
    last_coin_t: f64,
    pub over: bool,
    pub reason: &'static str,
    pub revived: bool,

    obs: Vec<Obs>,
    coins: Vec<[f64; 2]>,
    frontier: f64,
    chunk_idx: u32,

    pub phase: Phase,
    phase_t: f64,
    pub rushes: u32,
    ms_idx: usize,
    cr_next: f64,
    wave_t: f64,
    wave_n: u32,
    target_y: f64,

    inv: f64,
    shield_ready: bool,
    shield_cd: f64,
    skill_cd: f64,
    slow_t: f64,

    acc: f64,
    pend_tap: bool,
    pend_skill: bool,
    events: Vec<&'static str>,
    world_idx: usize,
    ghost: Vec<f64>,
    ghost_t: f64,
    plan_mode: bool,
}

impl Run {
    pub fn new(save: &GravitySave, cfg: &Value) -> Result<Run, String> {
        let obj = cfg.as_object().ok_or("cfg must be an object")?;
        let mode = match obj.get("mode") {
            None | Some(Value::Null) => Mode::Endless,
            Some(v) => {
                Mode::parse(v.as_str().ok_or("mode must be a string")?).ok_or("Unknown mode")?
            }
        };
        let seed = match obj.get("seed") {
            None | Some(Value::Null) => 1u32,
            Some(v) => {
                (v.as_u64().ok_or("seed must be a non-negative integer")? & 0xffff_ffff) as u32
            }
        };
        let ranked = match obj.get("ranked") {
            None | Some(Value::Null) => false,
            Some(v) => v.as_bool().ok_or("ranked must be a bool")?,
        };
        let sget = |k: &str, dflt: &str| -> Result<String, String> {
            match obj.get(k) {
                None | Some(Value::Null) => Ok(dflt.to_string()),
                Some(v) => Ok(v.as_str().ok_or("loadout ids must be strings")?.to_string()),
            }
        };
        let cid = sget("character", &save.character)?;
        let extra = sget("extra", &save.extra)?;
        validate_loadout(save, &cid, &extra)?;
        let cdef = character(&cid).ok_or("Unknown character")?;
        let mut abilities: Vec<&'static str> = Vec::new();
        let mut character_id = cdef.id;
        if ranked {
            character_id = "nova";
        } else {
            for a in [cdef.sig, extra.as_str()] {
                if let Some(d) = ability(a) {
                    if d.id != "balanced" {
                        abilities.push(d.id);
                    }
                }
            }
        }
        let size = if abilities.contains(&"small_body") {
            SMALL_SIZE
        } else {
            HERO_SIZE
        };
        let mut r = Run {
            seed,
            mode,
            ranked,
            character: character_id,
            shield_ready: abilities.contains(&"shield"),
            abilities,
            rush_rng: Rng::new(seed ^ 0x51ed_270b),
            hx: 0.0,
            hy: size / 2.0,
            hvy: 0.0,
            g: 1.0,
            grounded: true,
            size,
            tap_buf: 0.0,
            world_t: 0.0,
            elapsed: 0.0,
            dist: 0.0,
            coins_got: 0,
            combo_pts: 0,
            chain: 0,
            last_coin_t: -10.0,
            over: false,
            reason: "",
            revived: false,
            obs: Vec::new(),
            coins: Vec::new(),
            frontier: 18.0,
            chunk_idx: 0,
            phase: Phase::Normal,
            phase_t: 0.0,
            rushes: 0,
            ms_idx: 0,
            cr_next: CR_NORMAL_DIST,
            wave_t: 0.0,
            wave_n: 0,
            target_y: H / 2.0,
            inv: 0.0,
            shield_cd: 0.0,
            skill_cd: 0.0,
            slow_t: 0.0,
            acc: 0.0,
            pend_tap: false,
            pend_skill: false,
            events: Vec::new(),
            world_idx: 0,
            ghost: Vec::new(),
            ghost_t: 0.0,
            plan_mode: false,
        };
        if mode == Mode::CoinRush {
            r.phase = Phase::RushIn;
            r.phase_t = RUSH_IN;
        }
        r.spawn();
        Ok(r)
    }

    fn has(&self, a: &str) -> bool {
        self.abilities.contains(&a)
    }
    pub fn abilities(&self) -> &[&'static str] {
        &self.abilities
    }
    pub fn rush_enabled(&self) -> bool {
        matches!(self.mode, Mode::Endless | Mode::Daily | Mode::CoinRush)
    }
    pub fn score(&self) -> i64 {
        self.dist as i64 + 5 * self.coins_got + self.combo_pts
    }
    pub fn hero_x(&self) -> f64 {
        self.hx
    }
    pub fn hero_y(&self) -> f64 {
        self.hy
    }
    pub fn grounded(&self) -> bool {
        self.grounded
    }
    pub fn speed(&self) -> f64 {
        speed_at(self.dist)
    }
    pub fn world_index(&self) -> usize {
        (self.dist / WORLD_LEN) as usize % WORLDS.len()
    }
    pub fn reward_coins(&self) -> i64 {
        if self.ranked || self.mode == Mode::Practice {
            return 0;
        }
        // every coin picked up reaches the wallet, plus a small distance bonus
        self.coins_got + self.dist as i64 / 400
    }
    /// Number of live (colliding or fading) hazards – for tests.
    pub fn hazard_count(&self) -> usize {
        self.obs.len()
    }
    /// Hazards that can still hurt (not fading).
    pub fn live_hazard_xs(&self) -> Vec<f64> {
        self.obs
            .iter()
            .filter(|o| o.fade < 0.0)
            .map(|o| o.x)
            .collect()
    }
    pub fn left(&self) -> f64 {
        if self.phase == Phase::Normal {
            0.0
        } else {
            self.phase_t.max(0.0)
        }
    }

    // ------------------------------------------------------------ generation

    fn spawn(&mut self) {
        while self.phase == Phase::Normal && self.frontier < self.hx + SPAWN_AHEAD {
            self.spawn_chunk();
        }
    }

    fn spawn_chunk(&mut self) {
        let idx = self.chunk_idx;
        self.chunk_idx += 1;
        let mut r = Rng::new(self.seed ^ idx.wrapping_mul(0x9e37_79b1) ^ 0x2545_f491);
        r.next();
        r.next();
        let x0 = self.frontier;
        let d = x0.max(0.0);
        let ramp = (d / 3000.0).min(1.0);
        // choose a chunk
        let mut weights: Vec<(usize, f64)> = Vec::new();
        for (i, c) in CHUNKS.iter().enumerate() {
            if c.min_dist > d {
                continue;
            }
            let w = if c.rest {
                (0.8 - d / 4000.0).max(0.1)
            } else {
                1.0 + (c.min_dist / 1000.0) * (d / 1000.0).min(2.0)
            };
            weights.push((i, w));
        }
        let total: f64 = weights.iter().map(|w| w.1).sum();
        let mut pick = r.next() * total;
        let mut ci = 1usize;
        for (i, w) in &weights {
            if pick < *w {
                ci = *i;
                break;
            }
            pick -= *w;
        }
        let mirror = r.next() < 0.5;
        let parity = r.next();
        let barrier_p = 2.4 + r.next() * 0.8;
        let barrier_q = r.next() * std::f64::consts::TAU;
        let coin_pat = r.below(4);
        let Some(chunk) = CHUNKS.get(ci) else {
            return;
        };
        let pad = 6.0 * (1.0 - (d / 2400.0).min(1.0));
        let start = x0 + pad;
        for p in chunk.pieces {
            let top = p.top ^ mirror;
            let x = start + p.dx;
            let v = speed_at(x);
            let mut o = Obs {
                k: p.k,
                x,
                w: p.w,
                top,
                y: 0.0,
                p: barrier_p,
                q: barrier_q,
                trig: f64::MAX,
                t0: -1.0,
                fade: -1.0,
                min_d: f64::MAX,
                near: false,
            };
            match p.k {
                Pk::Blade => o.y = if top { H - 0.9 } else { 0.9 },
                Pk::BladeMid => o.y = H / 2.0,
                Pk::Laser => o.trig = x - 1.35 * v,
                Pk::Crusher => {
                    o.q = if parity < 0.5 { 0.0 } else { 1.0 };
                    o.trig = x - 1.5 * v;
                }
                _ => {}
            }
            self.obs.push(o);
        }
        match coin_pat {
            1 | 2 => {
                let y = if coin_pat == 1 { 0.6 } else { H - 0.6 };
                for i in 0..6 {
                    self.coins.push([start + 1.5 + i as f64, y]);
                }
            }
            3 => {
                for i in 0..7 {
                    let y = 0.8 + 8.4 * (std::f64::consts::PI * i as f64 / 6.0).sin();
                    self.coins.push([start + 1.0 + i as f64 * 1.2, y]);
                }
            }
            _ => {}
        }
        self.frontier = start + chunk.len - 7.0 * ramp;
    }

    fn spawn_wave(&mut self) {
        let x = self.hx + 22.0;
        let n = self.wave_n;
        self.wave_n += 1;
        let kind = self.rush_rng.below(3);
        let base = 1.0 + self.rush_rng.next() * (H - 2.0);
        match kind {
            0 => {
                for i in 0..5 {
                    let y = (1.0 + i as f64 * 2.0 + base * 0.0).clamp(0.6, H - 0.6);
                    self.coins.push([x, y]);
                }
            }
            1 => {
                for i in 0..4 {
                    let y =
                        (5.0 + 3.8 * ((n as f64) * 0.7 + i as f64 * 0.5).sin()).clamp(0.6, H - 0.6);
                    self.coins.push([x + i as f64 * 1.2, y]);
                }
            }
            _ => {
                for i in 0..4 {
                    let y = (base + (i as f64 - 1.5) * 1.4).clamp(0.6, H - 0.6);
                    self.coins.push([x + i as f64 * 0.8, y]);
                }
            }
        }
    }

    // ------------------------------------------------------------ stepping

    /// Frame step. `dt` clamped to 0..0.05; one-shot presses are consumed by the next tick.
    pub fn step(&mut self, dt: f64, inp: &Input) {
        self.events.clear();
        let dt = if dt.is_finite() {
            dt.clamp(0.0, 0.05)
        } else {
            0.0
        };
        self.pend_tap |= inp.tap;
        self.pend_skill |= inp.skill;
        self.acc += dt;
        let mut guard = 0;
        while self.acc >= TICK - 1e-12 && guard < 8 {
            self.acc = (self.acc - TICK).max(0.0);
            let i = Input {
                tap: std::mem::take(&mut self.pend_tap),
                skill: std::mem::take(&mut self.pend_skill),
                target_y: inp.target_y,
            };
            self.tick(&i);
            guard += 1;
        }
    }

    fn flip(&mut self) {
        self.g = -self.g;
        self.grounded = false;
        self.hvy = 0.0;
        self.tap_buf = 0.0;
        if !self.plan_mode {
            self.events.push("flip");
        }
    }

    fn ev(&mut self, e: &'static str) {
        if !self.plan_mode {
            self.events.push(e);
        }
    }

    /// Exactly one fixed 1/60 s tick.
    pub fn tick(&mut self, inp: &Input) {
        if self.over {
            return;
        }
        let k = if self.slow_t > 0.0 { SLOW } else { 1.0 };
        let dt = TICK * k;
        self.elapsed += TICK;
        self.world_t += dt;
        self.inv = (self.inv - TICK).max(0.0);
        self.skill_cd = (self.skill_cd - TICK).max(0.0);
        self.slow_t = (self.slow_t - TICK).max(0.0);
        self.tap_buf = (self.tap_buf - TICK).max(0.0);
        if self.abilities.contains(&"shield") && !self.shield_ready {
            self.shield_cd -= TICK;
            if self.shield_cd <= 0.0 {
                self.shield_ready = true;
                self.shield_cd = 0.0;
            }
        }
        if inp.skill
            && self.has("time_focus")
            && self.skill_cd <= 0.0
            && self.slow_t <= 0.0
            && !self.plan_mode
        {
            self.slow_t = 2.0;
            self.skill_cd = ability("time_focus").map_or(14.0, |a| a.cd);
            self.events.push("skill");
        }
        if inp.target_y.is_finite() {
            self.target_y = inp.target_y.clamp(0.0, H);
        }

        if !self.plan_mode {
            self.phase_logic(dt);
        }

        // hero
        let v = speed_at(self.dist);
        self.hx += v * dt;
        self.dist = self.hx;
        match self.phase {
            Phase::Rush => self.hero_rush(dt),
            Phase::RushOut => self.hero_fall(dt, 40.0),
            _ => {
                if inp.tap {
                    if self.grounded {
                        self.flip();
                    } else {
                        self.tap_buf = BUFFER;
                    }
                }
                self.hero_fall(dt, GRAV);
            }
        }

        // timers & hazards
        let t = self.world_t;
        for o in self.obs.iter_mut() {
            if o.fade >= 0.0 {
                o.fade -= dt;
                if o.fade < 0.0 {
                    o.fade = -2.0; // dead: removed right below
                }
            } else if o.t0 < 0.0 && self.hx >= o.trig {
                o.t0 = t;
            }
        }
        self.obs.retain(|o| o.fade > -1.5);
        let half = self.size * 0.5 - 0.06;
        let hb = (
            self.hx - half,
            self.hy - half,
            self.hx + half,
            self.hy + half,
        );
        let mut hit = false;
        let mut near = false;
        for o in self.obs.iter_mut() {
            if o.fade >= 0.0 {
                continue;
            }
            let sh = o.shapes(t);
            for s in sh.iter().flatten() {
                if rect_hit(hb, s) {
                    hit = true;
                }
                if (o.x - 3.0..o.x + o.w + 3.0).contains(&self.hx) {
                    o.min_d = o.min_d.min(shape_dist(hb, s));
                }
            }
            if !o.near && self.hx - half > o.x + o.w && o.min_d < 0.35 && o.min_d > 0.0 {
                o.near = true;
                near = true;
            }
        }
        if near {
            self.ev("near");
        }
        if hit && self.inv <= 0.0 && self.mode_can_die() {
            if self.shield_ready && self.has("shield") {
                self.shield_ready = false;
                self.shield_cd = ability("shield").map_or(25.0, |a| a.cd);
                self.inv = 1.0;
                self.ev("shield_break");
            } else {
                self.over = true;
                self.reason = "hit";
                self.ev("die");
                return;
            }
        }
        if !self.plan_mode {
            self.coin_logic(dt, half);
            self.ghost_logic();
        }
        self.obs.retain(|o| o.x + o.w > self.hx - 8.0);
        self.coins.retain(|c| c[0] > self.hx - 8.0);
        if !self.plan_mode {
            self.spawn();
            let w = self.world_index();
            if w != self.world_idx {
                self.world_idx = w;
                self.ev("world");
            }
        }
        if self.mode == Mode::Time && self.elapsed >= TIME_LIMIT && !self.plan_mode {
            self.over = true;
            self.reason = "time";
            self.ev("die");
        }
    }

    fn mode_can_die(&self) -> bool {
        self.phase != Phase::Rush && self.phase != Phase::RushOut
    }

    fn hero_fall(&mut self, dt: f64, accel: f64) {
        if self.grounded {
            return;
        }
        self.hvy -= self.g * accel * dt;
        self.hy += self.hvy * dt;
        let lo = self.size * 0.5;
        let hi = H - self.size * 0.5;
        let landed = (self.g > 0.0 && self.hy <= lo) || (self.g < 0.0 && self.hy >= hi);
        if landed {
            self.hy = if self.g > 0.0 { lo } else { hi };
            self.hvy = 0.0;
            self.grounded = true;
            if self.tap_buf > 0.0 && self.phase != Phase::RushOut {
                self.flip();
                // the flip starts moving on the next tick
            }
        }
    }

    fn hero_rush(&mut self, dt: f64) {
        let lo = self.size * 0.5;
        let hi = H - self.size * 0.5;
        let tgt = self.target_y.clamp(lo, hi);
        let dy = (tgt - self.hy).clamp(-RUSH_SPEED * dt, RUSH_SPEED * dt);
        self.hy += dy;
        self.hvy = dy / dt;
        self.grounded = false;
    }

    fn start_rush_out(&mut self) {
        self.g = if self.hy < H * 0.5 { 1.0 } else { -1.0 };
        self.hvy = 0.0;
        self.grounded = false;
        self.tap_buf = 0.0;
    }

    fn phase_logic(&mut self, dt: f64) {
        match self.phase {
            Phase::Normal => {
                if !self.rush_enabled() {
                    return;
                }
                let trigger = match self.mode {
                    Mode::CoinRush => self.hx >= self.cr_next,
                    _ => self.score() >= rush_milestone(self.ms_idx),
                };
                if trigger {
                    self.phase = Phase::RushIn;
                    self.phase_t = RUSH_IN;
                }
            }
            Phase::RushIn => {
                self.phase_t -= dt;
                if self.phase_t <= 0.0 {
                    self.phase = Phase::Rush;
                    self.phase_t = RUSH_LEN;
                    self.wave_t = 0.0;
                    self.rushes += 1;
                    for o in self.obs.iter_mut() {
                        if o.fade < 0.0 {
                            o.fade = FADE;
                        }
                    }
                    self.coins.clear();
                    self.target_y = self.hy;
                    self.ev("rush_start");
                }
            }
            Phase::Rush => {
                self.phase_t -= dt;
                self.wave_t -= dt;
                if self.wave_t <= 0.0 {
                    self.wave_t = 0.5;
                    self.spawn_wave();
                }
                if self.phase_t <= 0.0 {
                    self.phase = Phase::RushOut;
                    self.phase_t = RUSH_OUT;
                    self.start_rush_out();
                }
            }
            Phase::RushOut => {
                self.phase_t -= dt;
                if self.phase_t <= 0.0 {
                    if !self.grounded {
                        // safety net: settle on the nearest surface
                        self.grounded = true;
                        self.hy = if self.g > 0.0 {
                            self.size * 0.5
                        } else {
                            H - self.size * 0.5
                        };
                        self.hvy = 0.0;
                    }
                    self.phase = Phase::Normal;
                    self.phase_t = 0.0;
                    self.obs.clear();
                    self.frontier = self.hx + RESUME_GAP;
                    self.cr_next = self.hx + CR_NORMAL_DIST;
                    if self.mode != Mode::CoinRush {
                        self.ms_idx += 1;
                        while rush_milestone(self.ms_idx) <= self.score() {
                            self.ms_idx += 1;
                        }
                    }
                    self.ev("rush_end");
                }
            }
        }
    }

    fn coin_logic(&mut self, dt: f64, half: f64) {
        let magnet = self.has("coin_magnet");
        let (hx, hy) = (self.hx, self.hy);
        if magnet {
            for c in self.coins.iter_mut() {
                let (dx, dy) = (hx - c[0], hy - c[1]);
                let d = (dx * dx + dy * dy).sqrt();
                if d < 3.0 && d > 1e-6 {
                    let s = (14.0 * dt).min(d);
                    c[0] += dx / d * s;
                    c[1] += dy / d * s;
                }
            }
        }
        let mut got = 0;
        let before = self.coins.len();
        self.coins.retain(|c| {
            let hit = (c[0] - hx).abs() < half + COIN_R && (c[1] - hy).abs() < half + COIN_R;
            if hit {
                got += 1;
            }
            !hit
        });
        debug_assert!(before >= self.coins.len());
        for _ in 0..got {
            if self.world_t - self.last_coin_t < 0.6 {
                self.chain += 1;
            } else {
                self.chain = 1;
            }
            self.last_coin_t = self.world_t;
            self.coins_got += 1;
            self.combo_pts += (self.chain - 1).min(5);
            self.events.push("coin");
        }
    }

    fn ghost_logic(&mut self) {
        if !self.has("ghost_path") || self.phase != Phase::Normal {
            self.ghost.clear();
            return;
        }
        self.ghost_t -= TICK;
        if self.ghost_t > 0.0 {
            return;
        }
        self.ghost_t = 0.25;
        self.ghost = match self.plan(150, 3000) {
            Some(v) => v
                .into_iter()
                .map(|(_, x)| (x * 100.0).round() / 100.0)
                .collect(),
            None => Vec::new(),
        };
    }

    /// Ends the run now (quit); not revivable.
    pub fn finish(&mut self) {
        if !self.over {
            self.over = true;
            self.reason = "quit";
        }
    }

    // ------------------------------------------------------------ revive

    /// One revival per run (rewarded ad). Only after a hit (not when time ran out).
    pub fn revive(&mut self) -> bool {
        if !self.over || self.revived || self.reason != "hit" {
            return false;
        }
        self.over = false;
        self.revived = true;
        self.reason = "";
        let (hx, rng) = (self.hx, REVIVE_CLEAR);
        self.obs
            .retain(|o| !(o.x + o.w > hx - 2.0 && o.x < hx + rng));
        self.coins.retain(|c| !(c[0] > hx - 2.0 && c[0] < hx + 1.0));
        self.g = if self.hy < H * 0.5 { 1.0 } else { -1.0 };
        self.hy = if self.g > 0.0 {
            self.size * 0.5
        } else {
            H - self.size * 0.5
        };
        self.hvy = 0.0;
        self.grounded = true;
        self.tap_buf = 0.0;
        self.inv = 1.5;
        self.events.push("revive");
        true
    }

    // ------------------------------------------------------------ planner

    /// Lookahead planner: finds tap ticks (offset from now, hero x at that tick) that keep the hero alive for
    /// `horizon` ticks. Waits as long as possible before each flip ("last safe moment"). Conservative: ignores
    /// shield/skills/rush/coins. `None` if no survivable plan was found within `budget` search nodes.
    pub fn plan(&self, horizon: u32, budget: u32) -> Option<Vec<(u32, f64)>> {
        let mut s = self.clone();
        s.plan_mode = true;
        s.events.clear();
        s.coins.clear();
        s.ghost.clear();
        s.shield_ready = false;
        s.abilities.retain(|a| *a != "time_focus" && *a != "shield");
        s.slow_t = 0.0;
        s.pend_tap = false;
        s.pend_skill = false;
        if s.over {
            return None;
        }
        let mut taps = Vec::new();
        let mut b = budget as i32;
        if s.dfs(horizon as i32, 0, &mut taps, &mut b) {
            Some(taps)
        } else {
            None
        }
    }

    fn dfs(&self, left: i32, off: u32, taps: &mut Vec<(u32, f64)>, budget: &mut i32) -> bool {
        let none = Input {
            target_y: H / 2.0,
            ..Input::default()
        };
        let mut s = self.clone();
        let mut left = left;
        let mut off = off;
        while left > 0 && !s.grounded {
            s.tick(&none);
            if s.over {
                return false;
            }
            left -= 1;
            off += 1;
        }
        if left <= 0 {
            return true;
        }
        if *budget <= 0 {
            return false;
        }
        *budget -= 1;
        // option A: wait a few ticks
        let mut a = s.clone();
        let n = PLAN_STEP.min(left);
        let mut ok = true;
        for _ in 0..n {
            a.tick(&none);
            if a.over {
                ok = false;
                break;
            }
        }
        if ok && a.dfs(left - n, off + n as u32, taps, budget) {
            return true;
        }
        // option B: flip now
        let mut b = s.clone();
        let tap = Input { tap: true, ..none };
        taps.push((off, s.hx));
        b.tick(&tap);
        if !b.over && b.dfs(left - 1, off + 1, taps, budget) {
            return true;
        }
        taps.pop();
        false
    }

    // ------------------------------------------------------------ view

    pub fn view(&self) -> Value {
        let t = self.world_t;
        let (lo, hi) = (self.hx - 6.0, self.hx + 30.0);
        let obstacles: Vec<Value> = self
            .obs
            .iter()
            .filter(|o| o.x + o.w >= lo && o.x <= hi)
            .map(|o| {
                let (x, y, w, h) = o.bbox(t);
                let mut j = json!({"k": o.kname(), "x": r2(x), "y": r2(y), "w": r2(w), "h": r2(h),
                                   "top": o.top, "ph": o.phase_name(t)});
                if let Some(m) = j.as_object_mut() {
                    match o.k {
                        Pk::Blade | Pk::BladeMid => {
                            m.insert("r".into(), json!(0.9));
                            m.insert("ang".into(), json!(r2(t * 5.0)));
                        }
                        Pk::Barrier => {
                            m.insert("cy".into(), json!(r2(o.barrier_c(t))));
                        }
                        Pk::Crusher => {
                            let (f, c) = o.crusher_ext(t);
                            m.insert("ext".into(), json!({"floor": r2(f), "ceil": r2(c)}));
                        }
                        Pk::Laser => {
                            if o.t0 >= 0.0 {
                                m.insert("t".into(), json!(r2(t - o.t0)));
                            }
                        }
                        _ => {}
                    }
                }
                j
            })
            .collect();
        let coins: Vec<Value> = self
            .coins
            .iter()
            .filter(|c| c[0] >= lo && c[0] <= hi)
            .map(|c| json!([r2(c[0]), r2(c[1])]))
            .collect();
        let warn: Vec<Value> = if self.has("hazard_sense") {
            let reach = 1.2 * self.speed();
            self.obs
                .iter()
                .filter(|o| o.fade < 0.0 && o.x + o.w >= self.hx && o.x - self.hx <= reach)
                .map(|o| json!({"k": o.kname(), "x": r2(o.x), "top": o.top, "t": r2((o.x - self.hx).max(0.0) / self.speed())}))
                .collect()
        } else {
            vec![]
        };
        let wd = &WORLDS[self.world_index()];
        let sk_cd = if self.has("time_focus") {
            self.skill_cd
        } else {
            0.0
        };
        json!({
            "state": if self.over { "over" } else { "run" },
            "mode": self.mode.as_str(), "ranked": self.ranked, "seed": self.seed,
            "character": self.character, "abilities": self.abilities,
            "hero": {"x": r2(self.hx), "y": r2(self.hy), "vy": r2(self.hvy), "g": self.g as i32,
                     "w": self.size, "h": self.size, "grounded": self.grounded},
            "obstacles": obstacles, "coins": coins,
            "phase": self.phase.as_str(), "left": r2(self.left()),
            "dist": self.dist as i64, "score": self.score(), "coins_got": self.coins_got,
            "world": wd.id, "world_idx": self.world_index(), "speed": r2(self.speed()),
            "shield": self.shield_ready && self.has("shield"), "shield_cd": r2(if self.has("shield") { self.shield_cd.max(0.0) } else { 0.0 }),
            "inv": self.inv > 0.0, "skill_cd": r2(sk_cd), "slow": self.slow_t > 0.0,
            "warn": warn,
            "ghost": if self.has("ghost_path") { json!(self.ghost) } else { json!([]) },
            "reason": self.reason, "revived": self.revived, "rushes": self.rushes,
            "next_rush": if self.rush_enabled() && self.mode != Mode::CoinRush { json!(rush_milestone(self.ms_idx)) } else { Value::Null },
            "time_left": if self.mode == Mode::Time { json!(r2((TIME_LIMIT - self.elapsed).max(0.0))) } else { Value::Null },
            "over": self.over, "ev": self.events,
        })
    }
}

fn r2(v: f64) -> f64 {
    (v * 100.0).round() / 100.0
}
