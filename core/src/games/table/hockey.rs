//! Air Hockey: two mallets, one puck, a goal at each end. Seat 0 plays the bottom, seat 1 the top.
//! The host steps the table every frame; the phones only send where their mallet should go.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

const W: f64 = 600.0;
const H: f64 = 1000.0;
const PUCK_R: f64 = 32.0;
const MALLET_R: f64 = 48.0;
const GOAL: f64 = 250.0;
const DT: f64 = 1.0 / 240.0;
const MALLET_SPEED: f64 = 4000.0;
/// how much speed a hit or a rail keeps
const E_MALLET: f64 = 0.9;
const E_WALL: f64 = 0.92;
/// wait before the puck is live again
const SERVE_WAIT: f64 = 1.4;
/// as on a real table, one side may not keep the puck longer than this
const POSSESSION: f64 = 7.0;

#[derive(Clone, Copy, Default)]
struct Disc {
    x: f64,
    y: f64,
    vx: f64,
    vy: f64,
}

pub struct Hockey {
    puck: Disc,
    mallets: [Disc; 2],
    aim: [(f64, f64); 2],
    score: [u32; 2],
    target: u32,
    /// 0 = two people, else the level of the bot at the top
    bot: u8,
    /// top puck speed and how much of it is lost each second
    max_speed: f64,
    drag: f64,
    wait: f64,
    /// the half the puck is in and for how long
    held: (usize, f64),
    winner: Option<usize>,
    /// what each bot is heading for and when it looks again
    plan: [(f64, f64); 2],
    plan_in: [f64; 2],
    /// the bot's aiming error, redrawn now and then
    slip: f64,
    slip_in: f64,
    clock: f64,
    rng: Rng,
}

/// Where a mallet of `seat` may be: its own half, inside the rails.
fn clamp_mallet(seat: usize, x: f64, y: f64) -> (f64, f64) {
    let (lo, hi) = if seat == 0 {
        (H / 2.0 + MALLET_R, H - MALLET_R)
    } else {
        (MALLET_R, H / 2.0 - MALLET_R)
    };
    (x.clamp(MALLET_R, W - MALLET_R), y.clamp(lo, hi))
}

fn home(seat: usize) -> (f64, f64) {
    (W / 2.0, if seat == 0 { H - 140.0 } else { 140.0 })
}

/// Folds a straight path back between the side rails.
fn reflect(x: f64) -> f64 {
    let span = W - 2.0 * PUCK_R;
    let mut u = (x - PUCK_R).rem_euclid(2.0 * span);
    if u > span {
        u = 2.0 * span - u;
    }
    u + PUCK_R
}

impl Hockey {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        if cfg.get("seats").and_then(|x| x.as_u64()).unwrap_or(2) != 2 {
            return Err("Air Hockey is for 2 players".into());
        }
        let target = super::opt_i64(cfg, "points", 7);
        if ![5, 7, 11].contains(&target) {
            return Err("Play to 5, 7 or 11".into());
        }
        let speed = cfg.get("mode").and_then(|x| x.as_str()) == Some("speed");
        let mut h = Hockey {
            puck: Disc::default(),
            mallets: [Disc::default(); 2],
            aim: [home(0), home(1)],
            score: [0, 0],
            target: target as u32,
            bot: super::opt_i64(cfg, "bot", 0).clamp(0, 3) as u8,
            max_speed: if speed { 2900.0 } else { 2100.0 },
            drag: if speed { 0.08 } else { 0.22 },
            wait: SERVE_WAIT,
            held: (0, 0.0),
            winner: None,
            plan: [home(0), home(1)],
            plan_in: [0.0; 2],
            slip: 0.0,
            slip_in: 0.0,
            clock: 0.0,
            rng: Rng::new(super::seed(cfg)),
        };
        for s in 0..2 {
            (h.mallets[s].x, h.mallets[s].y) = home(s);
        }
        let first = h.rng.below(2);
        h.serve(first);
        Ok(h)
    }

    /// Puts the puck at rest in front of `seat`, who plays it first.
    fn serve(&mut self, seat: usize) {
        self.puck = Disc {
            x: W / 2.0,
            y: if seat == 0 {
                H / 2.0 + 150.0
            } else {
                H / 2.0 - 150.0
            },
            ..Disc::default()
        };
        self.wait = SERVE_WAIT;
        self.held = (seat, 0.0);
    }

    fn move_mallet(&mut self, seat: usize) {
        let m = &mut self.mallets[seat];
        let (tx, ty) = self.aim[seat];
        let (dx, dy) = (tx - m.x, ty - m.y);
        let d = (dx * dx + dy * dy).sqrt();
        let step = MALLET_SPEED * DT;
        let f = if d > step { step / d } else { 1.0 };
        m.vx = dx * f / DT;
        m.vy = dy * f / DT;
        m.x += dx * f;
        m.y += dy * f;
    }

    fn strike(&mut self, seat: usize, ev: &mut Vec<Value>) {
        let m = self.mallets[seat];
        let p = &mut self.puck;
        let (dx, dy) = (p.x - m.x, p.y - m.y);
        let min = PUCK_R + MALLET_R;
        let d2 = dx * dx + dy * dy;
        if d2 >= min * min {
            return;
        }
        let d = d2.sqrt();
        let (nx, ny) = if d > 1e-6 {
            (dx / d, dy / d)
        } else {
            (0.0, if seat == 0 { -1.0 } else { 1.0 })
        };
        p.x = m.x + nx * min;
        p.y = m.y + ny * min;
        let closing = (p.vx - m.vx) * nx + (p.vy - m.vy) * ny;
        if closing < 0.0 {
            p.vx -= (1.0 + E_MALLET) * closing * nx;
            p.vy -= (1.0 + E_MALLET) * closing * ny;
            if closing < -60.0 && ev.len() < 8 {
                ev.push(json!({"e": "hk_hit", "seat": seat}));
            }
        }
    }

    /// Rails and goal posts. Returns the seat that scored.
    fn rails(&mut self, ev: &mut Vec<Value>) -> Option<usize> {
        let p = &mut self.puck;
        let mut knock = 0.0;
        if p.x < PUCK_R {
            p.x = PUCK_R;
            knock = p.vx.abs();
            p.vx = p.vx.abs() * E_WALL;
        } else if p.x > W - PUCK_R {
            p.x = W - PUCK_R;
            knock = p.vx.abs();
            p.vx = -p.vx.abs() * E_WALL;
        }
        let (left, right) = ((W - GOAL) / 2.0, (W + GOAL) / 2.0);
        let open = p.x > left && p.x < right;
        if !open {
            if p.y < PUCK_R {
                p.y = PUCK_R;
                knock = p.vy.abs();
                p.vy = p.vy.abs() * E_WALL;
            } else if p.y > H - PUCK_R {
                p.y = H - PUCK_R;
                knock = p.vy.abs();
                p.vy = -p.vy.abs() * E_WALL;
            }
        } else if p.y < PUCK_R || p.y > H - PUCK_R {
            // inside the mouth the posts are the only thing to hit
            let wall = if p.y < PUCK_R { 0.0 } else { H };
            for post in [left, right] {
                let (dx, dy) = (p.x - post, p.y - wall);
                let d = (dx * dx + dy * dy).sqrt();
                if d < PUCK_R && d > 1e-6 {
                    let (nx, ny) = (dx / d, dy / d);
                    p.x = post + nx * PUCK_R;
                    p.y = wall + ny * PUCK_R;
                    let into = p.vx * nx + p.vy * ny;
                    if into < 0.0 {
                        p.vx -= (1.0 + E_WALL) * into * nx;
                        p.vy -= (1.0 + E_WALL) * into * ny;
                        knock = -into;
                    }
                }
            }
        }
        if knock > 120.0 && ev.len() < 8 {
            ev.push(json!({"e": "hk_wall"}));
        }
        if p.y < -PUCK_R {
            Some(0)
        } else if p.y > H + PUCK_R {
            Some(1)
        } else {
            None
        }
    }

    fn tick_once(&mut self, ev: &mut Vec<Value>) {
        for s in 0..2 {
            self.move_mallet(s);
        }
        if self.wait > 0.0 {
            self.wait -= DT;
            return;
        }
        let half = usize::from(self.puck.y < H / 2.0);
        if half != self.held.0 {
            self.held = (half, 0.0);
        }
        self.held.1 += DT;
        if self.held.1 > POSSESSION {
            ev.push(json!({"e": "hk_foul", "seat": half}));
            self.serve(1 - half);
            return;
        }
        let keep = 1.0 - self.drag * DT;
        let v = (self.puck.vx.powi(2) + self.puck.vy.powi(2)).sqrt();
        let cap = if v > self.max_speed {
            self.max_speed / v
        } else {
            1.0
        };
        self.puck.vx *= keep * cap;
        self.puck.vy *= keep * cap;
        self.puck.x += self.puck.vx * DT;
        self.puck.y += self.puck.vy * DT;
        for s in 0..2 {
            self.strike(s, ev);
        }
        let scored = self.rails(ev);
        // a puck squeezed against a rail pushes the mallet back instead
        for s in 0..2 {
            let m = &mut self.mallets[s];
            let (dx, dy) = (m.x - self.puck.x, m.y - self.puck.y);
            let d = (dx * dx + dy * dy).sqrt();
            let min = PUCK_R + MALLET_R;
            if d < min - 0.5 && d > 1e-6 {
                m.x = self.puck.x + dx / d * min;
                m.y = self.puck.y + dy / d * min;
            }
        }
        if let Some(s) = scored {
            self.score[s] += 1;
            ev.push(json!({"e": "hk_goal", "seat": s}));
            if self.score[s] >= self.target {
                self.winner = Some(s);
                self.puck = Disc {
                    x: W / 2.0,
                    y: H / 2.0,
                    ..Disc::default()
                };
            } else {
                // the player who let it in starts
                self.serve(1 - s);
            }
        }
    }

    /// Where the bot playing `seat` wants its mallet. Worked out as if it always played the top:
    /// own goal at y = 0. It never drives upwards into the puck, so it cannot push it home.
    fn think(&self, seat: usize, level: u8) -> (f64, f64) {
        let l = usize::from(level.clamp(1, 3));
        let flip = |y: f64| if seat == 1 { y } else { H - y };
        let (px, py) = (self.puck.x, flip(self.puck.y));
        let (vx, vy) = (
            self.puck.vx,
            if seat == 1 {
                self.puck.vy
            } else {
                -self.puck.vy
            },
        );
        let (mx, my) = (self.mallets[seat].x, flip(self.mallets[seat].y));
        let other = self.mallets[1 - seat].x;
        let slip = self.slip * [0.0, 110.0, 50.0, 10.0][l];
        let speed = (vx * vx + vy * vy).sqrt();
        let home = (W / 2.0 + (px - W / 2.0) * 0.4 + slip, 140.0);
        // a puck it can play: in its half and not racing past
        let mine = py < H / 2.0 + 20.0;
        let calm = speed < [0.0, 350.0, 600.0, 1600.0][l] || (vy > 0.0 && vy < 500.0);
        let (tx, ty) = if self.wait > 0.0 {
            home
        } else if mine && calm {
            // aim at the goal; the expert picks the side the other mallet is not on
            let open = match level {
                3 if other < W / 2.0 => GOAL * 0.36,
                3 => -GOAL * 0.36,
                _ => 0.0,
            };
            let (dx, dy) = (W / 2.0 + open + slip - px, H - py);
            let d = (dx * dx + dy * dy).sqrt().max(1.0);
            let (dx, dy) = (dx / d, dy / d);
            // first get to the spot behind the puck, then drive through it
            let behind = (px - dx * 105.0, py - dy * 105.0);
            let (ox, oy) = (px - mx, py - my);
            let off = (ox * dy - oy * dx).abs();
            if ox * dx + oy * dy > 0.0 && off < 30.0 {
                (px + dx * 90.0, py + dy * 90.0)
            } else if my > py - 50.0 && (mx - px).abs() < 95.0 {
                // on the wrong side: step aside before going round
                let x = if mx < px && px > 2.0 * MALLET_R + PUCK_R || px > W - 2.0 * MALLET_R {
                    px - 120.0
                } else {
                    px + 120.0
                };
                (x, my.max(py))
            } else if behind.1 < MALLET_R - 10.0 {
                // too deep to get behind: knock it out sideways
                (px, py.max(MALLET_R))
            } else {
                behind
            }
        } else if vy < 0.0 && (mine || speed > 250.0) {
            // it is coming: stand where it will cross the defending line
            let line = 120.0;
            let at = if level >= 2 && py > line {
                reflect(px + vx * (py - line) / -vy.min(-1.0))
            } else {
                px
            };
            let guard = at.clamp(W / 2.0 - GOAL / 2.0, W / 2.0 + GOAL / 2.0) + slip;
            if my > py - 60.0 && (mx - px).abs() < 95.0 {
                (if mx < px { px - 120.0 } else { px + 120.0 }, my)
            } else {
                (guard, line.min((py - 60.0).max(MALLET_R)))
            }
        } else {
            home
        };
        clamp_mallet(seat, tx, flip(ty))
    }

    fn run(&mut self, dt: f64, bots: &[(usize, u8)]) -> Vec<Value> {
        let mut ev = vec![];
        self.clock += dt.clamp(0.0, 0.05);
        while self.clock >= DT && self.winner.is_none() {
            self.clock -= DT;
            self.slip_in -= DT;
            if self.slip_in <= 0.0 {
                self.slip_in = 0.6;
                self.slip = self.rng.next() * 2.0 - 1.0;
            }
            for &(seat, level) in bots {
                // the bot is slower than a finger, more so at low levels
                self.plan_in[seat] -= DT;
                if self.plan_in[seat] <= 0.0 {
                    // the reaction time of the level
                    self.plan_in[seat] = [0.0, 0.22, 0.1, 0.02][usize::from(level)];
                    self.plan[seat] = self.think(seat, level);
                }
                let (tx, ty) = self.plan[seat];
                let m = self.mallets[seat];
                let (dx, dy) = (tx - m.x, ty - m.y);
                let d = (dx * dx + dy * dy).sqrt();
                let reach = [0.0, 550.0, 1000.0, 1700.0][usize::from(level)] * DT;
                let f = if d > reach { reach / d } else { 1.0 };
                self.aim[seat] = (m.x + dx * f, m.y + dy * f);
            }
            self.tick_once(&mut ev);
        }
        ev
    }

    fn set_aim(&mut self, seat: usize, x: f64, y: f64) {
        if x.is_finite() && y.is_finite() {
            self.aim[seat] = clamp_mallet(seat, x, y);
        }
    }
}

impl Engine for Hockey {
    fn id(&self) -> &'static str {
        "hockey"
    }
    fn seats(&self) -> usize {
        2
    }
    fn current(&self) -> Option<usize> {
        // both play at once
        if self.winner.is_some() {
            None
        } else {
            Some(0)
        }
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.winner.is_some() {
            return Err("The match is over".into());
        }
        if seat > 1 || a["t"] != "move" {
            return Err("bad move".into());
        }
        match (a["x"].as_f64(), a["y"].as_f64()) {
            (Some(x), Some(y)) => {
                self.set_aim(seat, x, y);
                Ok(vec![])
            }
            _ => Err("bad move".into()),
        }
    }
    fn tick(&mut self, dt: f64, input: &Value) -> Option<Value> {
        for a in input["a"].as_array().into_iter().flatten().take(2) {
            if let (Some(s), Some(x), Some(y)) = (a[0].as_u64(), a[1].as_f64(), a[2].as_f64()) {
                if s < 2 {
                    self.set_aim(s as usize, x, y);
                }
            }
        }
        let mut bots = vec![];
        if self.bot > 0 {
            bots.push((1, self.bot));
        }
        // a friend who lost the connection is played by the normal bot
        for s in input["gone"].as_array().into_iter().flatten().take(2) {
            if let Some(s @ 0..=1) = s.as_u64() {
                bots.push((s as usize, 2));
            }
        }
        let ev = self.run(dt, &bots);
        let mut v = self.view(0);
        v["ev"] = json!(ev);
        Some(v)
    }
    fn view(&self, _seat: i32) -> Value {
        let at = |d: &Disc| json!([d.x.round(), d.y.round()]);
        json!({"game": "hockey", "race": true, "seats": 2,
               "puck": at(&self.puck), "m": [at(&self.mallets[0]), at(&self.mallets[1])],
               "score": self.score, "target": self.target,
               "wait": (self.wait.max(0.0) * 1000.0).round(),
               "hold": [self.held.0, (POSSESSION - self.held.1).ceil()],
               "turn": self.current(), "winner": self.winner,
               "over": self.winner.is_some(), "draw": false})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        self.winner.is_none().then(|| {
            let (x, y) = self.think(0, level.clamp(1, 3));
            json!({"t": "move", "x": x, "y": y})
        })
    }
    fn winner(&self) -> Option<usize> {
        self.winner
    }
    fn geometry(&self) -> Value {
        json!({"w": W, "h": H, "goal": GOAL, "puck": PUCK_R, "mallet": MALLET_R})
    }
    fn rules(&self) -> Vec<String> {
        vec![
            format!("First to {} goals wins", self.target),
            "Drag your mallet; it stays in your half".into(),
            "Keep the puck 7 seconds and you lose it".into(),
            "Whoever lets a goal in serves next".into(),
        ]
    }
    fn stats(&self, seat: usize) -> Value {
        json!({"won": u8::from(self.winner == Some(seat)),
               "points": self.score.get(seat).copied().unwrap_or(0)})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn game(bot: u8, seed: u32) -> Hockey {
        Hockey::new(&json!({"seats": 2, "seed": seed, "opts": {"bot": bot}})).unwrap()
    }

    #[test]
    fn a_still_player_loses_to_every_bot_level_and_the_puck_stays_on_the_table() {
        for level in 1..=3 {
            let mut h = game(level, 11);
            // the player's mallet waits out of the way in a corner
            h.set_aim(0, 0.0, H);
            for _ in 0..60 * 600 {
                let v = h.tick(1.0 / 60.0, &json!({})).unwrap();
                let (x, y) = (
                    v["puck"][0].as_f64().unwrap(),
                    v["puck"][1].as_f64().unwrap(),
                );
                assert!((PUCK_R - 1.0..=W - PUCK_R + 1.0).contains(&x), "{x}");
                assert!((-200.0..=H + 200.0).contains(&y), "{y}");
                if h.winner.is_some() {
                    break;
                }
            }
            assert_eq!(h.winner, Some(1), "level {level} {:?}", h.score);
        }
    }

    #[test]
    fn two_bots_finish_a_match() {
        let mut h = game(3, 5);
        for _ in 0..60 * 900 {
            h.tick(1.0 / 60.0, &json!({"gone": [0]}));
            if h.winner.is_some() {
                break;
            }
        }
        assert!(h.score[0] + h.score[1] > 0, "{:?}", h.score);
    }

    #[test]
    fn mallets_keep_to_their_half_and_bad_input_is_ignored() {
        let mut h = game(0, 1);
        h.act(0, &json!({"t": "move", "x": -900, "y": 0})).unwrap();
        h.act(1, &json!({"t": "move", "x": 9000, "y": 9000}))
            .unwrap();
        for _ in 0..120 {
            h.tick(1.0 / 60.0, &json!({"a": [[7, 1, 1], [0, null, 2]]}));
        }
        assert!(h.mallets[0].y >= H / 2.0 + MALLET_R - 1.0);
        assert!(h.mallets[1].y <= H / 2.0 - MALLET_R + 1.0);
        assert!(h.act(0, &json!({"t": "jump"})).is_err());
    }

    #[test]
    fn a_hard_hit_never_passes_through_the_mallet() {
        let mut h = game(0, 2);
        h.wait = 0.0;
        h.puck = Disc {
            x: 300.0,
            y: 500.0,
            vx: 0.0,
            vy: 2100.0,
        };
        let mut hit = false;
        for _ in 0..60 {
            h.tick(1.0 / 60.0, &json!({}));
            assert!(h.puck.y < h.mallets[0].y);
            hit |= h.puck.vy < 0.0;
        }
        assert!(hit);
    }

    #[test]
    fn the_levels_are_really_different() {
        // goals (bot, stand-in) of a level against the normal bot
        let goals = |level: u8| {
            (1..=12).fold((0, 0), |(top, bottom), seed| {
                let mut h = game(level, seed);
                for _ in 0..60 * 900 {
                    h.tick(1.0 / 60.0, &json!({"gone": [0]}));
                    if h.winner.is_some() {
                        break;
                    }
                }
                (top + h.score[1], bottom + h.score[0])
            })
        };
        let (easy, normal) = goals(1);
        assert!(easy * 2 < normal, "{easy} {normal}");
        let (expert, normal) = goals(3);
        assert!(expert > normal * 2, "{expert} {normal}");
    }
}
