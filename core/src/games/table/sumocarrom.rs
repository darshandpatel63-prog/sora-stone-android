//! Sumo Carrom: carrom flicks on a board without pockets or walls. Coins pushed over the edge are
//! out, the board shrinks after every round, and the last player with a coin on it wins.
use super::Engine;
use crate::rng::Rng;
use crate::sim::{Body, World};
use serde_json::{json, Value};

const SIZE: f64 = 1000.0;
const C: f64 = SIZE / 2.0;
const COIN_R: f64 = 25.0;
const STRIKER_R: f64 = 33.0;
/// half the side of the board at the start and at its smallest
const HALF_START: f64 = 440.0;
const HALF_MIN: f64 = 210.0;
const STRIKER: usize = 0;
const FRAME_TICKS: u32 = 8;
const MAX_TICKS: u32 = 240 * 10;
const MAX_SHOTS: u32 = 400;

struct Shot {
    s: f64,
    angle: f64,
    power: f64,
}

pub struct SumoCarrom {
    seats: usize,
    coins: usize,
    world: World,
    half: f64,
    step: f64,
    max_chain: u32,
    chain: u32,
    turn: usize,
    shots: u32,
    knocked: Vec<u32>,
    winner: Option<usize>,
    draw: bool,
    note: String,
    guide: bool,
    rng: Rng,
}

/// Turns a point of the shooter's own frame (their line at the bottom) `q` quarter turns.
fn turn_point(mut x: f64, mut y: f64, q: usize) -> (f64, f64) {
    for _ in 0..q {
        (x, y) = (y, SIZE - x);
    }
    (x, y)
}

fn turn_dir(mut dx: f64, mut dy: f64, q: usize) -> (f64, f64) {
    for _ in 0..q {
        (dx, dy) = (dy, -dx);
    }
    (dx, dy)
}

fn off_board(b: &Body, half: f64) -> bool {
    (b.x - C).abs() > half || (b.y - C).abs() > half
}

/// A tight hexagonal cluster in the middle, colours going round so nobody starts better.
fn fresh_bodies(seats: usize, coins: usize) -> Vec<Body> {
    let step = 2.0 * COIN_R + 2.0;
    let mut spots = vec![];
    for row in -5i32..=5 {
        for col in -6i32..=6 {
            let x = (col as f64 + if row % 2 == 0 { 0.0 } else { 0.5 }) * step;
            let y = row as f64 * step * 3f64.sqrt() / 2.0;
            let d = (x * x + y * y).sqrt();
            // the very middle stays empty so that no seat owns the safest spot
            if d > 1.0 {
                spots.push((d.round() as i64, y.atan2(x), C + x, C + y));
            }
        }
    }
    spots.sort_by(|a, b| a.0.cmp(&b.0).then(a.1.total_cmp(&b.1)));
    let mut bodies = vec![Body::new(C, C, STRIKER_R, 2.8)];
    bodies[STRIKER].on = false;
    for s in spots.into_iter().take(seats * coins) {
        bodies.push(Body::new(s.2, s.3, COIN_R, 1.0));
    }
    bodies
}

/// Runs a flick until all rests; whatever crosses the edge is gone.
fn run(world: &mut World, half: f64, every: u32) -> (Vec<usize>, Vec<Vec<i32>>) {
    let mut gone = vec![];
    let mut frames = vec![];
    if every > 0 {
        frames.push(world.snapshot());
    }
    let mut unused = vec![];
    let mut tick = 0;
    while tick < MAX_TICKS && world.moving() {
        world.step(&mut unused);
        tick += 1;
        for (i, b) in world.bodies.iter_mut().enumerate() {
            if b.on && off_board(b, half) {
                (b.on, b.vx, b.vy) = (false, 0.0, 0.0);
                gone.push(i);
            }
        }
        if every > 0 && tick % every == 0 {
            frames.push(world.snapshot());
        }
    }
    for b in &mut world.bodies {
        (b.vx, b.vy) = (0.0, 0.0);
    }
    if every > 0 {
        frames.push(world.snapshot());
    }
    (gone, frames)
}

impl SumoCarrom {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2) as usize;
        if !(2..=4).contains(&seats) {
            return Err("Sumo Carrom needs 2 to 4 players".into());
        }
        let coins = super::opt_i64(cfg, "coins", 6);
        if ![4, 6, 9].contains(&coins) {
            return Err("4, 6 or 9 coins each".into());
        }
        let step = match super::opt_i64(cfg, "shrink", 2) {
            1 => 15.0,
            3 => 50.0,
            _ => 30.0,
        };
        Ok(SumoCarrom {
            seats,
            coins: coins as usize,
            // the walls of the world sit outside the board, so nothing ever bounces on them
            world: World {
                bodies: fresh_bodies(seats, coins as usize),
                w: SIZE,
                h: SIZE,
                friction: 900.0,
                e_body: 0.92,
                e_wall: 0.5,
                pockets: vec![],
            },
            half: HALF_START,
            step,
            max_chain: super::opt_i64(cfg, "shots", 2).clamp(1, 3) as u32,
            chain: 0,
            turn: 0,
            shots: 0,
            knocked: vec![0; seats],
            winner: None,
            draw: false,
            note: String::new(),
            guide: cfg["opts"]["guide"].as_bool().unwrap_or(true),
            rng: Rng::new(super::seed(cfg)),
        })
    }

    /// Quarter turns of a seat: two face each other, three or four take one side each.
    fn quarter(&self, seat: usize) -> usize {
        if self.seats == 2 {
            seat * 2
        } else {
            seat
        }
    }

    /// Coin bodies start at 1 and go round the seats.
    fn owner(&self, i: usize) -> usize {
        (i - 1) % self.seats
    }

    fn left(&self, world: &World, seat: usize) -> usize {
        world
            .bodies
            .iter()
            .enumerate()
            .skip(1)
            .filter(|(i, b)| b.on && self.owner(*i) == seat)
            .count()
    }

    fn base_y(&self) -> f64 {
        C + self.half - 48.0
    }

    fn range(&self) -> (f64, f64) {
        (C - (self.half - 90.0), C + (self.half - 90.0))
    }

    fn clear_at(&self, seat: usize, s: f64) -> bool {
        let (x, y) = turn_point(s, self.base_y(), self.quarter(seat));
        self.world
            .bodies
            .iter()
            .skip(1)
            .all(|b| !b.on || (b.x - x).powi(2) + (b.y - y).powi(2) >= (COIN_R + STRIKER_R).powi(2))
    }

    fn samples(&self) -> impl Iterator<Item = f64> {
        let (lo, hi) = self.range();
        (0..=56).map(move |k| lo + (hi - lo) * k as f64 / 56.0)
    }

    /// On a crowded line with no free place the striker may sit anywhere.
    fn free_spot(&self, seat: usize, s: f64) -> bool {
        self.clear_at(seat, s) || !self.samples().any(|x| self.clear_at(seat, x))
    }

    fn launch(&self, world: &mut World, seat: usize, shot: &Shot) {
        let q = self.quarter(seat);
        let (x, y) = turn_point(shot.s, self.base_y(), q);
        let (dx, dy) = turn_dir(shot.angle.cos(), shot.angle.sin(), q);
        let speed = 300.0 + shot.power * 2000.0;
        let b = &mut world.bodies[STRIKER];
        (b.x, b.y, b.vx, b.vy, b.on) = (x, y, dx * speed, dy * speed, true);
    }

    fn check(&self, seat: usize, shot: &Shot) -> Result<(), String> {
        let (lo, hi) = self.range();
        if !(lo - 0.5..=hi + 0.5).contains(&shot.s) || !(0.0..=1.0).contains(&shot.power) {
            return Err("bad shot".into());
        }
        if shot.angle.is_nan() || shot.angle.sin() >= -0.08 {
            return Err("Flick towards the board".into());
        }
        if !self.free_spot(seat, shot.s) {
            return Err("The striker touches a coin there".into());
        }
        Ok(())
    }

    fn shoot(&mut self, seat: usize, shot: Shot) -> Value {
        let half = self.half;
        let mut world = self.world.clone();
        self.launch(&mut world, seat, &shot);
        let (gone, frames) = run(&mut world, half, FRAME_TICKS);
        world.bodies[STRIKER].on = false;
        self.world = world;
        self.shots += 1;
        self.chain += 1;
        let foul = gone.contains(&STRIKER);
        let others = gone
            .iter()
            .filter(|&&i| i != STRIKER && self.owner(i) != seat)
            .count();
        self.knocked[seat] += others as u32;
        self.note.clear();
        if foul {
            self.note = "Foul: you lose your outermost coin".into();
            self.forfeit(seat);
        }
        self.advance(seat, !foul && others > 0);
        json!({"e": "shot", "seat": seat, "frames": frames, "foul": foul,
               "potted": gone.iter().filter(|&&i| i != STRIKER).count(), "half": half.round()})
    }

    fn forfeit(&mut self, seat: usize) {
        let far = |b: &Body| (b.x - C).abs().max((b.y - C).abs());
        let worst = (1..self.world.bodies.len())
            .filter(|&i| self.world.bodies[i].on && self.owner(i) == seat)
            .max_by(|&a, &b| far(&self.world.bodies[a]).total_cmp(&far(&self.world.bodies[b])));
        if let Some(i) = worst {
            self.world.bodies[i].on = false;
        }
    }

    fn alive(&self) -> Vec<usize> {
        (0..self.seats)
            .filter(|&s| self.left(&self.world, s) > 0)
            .collect()
    }

    fn settle(&mut self) -> bool {
        let alive = self.alive();
        match alive.len() {
            0 => self.draw = true,
            1 => self.winner = Some(alive[0]),
            _ => return false,
        }
        true
    }

    /// Shrinks the board; if that would empty it, whoever was nearest the middle wins.
    fn shrink(&mut self) {
        let next = (self.half - self.step).max(HALF_MIN);
        if next >= self.half {
            return;
        }
        self.half = next;
        let before = self.world.bodies.clone();
        let mut fell = 0;
        for b in self.world.bodies.iter_mut().skip(1) {
            if b.on && off_board(b, next) {
                b.on = false;
                fell += 1;
            }
        }
        if fell == 0 {
            return;
        }
        self.note = format!("The board shrinks: {fell} coin(s) fall");
        if self.alive().is_empty() {
            let near = |b: &Body| (b.x - C).abs().max((b.y - C).abs());
            let best = (1..before.len())
                .filter(|&i| before[i].on)
                .min_by(|&a, &b| near(&before[a]).total_cmp(&near(&before[b])));
            if let Some(i) = best {
                self.winner = Some(self.owner(i));
            }
        }
    }

    fn advance(&mut self, seat: usize, knocked: bool) {
        if self.settle() {
            return;
        }
        if self.shots >= MAX_SHOTS {
            let counts: Vec<usize> = (0..self.seats).map(|s| self.left(&self.world, s)).collect();
            let best = counts.iter().max().copied().unwrap_or(0);
            let tops: Vec<usize> = (0..self.seats).filter(|&s| counts[s] == best).collect();
            if tops.len() == 1 {
                self.winner = Some(tops[0]);
            } else {
                self.draw = true;
            }
            return;
        }
        if knocked && self.chain < self.max_chain && self.left(&self.world, seat) > 0 {
            if self.note.is_empty() {
                self.note = "Knock-off: shoot again".into();
            }
            return;
        }
        self.chain = 0;
        let mut next = seat;
        let mut wrapped = false;
        loop {
            next = (next + 1) % self.seats;
            wrapped |= next == 0;
            if self.left(&self.world, next) > 0 {
                break;
            }
        }
        self.turn = next;
        if wrapped {
            self.shrink();
            if self.winner.is_none() && !self.settle() {
                while self.left(&self.world, self.turn) == 0 {
                    self.turn = (self.turn + 1) % self.seats;
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------- bot

    /// Flicks that would send a rival coin over an edge, best looking first.
    fn candidates(&self, seat: usize) -> Vec<(f64, Shot)> {
        let q = self.quarter(seat);
        let (lo, hi) = self.range();
        let mut out = vec![];
        for (i, c) in self.world.bodies.iter().enumerate().skip(1) {
            if !c.on || self.owner(i) == seat {
                continue;
            }
            let h = self.half;
            for (dx, dy, edge) in [
                (1.0, 0.0, C + h - c.x),
                (-1.0, 0.0, c.x - (C - h)),
                (0.0, 1.0, C + h - c.y),
                (0.0, -1.0, c.y - (C - h)),
            ] {
                let gx = c.x - dx * (COIN_R + STRIKER_R);
                let gy = c.y - dy * (COIN_R + STRIKER_R);
                for step in 0..=8 {
                    let s = lo + step as f64 * (hi - lo) / 8.0;
                    if !self.free_spot(seat, s) {
                        continue;
                    }
                    let (sx, sy) = turn_point(s, self.base_y(), q);
                    let (ax, ay) = (gx - sx, gy - sy);
                    let to_coin = (ax * ax + ay * ay).sqrt().max(1.0);
                    let cut = (ax * dx + ay * dy) / to_coin;
                    let (lx, ly) = turn_dir(ax, ay, (4 - q) % 4);
                    let angle = ly.atan2(lx);
                    if cut < 0.3 || angle.sin() >= -0.1 {
                        continue;
                    }
                    let hit = (1800.0 * edge * 1.4).sqrt() / (1.4 * cut);
                    let v0 = (hit * hit + 1800.0 * to_coin).sqrt();
                    let power = ((v0 - 300.0) / 2000.0).clamp(0.1, 1.0);
                    let score = cut - (edge + to_coin) / 1500.0;
                    out.push((score, Shot { s, angle, power }));
                }
            }
        }
        out.sort_by(|a, b| b.0.total_cmp(&a.0));
        out
    }

    fn any_shot(&mut self, seat: usize) -> Option<Shot> {
        let spots: Vec<f64> = self
            .samples()
            .filter(|&s| self.free_spot(seat, s))
            .collect();
        if spots.is_empty() {
            return None;
        }
        let s = spots[self.rng.below(spots.len())];
        let angle = -0.25 - self.rng.next() * (std::f64::consts::PI - 0.5);
        Some(Shot {
            s,
            angle,
            power: 0.3 + self.rng.next() * 0.4,
        })
    }

    /// How good the board looks for `seat` after trying a flick.
    fn value(&self, seat: usize, shot: &Shot) -> f64 {
        let mut w = self.world.clone();
        self.launch(&mut w, seat, shot);
        let (gone, _) = run(&mut w, self.half, 0);
        let mut v = 0.0;
        for i in gone {
            v += if i == STRIKER {
                -20.0
            } else if self.owner(i) == seat {
                -14.0
            } else {
                10.0
            };
        }
        let next = (self.half - self.step).max(HALF_MIN);
        for (i, b) in w.bodies.iter().enumerate().skip(1) {
            if !b.on {
                continue;
            }
            let out = (b.x - C).abs().max((b.y - C).abs());
            let risk = out / self.half + if out > next { 3.0 } else { 0.0 };
            v += if self.owner(i) == seat {
                -risk
            } else {
                0.5 * risk
            };
        }
        for s in 0..self.seats {
            if self.left(&w, s) == 0 && self.left(&self.world, s) > 0 {
                v += if s == seat { -60.0 } else { 25.0 };
            }
        }
        v
    }

    fn pick(&mut self, seat: usize, level: u8) -> Option<Shot> {
        let mut found = self.candidates(seat);
        let (try_n, extra, wobble) = match level {
            1 => (0, 0, 0.07),
            2 => (8, 2, 0.015),
            _ => (24, 10, 0.002),
        };
        let mut shot = if try_n == 0 {
            if found.is_empty() {
                self.any_shot(seat)?
            } else {
                let k = self.rng.below(found.len().min(10));
                found.swap_remove(k).1
            }
        } else {
            let mut pool: Vec<Shot> = found.into_iter().take(try_n).map(|c| c.1).collect();
            for _ in 0..extra {
                pool.extend(self.any_shot(seat));
            }
            let mut best: Option<(f64, Shot)> = None;
            for c in pool {
                let v = self.value(seat, &c);
                if best.as_ref().is_none_or(|b| v > b.0) {
                    best = Some((v, c));
                }
            }
            match best {
                Some((_, c)) => c,
                None => self.any_shot(seat)?,
            }
        };
        shot.angle += (self.rng.next() - 0.5) * 2.0 * wobble;
        if level == 1 {
            shot.power = (shot.power + (self.rng.next() - 0.5) * 0.3).clamp(0.1, 1.0);
        }
        if self.check(seat, &shot).is_err() {
            return self.any_shot(seat);
        }
        Some(shot)
    }
}

impl Engine for SumoCarrom {
    fn id(&self) -> &'static str {
        "sumocarrom"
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
        if a.get("t").and_then(|x| x.as_str()) != Some("shoot") {
            return Err("unknown action".into());
        }
        let num = |k: &str| a.get(k).and_then(|x| x.as_f64()).ok_or("bad shot");
        let shot = Shot {
            s: num("s")?,
            angle: num("a")?,
            power: num("p")?,
        };
        self.check(seat, &shot)?;
        Ok(vec![self.shoot(seat, shot)])
    }
    fn view(&self, _seat: i32) -> Value {
        let (lo, hi) = self.range();
        let spots: Vec<bool> = self
            .samples()
            .map(|s| self.free_spot(self.turn, s))
            .collect();
        let left: Vec<usize> = (0..self.seats).map(|s| self.left(&self.world, s)).collect();
        json!({"game": "sumocarrom", "seats": self.seats, "coins": self.coins,
               "pieces": self.world.snapshot(), "spots": spots, "lo": lo, "hi": hi,
               "base": self.base_y(), "half": self.half,
               "next": (self.half - self.step).max(HALF_MIN), "left": left,
               "knocked": self.knocked, "guide": self.guide, "note": self.note,
               "shots": self.shots, "chain": self.chain, "max": self.max_chain,
               "turn": self.current(), "winner": self.winner,
               "over": self.current().is_none(), "draw": self.draw})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        let seat = self.current()?;
        let shot = self.pick(seat, level)?;
        Some(json!({"t": "shoot", "s": shot.s, "a": shot.angle, "p": shot.power}))
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        vec![
            "Slide the striker, pull back to aim, let go".into(),
            "No pockets: push rival coins over the edge".into(),
            "Knock one off to shoot again".into(),
            "Striker falls: you lose your outermost coin".into(),
            "The board shrinks every round; last coins win".into(),
        ]
    }
    fn stats(&self, seat: usize) -> Value {
        json!({"won": u8::from(self.winner == Some(seat)),
               "points": self.knocked.get(seat).copied().unwrap_or(0)})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, coins: i64, seed: u64) -> SumoCarrom {
        SumoCarrom::new(&json!({"seats": seats, "seed": seed, "opts": {"coins": coins}})).unwrap()
    }

    #[test]
    fn the_start_is_fair_and_tidy() {
        for (seats, coins) in [(2, 4), (3, 6), (4, 9)] {
            let e = g(seats, coins, 1);
            let b = &e.world.bodies;
            for i in 1..b.len() {
                assert!(!off_board(&b[i], HALF_MIN));
                for j in i + 1..b.len() {
                    let d = ((b[i].x - b[j].x).powi(2) + (b[i].y - b[j].y).powi(2)).sqrt();
                    assert!(d >= 2.0 * COIN_R, "{i} {j} {d}");
                }
            }
            for s in 0..seats as usize {
                assert_eq!(e.left(&e.world, s), coins as usize);
            }
        }
        assert!(SumoCarrom::new(&json!({"seats": 5})).is_err());
        assert!(SumoCarrom::new(&json!({"seats": 2, "opts": {"coins": 7}})).is_err());
    }

    #[test]
    fn edges_take_coins_and_the_board_shrinks_each_round() {
        let mut w = g(2, 4, 1).world;
        for b in w.bodies.iter_mut().skip(1) {
            b.on = false;
        }
        w.bodies[1] = Body::new(C + HALF_START - 40.0, C, COIN_R, 1.0);
        w.bodies[1].vx = 900.0;
        assert_eq!(run(&mut w, HALF_START, 0).0, vec![1]);

        let mut e = g(2, 4, 1);
        e.advance(0, false);
        assert_eq!(e.half, HALF_START);
        e.advance(1, false);
        assert_eq!(e.half, HALF_START - 30.0);
    }

    #[test]
    fn a_shrink_that_empties_the_board_favours_the_middle() {
        let mut e = g(2, 4, 1);
        for b in e.world.bodies.iter_mut().skip(1) {
            b.on = false;
        }
        e.half = 300.0;
        e.world.bodies[1] = Body::new(C + 299.0, C, COIN_R, 1.0);
        e.world.bodies[2] = Body::new(C - 285.0, C, COIN_R, 1.0);
        e.advance(1, false);
        assert_eq!(e.winner(), Some(1));
    }

    #[test]
    fn a_foul_costs_the_outermost_coin_and_turns_skip_the_eliminated() {
        let mut e = g(3, 4, 1);
        e.forfeit(0);
        assert_eq!(e.left(&e.world, 0), 3);
        for i in 1..e.world.bodies.len() {
            if e.owner(i) == 1 {
                e.world.bodies[i].on = false;
            }
        }
        e.advance(0, false);
        assert_eq!(e.turn, 2);
    }

    #[test]
    fn bad_shots_are_refused() {
        let mut e = g(2, 6, 1);
        let bad = |s: f64, a: f64, p: f64| json!({"t": "shoot", "s": s, "a": a, "p": p});
        assert!(e.act(0, &bad(500.0, 1.0, 0.5)).is_err());
        assert!(e.act(0, &bad(20.0, -1.5, 0.5)).is_err());
        assert!(e.act(0, &bad(500.0, -1.5, 2.0)).is_err());
        assert!(e.act(1, &bad(500.0, -1.5, 0.5)).is_err());
        let ev = e.act(0, &bad(500.0, -std::f64::consts::FRAC_PI_2, 0.6));
        assert!(ev.unwrap()[0]["frames"].as_array().unwrap().len() > 5);
    }

    #[test]
    fn every_size_finishes_and_the_expert_wins_more() {
        for (seats, coins) in [(2, 4), (3, 6), (4, 9)] {
            let mut e = g(seats, coins, 5);
            let mut n = 0;
            while let Some(s) = e.current() {
                let a = e.ai(2).unwrap();
                e.act(s, &a).unwrap();
                n += 1;
                assert!(n <= MAX_SHOTS);
            }
        }
        let mut wins = [0u32; 2];
        for game in 0..12 {
            let mut e = g(2, 6, 100 + game);
            let expert = (game % 2) as usize;
            while let Some(s) = e.current() {
                let a = e.ai(if s == expert { 3 } else { 1 }).unwrap();
                e.act(s, &a).unwrap();
            }
            if let Some(w) = e.winner() {
                wins[usize::from(w != expert)] += 1;
            }
        }
        println!("expert {} easy {}", wins[0], wins[1]);
        assert!(wins[0] > wins[1] + 2, "{wins:?}");
    }
}
