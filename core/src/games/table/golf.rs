//! Orbit Golf: flick a ball between planets whose gravity bends its path, and sink it in the cup.
//! At home the players take strokes in turn; in a Friends room everybody races the same course.
//! Fewest strokes wins. A course depends only on the seed and the hole number.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const W: f64 = 1000.0;
const H: f64 = 1400.0;
const BALL_R: f64 = 14.0;
const CUP_R: f64 = 26.0;
const CUP_SPEED: f64 = 650.0;
/// gravity at a planet's surface for normal strength
const PULL: f64 = 520.0;
/// how far a planet pulls, in planet radii
const WELL: f64 = 2.6;
const FRICTION: f64 = 220.0;
const WALL: f64 = 0.7;
const DT: f64 = 1.0 / 240.0;
const MAX_TICKS: u32 = 240 * 12;
const FRAME_TICKS: u32 = 8;

#[derive(Clone, Copy)]
struct Planet {
    x: f64,
    y: f64,
    r: f64,
    style: u8,
}

struct Course {
    tee: (f64, f64),
    cup: (f64, f64),
    planets: Vec<Planet>,
}

fn dist(a: (f64, f64), b: (f64, f64)) -> f64 {
    ((a.0 - b.0).powi(2) + (a.1 - b.1).powi(2)).sqrt()
}

fn course(seed: u32, hole: u32) -> Course {
    let mut rng = Rng::new(seed ^ (hole + 1).wrapping_mul(2_654_435_761));
    let mut range = |lo: f64, hi: f64| lo + rng.next() * (hi - lo);
    let tee = (range(220.0, 780.0), 1250.0);
    let cup = (range(150.0, 850.0), range(150.0, 320.0));
    let want = 1 + match hole {
        0 => 0,
        1 | 2 => 1,
        3..=5 => 2,
        _ => 3,
    };
    let mut planets: Vec<Planet> = vec![];
    for _ in 0..300 {
        if planets.len() >= want {
            break;
        }
        // the first one sits near the straight line, so there is no easy way through
        let (x, y, r) = if planets.is_empty() {
            (
                (tee.0 + cup.0) / 2.0 + range(-90.0, 90.0),
                (tee.1 + cup.1) / 2.0 + range(-120.0, 120.0),
                range(75.0, 110.0),
            )
        } else {
            let r = range(45.0, 95.0);
            (
                range(r + 50.0, W - r - 50.0),
                range(260.0 + r, 1150.0 - r),
                r,
            )
        };
        let clear = dist((x, y), tee) > r + 170.0
            && dist((x, y), cup) > r + 70.0
            && planets
                .iter()
                .all(|p| dist((x, y), (p.x, p.y)) > p.r + r + 75.0);
        if clear {
            let style = (range(0.0, 4.0) as u8).min(3);
            planets.push(Planet { x, y, r, style });
        }
    }
    Course { tee, cup, planets }
}

struct Flight {
    at: (f64, f64),
    holed: bool,
    frames: Vec<[i32; 2]>,
}

/// Flies one stroke until the ball drops or rests.
fn fly(c: &Course, from: (f64, f64), angle: f64, power: f64, pull: f64, record: bool) -> Flight {
    let speed = 120.0 + power * 1100.0;
    let (mut x, mut y) = from;
    let (mut vx, mut vy) = (angle.cos() * speed, angle.sin() * speed);
    let mut frames = vec![];
    let keep = |f: &mut Vec<[i32; 2]>, x: f64, y: f64| {
        f.push([x.round() as i32, y.round() as i32]);
    };
    if record {
        keep(&mut frames, x, y);
    }
    let mut holed = false;
    for tick in 1..=MAX_TICKS {
        let mut strongest: f64 = 0.0;
        for p in &c.planets {
            let d = dist((x, y), (p.x, p.y)).max(p.r);
            if d < p.r * WELL {
                let g = pull * (p.r / d).powi(2);
                vx += (p.x - x) / d * g * DT;
                vy += (p.y - y) / d * g * DT;
                strongest = strongest.max(g);
            }
        }
        let v = (vx * vx + vy * vy).sqrt();
        if v > 0.0 {
            let k = (v - FRICTION * DT).max(0.0) / v;
            vx *= k;
            vy *= k;
        }
        x += vx * DT;
        y += vy * DT;
        if x < BALL_R {
            (x, vx) = (BALL_R, vx.abs() * WALL);
        } else if x > W - BALL_R {
            (x, vx) = (W - BALL_R, -vx.abs() * WALL);
        }
        if y < BALL_R {
            (y, vy) = (BALL_R, vy.abs() * WALL);
        } else if y > H - BALL_R {
            (y, vy) = (H - BALL_R, -vy.abs() * WALL);
        }
        let mut resting = false;
        for p in &c.planets {
            let d = dist((x, y), (p.x, p.y)).max(0.001);
            if d >= p.r + BALL_R {
                continue;
            }
            let (nx, ny) = ((x - p.x) / d, (y - p.y) / d);
            (x, y) = (p.x + nx * (p.r + BALL_R), p.y + ny * (p.r + BALL_R));
            let vn = vx * nx + vy * ny;
            if (vx * vx + vy * vy).sqrt() < 90.0 {
                resting = true;
            } else if vn < 0.0 {
                let (tx, ty) = (vx - vn * nx, vy - vn * ny);
                vx = tx * 0.85 - vn * 0.45 * nx;
                vy = ty * 0.85 - vn * 0.45 * ny;
            }
        }
        let now = (vx * vx + vy * vy).sqrt();
        if dist((x, y), c.cup) < CUP_R && now < CUP_SPEED {
            (x, y) = c.cup;
            holed = true;
            break;
        }
        if resting || (now < 8.0 && strongest <= FRICTION) {
            break;
        }
        if record && tick % FRAME_TICKS == 0 {
            keep(&mut frames, x, y);
        }
    }
    if record {
        keep(&mut frames, x, y);
    }
    Flight {
        at: (x, y),
        holed,
        frames,
    }
}

#[derive(Clone)]
struct Player {
    hole: u32,
    at: (f64, f64),
    /// strokes on the current hole
    strokes: u32,
    total: u32,
    sunk: u32,
    failed: u32,
    /// waiting for the others before the next hole (turns only)
    waiting: bool,
    done: bool,
    /// order in which players finished the whole round
    place: u32,
    /// how this player's last stroke went (a race shows only your own)
    note: String,
}

pub struct Golf {
    race: bool,
    seed: u32,
    /// 0 = endless (alone only)
    holes: u32,
    limit: u32,
    pull: f64,
    guide: bool,
    daily: bool,
    players: Vec<Player>,
    turn: usize,
    finished: u32,
    winner: Option<usize>,
    over: bool,
    note: String,
    rng: Rng,
}

impl Golf {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let seats = cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(1) as usize;
        if !(1..=8).contains(&seats) {
            return Err("1 to 8 golfers".into());
        }
        let holes = super::opt_i64(cfg, "holes", 9);
        if ![0, 3, 9, 18].contains(&holes) {
            return Err("3, 9, 18 or endless holes".into());
        }
        if holes == 0 && seats > 1 {
            return Err("Endless is for one player".into());
        }
        let limit = super::opt_i64(cfg, "limit", 8);
        if ![5, 8, 12].contains(&limit) {
            return Err("5, 8 or 12 strokes".into());
        }
        let strength = match super::opt_i64(cfg, "gravity", 2) {
            1 => 0.7,
            3 => 1.4,
            _ => 1.0,
        };
        let seed = super::seed(cfg);
        let start = Player {
            hole: 0,
            at: course(seed, 0).tee,
            strokes: 0,
            total: 0,
            sunk: 0,
            failed: 0,
            waiting: false,
            done: false,
            place: 0,
            note: String::new(),
        };
        Ok(Golf {
            race: cfg["opts"]["race"].as_bool().unwrap_or(false),
            seed,
            holes: holes as u32,
            limit: limit as u32,
            pull: PULL * strength,
            guide: cfg["opts"]["guide"].as_bool().unwrap_or(true),
            daily: cfg["opts"]["daily"].as_bool().unwrap_or(false),
            players: vec![start; seats],
            turn: 0,
            finished: 0,
            winner: None,
            over: false,
            note: String::new(),
            rng: Rng::new(seed.wrapping_add(7)),
        })
    }

    fn next_hole(&mut self, seat: usize) {
        let hole = self.players[seat].hole + 1;
        let tee = course(self.seed, hole).tee;
        let p = &mut self.players[seat];
        (p.hole, p.at, p.strokes, p.waiting) = (hole, tee, 0, false);
    }

    /// The seat has finished its hole (sunk, or out of strokes).
    fn hole_over(&mut self, seat: usize, sunk: bool) {
        let limit = self.limit;
        let holes = self.holes;
        let alone = self.players.len() == 1;
        let p = &mut self.players[seat];
        if sunk {
            p.total += p.strokes;
            p.sunk += 1;
        } else {
            p.total += limit + 1;
            p.failed += 1;
        }
        let last = if holes == 0 {
            !sunk
        } else {
            p.hole + 1 >= holes
        };
        if last {
            p.done = true;
            self.finished += 1;
            p.place = self.finished;
        } else if self.race || alone {
            self.next_hole(seat);
        } else {
            p.waiting = true;
        }
        if self.players.iter().all(|p| p.done) {
            self.finish();
        } else if !self.race && self.players.iter().all(|p| p.done || p.waiting) {
            for s in 0..self.players.len() {
                if !self.players[s].done {
                    self.next_hole(s);
                }
            }
        }
    }

    fn finish(&mut self) {
        self.over = true;
        if self.players.len() == 1 {
            let p = &self.players[0];
            let good = if self.holes == 0 {
                p.sunk >= 3
            } else {
                p.failed == 0 && p.sunk == self.holes
            };
            self.winner = good.then_some(0);
            return;
        }
        // somebody who sank nothing (gave up, left) cannot win on a low total
        let score = |p: &Player| (u32::MAX - p.sunk, p.total);
        let best = self.players.iter().map(score).min();
        let tops: Vec<usize> = (0..self.players.len())
            .filter(|&s| Some(score(&self.players[s])) == best)
            .collect();
        if tops.len() == 1 {
            self.winner = Some(tops[0]);
        }
    }

    fn pass_turn(&mut self, seat: usize) {
        for k in 1..=self.players.len() {
            let s = (seat + k) % self.players.len();
            if !self.players[s].done && !self.players[s].waiting {
                self.turn = s;
                return;
            }
        }
    }

    fn stroke(&mut self, seat: usize, angle: f64, power: f64) -> Value {
        let hole = self.players[seat].hole;
        let c = course(self.seed, hole);
        let f = fly(&c, self.players[seat].at, angle, power, self.pull, true);
        let p = &mut self.players[seat];
        p.strokes += 1;
        p.at = f.at;
        let strokes = p.strokes;
        self.note.clear();
        p.note.clear();
        if f.holed {
            self.note = match strokes {
                1 => "Hole in one!".into(),
                n => format!("Sunk in {n}"),
            };
            self.hole_over(seat, true);
        } else if strokes >= self.limit {
            self.note = "Out of strokes".into();
            self.hole_over(seat, false);
        }
        self.players[seat].note = self.note.clone();
        if !self.race && !self.over {
            self.pass_turn(seat);
        }
        json!({"e": "putt", "seat": seat, "frames": f.frames, "holed": f.holed,
               "hole": hole, "course": course_json(&c)})
    }

    fn give_up(&mut self, seat: usize) {
        let p = &mut self.players[seat];
        p.done = true;
        p.sunk = 0;
        self.finished += 1;
        p.place = self.finished;
        if self.players.iter().all(|p| p.done) {
            self.finish();
        } else if !self.race {
            self.pass_turn(seat);
        }
    }

    // ------------------------------------------------------------------------------------- bot

    /// Lower is better: how far from the cup a stroke ends.
    fn score(&self, c: &Course, from: (f64, f64), angle: f64, power: f64) -> f64 {
        let f = fly(c, from, angle, power, self.pull, false);
        if f.holed {
            -1000.0
        } else {
            dist(f.at, c.cup)
        }
    }

    fn pick(&mut self, seat: usize, level: u8) -> (f64, f64) {
        let c = course(self.seed, self.players[seat].hole);
        let from = self.players[seat].at;
        let direct = (c.cup.1 - from.1).atan2(c.cup.0 - from.0);
        if level == 1 {
            let reach = (2.0 * FRICTION * dist(from, c.cup)).sqrt();
            let power = ((reach - 120.0) / 1100.0 + (self.rng.next() - 0.5) * 0.4).clamp(0.1, 1.0);
            return (direct + (self.rng.next() - 0.5) * 1.4, power);
        }
        let (angles, powers, wobble) = if level == 2 {
            (36, 7, 0.09)
        } else {
            (72, 10, 0.025)
        };
        let mut best = (f64::MAX, direct, 0.5);
        for a in 0..angles {
            let angle = direct + a as f64 * std::f64::consts::TAU / angles as f64;
            for k in 1..=powers {
                let power = k as f64 / powers as f64;
                let v = self.score(&c, from, angle, power);
                if v < best.0 {
                    best = (v, angle, power);
                }
            }
        }
        // a little luck gets the ball out of a trap where every flick looks equally bad
        let stuck = best.0 >= dist(from, c.cup) - 20.0;
        if stuck {
            best.1 = self.rng.next() * std::f64::consts::TAU;
            best.2 = 0.6 + self.rng.next() * 0.4;
        }
        (best.1 + (self.rng.next() - 0.5) * 2.0 * wobble, best.2)
    }
}

fn course_json(c: &Course) -> Value {
    json!({"tee": [c.tee.0.round(), c.tee.1.round()], "cup": [c.cup.0.round(), c.cup.1.round()],
           "planets": c.planets.iter().map(|p| json!([p.x, p.y, p.r, p.style])).collect::<Vec<_>>()})
}

impl Engine for Golf {
    fn id(&self) -> &'static str {
        "golf"
    }
    fn seats(&self) -> usize {
        self.players.len()
    }
    /// In a race everybody plays at once; this is just the first player still going.
    fn current(&self) -> Option<usize> {
        if self.over {
            None
        } else if self.race {
            self.players.iter().position(|p| !p.done)
        } else {
            Some(self.turn)
        }
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.over || self.players.get(seat).is_none_or(|p| p.done) {
            return Err("Your round is over".into());
        }
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "giveup" => {
                self.give_up(seat);
                Ok(vec![])
            }
            "shoot" => {
                if !self.race && seat != self.turn {
                    return Err("Not your turn".into());
                }
                let num = |k: &str| {
                    a.get(k)
                        .and_then(|x| x.as_f64())
                        .filter(|v| v.is_finite())
                        .ok_or("bad shot")
                };
                let (angle, power) = (num("a")?, num("p")?);
                if !(0.0..=1.0).contains(&power) {
                    return Err("bad shot".into());
                }
                Ok(vec![self.stroke(seat, angle, power)])
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, seat: i32) -> Value {
        let me = if self.race {
            usize::try_from(seat)
                .ok()
                .filter(|&s| s < self.players.len())
                .unwrap_or(0)
        } else {
            self.turn
        };
        let p = &self.players[me];
        let c = course(self.seed, p.hole);
        let each = |f: &dyn Fn(&Player) -> Value| self.players.iter().map(f).collect::<Vec<_>>();
        json!({"game": "golf", "race": self.race, "seats": self.players.len(),
               "course": course_json(&c), "hole": p.hole, "holes": self.holes,
               "ball": [p.at.0.round(), p.at.1.round()],
               "balls": each(&|p| json!([p.at.0.round(), p.at.1.round(), p.hole,
                                         u8::from(p.waiting || p.done)])),
               "strokes": each(&|p| json!(p.strokes)), "total": each(&|p| json!(p.total)),
               "sunk": each(&|p| json!(p.sunk)), "out": each(&|p| json!(p.done)),
               "limit": self.limit, "pull": self.pull, "guide": self.guide,
               "daily": self.daily, "note": if self.race { &p.note } else { &self.note }, "turn": self.current(),
               "winner": self.winner, "over": self.over,
               "draw": self.over && self.winner.is_none() && self.players.len() > 1})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        let seat = self.current()?;
        let (angle, power) = self.pick(seat, level);
        Some(json!({"t": "shoot", "a": angle, "p": power}))
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        vec![
            "Pull back anywhere to aim, let go to hit".into(),
            "Planets pull the ball; use them to bend it".into(),
            "Sink it in the cup; fewest strokes wins".into(),
            format!("{} strokes a hole at most", self.limit),
            match self.holes {
                0 => "Endless: one missed hole ends the run".into(),
                n => format!("{n} holes; harder as you go"),
            },
        ]
    }
    fn stats(&self, seat: usize) -> Value {
        let sunk = self.players.get(seat).map_or(0, |p| p.sunk);
        let won = self.winner == Some(seat);
        json!({"won": u8::from(won), "points": sunk})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(seats: u64, holes: i64, race: bool, seed: u64) -> Golf {
        Golf::new(&json!({"seats": seats, "seed": seed, "opts": {"holes": holes, "race": race}}))
            .unwrap()
    }

    fn play(e: &mut Golf, level: u8) {
        let mut n = 0;
        while let Some(s) = e.current() {
            let a = e.ai(level).unwrap();
            e.act(s, &a).unwrap();
            n += 1;
            assert!(n < 2000);
        }
    }

    #[test]
    fn courses_are_fair_and_repeat_from_the_seed() {
        for seed in 0..60 {
            for hole in 0..18 {
                let c = course(seed, hole);
                assert!(!c.planets.is_empty());
                for (i, p) in c.planets.iter().enumerate() {
                    assert!(dist((p.x, p.y), c.tee) > p.r + BALL_R);
                    assert!(dist((p.x, p.y), c.cup) > p.r + CUP_R);
                    for q in &c.planets[i + 1..] {
                        assert!(dist((p.x, p.y), (q.x, q.y)) > p.r + q.r);
                    }
                }
                assert_eq!(c.cup, course(seed, hole).cup);
            }
        }
    }

    #[test]
    fn gravity_bends_the_ball_and_every_stroke_ends() {
        let c = Course {
            tee: (300.0, 1200.0),
            cup: (900.0, 100.0),
            planets: vec![Planet {
                x: 500.0,
                y: 700.0,
                r: 100.0,
                style: 0,
            }],
        };
        let up = -std::f64::consts::FRAC_PI_2;
        let bent = fly(&c, c.tee, up, 0.8, PULL, true);
        assert!(bent.at.0 > 310.0, "{:?}", bent.at);
        assert!(bent.frames.len() < (MAX_TICKS / FRAME_TICKS) as usize);
        let straight = fly(&c, c.tee, up, 0.8, 0.0, false);
        assert!((straight.at.0 - 300.0).abs() < 1.0);
    }

    #[test]
    fn strokes_limits_and_turns() {
        let mut e = g(2, 3, false, 1);
        let weak = json!({"t": "shoot", "a": 1.5, "p": 0.0});
        assert!(e.act(1, &weak).is_err());
        assert!(e.act(0, &json!({"t": "shoot", "a": 0.0, "p": 4})).is_err());
        for _ in 0..8 {
            e.act(0, &weak).unwrap();
            e.act(1, &weak).unwrap();
        }
        assert_eq!(e.players[0].total, 9);
        assert_eq!(e.players[0].hole, 1);
        assert_eq!(e.players[1].hole, 1);
        assert_eq!(e.players[1].strokes, 0);
    }

    #[test]
    fn a_race_lets_anyone_play_and_a_leaver_cannot_win() {
        let mut e = g(3, 3, true, 4);
        let weak = json!({"t": "shoot", "a": 1.5, "p": 0.0});
        e.act(2, &weak).unwrap();
        e.act(0, &weak).unwrap();
        assert_eq!(e.view(2)["strokes"][2], 1);
        e.act(1, &json!({"t": "giveup"})).unwrap();
        e.act(2, &json!({"t": "giveup"})).unwrap();
        while let Some(s) = e.current() {
            let a = e.ai(3).unwrap();
            e.act(s, &a).unwrap();
        }
        assert_eq!(e.winner(), Some(0));
    }

    #[test]
    fn endless_is_alone_and_the_expert_plays_well() {
        assert!(Golf::new(&json!({"seats": 2, "opts": {"holes": 0}})).is_err());
        let (mut expert, mut easy, mut sunk) = (0, 0, 0);
        for seed in 0..6 {
            let mut a = g(1, 9, false, seed);
            play(&mut a, 3);
            expert += a.players[0].total;
            sunk += a.players[0].sunk;
            let mut b = g(1, 9, false, seed);
            play(&mut b, 1);
            easy += b.players[0].total;
        }
        let mut normal = 0;
        for seed in 0..6 {
            let mut m = g(1, 9, false, seed);
            play(&mut m, 2);
            normal += m.players[0].total;
        }
        println!("expert {expert} ({sunk}/54 sunk) normal {normal} easy {easy}");
        assert!(sunk >= 50);
        assert!(expert < easy);
    }
}
