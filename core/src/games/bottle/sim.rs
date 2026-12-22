//! Bottle Flip simulation. Units ≈ dm, y-up, angles in radians counter-clockwise, 0 = upright.
//!
//! # API
//! * `Run::new(&BottleSave, &cfg) -> Result<Run, String>`; cfg =
//!   `{"mode":"endless|target|time|practice|daily","seed":u32,"fill":0.2..0.6,"bottle":"id",
//!    "powers":["stable_base","soft_bounce","air_brake","focus","lucky_recovery"],"ranked":bool}`.
//! * `step(dt)` (dt clamped to 0..0.1 s, internal fixed 1/240 s sub-steps), `launch(power,angle_deg,spin)`,
//!   `advance()`, `use_power(id)`, `set_armed(id,on)`, `preview(power,angle,spin)`, `finish()`, `reward_coins()`,
//!   `act(&json)` (network/UI friendly: `{"t":"launch","power":..,"angle":..,"spin":..}`, `{"t":"use","id":..}`,
//!   `{"t":"advance"}`, `{"t":"finish"}`), `view()`.
//! * States: `aim` → `fly` → `settle` → `result` (0.7 s banner) → `next` (success; auto-advances after 0.9 s or
//!   `advance()`) | `aim` (retry in time/practice, or Lucky Recovery) | `over`.
//!
//! # VIEW fields
//! `state, mode, ranked, seed, bottle{x,y,angle,vx,vy,w,h,cx,cy,omega,com}` (x,y = centre of mass; cx,cy = box
//! centre; com = COM height above the base), `platform{x0,x1,y,w,tx?}` (the platform to hit), `start_platform`,
//! `next_platform` (null except in `next`), `target` (x of the mark, target mode, else null), `score, streak,
//! best_streak, landings, perfects, fails, result{kind,perfect,success,recovered,pts}|null, time_left (time
//! mode, else null), powers{id:uses_left}, armed{id:bool}, over, coins, cam_x, launch_x, fill, tilt_deg`.
//!
//! # Rules
//! * Throw: vx = p·6·cos a, vy = p·8·sin a, ω = −spin·14 rad/s (positive spin = forward = clockwise) (power 0..1, angle 20..80, spin −1..1; clamped).
//! * Results: perfect (first touch on the base within 15° of upright AND final tilt < 3°), stable (final tilt
//!   < 12°, 20° with Stable Base), edge (leaning/standing on a corner or upside down), side (lying),
//!   bounce_out (touched the target platform, then left it), fall (never reached / came back to the start
//!   platform). Only perfect/stable are successes.
//! * Score: perfect 3 + min(streak_before,5), stable 1 + min(streak_before,5); target mode 1..10 by distance
//!   to the mark (<0.1:10, <0.25:7, <0.5:5, <1.0:3, else 1) + 2 for perfect; time mode counts landings (and
//!   the same score).
//! * After a success the bottle is re-centred on its platform for the next throw (guarantees winnability).
//! * Lucky Recovery: an edge/side result is retried once per run (bottle reset to launch point).
//! * Endless/target/daily end on the first failure; time (60 s clock) and practice never end on failure.
//! * Ranked (rooms): powers off, default water physics (fill 0.35, standard bounce); cosmetics only.
//! * Coins: perfect 2 + stable 1, capped by `RUN_COIN_CAP`; practice and ranked pay 0.
use super::*;
use crate::rng::Rng;
use serde_json::{json, Value};

pub const DT: f64 = 1.0 / 240.0;
pub const BW: f64 = 0.5;
pub const BH: f64 = 1.4;
const G: f64 = 9.8;
const MU: f64 = 0.6;
pub const E_BASE: f64 = 0.25;
const SLOP: f64 = 0.002;
const SLOSH_IMPACT: f64 = 0.1;
const SLOSH_RATE: f64 = 10.0;
const MARGIN: f64 = 0.002;
const DEPTH: f64 = 4.0;
const BOUNCE_THR: f64 = 0.5;
pub const RESULT_HOLD: f64 = 0.7;
pub const NEXT_HOLD: f64 = 0.9;
pub const SETTLE_MAX: f64 = 4.0;
const REST_T: f64 = 0.35;
pub const TIME_LIMIT: f64 = 60.0;
pub const TILT_PERFECT: f64 = 3.0;
pub const TILT_STABLE: f64 = 12.0;
pub const TILT_STABLE_BASE: f64 = 20.0;
pub const CLEAN_IMPACT: f64 = 15.0;
const PI: f64 = std::f64::consts::PI;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    Endless,
    Target,
    Time,
    Practice,
    Daily,
}
impl Mode {
    pub fn parse(s: &str) -> Option<Mode> {
        Some(match s {
            "endless" => Mode::Endless,
            "target" => Mode::Target,
            "time" => Mode::Time,
            "practice" => Mode::Practice,
            "daily" => Mode::Daily,
            _ => return None,
        })
    }
    pub fn as_str(self) -> &'static str {
        match self {
            Mode::Endless => "endless",
            Mode::Target => "target",
            Mode::Time => "time",
            Mode::Practice => "practice",
            Mode::Daily => "daily",
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum State {
    Aim,
    Fly,
    Settle,
    Result,
    Next,
    Over,
}
impl State {
    pub fn as_str(self) -> &'static str {
        match self {
            State::Aim => "aim",
            State::Fly => "fly",
            State::Settle => "settle",
            State::Result => "result",
            State::Next => "next",
            State::Over => "over",
        }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Perfect,
    Stable,
    Edge,
    Side,
    BounceOut,
    Fall,
}
impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Perfect => "perfect",
            Kind::Stable => "stable",
            Kind::Edge => "edge",
            Kind::Side => "side",
            Kind::BounceOut => "bounce_out",
            Kind::Fall => "fall",
        }
    }
    pub fn success(self) -> bool {
        matches!(self, Kind::Perfect | Kind::Stable)
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Plat {
    pub x0: f64,
    pub x1: f64,
    pub tx: Option<f64>,
}
impl Plat {
    pub fn w(&self) -> f64 {
        self.x1 - self.x0
    }
    pub fn center(&self) -> f64 {
        (self.x0 + self.x1) * 0.5
    }
    fn json(&self) -> Value {
        json!({"x0": r3(self.x0), "x1": r3(self.x1), "y": 0.0, "w": r3(self.w()), "tx": self.tx.map(r3)})
    }
}

/// Platform number `n` (0 = first target) generated after platform `cur`; depends only on (seed, n, cur).
pub fn gen_platform(seed: u32, n: u32, cur: &Plat, diff_cap: u32) -> Plat {
    let mut r = Rng::new(seed ^ n.wrapping_mul(0x9e37_79b1) ^ 0x5bd1_e995);
    r.next();
    r.next();
    let d = (n.min(diff_cap) as f64) / 14.0;
    let gap = 0.5 + 1.7 * d + r.next() * 0.4;
    let w = (2.6 - 1.3 * d + (r.next() - 0.5) * 0.3).clamp(1.2, 3.0);
    let x0 = cur.x1 + gap;
    let tx = x0 + 0.3 + r.next() * (w - 0.6);
    Plat {
        x0,
        x1: x0 + w,
        tx: Some(tx),
    }
}

#[derive(Clone, Copy, Debug, Default)]
pub struct Body {
    pub x: f64,
    pub y: f64,
    pub a: f64,
    pub vx: f64,
    pub vy: f64,
    pub w: f64,
}

#[derive(Clone, Copy, Debug)]
pub struct Phys {
    bot: f64,
    top: f64,
    inv_i: f64,
    e: f64,
}
impl Phys {
    pub fn new(fill: f64, e: f64) -> Phys {
        let cf = 0.5 - 0.343 * fill;
        let bot = cf * BH;
        let top = BH - bot;
        let d = BH * 0.5 - bot;
        let i = (BW * BW + BH * BH) / 12.0 + d * d;
        Phys {
            bot,
            top,
            inv_i: 1.0 / i,
            e,
        }
    }
    pub fn com(&self) -> f64 {
        self.bot
    }
}

#[derive(Clone, Copy, Default)]
struct Contact {
    px: f64,
    py: f64,
    nx: f64,
    ny: f64,
    pen: f64,
    base: bool,
    plat: usize,
    jn: f64,
    jt: f64,
    bounce: f64,
}

fn detect(b: &Body, ph: &Phys, plats: &[Plat; 2], out: &mut Vec<Contact>) {
    out.clear();
    let (s, c) = b.a.sin_cos();
    let hw = BW * 0.5;
    let locals = [(-hw, -ph.bot), (hw, -ph.bot), (hw, ph.top), (-hw, ph.top)];
    for (pi, pl) in plats.iter().enumerate() {
        for (ci, (lx, ly)) in locals.iter().enumerate() {
            let wx = b.x + c * lx - s * ly;
            let wy = b.y + s * lx + c * ly;
            if wx < pl.x0 || wx > pl.x1 || !(-DEPTH..=MARGIN).contains(&wy) {
                continue;
            }
            let dtop = -wy;
            let dl = wx - pl.x0;
            let dr = pl.x1 - wx;
            let (nx, ny, pen) = if dtop <= dl && dtop <= dr {
                (0.0, 1.0, dtop)
            } else if dl <= dr {
                (-1.0, 0.0, dl)
            } else {
                (1.0, 0.0, dr)
            };
            out.push(Contact {
                px: wx,
                py: wy,
                nx,
                ny,
                pen,
                base: ci < 2,
                plat: pi,
                ..Contact::default()
            });
        }
        for cx in [pl.x0, pl.x1] {
            let dx = cx - b.x;
            let dy = -b.y;
            let qx = c * dx + s * dy;
            let qy = -s * dx + c * dy;
            let faces = [
                (qx + hw, (1.0, 0.0)),
                (hw - qx, (-1.0, 0.0)),
                (qy + ph.bot, (0.0, 1.0)),
                (ph.top - qy, (0.0, -1.0)),
            ];
            if faces.iter().any(|f| f.0 < -MARGIN) {
                continue;
            }
            let mut best = 0;
            for i in 1..4 {
                if faces[i].0 < faces[best].0 {
                    best = i;
                }
            }
            let (pen, (lnx, lny)) = faces[best];
            out.push(Contact {
                px: cx,
                py: 0.0,
                nx: c * lnx - s * lny,
                ny: s * lnx + c * lny,
                pen,
                base: best == 2,
                plat: pi,
                ..Contact::default()
            });
        }
    }
}

#[derive(Default, Clone, Copy)]
struct StepInfo {
    touched: bool,
    first: Option<(usize, bool)>,
    bounced: bool,
}

fn physics_step(
    b: &mut Body,
    ph: &Phys,
    plats: &[Plat; 2],
    e: f64,
    cs: &mut Vec<Contact>,
) -> StepInfo {
    let mut info = StepInfo::default();
    b.vy -= G * DT;
    detect(b, ph, plats, cs);
    for c in cs.iter_mut() {
        let rx = c.px - b.x;
        let ry = c.py - b.y;
        let vn = (b.vx - b.w * ry) * c.nx + (b.vy + b.w * rx) * c.ny;
        c.bounce = if vn < -BOUNCE_THR && c.pen > -0.01 {
            -e * vn
        } else {
            0.0
        };
        c.jn = 0.0;
        c.jt = 0.0;
    }
    for _ in 0..10 {
        for c in cs.iter_mut() {
            let rx = c.px - b.x;
            let ry = c.py - b.y;
            let vx = b.vx - b.w * ry;
            let vy = b.vy + b.w * rx;
            let vn = vx * c.nx + vy * c.ny;
            let rn = rx * c.ny - ry * c.nx;
            let kn = 1.0 + rn * rn * ph.inv_i;
            let target = if c.pen < 0.0 { c.pen / DT } else { c.bounce };
            let j = -(vn - target) / kn;
            let new = (c.jn + j).max(0.0);
            let dj = new - c.jn;
            c.jn = new;
            b.vx += c.nx * dj;
            b.vy += c.ny * dj;
            b.w += (rx * c.ny - ry * c.nx) * dj * ph.inv_i;
            // friction
            let (tx, ty) = (-c.ny, c.nx);
            let vx = b.vx - b.w * ry;
            let vy = b.vy + b.w * rx;
            let vt = vx * tx + vy * ty;
            let rt = rx * ty - ry * tx;
            let kt = 1.0 + rt * rt * ph.inv_i;
            let jt = -vt / kt;
            let lim = MU * c.jn;
            let newt = (c.jt + jt).clamp(-lim, lim);
            let djt = newt - c.jt;
            c.jt = newt;
            b.vx += tx * djt;
            b.vy += ty * djt;
            b.w += (rx * ty - ry * tx) * djt * ph.inv_i;
        }
    }
    for c in cs.iter() {
        if c.jn > 1e-9 {
            info.touched = true;
            if c.bounce > 0.0 {
                info.bounced = true;
            }
            if info.first.is_none() {
                info.first = Some((c.plat, c.base));
            }
        }
    }
    if info.bounced {
        // the water slosh soaks up spin at every real impact
        b.w *= SLOSH_IMPACT;
    }
    if info.touched {
        // ...and keeps dissipating energy while in contact
        b.w *= 1.0 - SLOSH_RATE * DT;
        b.vx *= 1.0 - 0.5 * DT;
    }
    b.x += b.vx * DT;
    b.y += b.vy * DT;
    b.a += b.w * DT;
    if b.a > PI {
        b.a -= 2.0 * PI;
    } else if b.a < -PI {
        b.a += 2.0 * PI;
    }
    for _ in 0..3 {
        detect(b, ph, plats, cs);
        for c in cs.iter() {
            if c.pen > SLOP {
                let m = (c.pen - SLOP) * 0.8;
                b.x += c.nx * m;
                b.y += c.ny * m;
            }
        }
    }
    info
}

/// Pure landing judge for a bottle that is on the target platform.
pub fn judge(
    tilt: f64,
    stable_base: bool,
    at_rest: bool,
    base_first: bool,
    impact_tilt: f64,
) -> Kind {
    let tol = if stable_base {
        TILT_STABLE_BASE
    } else {
        TILT_STABLE
    };
    if tilt <= tol {
        if at_rest && tilt < TILT_PERFECT && base_first && impact_tilt <= CLEAN_IMPACT {
            Kind::Perfect
        } else {
            Kind::Stable
        }
    } else if !(80.0..168.0).contains(&tilt) {
        Kind::Edge
    } else {
        Kind::Side
    }
}

fn tilt_deg(a: f64) -> f64 {
    a.abs().to_degrees()
}

const P_SB: usize = 0;
const P_SOFT: usize = 1;
const P_BRAKE: usize = 2;
const P_FOCUS: usize = 3;
const P_LUCKY: usize = 4;

#[derive(Clone)]
pub struct Run {
    pub seed: u32,
    pub mode: Mode,
    pub ranked: bool,
    pub fill: f64,
    pub bottle_id: String,
    ph: Phys,
    cur: Plat,
    tgt: Plat,
    queued: Option<Plat>,
    n_plat: u32,
    body: Body,
    pub state: State,
    t: f64,
    launch_x: f64,
    acc: f64,
    cs: Vec<Contact>,
    uses: [i32; 5],
    armed: [bool; 5],
    sb_active: bool,
    soft_active: bool,
    soft_used: bool,
    brake_used: bool,
    // throw tracking
    flight_t: f64,
    settle_t: f64,
    rest_t: f64,
    first_plat: Option<usize>,
    last_plat: Option<usize>,
    base_first: bool,
    impact_tilt: f64,
    pub max_tilt: f64,
    // run stats
    pub score: i64,
    pub streak: u32,
    pub best_streak: u32,
    pub landings: u32,
    pub perfects: u32,
    pub stables: u32,
    pub fails: u32,
    pub throws: u32,
    pub last: Option<Kind>,
    last_pts: i64,
    pub recovered: bool,
    pub time_left: f64,
    pub over: bool,
    cam_x: f64,
}

impl Run {
    pub fn new(save: &BottleSave, cfg: &Value) -> Result<Run, String> {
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
        let bid = match obj.get("bottle") {
            None | Some(Value::Null) => save.bottle.clone(),
            Some(v) => v.as_str().ok_or("bottle must be a string")?.to_string(),
        };
        let bdef = bottle(&bid).ok_or("Unknown bottle")?;
        if !save.owns("bottle", &bid) {
            return Err("You don't own that bottle".into());
        }
        let mut fill = bdef.fill;
        if let Some(v) = obj.get("fill") {
            if !v.is_null() {
                let f = v.as_f64().ok_or("fill must be a number")?;
                if !f.is_finite() {
                    return Err("fill must be finite".into());
                }
                fill = f.clamp(0.2, 0.6);
            }
        }
        let mut rest = E_BASE + bdef.rest;
        if ranked {
            fill = 0.35;
            rest = E_BASE;
        }
        let mut uses = [0i32; 5];
        if !ranked {
            let wanted: Vec<String> = match obj.get("powers") {
                None | Some(Value::Null) => POWERS.iter().map(|p| p.id.to_string()).collect(),
                Some(v) => {
                    let arr = v.as_array().ok_or("powers must be an array")?;
                    let mut out = Vec::new();
                    for x in arr {
                        let s = x.as_str().ok_or("power ids must be strings")?;
                        if power(s).is_none() {
                            return Err("Unknown power".into());
                        }
                        out.push(s.to_string());
                    }
                    out
                }
            };
            for (i, p) in POWERS.iter().enumerate() {
                if wanted.iter().any(|w| w == p.id) && save.powers.iter().any(|w| w == p.id) {
                    uses[i] = if mode == Mode::Practice { 99 } else { p.uses };
                }
            }
        }
        let cur = Plat {
            x0: -1.0,
            x1: 1.0,
            tx: None,
        };
        let ph = Phys::new(fill, rest);
        let mut r = Run {
            seed,
            mode,
            ranked,
            fill,
            bottle_id: bid,
            ph,
            cur,
            tgt: cur,
            queued: None,
            n_plat: 0,
            body: Body::default(),
            state: State::Aim,
            t: 0.0,
            launch_x: 0.0,
            acc: 0.0,
            cs: Vec::with_capacity(16),
            uses,
            armed: [false; 5],
            sb_active: false,
            soft_active: false,
            soft_used: false,
            brake_used: false,
            flight_t: 0.0,
            settle_t: 0.0,
            rest_t: 0.0,
            first_plat: None,
            last_plat: None,
            base_first: false,
            impact_tilt: 0.0,
            max_tilt: 0.0,
            score: 0,
            streak: 0,
            best_streak: 0,
            landings: 0,
            perfects: 0,
            stables: 0,
            fails: 0,
            throws: 0,
            last: None,
            last_pts: 0,
            recovered: false,
            time_left: if mode == Mode::Time { TIME_LIMIT } else { 0.0 },
            over: false,
            cam_x: 0.0,
        };
        r.tgt = r.make_platform(0, &cur);
        r.reset_bottle();
        r.cam_x = r.cam_target();
        Ok(r)
    }

    fn make_platform(&self, n: u32, cur: &Plat) -> Plat {
        let cap = if self.mode == Mode::Time { 10 } else { 14 };
        let mut p = gen_platform(self.seed, n, cur, cap);
        if self.mode != Mode::Target {
            p.tx = None;
        }
        p
    }

    /// Platform currently to be hit (for tests/tools).
    pub fn target_platform(&self) -> Plat {
        self.tgt
    }
    pub fn start_platform(&self) -> Plat {
        self.cur
    }
    pub fn launch_x(&self) -> f64 {
        self.launch_x
    }
    pub fn body(&self) -> Body {
        self.body
    }
    pub fn com_height(&self) -> f64 {
        self.ph.bot
    }

    fn reset_bottle(&mut self) {
        self.launch_x = self.cur.center();
        self.body = Body {
            x: self.launch_x,
            y: self.ph.bot,
            ..Body::default()
        };
        self.flight_t = 0.0;
        self.settle_t = 0.0;
        self.rest_t = 0.0;
        self.first_plat = None;
        self.last_plat = None;
        self.max_tilt = 0.0;
        self.sb_active = false;
        self.soft_active = false;
        self.soft_used = false;
        self.brake_used = false;
        self.state = State::Aim;
    }

    fn cam_target(&self) -> f64 {
        match self.state {
            State::Aim => (self.launch_x + self.tgt.center()) * 0.5,
            State::Fly | State::Settle | State::Result => self
                .body
                .x
                .clamp(self.launch_x, self.tgt.x1.max(self.launch_x)),
            State::Next => self.tgt.center(),
            State::Over => self.body.x,
        }
    }

    pub fn reward_coins(&self) -> i64 {
        if self.ranked || self.mode == Mode::Practice {
            return 0;
        }
        (self.perfects as i64 * 2 + self.stables as i64).min(RUN_COIN_CAP)
    }

    fn power_index(id: &str) -> Option<usize> {
        POWERS.iter().position(|p| p.id == id)
    }

    /// Arms/disarms a pre-throw power (stable_base, soft_bounce, focus). Only in `aim`.
    pub fn set_armed(&mut self, id: &str, on: bool) -> bool {
        let Some(i) = Self::power_index(id) else {
            return false;
        };
        if self.ranked || self.state != State::Aim || !matches!(i, P_SB | P_SOFT | P_FOCUS) {
            return false;
        }
        if on && self.uses[i] <= 0 {
            return false;
        }
        self.armed[i] = on;
        true
    }

    /// air_brake mid-flight (once per throw); stable_base/soft_bounce/focus arm for the next throw.
    pub fn use_power(&mut self, id: &str) -> bool {
        let Some(i) = Self::power_index(id) else {
            return false;
        };
        if self.ranked || self.over {
            return false;
        }
        match i {
            P_BRAKE => {
                if self.state == State::Fly && self.uses[i] > 0 && !self.brake_used {
                    self.uses[i] -= 1;
                    self.brake_used = true;
                    self.body.w *= 0.5;
                    true
                } else {
                    false
                }
            }
            P_SB | P_SOFT | P_FOCUS => self.set_armed(id, true),
            _ => false,
        }
    }

    pub fn power_left(&self, id: &str) -> i32 {
        Self::power_index(id).map_or(0, |i| self.uses[i])
    }

    fn throw_velocity(power: f64, angle_deg: f64, spin: f64) -> (f64, f64, f64) {
        let a = angle_deg.to_radians();
        (power * 6.0 * a.cos(), power * 8.0 * a.sin(), -spin * 14.0)
    }

    fn sanitize_launch(power: f64, angle: f64, spin: f64) -> Result<(f64, f64, f64), String> {
        if !(power.is_finite() && angle.is_finite() && spin.is_finite()) {
            return Err("Launch values must be finite numbers".into());
        }
        Ok((
            power.clamp(0.0, 1.0),
            angle.clamp(20.0, 80.0),
            spin.clamp(-1.0, 1.0),
        ))
    }

    pub fn launch(&mut self, power: f64, angle_deg: f64, spin: f64) -> Result<(), String> {
        if self.over || self.state != State::Aim {
            return Err("Not ready to launch".into());
        }
        let (p, a, s) = Self::sanitize_launch(power, angle_deg, spin)?;
        let (vx, vy, w) = Self::throw_velocity(p, a, s);
        self.reset_bottle();
        self.body.vx = vx;
        self.body.vy = vy;
        self.body.w = w;
        self.body.y += 0.003;
        for i in [P_SB, P_SOFT, P_FOCUS] {
            if self.armed[i] && self.uses[i] > 0 {
                self.uses[i] -= 1;
                match i {
                    P_SB => self.sb_active = true,
                    P_SOFT => self.soft_active = true,
                    _ => {}
                }
            }
            self.armed[i] = false;
        }
        self.throws += 1;
        self.recovered = false;
        self.state = State::Fly;
        Ok(())
    }

    /// Predicted centre-of-mass path (≤120 points) until first contact. Empty unless practice mode or Focus armed.
    pub fn preview(&self, power: f64, angle_deg: f64, spin: f64) -> Vec<[f64; 2]> {
        let allowed = !self.ranked && (self.mode == Mode::Practice || self.armed[P_FOCUS]);
        if !allowed || self.state != State::Aim {
            return vec![];
        }
        let Ok((p, a, s)) = Self::sanitize_launch(power, angle_deg, spin) else {
            return vec![];
        };
        let (vx, vy, w) = Self::throw_velocity(p, a, s);
        let mut b = Body {
            x: self.launch_x,
            y: self.ph.bot + 0.003,
            a: 0.0,
            vx,
            vy,
            w,
        };
        let plats = [self.cur, self.tgt];
        let mut cs = Vec::with_capacity(16);
        let mut out = vec![[b.x, b.y]];
        for i in 0..(2.0 / DT) as usize {
            let info = physics_step(&mut b, &self.ph, &plats, self.ph.e, &mut cs);
            if i % 4 == 3 {
                out.push([r3(b.x), r3(b.y)]);
            }
            if info.touched || b.y < -1.5 || out.len() >= 120 {
                break;
            }
        }
        out
    }

    /// Ends the run now (quit / host decision).
    pub fn finish(&mut self) {
        self.over = true;
        self.state = State::Over;
    }

    /// Moves on after a success (also what `next` does by itself after 0.9 s).
    pub fn advance(&mut self) -> bool {
        if self.state != State::Next {
            return false;
        }
        if let Some(q) = self.queued.take() {
            self.cur = self.tgt;
            self.tgt = q;
            self.n_plat += 1;
        }
        self.reset_bottle();
        true
    }

    /// JSON action entry point (network safe: malformed → Err, never panics).
    pub fn act(&mut self, a: &Value) -> Result<(), String> {
        let o = a.as_object().ok_or("action must be an object")?;
        let t = o.get("t").and_then(Value::as_str).ok_or("missing t")?;
        let num = |k: &str| -> Result<f64, String> {
            o.get(k)
                .and_then(Value::as_f64)
                .ok_or_else(|| format!("missing number {k}"))
        };
        match t {
            "launch" => self.launch(num("power")?, num("angle")?, num("spin")?),
            "use" => {
                let id = o.get("id").and_then(Value::as_str).ok_or("missing id")?;
                if self.use_power(id) {
                    Ok(())
                } else {
                    Err("Power not usable now".into())
                }
            }
            "advance" => {
                if self.advance() {
                    Ok(())
                } else {
                    Err("Nothing to advance".into())
                }
            }
            "finish" => {
                self.finish();
                Ok(())
            }
            _ => Err("Unknown action".into()),
        }
    }

    pub fn step(&mut self, dt: f64) {
        let dt = if dt.is_finite() {
            dt.clamp(0.0, 0.1)
        } else {
            0.0
        };
        self.acc += dt;
        let mut guard = 0;
        while self.acc >= DT && guard < 64 {
            self.acc -= DT;
            self.tick();
            guard += 1;
        }
    }

    fn tick(&mut self) {
        if self.over {
            return;
        }
        if self.mode == Mode::Time {
            self.time_left -= DT;
            if self.time_left <= 0.0 {
                self.time_left = 0.0;
                self.finish();
                return;
            }
        }
        match self.state {
            State::Aim | State::Over => {}
            State::Fly | State::Settle => self.phys_tick(),
            State::Result => {
                self.t += DT;
                if self.t >= RESULT_HOLD {
                    self.after_result();
                }
            }
            State::Next => {
                self.t += DT;
                if self.t >= NEXT_HOLD {
                    self.advance();
                }
            }
        }
        let k = 1.0 - (-4.0 * DT).exp();
        self.cam_x += (self.cam_target() - self.cam_x) * k;
    }

    fn phys_tick(&mut self) {
        let mut e = self.ph.e;
        if self.soft_active && !self.soft_used {
            e *= 0.5;
        }
        let plats = [self.cur, self.tgt];
        let pre_tilt = tilt_deg(self.body.a);
        let info = physics_step(&mut self.body, &self.ph, &plats, e, &mut self.cs);
        self.flight_t += DT;
        if info.bounced {
            self.soft_used = true;
        }
        if info.touched {
            if let Some((pl, base)) = info.first {
                self.last_plat = Some(pl);
                if self.first_plat.is_none() {
                    self.first_plat = Some(pl);
                    self.base_first = base;
                    self.impact_tilt = pre_tilt;
                    self.state = State::Settle;
                    self.settle_t = 0.0;
                }
            }
        }
        if self.first_plat.is_some() {
            self.settle_t += DT;
            self.max_tilt = self.max_tilt.max(tilt_deg(self.body.a));
        }
        // fell off the world
        if self.body.y < -2.0 || (self.body.x - self.launch_x).abs() > 14.0 {
            let k = if self.touched_target() {
                Kind::BounceOut
            } else {
                Kind::Fall
            };
            self.finish_throw(k);
            return;
        }
        if self.first_plat.is_some() {
            let b = &self.body;
            let speed = (b.vx * b.vx + b.vy * b.vy).sqrt() + b.w.abs() * 0.5;
            if info.touched && speed < 0.08 {
                self.rest_t += DT;
            } else {
                self.rest_t = 0.0;
            }
            if self.rest_t >= REST_T {
                self.body.vx = 0.0;
                self.body.vy = 0.0;
                self.body.w = 0.0;
                let k = self.classify(true);
                self.finish_throw(k);
            } else if self.settle_t >= SETTLE_MAX {
                let k = self.classify(false);
                self.finish_throw(k);
            }
        } else if self.flight_t > 8.0 {
            self.finish_throw(Kind::Fall);
        }
    }

    fn touched_target(&self) -> bool {
        self.first_plat == Some(1) || self.last_plat == Some(1)
    }

    fn classify(&self, at_rest: bool) -> Kind {
        if self.last_plat != Some(1) {
            return Kind::Fall;
        }
        judge(
            tilt_deg(self.body.a),
            self.sb_active,
            at_rest,
            self.base_first && self.first_plat == Some(1),
            self.impact_tilt,
        )
    }

    fn finish_throw(&mut self, mut kind: Kind) {
        if matches!(kind, Kind::Edge | Kind::Side) && self.uses[P_LUCKY] > 0 && !self.ranked {
            self.uses[P_LUCKY] -= 1;
            self.last = Some(kind);
            self.recovered = true;
            self.last_pts = 0;
            self.reset_bottle();
            return;
        }
        // the time limit may already have expired in the same tick
        if self.over {
            kind = Kind::Fall;
        }
        self.last = Some(kind);
        self.recovered = false;
        let mut pts = 0;
        if kind.success() {
            let bonus = self.streak.min(5) as i64;
            pts = if kind == Kind::Perfect { 3 } else { 1 } + bonus;
            if self.mode == Mode::Target {
                let d = self.tgt.tx.map_or(f64::MAX, |tx| (self.body.x - tx).abs());
                let near = if d < 0.1 {
                    10
                } else if d < 0.25 {
                    7
                } else if d < 0.5 {
                    5
                } else if d < 1.0 {
                    3
                } else {
                    1
                };
                pts = near + if kind == Kind::Perfect { 2 } else { 0 };
            }
            self.streak += 1;
            self.best_streak = self.best_streak.max(self.streak);
            self.landings += 1;
            if kind == Kind::Perfect {
                self.perfects += 1;
            } else {
                self.stables += 1;
            }
            let next = self.make_platform(self.n_plat + 1, &self.tgt);
            self.queued = Some(next);
        } else {
            self.fails += 1;
            self.streak = 0;
        }
        self.score += pts;
        self.last_pts = pts;
        self.state = State::Result;
        self.t = 0.0;
    }

    fn after_result(&mut self) {
        let ok = self.last.is_some_and(Kind::success);
        self.t = 0.0;
        if ok {
            self.state = State::Next;
        } else if matches!(self.mode, Mode::Time | Mode::Practice) {
            self.reset_bottle();
        } else {
            self.finish();
        }
    }

    pub fn view(&self) -> Value {
        let b = &self.body;
        let (s, c) = b.a.sin_cos();
        let off = BH * 0.5 - self.ph.bot;
        let powers: serde_json::Map<String, Value> = POWERS
            .iter()
            .enumerate()
            .map(|(i, p)| (p.id.to_string(), json!(self.uses[i])))
            .collect();
        let armed: serde_json::Map<String, Value> = POWERS
            .iter()
            .enumerate()
            .map(|(i, p)| (p.id.to_string(), json!(self.armed[i])))
            .collect();
        let result = self.last.map(|k| {
            json!({"kind": k.as_str(), "perfect": k == Kind::Perfect, "success": k.success(),
                   "recovered": self.recovered, "pts": self.last_pts})
        });
        json!({
            "state": self.state.as_str(), "mode": self.mode.as_str(), "ranked": self.ranked, "seed": self.seed,
            "bottle": {"x": r3(b.x), "y": r3(b.y), "angle": r3(b.a), "vx": r3(b.vx), "vy": r3(b.vy),
                       "w": BW, "h": BH, "cx": r3(b.x - s * off), "cy": r3(b.y + c * off),
                       "omega": r3(b.w), "com": r3(self.ph.bot)},
            "platform": self.tgt.json(),
            "start_platform": self.cur.json(),
            "next_platform": if self.state == State::Next { self.queued.map_or(Value::Null, |p| p.json()) } else { Value::Null },
            "target": if self.mode == Mode::Target { self.tgt.tx.map_or(Value::Null, |t| json!(r3(t))) } else { Value::Null },
            "score": self.score, "streak": self.streak, "best_streak": self.best_streak,
            "landings": self.landings, "perfects": self.perfects, "fails": self.fails,
            "result": result,
            "time_left": if self.mode == Mode::Time { json!(r2(self.time_left)) } else { Value::Null },
            "powers": powers, "armed": armed,
            "over": self.over, "coins": self.reward_coins(),
            "cam_x": r3(self.cam_x), "launch_x": r3(self.launch_x), "fill": r3(self.fill),
            "tilt_deg": r2(tilt_deg(b.a)),
        })
    }
}

fn r2(v: f64) -> f64 {
    (v * 100.0).round() / 100.0
}
fn r3(v: f64) -> f64 {
    (v * 1000.0).round() / 1000.0
}
