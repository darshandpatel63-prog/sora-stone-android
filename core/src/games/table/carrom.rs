//! Carrom: 9 white, 9 black and the queen. Singles, doubles (2 v 2), freestyle and solo practice.
//! A turn is one flick: the engine runs the physics and sends the positions of the whole shot, so
//! every phone shows exactly what the referee computed.
use super::Engine;
use crate::rng::Rng;
use crate::sim::{Body, World};
use serde_json::{json, Value};

const SIZE: f64 = 1000.0;
const COIN_R: f64 = 22.0;
const STRIKER_R: f64 = 28.0;
const POCKET_R: f64 = 40.0;
const BASE_Y: f64 = 855.0;
const S_MIN: f64 = 220.0;
const S_MAX: f64 = 780.0;
/// body 0 is the striker, 1 the queen, 2..11 white, 11..20 black
const STRIKER: usize = 0;
const QUEEN: usize = 1;
const COINS: usize = 9;
const FRAME_TICKS: u32 = 8;

#[derive(Clone, Copy, PartialEq, Debug)]
enum Queen {
    Board,
    /// pocketed by this side, still to be covered
    Pending(usize),
    Covered(usize),
}

#[derive(Clone, Copy, PartialEq)]
enum Mode {
    Classic,
    Freestyle,
    Practice,
}

pub struct Carrom {
    mode: Mode,
    seats: usize,
    world: World,
    queen: Queen,
    queen_rule: bool,
    /// boards needed to win, unless a point target is set
    boards_to_win: u32,
    target: u32,
    points: Vec<u32>,
    boards: Vec<u32>,
    dues: [u32; 2],
    turn: usize,
    starter: usize,
    shots: u32,
    board_shots: u32,
    winner: Option<usize>,
    draw: bool,
    note: String,
    guide: bool,
    rng: Rng,
}

/// Turns a point of the shooter's own frame (their baseline at the bottom) `q` quarter turns.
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

/// The queen in the middle with 6 coins round her and 12 outside, colours alternating.
fn fresh_bodies() -> Vec<Body> {
    let c = SIZE / 2.0;
    let step = 2.0 * COIN_R + 0.6;
    let mut spots = vec![];
    for k in 0..6 {
        let a = k as f64 * std::f64::consts::PI / 3.0;
        spots.push((c + step * a.cos(), c + step * a.sin()));
    }
    for k in 0..12 {
        let a = k as f64 * std::f64::consts::PI / 6.0;
        let d = if k % 2 == 0 {
            2.0 * step
        } else {
            3f64.sqrt() * step
        };
        spots.push((c + d * a.cos(), c + d * a.sin()));
    }
    let mut white = vec![];
    let mut black = vec![];
    for (k, &p) in spots.iter().enumerate() {
        if k % 2 == 0 {
            white.push(p);
        } else {
            black.push(p);
        }
    }
    let mut bodies = vec![Body::new(c, BASE_Y, STRIKER_R, 2.8)];
    bodies[STRIKER].on = false;
    bodies.push(Body::new(c, c, COIN_R, 1.0));
    for p in white.iter().chain(black.iter()) {
        bodies.push(Body::new(p.0, p.1, COIN_R, 1.0));
    }
    bodies
}

struct Shot {
    s: f64,
    angle: f64,
    power: f64,
}

impl Carrom {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let mode = match cfg.get("mode").and_then(|x| x.as_str()) {
            Some("freestyle") => Mode::Freestyle,
            Some("practice") => Mode::Practice,
            _ => Mode::Classic,
        };
        let asked = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2);
        let seats = if mode == Mode::Practice {
            1
        } else if asked == 2 || asked == 4 {
            asked as usize
        } else {
            return Err("Carrom needs 2 or 4 players".into());
        };
        let boards = super::opt_i64(cfg, "boards", 1);
        if ![1, 3, 5].contains(&boards) {
            return Err("1, 3 or 5 boards".into());
        }
        let world = World {
            bodies: fresh_bodies(),
            w: SIZE,
            h: SIZE,
            friction: 700.0,
            e_body: 0.92,
            e_wall: 0.72,
            pockets: [(36.0, 36.0), (964.0, 36.0), (36.0, 964.0), (964.0, 964.0)]
                .iter()
                .map(|&(x, y)| (x, y, POCKET_R))
                .collect(),
        };
        let sides = match mode {
            Mode::Classic => 2,
            _ => seats,
        };
        Ok(Carrom {
            mode,
            seats,
            world,
            queen: Queen::Board,
            queen_rule: cfg["opts"]["queen"].as_bool().unwrap_or(true),
            boards_to_win: boards as u32,
            target: super::opt_i64(cfg, "points", 0).clamp(0, 200) as u32,
            points: vec![0; sides],
            boards: vec![0; sides],
            dues: [0, 0],
            turn: 0,
            starter: 0,
            shots: 0,
            board_shots: 0,
            winner: None,
            draw: false,
            note: String::new(),
            guide: cfg["opts"]["guide"].as_bool().unwrap_or(true),
            rng: Rng::new(super::seed(cfg)),
        })
    }

    fn side(&self, seat: usize) -> usize {
        match self.mode {
            Mode::Classic => seat % 2,
            _ => seat,
        }
    }

    /// Quarter turns of a seat: two players face each other, four sit on the four sides.
    fn quarter(&self, seat: usize) -> usize {
        if self.seats == 2 {
            seat * 2
        } else {
            seat
        }
    }

    fn coins_of(side: usize) -> std::ops::Range<usize> {
        let first = 2 + side * COINS;
        first..first + COINS
    }

    fn left(&self, side: usize) -> usize {
        Self::coins_of(side)
            .filter(|&i| self.world.bodies[i].on)
            .count()
    }

    /// May the striker rest at `s` on this seat's baseline?
    fn free_spot(&self, seat: usize, s: f64) -> bool {
        let (x, y) = turn_point(s, BASE_Y, self.quarter(seat));
        self.world.bodies.iter().enumerate().all(|(i, b)| {
            i == STRIKER
                || !b.on
                || (b.x - x).powi(2) + (b.y - y).powi(2) >= (COIN_R + STRIKER_R).powi(2)
        })
    }

    /// Puts body `i` back as near to the centre as there is room.
    fn respot(&mut self, i: usize) {
        let c = SIZE / 2.0;
        for ring in 0..12 {
            let n = if ring == 0 { 1 } else { ring * 6 };
            for k in 0..n {
                let a = k as f64 * std::f64::consts::TAU / n as f64;
                let d = ring as f64 * 2.0 * COIN_R * 1.02;
                let (x, y) = (c + d * a.cos(), c + d * a.sin());
                let clear = self.world.bodies.iter().enumerate().all(|(j, b)| {
                    j == i
                        || !b.on
                        || (b.x - x).powi(2) + (b.y - y).powi(2) >= (2.0 * COIN_R).powi(2)
                });
                if clear {
                    let b = &mut self.world.bodies[i];
                    (b.x, b.y, b.on) = (x, y, true);
                    return;
                }
            }
        }
    }

    /// Returns one pocketed coin of `side` to the board.
    fn give_back(&mut self, side: usize) -> bool {
        match Self::coins_of(side).find(|&i| !self.world.bodies[i].on) {
            Some(i) => {
                self.respot(i);
                true
            }
            None => false,
        }
    }

    fn launch(world: &mut World, q: usize, shot: &Shot) {
        let (x, y) = turn_point(shot.s, BASE_Y, q);
        let (dx, dy) = turn_dir(shot.angle.cos(), shot.angle.sin(), q);
        let speed = 300.0 + shot.power * 2500.0;
        let b = &mut world.bodies[STRIKER];
        (b.x, b.y, b.vx, b.vy, b.on) = (x, y, dx * speed, dy * speed, true);
    }

    fn check(&self, seat: usize, shot: &Shot) -> Result<(), String> {
        if !(S_MIN..=S_MAX).contains(&shot.s) || !(0.0..=1.0).contains(&shot.power) {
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
        let side = self.side(seat);
        let q = self.quarter(seat);
        Self::launch(&mut self.world, q, &shot);
        let (gone, frames) = self.world.run(240 * 12, FRAME_TICKS);
        self.world.bodies[STRIKER].on = false;
        self.shots += 1;
        self.board_shots += 1;
        let foul = gone.contains(&STRIKER);
        let again = if self.mode == Mode::Classic {
            self.classic(side, &gone, foul)
        } else {
            self.freestyle(side, &gone, foul)
        };
        self.after_shot(seat, again);
        json!({"e": "shot", "seat": seat, "frames": frames, "foul": foul,
               "potted": gone.iter().filter(|&&i| i != STRIKER).count()})
    }

    /// Applies the classic rules to what dropped; true when the same player shoots again.
    fn classic(&mut self, side: usize, gone: &[usize], foul: bool) -> bool {
        let other = 1 - side;
        let own: Vec<usize> = gone
            .iter()
            .copied()
            .filter(|i| Self::coins_of(side).contains(i))
            .collect();
        let queen = gone.contains(&QUEEN);
        self.note.clear();
        let mut again = false;
        if foul {
            self.note = "Foul: the striker was pocketed".into();
            for &i in &own {
                self.respot(i);
            }
            if !self.give_back(side) {
                self.dues[side] += 1;
            }
            if queen || self.queen == Queen::Pending(side) {
                self.queen = Queen::Board;
                self.respot(QUEEN);
            }
        } else {
            again = !own.is_empty() || queen;
            if queen {
                self.queen = if self.queen_rule {
                    self.note = "Queen pocketed: cover her".into();
                    Queen::Pending(side)
                } else {
                    Queen::Covered(side)
                };
            }
            if self.queen == Queen::Pending(side) {
                if !own.is_empty() {
                    self.queen = Queen::Covered(side);
                    self.note = "Queen covered".into();
                } else if !queen {
                    self.queen = Queen::Board;
                    self.respot(QUEEN);
                    self.note = "Queen not covered: back to the centre".into();
                }
            }
            if !own.is_empty() {
                while self.dues[side] > 0 && self.give_back(side) {
                    self.dues[side] -= 1;
                }
            }
        }
        // nobody may clear their coins while the queen is still in play
        if self.queen_rule && !matches!(self.queen, Queen::Covered(_)) {
            for s in [side, other] {
                if self.left(s) == 0 && self.give_back(s) {
                    self.note = "Queen first: the last coin comes back".into();
                    if s == side {
                        again = false;
                    }
                }
            }
        }
        // a board ends when one colour is gone; after a long stall the fuller board loses
        let stalled = self.board_shots >= 300;
        let done = if self.left(side) == 0 {
            Some(side)
        } else if self.left(other) == 0 {
            Some(other)
        } else if stalled && self.left(side) != self.left(other) {
            Some(usize::from(self.left(1) < self.left(0)))
        } else {
            None
        };
        if let Some(w) = done {
            let queen_points = if self.queen == Queen::Covered(w) {
                3
            } else {
                0
            };
            let got = self.left(1 - w) as u32 + queen_points;
            self.points[w] += got;
            self.boards[w] += 1;
            self.note = format!("Board to {}: +{got}", ["White", "Black"][w]);
            let won = if self.target > 0 {
                self.points[w] >= self.target
            } else {
                self.boards[w] >= self.boards_to_win
            };
            if won {
                self.winner = Some(w);
            } else {
                self.new_board();
            }
            return false;
        }
        if stalled {
            self.new_board();
            return false;
        }
        again
    }

    fn freestyle(&mut self, side: usize, gone: &[usize], foul: bool) -> bool {
        self.note.clear();
        let mut got = 0;
        for &i in gone.iter().filter(|&&i| i != STRIKER) {
            if foul {
                self.respot(i);
            } else {
                got += if i == QUEEN { 3 } else { 1 };
            }
        }
        if foul {
            self.points[side] = self.points[side].saturating_sub(1);
            self.note = "Foul: -1".into();
        } else {
            self.points[side] += got;
        }
        let empty = self.world.bodies.iter().skip(1).all(|b| !b.on);
        if empty || self.board_shots >= 300 {
            let best = self.points.iter().max().copied().unwrap_or(0);
            let tops: Vec<usize> = (0..self.points.len())
                .filter(|&s| self.points[s] == best)
                .collect();
            if self.seats == 1 || tops.len() == 1 {
                self.winner = Some(tops[0]);
            } else {
                self.draw = true;
            }
            return false;
        }
        got > 0
    }

    fn new_board(&mut self) {
        self.world.bodies = fresh_bodies();
        self.queen = Queen::Board;
        self.dues = [0, 0];
        self.board_shots = 0;
        self.starter = (self.starter + 1) % self.seats;
    }

    fn after_shot(&mut self, seat: usize, again: bool) {
        if self.winner.is_some() || self.draw {
            return;
        }
        if self.shots >= 1500 {
            self.draw = true;
            return;
        }
        if self.board_shots == 0 {
            self.turn = self.starter;
        } else if !again {
            self.turn = (seat + 1) % self.seats;
        }
    }

    // ------------------------------------------------------------------------------------- bot

    fn targets(&self, side: usize) -> Vec<usize> {
        let on = |i: &usize| self.world.bodies[*i].on;
        let mut t: Vec<usize> = if self.mode == Mode::Classic {
            Self::coins_of(side).filter(on).collect()
        } else {
            (2..2 + 2 * COINS).filter(on).collect()
        };
        // the queen once a coin can still cover her
        if self.world.bodies[QUEEN].on && (t.len() > 1 || self.mode != Mode::Classic) {
            t.push(QUEEN);
        }
        if t.is_empty() && self.world.bodies[QUEEN].on {
            t.push(QUEEN);
        }
        t
    }

    /// Straight shots that would send a target into a pocket, best looking first.
    fn candidates(&self, seat: usize) -> Vec<(f64, Shot)> {
        let q = self.quarter(seat);
        let mut out = vec![];
        for i in self.targets(self.side(seat)) {
            let c = &self.world.bodies[i];
            for &(px, py, _) in &self.world.pockets {
                let (dx, dy) = (px - c.x, py - c.y);
                let to_pocket = (dx * dx + dy * dy).sqrt().max(1.0);
                // where the striker's centre has to be when it hits
                let gx = c.x - dx / to_pocket * (COIN_R + STRIKER_R);
                let gy = c.y - dy / to_pocket * (COIN_R + STRIKER_R);
                for step in 0..=10 {
                    let s = S_MIN + step as f64 * (S_MAX - S_MIN) / 10.0;
                    if !self.free_spot(seat, s) {
                        continue;
                    }
                    let (sx, sy) = turn_point(s, BASE_Y, q);
                    let (ax, ay) = (gx - sx, gy - sy);
                    let to_coin = (ax * ax + ay * ay).sqrt().max(1.0);
                    let cut = (ax * dx + ay * dy) / (to_coin * to_pocket);
                    // back into the shooter's own frame
                    let (lx, ly) = turn_dir(ax, ay, (4 - q) % 4);
                    let angle = ly.atan2(lx);
                    if cut < 0.3 || angle.sin() >= -0.1 {
                        continue;
                    }
                    let need = (1400.0 * (to_coin + to_pocket * 1.5 / cut)).sqrt() + 250.0;
                    let power = ((need - 300.0) / 2500.0).clamp(0.15, 1.0);
                    let score = cut - (to_coin + to_pocket) / 2500.0;
                    out.push((score, Shot { s, angle, power }));
                }
            }
        }
        out.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
        out
    }

    fn any_shot(&mut self, seat: usize) -> Option<Shot> {
        let start = self.rng.below(57);
        let s = (0..57)
            .map(|k| S_MIN + ((start + k) % 57) as f64 * 10.0)
            .find(|&s| self.free_spot(seat, s))?;
        let angle = -0.25 - self.rng.next() * (std::f64::consts::PI - 0.5);
        Some(Shot {
            s,
            angle,
            power: 0.4 + self.rng.next() * 0.55,
        })
    }

    /// How good the table looks for `side` after trying a shot.
    fn value(&self, side: usize, seat: usize, shot: &Shot) -> f64 {
        let mut w = self.world.clone();
        Self::launch(&mut w, self.quarter(seat), shot);
        let (gone, _) = w.run(240 * 12, 0);
        let mut v = 0.0;
        for i in gone {
            v += if i == STRIKER {
                -30.0
            } else if i == QUEEN {
                8.0
            } else if self.mode != Mode::Classic || Self::coins_of(side).contains(&i) {
                10.0
            } else {
                -6.0
            };
        }
        v
    }

    fn pick(&mut self, seat: usize, level: u8) -> Option<Shot> {
        let side = self.side(seat);
        let mut found = self.candidates(seat);
        let (try_n, extra, wobble) = match level {
            1 => (0, 0, 0.06),
            2 => (8, 0, 0.012),
            _ => (36, 24, 0.002),
        };
        let mut shot = if try_n == 0 {
            if found.is_empty() {
                self.any_shot(seat)?
            } else {
                let k = self.rng.below(found.len().min(8));
                found.swap_remove(k).1
            }
        } else {
            let mut pool: Vec<Shot> = found.into_iter().take(try_n).map(|c| c.1).collect();
            for _ in 0..extra {
                pool.extend(self.any_shot(seat));
            }
            let mut best: Option<(f64, Shot)> = None;
            for c in pool {
                let v = self.value(side, seat, &c);
                if best.as_ref().is_none_or(|b| v > b.0) {
                    best = Some((v, c));
                }
            }
            match best {
                // nothing drops: just break up the coins somewhere else
                Some((v, c)) if v > 0.0 => c,
                _ => self.any_shot(seat)?,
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

impl Engine for Carrom {
    fn id(&self) -> &'static str {
        "carrom"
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
        let over = self.current().is_none();
        let spots: Vec<bool> = (0..=56)
            .map(|k| self.free_spot(self.turn, S_MIN + k as f64 * 10.0))
            .collect();
        let queen = match self.queen {
            Queen::Board => "board",
            Queen::Pending(_) => "pending",
            Queen::Covered(_) => "covered",
        };
        let mode = match self.mode {
            Mode::Classic => "classic",
            Mode::Freestyle => "freestyle",
            Mode::Practice => "practice",
        };
        json!({"game": "carrom", "seats": self.seats, "mode": mode,
               "teams": self.mode == Mode::Classic && self.seats == 4,
               "pieces": self.world.snapshot(), "spots": spots, "queen": queen,
               "left": [self.left(0), self.left(1)], "points": self.points,
               "boards": self.boards, "target": self.target, "need": self.boards_to_win,
               "guide": self.guide, "note": self.note, "shots": self.shots,
               "turn": self.current(), "winner": self.winner, "over": over, "draw": self.draw})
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
        let mut v = vec!["Place the striker, pull back to aim, let go to flick".to_string()];
        match self.mode {
            Mode::Classic => {
                v.push("First seat has white, the next black; pot yours to shoot again".into());
                v.push(if self.queen_rule {
                    "Queen (+3): cover her with your coin; clear her before your last coin".into()
                } else {
                    "Queen (+3) counts as soon as she is pocketed".into()
                });
                v.push("Foul (striker pocketed): one coin comes back".into());
                v.push(if self.target > 0 {
                    format!("First to {} points wins", self.target)
                } else {
                    format!("First to win {} board(s)", self.boards_to_win)
                });
            }
            Mode::Freestyle => {
                v.push("Pot any coin: 1 point, queen 3; striker pocketed: -1".into());
                v.push("Most points when the board is empty wins".into());
            }
            Mode::Practice => v.push("Practice alone: clear the board; pays no coins".into()),
        }
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let side = self.side(seat);
        let won = self.mode != Mode::Practice && self.winner == Some(side);
        let points = self.points.get(side).copied().unwrap_or(0);
        json!({"won": u8::from(won), "points": points})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, mode: &str, seed: u64) -> Carrom {
        Carrom::new(&json!({"seats": seats, "seed": seed, "mode": mode})).unwrap()
    }

    fn only(e: &mut Carrom, keep: &[usize]) {
        for i in 1..e.world.bodies.len() {
            e.world.bodies[i].on = keep.contains(&i);
        }
    }

    #[test]
    fn the_break_is_tidy_and_three_players_are_refused() {
        let e = g(2, "classic", 1);
        let b = &e.world.bodies;
        for i in 1..b.len() {
            for j in i + 1..b.len() {
                let d = ((b[i].x - b[j].x).powi(2) + (b[i].y - b[j].y).powi(2)).sqrt();
                assert!(d >= 2.0 * COIN_R, "{i} {j} {d}");
            }
        }
        assert!(Carrom::new(&json!({"seats": 3, "seed": 1})).is_err());
    }

    #[test]
    fn baselines_turn_with_the_seats() {
        assert_eq!(turn_point(500.0, BASE_Y, 2), (500.0, SIZE - BASE_Y));
        assert_eq!(turn_point(500.0, BASE_Y, 1), (BASE_Y, 500.0));
        assert_eq!(turn_dir(0.0, -1.0, 1), (-1.0, 0.0));
    }

    #[test]
    fn potting_the_queen_needs_a_cover() {
        let mut e = g(2, "classic", 1);
        only(&mut e, &[2, 3, 11, 12]);
        e.queen = Queen::Board;
        assert!(e.classic(0, &[QUEEN], false));
        assert_eq!(e.queen, Queen::Pending(0));
        assert!(!e.classic(0, &[], false));
        assert_eq!(e.queen, Queen::Board);
        assert!(e.world.bodies[QUEEN].on);
        e.world.bodies[QUEEN].on = false;
        e.classic(0, &[QUEEN], false);
        e.world.bodies[2].on = false;
        assert!(e.classic(0, &[2], false));
        assert_eq!(e.queen, Queen::Covered(0));
    }

    #[test]
    fn a_foul_brings_a_coin_back_and_the_last_coin_waits_for_the_queen() {
        let mut e = g(2, "classic", 1);
        only(&mut e, &[QUEEN, 3, 11, 12]);
        assert!(!e.classic(0, &[STRIKER], true));
        assert_eq!(e.left(0), 2);
        only(&mut e, &[QUEEN, 11, 12]);
        e.queen = Queen::Board;
        assert!(!e.classic(0, &[3], false));
        assert_eq!(e.left(0), 1);
        assert!(e.winner.is_none());
    }

    #[test]
    fn clearing_your_colour_wins_the_board_and_match() {
        let mut e = g(2, "classic", 1);
        only(&mut e, &[11, 12, 13]);
        e.queen = Queen::Covered(0);
        e.classic(0, &[2], false);
        assert_eq!(e.winner(), Some(0));
        assert_eq!(e.points[0], 6);
    }

    #[test]
    fn bad_shots_are_refused() {
        let mut e = g(2, "classic", 1);
        assert!(e
            .act(0, &json!({"t": "shoot", "s": 500, "a": 1.0, "p": 0.5}))
            .is_err());
        assert!(e
            .act(0, &json!({"t": "shoot", "s": 10, "a": -1.5, "p": 0.5}))
            .is_err());
        assert!(e
            .act(0, &json!({"t": "shoot", "s": 500, "a": -1.5, "p": 7}))
            .is_err());
        assert!(e
            .act(1, &json!({"t": "shoot", "s": 500, "a": -1.5, "p": 0.5}))
            .is_err());
        let ev = e
            .act(
                0,
                &json!({"t": "shoot", "s": 500, "a": -std::f64::consts::FRAC_PI_2, "p": 0.8}),
            )
            .unwrap();
        assert!(ev[0]["frames"].as_array().unwrap().len() > 10);
    }

    #[test]
    fn every_mode_finishes_and_the_expert_is_better() {
        let mut shots = [0u32; 4];
        for level in 1..=3u8 {
            for (seats, mode) in [
                (2, "classic"),
                (4, "classic"),
                (2, "freestyle"),
                (1, "practice"),
            ] {
                let mut e = g(seats, mode, 7);
                let mut n = 0;
                while let Some(s) = e.current() {
                    let a = e.ai(level).unwrap();
                    e.act(s, &a).unwrap();
                    n += 1;
                    assert!(n <= 1500);
                }
                shots[level as usize] += n;
            }
        }
        println!("shots per level: {shots:?}");
        assert!(shots[3] < shots[1], "{shots:?}");
    }
}
