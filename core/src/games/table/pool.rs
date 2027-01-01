//! Cue games on one table: 8-Ball, 9-Ball, Snooker (15 reds) and Six-red Snooker.
//! As in Carrom, a turn is one stroke: the engine runs the physics and sends the positions of the
//! whole shot, so every phone shows exactly what the referee computed.
use super::Engine;
use crate::rng::Rng;
use crate::sim::{Body, Hit, World, DT};
use serde_json::{json, Value};

const W: f64 = 1000.0;
const H: f64 = 2000.0;
const CUE: usize = 0;
const FRAME_TICKS: u32 = 8;
/// head string of the pool table (the breaker stays behind it)
const HEAD: f64 = 1500.0;
const FOOT: f64 = 500.0;
/// baulk line and D radius of the snooker table
const BAULK: f64 = 1587.0;
const D_R: f64 = 164.0;
const FRICTION: f64 = 520.0;
const MIN_SPEED: f64 = 180.0;
const SPAN_SPEED: f64 = 3800.0;
/// ticks over which the spin of the cue ball takes hold after the first hit
const SPIN_TICKS: u32 = 24;

#[derive(Clone, Copy, PartialEq, Debug)]
enum Mode {
    Eight,
    Nine,
    Snooker(usize),
}

#[derive(Clone, Copy, PartialEq, Debug)]
enum Hand {
    No,
    Kitchen,
    Anywhere,
    D,
}

/// The ball that is "on" at snooker.
#[derive(Clone, Copy, PartialEq, Debug)]
enum On {
    Red,
    Colour,
    /// the colours in order, once the reds are gone
    Seq(u32),
}

#[derive(Clone, Copy)]
struct Shot {
    angle: f64,
    power: f64,
    /// +1 full top spin, -1 full back spin
    follow: f64,
    /// +1 right side, -1 left side
    side: f64,
    place: Option<(f64, f64)>,
    call: Option<usize>,
    push: bool,
}

impl Shot {
    fn new(angle: f64, power: f64) -> Self {
        Shot {
            angle,
            power,
            follow: 0.0,
            side: 0.0,
            place: None,
            call: None,
            push: false,
        }
    }
}

/// What happened on the table during one stroke.
#[derive(Default)]
struct Played {
    first: Option<usize>,
    gone: Vec<usize>,
    /// some ball reached a cushion after the first contact
    rail: bool,
    /// object balls that reached a cushion at any time
    railed: Vec<usize>,
    frames: Vec<Vec<i32>>,
}

#[derive(Clone)]
pub struct Pool {
    mode: Mode,
    seats: usize,
    world: World,
    turn: usize,
    starter: usize,
    frames: [u32; 2],
    need: u32,
    best: u32,
    breaking: bool,
    hand: Hand,
    /// 8-ball: the side that has the solids, once decided
    solids: Option<usize>,
    /// 9-ball: fouls in a row, push-out offered / just played
    fouls: [u32; 2],
    can_push: bool,
    /// the player to shoot may hand the turn back
    can_pass: bool,
    on: On,
    score: [u32; 2],
    run: u32,
    /// snooker points or balls potted over the whole match
    total: [u32; 2],
    shots: u32,
    frame_shots: u32,
    winner: Option<usize>,
    draw: bool,
    note: String,
    guide: bool,
    rng: Rng,
}

fn value_of(reds: usize, i: usize) -> u32 {
    if i <= reds {
        1
    } else {
        (i - reds) as u32 + 1
    }
}

/// Where a snooker colour of `value` (2 yellow .. 7 black) is spotted.
fn spot(value: u32) -> (f64, f64) {
    match value {
        2 => (W / 2.0 + D_R, BAULK),
        3 => (W / 2.0 - D_R, BAULK),
        4 => (W / 2.0, BAULK),
        5 => (W / 2.0, H / 2.0),
        6 => (W / 2.0, FOOT),
        _ => (W / 2.0, 182.0),
    }
}

impl Pool {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let mode = match cfg.get("mode").and_then(|x| x.as_str()) {
            Some("nine") => Mode::Nine,
            Some("snooker") => Mode::Snooker(15),
            Some("sixred") => Mode::Snooker(6),
            _ => Mode::Eight,
        };
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2) as usize;
        if seats != 2 && seats != 4 {
            return Err("Cue games need 2 or 4 players".into());
        }
        let best = super::opt_i64(cfg, "boards", 1);
        if ![1, 3, 5].contains(&best) {
            return Err("Best of 1, 3 or 5".into());
        }
        let snooker = matches!(mode, Mode::Snooker(_));
        let r = if snooker { 17.0 } else { 22.0 };
        let (corner, side, out) = if snooker {
            (37.0, 40.0, 12.0)
        } else {
            (48.0, 50.0, 14.0)
        };
        let world = World {
            bodies: vec![],
            w: W,
            h: H,
            friction: FRICTION,
            e_body: 0.95,
            e_wall: 0.78,
            pockets: vec![
                (0.0, 0.0, corner),
                (W, 0.0, corner),
                (-out, H / 2.0, side),
                (W + out, H / 2.0, side),
                (0.0, H, corner),
                (W, H, corner),
            ],
        };
        let mut p = Pool {
            mode,
            seats,
            world,
            turn: 0,
            starter: 0,
            frames: [0, 0],
            need: best as u32 / 2 + 1,
            best: best as u32,
            breaking: true,
            hand: Hand::Kitchen,
            solids: None,
            fouls: [0, 0],
            can_push: false,
            can_pass: false,
            on: On::Red,
            score: [0, 0],
            run: 0,
            total: [0, 0],
            shots: 0,
            frame_shots: 0,
            winner: None,
            draw: false,
            note: String::new(),
            guide: cfg["opts"]["guide"].as_bool().unwrap_or(true),
            rng: Rng::new(super::seed(cfg)),
        };
        p.rack(r);
        Ok(p)
    }

    fn radius(&self) -> f64 {
        self.world.bodies[CUE].r
    }

    /// Sets up a new frame.
    fn rack(&mut self, r: f64) {
        let d = 2.0 * r + 0.3;
        let row = d * 0.867;
        let ball = |x: f64, y: f64| Body::new(x, y, r, 1.0);
        let mut bodies = vec![ball(W / 2.0, HEAD)];
        match self.mode {
            Mode::Eight => {
                // 14 balls shuffled round the 8; one of each group in the back corners
                let mut order: Vec<usize> = (1..=15).filter(|&n| n != 8).collect();
                for k in (1..order.len()).rev() {
                    order.swap(k, self.rng.below(k + 1));
                }
                let solid = order.iter().position(|&n| n < 8).unwrap_or(0);
                let first = order.remove(solid);
                let stripe = order.iter().position(|&n| n > 8).unwrap_or(0);
                let last = order.remove(stripe);
                let mut place = [(0.0, 0.0); 16];
                let mut slot = 0;
                for i in 0..5 {
                    for j in 0..=i {
                        let n = match slot {
                            4 => 8,
                            10 => first,
                            14 => last,
                            _ => order.pop().unwrap_or(1),
                        };
                        place[n] = (
                            W / 2.0 + (j as f64 - i as f64 / 2.0) * d,
                            FOOT - i as f64 * row,
                        );
                        slot += 1;
                    }
                }
                bodies.extend(place.iter().skip(1).map(|&(x, y)| ball(x, y)));
            }
            Mode::Nine => {
                // diamond 1-2-3-2-1: the one in front, the nine in the middle
                let mut order: Vec<usize> = (2..=8).collect();
                for k in (1..order.len()).rev() {
                    order.swap(k, self.rng.below(k + 1));
                }
                let mut place = [(0.0, 0.0); 10];
                let mut slot = 0;
                for (i, &count) in [1, 2, 3, 2, 1].iter().enumerate() {
                    for j in 0..count {
                        let n = match slot {
                            0 => 1,
                            4 => 9,
                            _ => order.pop().unwrap_or(2),
                        };
                        place[n] = (
                            W / 2.0 + (j as f64 - (count - 1) as f64 / 2.0) * d,
                            FOOT - i as f64 * row,
                        );
                        slot += 1;
                    }
                }
                bodies.extend(place.iter().skip(1).map(|&(x, y)| ball(x, y)));
            }
            Mode::Snooker(reds) => {
                bodies[CUE] = ball(W / 2.0 + 60.0, BAULK + 60.0);
                let rows = if reds == 15 { 5 } else { 3 };
                let apex = FOOT - 2.0 * r - 1.0;
                for i in 0..rows {
                    for j in 0..=i {
                        bodies.push(ball(
                            W / 2.0 + (j as f64 - i as f64 / 2.0) * d,
                            apex - i as f64 * row,
                        ));
                    }
                }
                for v in 2..=7 {
                    let (x, y) = spot(v);
                    bodies.push(ball(x, y));
                }
            }
        }
        self.world.bodies = bodies;
        self.breaking = true;
        self.hand = if matches!(self.mode, Mode::Snooker(_)) {
            Hand::D
        } else {
            Hand::Kitchen
        };
        self.solids = None;
        self.fouls = [0, 0];
        self.can_push = false;
        self.can_pass = false;
        self.on = On::Red;
        self.score = [0, 0];
        self.run = 0;
        self.frame_shots = 0;
    }

    fn side(seat: usize) -> usize {
        seat % 2
    }

    fn is_on(&self, i: usize) -> bool {
        self.world.bodies[i].on
    }

    fn reds_left(&self) -> usize {
        match self.mode {
            Mode::Snooker(reds) => (1..=reds).filter(|&i| self.is_on(i)).count(),
            _ => 0,
        }
    }

    /// 8-ball balls of a side still on the table; None while the table is open.
    fn group(&self, side: usize) -> Option<Vec<usize>> {
        let s = self.solids?;
        let range = if s == side { 1..=7 } else { 9..=15 };
        Some(range.filter(|&i| self.is_on(i)).collect())
    }

    fn on_the_eight(&self, side: usize) -> bool {
        self.mode == Mode::Eight && !self.breaking && self.group(side).is_some_and(|g| g.is_empty())
    }

    /// Balls the shooter may hit first.
    fn targets(&self, side: usize) -> Vec<usize> {
        let all = || (1..self.world.bodies.len()).filter(|&i| self.is_on(i));
        match self.mode {
            Mode::Eight => match self.group(side) {
                Some(g) if g.is_empty() => vec![8],
                Some(g) => g,
                None => all().filter(|&i| i != 8).collect(),
            },
            Mode::Nine => all().take(1).collect(),
            Mode::Snooker(reds) => match self.on {
                On::Red => all().filter(|&i| i <= reds).collect(),
                On::Colour => all().filter(|&i| i > reds).collect(),
                On::Seq(v) => all()
                    .filter(|&i| value_of(reds, i) == v && i > reds)
                    .collect(),
            },
        }
    }

    /// May the cue ball be put here?
    fn can_place(&self, x: f64, y: f64) -> bool {
        let r = self.radius();
        if !(r..=W - r).contains(&x) || !(r..=H - r).contains(&y) {
            return false;
        }
        let region = match self.hand {
            Hand::No => false,
            Hand::Kitchen => y >= HEAD,
            Hand::Anywhere => true,
            Hand::D => y >= BAULK && (x - W / 2.0).powi(2) + (y - BAULK).powi(2) <= D_R * D_R,
        };
        region
            && self
                .world
                .bodies
                .iter()
                .skip(1)
                .all(|b| !b.on || (b.x - x).powi(2) + (b.y - y).powi(2) >= (2.0 * r).powi(2))
    }

    /// A free resting place for the cue ball inside the region of the ball in hand.
    fn any_place(&mut self) -> Option<(f64, f64)> {
        let (top, bottom) = match self.hand {
            Hand::No => return None,
            Hand::Kitchen => (HEAD, H),
            Hand::D => (BAULK, BAULK + D_R),
            Hand::Anywhere => (0.0, H),
        };
        for _ in 0..600 {
            let x = self.rng.next() * W;
            let y = top + self.rng.next() * (bottom - top);
            if self.can_place(x, y) {
                return Some((x, y));
            }
        }
        None
    }

    fn check(&self, shot: &Shot) -> Result<(), String> {
        if !shot.angle.is_finite()
            || !(0.02..=1.0).contains(&shot.power)
            || !(-1.0..=1.0).contains(&shot.follow)
            || !(-1.0..=1.0).contains(&shot.side)
        {
            return Err("bad shot".into());
        }
        match shot.place {
            Some(_) if self.hand == Hand::No => return Err("The cue ball stays there".into()),
            Some((x, y)) if !self.can_place(x, y) => {
                return Err("The cue ball cannot go there".into())
            }
            None if !self.is_on(CUE) => return Err("Place the cue ball first".into()),
            _ => {}
        }
        if shot.push && !self.can_push {
            return Err("Push out is only allowed right after the break".into());
        }
        if self.on_the_eight(Self::side(self.turn)) && shot.call.is_none_or(|c| c > 5) {
            return Err("Tap a pocket to call the 8".into());
        }
        Ok(())
    }

    /// Strikes the cue ball and runs the table until everything rests.
    fn play(&mut self, shot: &Shot, record: bool) -> Played {
        if let Some((x, y)) = shot.place {
            let c = &mut self.world.bodies[CUE];
            (c.x, c.y, c.on) = (x, y, true);
        }
        let speed = MIN_SPEED + shot.power * SPAN_SPEED;
        let c = &mut self.world.bodies[CUE];
        (c.vx, c.vy) = (shot.angle.cos() * speed, shot.angle.sin() * speed);
        let mut out = Played::default();
        if record {
            out.frames.push(self.world.snapshot());
        }
        let mut side = shot.side;
        let mut spin = (0.0, 0.0);
        let mut spin_left = 0;
        let mut hits: Vec<Hit> = vec![];
        let mut tick = 0u32;
        while tick < (20.0 / DT) as u32 && (spin_left > 0 || self.world.moving()) {
            let c = &self.world.bodies[CUE];
            let before = (c.vx, c.vy);
            hits.clear();
            self.world.step_with(&mut out.gone, &mut |h| hits.push(h));
            tick += 1;
            for &h in &hits {
                match h {
                    Hit::Balls(a, b) => {
                        if a == CUE && out.first.is_none() {
                            out.first = Some(b);
                            spin = (
                                before.0 * shot.follow * 0.55 / SPIN_TICKS as f64,
                                before.1 * shot.follow * 0.55 / SPIN_TICKS as f64,
                            );
                            spin_left = SPIN_TICKS;
                        }
                    }
                    Hit::Wall(i, nx, ny) => {
                        if i != CUE && !out.railed.contains(&i) {
                            out.railed.push(i);
                        }
                        out.rail |= out.first.is_some();
                        if i == CUE && side != 0.0 {
                            let c = &mut self.world.bodies[CUE];
                            let push = side * 0.35 * (c.vx * nx + c.vy * ny).abs();
                            c.vx += ny * push;
                            c.vy -= nx * push;
                            side *= 0.5;
                        }
                    }
                }
            }
            if spin_left > 0 {
                spin_left -= 1;
                let c = &mut self.world.bodies[CUE];
                if c.on {
                    c.vx += spin.0;
                    c.vy += spin.1;
                }
            }
            if record && tick.is_multiple_of(FRAME_TICKS) {
                out.frames.push(self.world.snapshot());
            }
        }
        for b in &mut self.world.bodies {
            b.vx = 0.0;
            b.vy = 0.0;
        }
        if record {
            out.frames.push(self.world.snapshot());
        }
        out
    }

    /// Puts an object ball on `(x, y)`, or as near behind it as there is room.
    fn put(&mut self, i: usize, x: f64, y: f64) {
        let r = self.radius();
        for k in 0..200 {
            let off = ((k + 1) / 2) as f64 * r * if k % 2 == 0 { 1.0 } else { -1.0 };
            let (px, py) = (x, (y + off).clamp(r, H - r));
            if self.free(i, px, py) {
                let b = &mut self.world.bodies[i];
                (b.x, b.y, b.on) = (px, py, true);
                return;
            }
        }
        let b = &mut self.world.bodies[i];
        (b.x, b.y, b.on) = (x, y, true);
    }

    fn free(&self, i: usize, x: f64, y: f64) -> bool {
        let r = self.radius();
        self.world.bodies.iter().enumerate().all(|(j, b)| {
            j == i || !b.on || (b.x - x).powi(2) + (b.y - y).powi(2) >= (2.0 * r).powi(2)
        })
    }

    /// Snooker colours go back to their own spot, or to the highest free one.
    fn respot_colour(&mut self, reds: usize, i: usize) {
        let own = value_of(reds, i);
        let at = std::iter::once(own)
            .chain((2..=7).rev())
            .map(spot)
            .find(|&(x, y)| self.free(i, x, y))
            .unwrap_or_else(|| spot(own));
        self.put(i, at.0, at.1);
    }

    fn name(&self, side: usize) -> &'static str {
        ["Player 1", "Player 2"][side]
    }

    fn frame_to(&mut self, side: usize, why: &str) {
        self.frames[side] += 1;
        self.note = format!("{why}: frame to {}", self.name(side));
        if self.frames[side] >= self.need {
            self.winner = Some(side);
        }
    }

    /// 8-ball; returns (shooter goes on, side that takes the frame).
    fn eight(&mut self, side: usize, shot: &Shot, p: &Played) -> (bool, Option<(usize, String)>) {
        let scratch = p.gone.contains(&CUE);
        let potted: Vec<usize> = p.gone.iter().copied().filter(|&i| i != CUE).collect();
        if self.breaking {
            if potted.is_empty() && p.railed.len() < 4 && !scratch {
                let r = self.radius();
                self.rack(r);
                self.note = "Illegal break: racked again".into();
                return (false, None);
            }
            self.breaking = false;
            if potted.contains(&8) {
                self.put(8, W / 2.0, FOOT);
                self.note = "8 on the break: spotted again".into();
            }
            if scratch {
                self.hand = Hand::Kitchen;
                self.note = "Scratch: ball in hand behind the line".into();
                return (false, None);
            }
            return (!potted.is_empty(), None);
        }
        // what was "on" before the balls of this shot left the table
        let mine = self.solids.map(|s| if s == side { 1..=7 } else { 9..=15 });
        let on_eight = mine
            .as_ref()
            .is_some_and(|m| m.clone().all(|i| !self.is_on(i) && !potted.contains(&i)));
        let wrong = match (p.first, &mine) {
            (None, _) => true,
            (Some(f), _) if on_eight => f != 8,
            (Some(f), Some(m)) => !m.contains(&f),
            (Some(f), None) => f == 8,
        };
        let foul = scratch || wrong || (potted.is_empty() && !p.rail);
        if potted.contains(&8) {
            let b = &self.world.bodies[8];
            let into = (0..6).min_by(|&a, &c| {
                let d = |k: usize| {
                    let (x, y, _) = self.world.pockets[k];
                    (b.x - x).powi(2) + (b.y - y).powi(2)
                };
                d(a).total_cmp(&d(c))
            });
            return if on_eight && !foul && into == shot.call {
                (false, Some((side, "8 in the called pocket".into())))
            } else {
                (false, Some((1 - side, "8 potted illegally".into())))
            };
        }
        if foul {
            self.hand = Hand::Anywhere;
            self.note = if scratch {
                "Scratch: ball in hand"
            } else if p.first.is_none() {
                "No ball hit: ball in hand"
            } else if wrong {
                "Wrong ball first: ball in hand"
            } else {
                "No cushion: ball in hand"
            }
            .into();
            return (false, None);
        }
        match self.solids {
            None => {
                if let Some(&b) = potted.first() {
                    let solids = if b < 8 { side } else { 1 - side };
                    self.solids = Some(solids);
                    self.note = format!(
                        "{} has the {}",
                        self.name(side),
                        if b < 8 { "solids" } else { "stripes" }
                    );
                }
                (!potted.is_empty(), None)
            }
            Some(_) => (
                mine.is_some_and(|m| potted.iter().any(|i| m.contains(i))),
                None,
            ),
        }
    }

    fn nine(&mut self, side: usize, shot: &Shot, p: &Played) -> (bool, Option<(usize, String)>) {
        let scratch = p.gone.contains(&CUE);
        let potted: Vec<usize> = p.gone.iter().copied().filter(|&i| i != CUE).collect();
        let low = (1..10).find(|&i| self.is_on(i) || potted.contains(&i));
        let broke = self.breaking;
        self.breaking = false;
        self.can_push = false;
        let foul = scratch || (!shot.push && (p.first != low || (potted.is_empty() && !p.rail)));
        if foul {
            if potted.contains(&9) {
                self.put(9, W / 2.0, FOOT);
            }
            self.hand = Hand::Anywhere;
            self.fouls[side] += 1;
            if self.fouls[side] >= 3 {
                return (false, Some((1 - side, "Three fouls".into())));
            }
            self.note = if self.fouls[side] == 2 {
                "Foul: ball in hand. One more foul loses the frame"
            } else {
                "Foul: ball in hand"
            }
            .into();
            return (false, None);
        }
        self.fouls[side] = 0;
        if shot.push {
            if potted.contains(&9) {
                self.put(9, W / 2.0, FOOT);
            }
            self.can_pass = true;
            self.note = "Push out: play it or hand it back".into();
            return (false, None);
        }
        if potted.contains(&9) {
            return (false, Some((side, "9 ball potted".into())));
        }
        self.can_push = broke;
        (!potted.is_empty(), None)
    }

    fn snooker(&mut self, reds: usize, side: usize, p: &Played) -> (bool, Option<(usize, String)>) {
        let scratch = p.gone.contains(&CUE);
        let potted: Vec<usize> = p.gone.iter().copied().filter(|&i| i != CUE).collect();
        self.breaking = false;
        let val = |i: usize| value_of(reds, i);
        let red = |i: usize| i <= reds;
        let first_ok = p.first.is_some_and(|f| match self.on {
            On::Red => red(f),
            On::Colour => !red(f),
            On::Seq(v) => !red(f) && val(f) == v,
        });
        let pots_ok = match self.on {
            On::Red => potted.iter().all(|&i| red(i)),
            // the colour hit first is the nominated one
            On::Colour => potted.iter().all(|&i| Some(i) == p.first),
            On::Seq(v) => potted.iter().all(|&i| !red(i) && val(i) == v),
        };
        let black_only = self.on == On::Seq(7);
        if scratch || !first_ok || !pots_ok {
            let on_value = match self.on {
                On::Red => 1,
                On::Colour => 4,
                On::Seq(v) => v,
            };
            let pts = potted
                .iter()
                .copied()
                .chain(p.first)
                .map(val)
                .fold(on_value.max(4), u32::max);
            self.score[1 - side] += pts;
            self.total[1 - side] += pts;
            for &i in potted.iter().filter(|&&i| !red(i)) {
                self.respot_colour(reds, i);
            }
            self.note = format!("Foul: {pts} points to {}", self.name(1 - side));
            if black_only {
                return (false, self.black_done());
            }
            self.on = if self.reds_left() > 0 {
                On::Red
            } else {
                match self.on {
                    On::Seq(v) => On::Seq(v),
                    _ => On::Seq(2),
                }
            };
            if scratch {
                self.hand = Hand::D;
            }
            self.can_pass = true;
            return (false, None);
        }
        let got: u32 = potted.iter().copied().map(val).sum();
        self.score[side] += got;
        self.total[side] += got;
        let scored = got > 0;
        match self.on {
            On::Red => {
                self.on = if scored {
                    On::Colour
                } else if self.reds_left() > 0 {
                    On::Red
                } else {
                    On::Seq(2)
                };
            }
            On::Colour => {
                for &i in &potted {
                    self.respot_colour(reds, i);
                }
                self.on = if self.reds_left() > 0 {
                    On::Red
                } else {
                    On::Seq(2)
                };
            }
            On::Seq(v) => {
                if scored {
                    if v == 7 {
                        return (false, self.black_done());
                    }
                    self.on = On::Seq(v + 1);
                }
            }
        }
        if scored {
            self.run += got;
            self.note = format!("Break {}", self.run);
        }
        (scored, None)
    }

    /// The black decides the frame; level scores bring it back.
    fn black_done(&mut self) -> Option<(usize, String)> {
        if self.score[0] != self.score[1] {
            let w = usize::from(self.score[1] > self.score[0]);
            return Some((w, format!("{} – {}", self.score[0], self.score[1])));
        }
        let black = self.world.bodies.len() - 1;
        let (x, y) = spot(7);
        self.world.bodies[CUE].on = false;
        self.put(black, x, y);
        self.hand = Hand::D;
        self.on = On::Seq(7);
        self.note = "Level: black spotted again".into();
        None
    }

    fn shoot(&mut self, seat: usize, shot: Shot, record: bool) -> Played {
        let side = Self::side(seat);
        self.hand = Hand::No;
        self.can_pass = false;
        self.note.clear();
        self.shots += 1;
        self.frame_shots += 1;
        let p = self.play(&shot, record);
        let (again, over) = match self.mode {
            Mode::Eight => self.eight(side, &shot, &p),
            Mode::Nine => self.nine(side, &shot, &p),
            Mode::Snooker(reds) => self.snooker(reds, side, &p),
        };
        if !matches!(self.mode, Mode::Snooker(_)) {
            self.total[side] += p.gone.iter().filter(|&&i| i != CUE).count() as u32;
        }
        if !again {
            self.run = 0;
        }
        // a frame that never ends is settled
        let over = over.or_else(|| {
            (self.frame_shots >= 400).then(|| {
                let w = usize::from(self.score[1] > self.score[0]);
                (w, "Long frame".into())
            })
        });
        match over {
            Some((w, why)) => {
                self.frame_to(w, &why);
                if self.winner.is_none() {
                    let note = self.note.clone();
                    self.starter = (self.starter + 1) % self.seats;
                    let r = self.radius();
                    self.rack(r);
                    self.note = note;
                    self.turn = self.starter;
                }
            }
            None => {
                if self.frame_shots == 0 {
                    // re-racked after an illegal break: the other side breaks
                    self.starter = (seat + 1) % self.seats;
                    self.turn = self.starter;
                } else if !again {
                    self.turn = (seat + 1) % self.seats;
                }
                if !self.is_on(CUE) && self.hand == Hand::No {
                    self.hand = Hand::Anywhere;
                }
            }
        }
        if self.winner.is_none() && self.shots >= 1500 {
            self.draw = true;
        }
        p
    }

    // ------------------------------------------------------------------------------------- bot

    /// Is the straight path of a ball from `a` to `b` free, ignoring `skip`?
    fn clear(&self, a: (f64, f64), b: (f64, f64), skip: &[usize]) -> bool {
        let r = self.radius();
        let (dx, dy) = (b.0 - a.0, b.1 - a.1);
        let len2 = (dx * dx + dy * dy).max(1.0);
        self.world.bodies.iter().enumerate().all(|(i, o)| {
            if !o.on || skip.contains(&i) {
                return true;
            }
            let k = (((o.x - a.0) * dx + (o.y - a.1) * dy) / len2).clamp(0.0, 1.0);
            let (px, py) = (a.0 + dx * k - o.x, a.1 + dy * k - o.y);
            px * px + py * py >= (1.96 * r).powi(2)
        })
    }

    /// Pots that look possible, best first.
    fn candidates(&self, side: usize) -> Vec<(f64, Shot)> {
        let r = self.radius();
        let mut out = vec![];
        let in_hand = self.hand != Hand::No;
        for i in self.targets(side) {
            let o = &self.world.bodies[i];
            for (k, &(px, py, _)) in self.world.pockets.iter().enumerate() {
                let (px, py) = (px.clamp(8.0, W - 8.0), py.clamp(8.0, H - 8.0));
                let (dx, dy) = (px - o.x, py - o.y);
                let to_pocket = (dx * dx + dy * dy).sqrt().max(1.0);
                let (ux, uy) = (dx / to_pocket, dy / to_pocket);
                if !self.clear((o.x, o.y), (px, py), &[CUE, i]) {
                    continue;
                }
                let ghost = (o.x - ux * 2.0 * r, o.y - uy * 2.0 * r);
                // where the cue ball starts from
                let from = if in_hand {
                    [220.0, 120.0, 420.0, 700.0]
                        .iter()
                        .map(|&d| (ghost.0 - ux * d, ghost.1 - uy * d))
                        .find(|&(x, y)| self.can_place(x, y))
                } else {
                    None
                };
                let start = match from {
                    Some(p) => p,
                    None if self.is_on(CUE) => (self.world.bodies[CUE].x, self.world.bodies[CUE].y),
                    None => continue,
                };
                let (ax, ay) = (ghost.0 - start.0, ghost.1 - start.1);
                let reach = (ax * ax + ay * ay).sqrt().max(1.0);
                let cut = (ax * ux + ay * uy) / reach;
                if cut < 0.25 || !self.clear(start, ghost, &[CUE, i]) {
                    continue;
                }
                let at_hit = (2.0 * FRICTION * to_pocket).sqrt() / (cut * 0.97) + 220.0;
                let speed = (at_hit * at_hit + 2.0 * FRICTION * reach).sqrt();
                let mut shot = Shot::new(
                    ay.atan2(ax),
                    ((speed - MIN_SPEED) / SPAN_SPEED).clamp(0.08, 1.0),
                );
                shot.place = from;
                shot.call = Some(k);
                out.push((cut - (reach + to_pocket) / 3000.0, shot));
            }
        }
        out.sort_by(|a, b| b.0.total_cmp(&a.0));
        out
    }

    /// A stroke at a legal ball without looking for a pocket.
    fn safety(&mut self, side: usize) -> Shot {
        let targets = self.targets(side);
        let place = match self.is_on(CUE) {
            true => None,
            false => self.any_place(),
        };
        let start = place.unwrap_or((self.world.bodies[CUE].x, self.world.bodies[CUE].y));
        let mut angle = self.rng.next() * std::f64::consts::TAU;
        if !targets.is_empty() {
            let i = targets[self.rng.below(targets.len())];
            let o = &self.world.bodies[i];
            if self.clear(start, (o.x, o.y), &[CUE, i]) {
                let thin = (self.rng.next() - 0.5) * 2.0;
                let d = ((o.x - start.0).powi(2) + (o.y - start.1).powi(2))
                    .sqrt()
                    .max(1.0);
                angle = (o.y - start.1).atan2(o.x - start.0)
                    + thin * (1.6 * self.radius() / d).min(1.0);
            }
        }
        let mut shot = Shot::new(angle, 0.25 + self.rng.next() * 0.4);
        shot.place = place;
        shot.call = Some(0);
        shot
    }

    /// How good a stroke turns out for `side`.
    fn value(&self, side: usize, shot: &Shot, plan: bool) -> f64 {
        let mut t = self.clone();
        let seat = t.turn;
        let before = (t.frames, t.score);
        let shots = t.frame_shots;
        t.shoot(seat, *shot, false);
        if t.frames[side] > before.0[side] {
            return 1000.0;
        }
        if t.frames[1 - side] > before.0[1 - side] {
            return -1000.0;
        }
        if t.frame_shots <= shots {
            return -20.0;
        }
        if t.turn == seat {
            let mut v = 40.0 + 3.0 * (t.score[side] as f64 - before.1[side] as f64);
            if plan {
                // leave the cue ball well for the next one
                v += t.candidates(side).first().map_or(-10.0, |c| 15.0 * c.0);
            }
            v
        } else if t.hand != Hand::No || t.score[1 - side] > before.1[1 - side] {
            -60.0
        } else {
            // a miss: worse the easier it is for the other side
            -t.candidates(1 - side).first().map_or(0.0, |c| 10.0 * c.0)
        }
    }

    fn pick(&mut self, level: u8) -> Shot {
        let side = Self::side(self.turn);
        let wobble = match level {
            1 => 0.035,
            2 => 0.008,
            _ => 0.0012,
        };
        let mut shot = if self.breaking && !matches!(self.mode, Mode::Snooker(_)) {
            // into the front ball, full power
            let o = &self.world.bodies[if self.mode == Mode::Nine { 1 } else { 0 }];
            let apex_y = if self.mode == Mode::Nine { o.y } else { FOOT };
            let x = W / 2.0 + (self.rng.next() - 0.5) * 300.0;
            let place = self.can_place(x, HEAD + 100.0).then_some((x, HEAD + 100.0));
            let start = place.unwrap_or((self.world.bodies[CUE].x, self.world.bodies[CUE].y));
            let mut s = Shot::new((apex_y - start.1).atan2(W / 2.0 - start.0), 1.0);
            s.place = place;
            s
        } else {
            let found = self.candidates(side);
            if level == 1 {
                if found.is_empty() {
                    self.safety(side)
                } else {
                    let k = self.rng.below(found.len().min(5));
                    found[k].1
                }
            } else {
                let (n, spins, extra): (usize, &[f64], usize) = if level == 2 {
                    (6, &[0.0], 6)
                } else {
                    (12, &[0.0, -0.7, 0.6], 16)
                };
                let mut best: Option<(f64, Shot)> = None;
                for c in found.into_iter().take(n) {
                    for &f in spins {
                        let mut s = c.1;
                        s.follow = f;
                        let v = self.value(side, &s, level > 2) + c.0;
                        if best.as_ref().is_none_or(|b| v > b.0) {
                            best = Some((v, s));
                        }
                    }
                }
                // no good pot: look for a safe stroke
                if best.as_ref().is_none_or(|b| b.0 < 20.0) {
                    for _ in 0..extra {
                        let s = self.safety(side);
                        let v = self.value(side, &s, false);
                        if best.as_ref().is_none_or(|b| v > b.0) {
                            best = Some((v, s));
                        }
                    }
                }
                match best {
                    Some(b) => b.1,
                    None => self.safety(side),
                }
            }
        };
        shot.angle += (self.rng.next() - 0.5) * 2.0 * wobble;
        if level == 1 {
            shot.power = (shot.power + (self.rng.next() - 0.5) * 0.2).clamp(0.08, 1.0);
        }
        if !self.is_on(CUE) && shot.place.is_none() {
            shot.place = self.any_place();
        }
        if self.on_the_eight(side) && shot.call.is_none() {
            shot.call = Some(0);
        }
        shot
    }
}

impl Engine for Pool {
    fn id(&self) -> &'static str {
        "pool"
    }
    fn seats(&self) -> usize {
        self.seats
    }
    fn current(&self) -> Option<usize> {
        (self.winner.is_none() && !self.draw).then_some(self.turn)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        match a.get("t").and_then(|x| x.as_str()) {
            Some("pass") => {
                if !self.can_pass {
                    return Err("You have to play this one".into());
                }
                self.can_pass = false;
                self.turn = (seat + self.seats - 1) % self.seats;
                self.note = "Turn handed back".into();
                Ok(vec![json!({"e": "pass", "seat": seat})])
            }
            Some("shoot") => {
                let num = |k: &str| a.get(k).and_then(|x| x.as_f64());
                let place = match (num("x"), num("y")) {
                    (Some(x), Some(y)) => Some((x, y)),
                    _ => None,
                };
                let shot = Shot {
                    angle: num("a").ok_or("bad shot")?,
                    power: num("p").ok_or("bad shot")?,
                    follow: num("f").unwrap_or(0.0),
                    side: num("e").unwrap_or(0.0),
                    place,
                    call: a.get("call").and_then(|x| x.as_u64()).map(|c| c as usize),
                    push: a.get("push").and_then(|x| x.as_bool()).unwrap_or(false),
                };
                self.check(&shot)?;
                let balls = self.world.bodies.len();
                let p = self.shoot(seat, shot, true);
                Ok(vec![
                    json!({"e": "shot", "seat": seat, "frames": p.frames, "balls": balls,
                               "potted": p.gone.iter().filter(|&&i| i != CUE).count(),
                               "scratch": p.gone.contains(&CUE)}),
                ])
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, _seat: i32) -> Value {
        let side = Self::side(self.turn);
        let mode = match self.mode {
            Mode::Eight => "eight",
            Mode::Nine => "nine",
            Mode::Snooker(15) => "snooker",
            Mode::Snooker(_) => "sixred",
        };
        let reds = match self.mode {
            Mode::Snooker(n) => n,
            _ => 0,
        };
        let on = match self.on {
            On::Red => "red",
            On::Colour => "colour",
            On::Seq(v) => ["", "", "yellow", "green", "brown", "blue", "pink", "black"][v as usize],
        };
        let hand = match self.hand {
            Hand::No => "no",
            Hand::Kitchen => "kitchen",
            Hand::Anywhere => "anywhere",
            Hand::D => "d",
        };
        json!({"game": "pool", "mode": mode, "seats": self.seats, "teams": self.seats == 4,
               "balls": self.world.snapshot(), "r": self.radius(), "reds": reds,
               "targets": self.targets(side), "hand": hand, "on": on,
               "solids": self.solids, "need_call": self.on_the_eight(side),
               "can_push": self.can_push, "can_pass": self.can_pass,
               "frames": self.frames, "need": self.need, "best": self.best,
               "score": self.score, "run": self.run, "guide": self.guide,
               "note": self.note, "shots": self.shots, "turn": self.current(),
               "winner": self.winner, "over": self.current().is_none(), "draw": self.draw})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        self.current()?;
        // a bot that sees no pot hands a bad position back
        if self.can_pass && level > 1 && self.candidates(Self::side(self.turn)).is_empty() {
            return Some(json!({"t": "pass"}));
        }
        let s = self.pick(level);
        let mut a = json!({"t": "shoot", "a": s.angle, "p": s.power, "f": s.follow, "e": s.side});
        if let Some((x, y)) = s.place {
            a["x"] = json!(x);
            a["y"] = json!(y);
        }
        if let Some(c) = s.call {
            a["call"] = json!(c);
        }
        Some(a)
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let mut v: Vec<&str> = vec!["Drag to aim, set spin, pull the power bar and let go"];
        v.extend(match self.mode {
            Mode::Eight => [
                "Pot your group (solids or stripes), then the 8",
                "Call the pocket of the 8; potting it early loses",
                "Foul: the other player gets ball in hand",
            ],
            Mode::Nine => [
                "Always hit the lowest ball first",
                "Pot the 9 on a legal shot to win",
                "Push out after the break; three fouls lose",
            ],
            Mode::Snooker(_) => [
                "Red, then any colour; reds stay down",
                "Then the colours in order, up to the black",
                "Foul: at least 4 points to the other player",
            ],
        });
        let mut v: Vec<String> = v.iter().map(|s| s.to_string()).collect();
        v.push(format!("Best of {} frame(s)", self.best));
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let side = Self::side(seat);
        json!({"won": u8::from(self.winner == Some(side)), "points": self.total[side]})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(mode: &str, seed: u64) -> Pool {
        Pool::new(&json!({"seats": 2, "seed": seed, "mode": mode})).unwrap()
    }

    fn only(e: &mut Pool, keep: &[usize]) {
        for i in 1..e.world.bodies.len() {
            e.world.bodies[i].on = keep.contains(&i);
        }
        e.breaking = false;
        e.hand = Hand::No;
    }

    fn at(e: &mut Pool, i: usize, x: f64, y: f64) {
        let b = &mut e.world.bodies[i];
        (b.x, b.y, b.on) = (x, y, true);
    }

    fn played(first: usize, gone: &[usize]) -> Played {
        Played {
            first: Some(first),
            gone: gone.to_vec(),
            rail: true,
            ..Played::default()
        }
    }

    #[test]
    fn racks_are_tidy_for_every_game() {
        for (mode, balls) in [("eight", 16), ("nine", 10), ("snooker", 22), ("sixred", 13)] {
            let e = g(mode, 3);
            let b = &e.world.bodies;
            assert_eq!(b.len(), balls, "{mode}");
            for i in 0..b.len() {
                for j in i + 1..b.len() {
                    let d = ((b[i].x - b[j].x).powi(2) + (b[i].y - b[j].y).powi(2)).sqrt();
                    assert!(d >= 2.0 * e.radius() - 0.01, "{mode} {i} {j} {d}");
                }
            }
        }
        assert!(Pool::new(&json!({"seats": 3})).is_err());
    }

    #[test]
    fn spin_changes_where_the_cue_ball_ends() {
        let end = |follow: f64| {
            let mut e = g("eight", 1);
            only(&mut e, &[1]);
            at(&mut e, CUE, 500.0, 1400.0);
            at(&mut e, 1, 500.0, 1000.0);
            let mut s = Shot::new(-std::f64::consts::FRAC_PI_2, 0.3);
            s.follow = follow;
            let p = e.play(&s, false);
            assert_eq!(p.first, Some(1));
            e.world.bodies[CUE].y
        };
        let (back, stun, top) = (end(-1.0), end(0.0), end(1.0));
        assert!(back > stun + 100.0, "{back} {stun}");
        assert!(top < stun - 100.0, "{top} {stun}");
    }

    #[test]
    fn side_spin_throws_the_rebound() {
        let end = |side: f64| {
            let mut e = g("eight", 1);
            only(&mut e, &[]);
            at(&mut e, CUE, 500.0, 400.0);
            let mut s = Shot::new(-std::f64::consts::FRAC_PI_2, 0.25);
            s.side = side;
            e.play(&s, false);
            e.world.bodies[CUE].x
        };
        assert!(end(1.0) > 550.0);
        assert!(end(-1.0) < 450.0);
        assert!((end(0.0) - 500.0).abs() < 1.0);
    }

    #[test]
    fn eight_ball_groups_fouls_and_the_black() {
        let mut e = g("eight", 1);
        only(&mut e, &[2, 8, 9, 10]);
        e.world.bodies[3].on = false;
        let s = Shot::new(0.0, 0.5);
        // wrong first ball with a group set
        e.solids = Some(0);
        assert!(!e.eight(0, &s, &played(9, &[])).0);
        assert_eq!(e.hand, Hand::Anywhere);
        e.hand = Hand::No;
        // the 8 before the group is cleared loses
        e.world.bodies[8].on = false;
        let over = e.eight(0, &s, &played(2, &[8])).1;
        assert_eq!(over.map(|o| o.0), Some(1));
        // cleared and called: wins; other pocket: loses
        only(&mut e, &[8, 9]);
        let pocket = e.world.pockets[0];
        at(&mut e, 8, pocket.0, pocket.1);
        e.world.bodies[8].on = false;
        let mut called = s;
        called.call = Some(0);
        assert_eq!(
            e.eight(0, &called, &played(8, &[8])).1.map(|o| o.0),
            Some(0)
        );
        called.call = Some(5);
        assert_eq!(
            e.eight(0, &called, &played(8, &[8])).1.map(|o| o.0),
            Some(1)
        );
    }

    #[test]
    fn nine_ball_lowest_first_three_fouls_and_push_out() {
        let mut e = g("nine", 1);
        only(&mut e, &[3, 5, 9]);
        let s = Shot::new(0.0, 0.5);
        assert!(e.nine(0, &s, &played(3, &[5])).0);
        for _ in 0..2 {
            assert!(e.nine(0, &s, &played(5, &[])).1.is_none());
        }
        assert_eq!(e.nine(0, &s, &played(5, &[])).1.map(|o| o.0), Some(1));
        // the nine off a legal shot wins
        let mut e = g("nine", 1);
        only(&mut e, &[1, 3, 5]);
        assert_eq!(e.nine(0, &s, &played(1, &[9])).1.map(|o| o.0), Some(0));
        // push out: no foul for missing, and the turn may be handed back
        e.breaking = true;
        assert!(e.nine(0, &s, &played(1, &[2])).0);
        assert!(e.can_push);
        let mut push = s;
        push.push = true;
        assert!(!e.nine(0, &push, &Played::default()).0);
        assert!(e.can_pass);
        e.turn = 1;
        assert!(e.act(1, &json!({"t": "pass"})).is_ok());
        assert_eq!(e.turn, 0);
    }

    #[test]
    fn snooker_scores_respots_and_penalises() {
        let mut e = g("sixred", 1);
        e.breaking = false;
        let (yellow, black) = (7, 12);
        e.world.bodies[1].on = false;
        assert!(e.snooker(6, 0, &played(1, &[1])).0);
        assert_eq!((e.on, e.score), (On::Colour, [1, 0]));
        e.world.bodies[black].on = false;
        assert!(e.snooker(6, 0, &played(black, &[black])).0);
        assert_eq!((e.on, e.score), (On::Red, [8, 0]));
        assert!(e.world.bodies[black].on);
        // hitting a colour when a red is on: at least 4 to the other side
        assert!(!e.snooker(6, 0, &played(yellow, &[])).0);
        assert_eq!(e.score, [8, 4]);
        // the black as a foul ball costs 7
        e.snooker(6, 1, &played(black, &[]));
        assert_eq!(e.score, [15, 4]);
        // colours in order, and the black ends the frame
        for i in 1..=6 {
            e.world.bodies[i].on = false;
        }
        e.on = On::Seq(2);
        for v in 2..=7u32 {
            let i = 5 + v as usize;
            e.world.bodies[i].on = false;
            let (_, over) = e.snooker(6, 0, &played(i, &[i]));
            assert_eq!(over.map(|o| o.0), (v == 7).then_some(0));
        }
    }

    #[test]
    fn bad_shots_leave_the_table_alone() {
        let mut e = g("eight", 1);
        let before = e.world.snapshot();
        for bad in [
            json!({"t": "shoot", "a": 0.0, "p": 7}),
            json!({"t": "shoot", "p": 0.5}),
            json!({"t": "shoot", "a": 0.0, "p": 0.5, "f": 3}),
            json!({"t": "shoot", "a": 0.0, "p": 0.5, "x": 500, "y": 900}),
            json!({"t": "shoot", "a": 0.0, "p": 0.5, "push": true}),
            json!({"t": "pass"}),
        ] {
            assert!(e.act(0, &bad).is_err(), "{bad}");
        }
        assert!(e
            .act(1, &json!({"t": "shoot", "a": 0.0, "p": 0.5}))
            .is_err());
        assert_eq!(before, e.world.snapshot());
    }

    #[test]
    fn the_bots_finish_every_game() {
        for (mode, level) in [("eight", 3), ("nine", 2), ("sixred", 3), ("eight", 1)] {
            let mut e = g(mode, 11);
            let mut n = 0;
            while e.current().is_some() && n < 1600 {
                let seat = e.current().unwrap();
                let a = e.ai(level).unwrap();
                e.act(seat, &a).unwrap_or_else(|x| panic!("{mode} {a} {x}"));
                n += 1;
            }
            println!(
                "{mode} L{level}: {n} shots, winner {:?} draw {}",
                e.winner, e.draw
            );
            assert!(e.winner.is_some(), "{mode} {n}");
        }
    }
}
