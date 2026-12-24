//! Sora Runner 3D: deterministic endless-chase simulation (fixed 60 Hz).
//! Coordinates: `d` = distance along the path, `x` = sideways, `y` = height. The renderer bends
//! the path at junctions; the rules never need to know about world space.
use super::RunnerSave;
use crate::rng::Rng;
use serde_json::{json, Value};

pub const DT: f64 = 1.0 / 60.0;
pub const LANE: f64 = 1.8;

pub const JUNGLE: u8 = 0;
pub const ROAD: u8 = 1;
pub const DESERT: u8 = 2;
pub const SNOW: u8 = 3;
pub const RIVER: u8 = 4;
pub const MOON: u8 = 5;
pub const MOUNTAIN: u8 = 6;
pub const SEA: u8 = 7;
pub const SPACE: u8 = 8;
pub const DEEP: u8 = 9;
/// Sprint race length.
pub const SPRINT_M: f64 = 1000.0;

/// Obstacle kinds: jump over, slide/dive under, change lane, hole (jump), moving.
pub const LOW: u8 = 0;
pub const HIGH: u8 = 1;
pub const WALL: u8 = 2;
pub const HOLE: u8 = 3;
pub const MOVER: u8 = 4;

pub const P_MAGNET: u8 = 0;
pub const P_SHIELD: u8 = 1;
pub const P_BOARD: u8 = 2;
pub const P_DOUBLE: u8 = 3;

/// Junction: swipes pick a route inside this window; the route locks near the end.
const WINDOW: f64 = 30.0;
const LOCK: f64 = 10.0;
const JUMP_V: f64 = 8.4;
const SLIDE_T: f64 = 0.7;
const STUMBLE_T: f64 = 6.0;
const HANG_Y: f64 = 2.4;
const TUT_END: f64 = 330.0;

/// Per-biome resistance profile.
pub struct Biome {
    pub id: &'static str,
    pub name: &'static str,
    pub speed: f64,
    pub grip: f64,
    pub gravity: f64,
    pub lanes: i32,
}

pub const BIOMES: [Biome; 10] = [
    Biome {
        id: "jungle",
        name: "Jungle",
        speed: 1.0,
        grip: 1.0,
        gravity: 24.0,
        lanes: 3,
    },
    Biome {
        id: "road",
        name: "Village road",
        speed: 1.06,
        grip: 1.1,
        gravity: 24.0,
        lanes: 3,
    },
    Biome {
        id: "desert",
        name: "Desert",
        speed: 0.93,
        grip: 0.85,
        gravity: 24.0,
        lanes: 5,
    },
    Biome {
        id: "snow",
        name: "Snow & ice",
        speed: 1.02,
        grip: 0.45,
        gravity: 24.0,
        lanes: 3,
    },
    Biome {
        id: "river",
        name: "River",
        speed: 0.82,
        grip: 0.6,
        gravity: 20.0,
        lanes: 5,
    },
    Biome {
        id: "moon",
        name: "Moon",
        speed: 0.9,
        grip: 0.8,
        gravity: 10.0,
        lanes: 5,
    },
    Biome {
        id: "mountain",
        name: "Mountain",
        speed: 0.95,
        grip: 0.9,
        gravity: 24.0,
        lanes: 3,
    },
    Biome {
        id: "sea",
        name: "Sea",
        speed: 0.85,
        grip: 0.6,
        gravity: 22.0,
        lanes: 5,
    },
    Biome {
        id: "space",
        name: "Space station",
        speed: 0.95,
        grip: 0.85,
        gravity: 12.0,
        lanes: 3,
    },
    Biome {
        id: "deep",
        name: "Underwater",
        speed: 0.78,
        grip: 0.55,
        gravity: 11.0,
        lanes: 5,
    },
];

pub fn is_water(b: u8) -> bool {
    b == RIVER || b == SEA || b == DEEP
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Mode {
    Endless,
    Daily,
    Time,
    Lab,
    Tutorial,
    Sprint,
}

impl Mode {
    pub fn parse(s: &str) -> Mode {
        match s {
            "daily" => Mode::Daily,
            "time" => Mode::Time,
            "lab" => Mode::Lab,
            "tutorial" => Mode::Tutorial,
            "sprint" => Mode::Sprint,
            _ => Mode::Endless,
        }
    }
    pub fn as_str(&self) -> &'static str {
        match self {
            Mode::Endless => "endless",
            Mode::Daily => "daily",
            Mode::Time => "time",
            Mode::Lab => "lab",
            Mode::Tutorial => "tutorial",
            Mode::Sprint => "sprint",
        }
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Act {
    Left,
    Right,
    Up,
    Down,
    Tap,
}

impl Act {
    pub fn parse(s: &str) -> Option<Act> {
        Some(match s {
            "left" => Act::Left,
            "right" => Act::Right,
            "up" => Act::Up,
            "down" => Act::Down,
            "tap" => Act::Tap,
            _ => return None,
        })
    }
}

#[derive(Clone, Debug)]
pub struct Obstacle {
    pub d: f64,
    /// Lane position at the moment of contact.
    pub x: f64,
    pub kind: u8,
    /// Movers slide in from this side (-1 / 1).
    pub from: f64,
    pub done: bool,
}

impl Obstacle {
    /// Movers depend only on distance to the hero, so they are fully predictable.
    pub fn x_at(&self, hero_d: f64) -> f64 {
        if self.kind == MOVER {
            self.x + self.from * ((self.d - hero_d - 4.0).max(0.0) * 0.16).min(LANE * 2.0)
        } else {
            self.x
        }
    }
}

#[derive(Clone, Debug)]
pub struct Anchor {
    pub d: f64,
    pub x: f64,
    pub weak: bool,
    /// Position inside its ravine (two anchors may share a step).
    pub step: usize,
}

#[derive(Clone, Debug)]
pub struct Ravine {
    pub from: f64,
    pub to: f64,
    pub anchors: Vec<Anchor>,
    /// A zipline instead of branches, at this sideways position.
    pub zip: Option<f64>,
}

/// Broad high branch / rooftop that can be landed on and run along.
#[derive(Clone, Debug)]
pub struct Platform {
    pub from: f64,
    pub to: f64,
    pub x: f64,
    pub h: f64,
}

#[derive(Clone, Copy, Debug)]
pub struct Exit {
    pub dir: i32,
    pub biome: u8,
    pub risky: bool,
}

#[derive(Clone, Debug)]
pub struct Segment {
    pub index: u32,
    pub start: f64,
    pub end: f64,
    pub biome: u8,
    pub weather: u8,
    pub tod: u8,
    pub risky: bool,
    pub turn: i32,
    pub locked: bool,
    pub exits: [Exit; 3],
}

#[derive(Clone, Debug, PartialEq)]
pub enum State {
    Run,
    /// Hanging on anchor `i` of ravine `r` for `t` seconds.
    Hang {
        r: usize,
        i: usize,
        t: f64,
    },
    /// Moving from one grip to the next (the old grip is released only now).
    Swing {
        r: usize,
        to: Option<usize>,
        t: f64,
        from_d: f64,
        from_x: f64,
    },
    /// Riding a zipline across ravine `r`.
    Zip {
        r: usize,
    },
}

pub struct Config {
    pub mode: Mode,
    pub seed: u32,
    pub ranked: bool,
}

pub struct Run {
    pub mode: Mode,
    pub seed: u32,
    pub ranked: bool,
    pub vanara: bool,
    agility: f64,
    grip_skill: f64,
    focus: f64,
    gloves: bool,
    boots: bool,
    wings: bool,
    glide: f64,
    glided: bool,
    vault: f64,
    pub time: f64,
    acc: f64,
    pub d: f64,
    pub x: f64,
    pub y: f64,
    pub vy: f64,
    pub(crate) lane: i32,
    slide: f64,
    pub state: State,
    pick: i32,
    pub stumble: f64,
    pub over: bool,
    pub revived: bool,
    cause: &'static str,
    pub coins_got: u32,
    bonus: f64,
    pub combo: u32,
    combo_t: f64,
    pub best_combo: u32,
    pub transfers: u32,
    pub dodges: u32,
    pub turns: u32,
    pub magnet: f64,
    pub shield: f64,
    pub board: f64,
    pub double: f64,
    safe: f64,
    pub segs: Vec<Segment>,
    pub obstacles: Vec<Obstacle>,
    pub ravines: Vec<Ravine>,
    pub platforms: Vec<Platform>,
    pub coins: Vec<[f64; 3]>,
    pub powers: Vec<(f64, f64, u8)>,
    pub seen: u32,
    safe_lane: i32,
    ev: Vec<&'static str>,
}

fn mix(a: u32, b: u32, c: u32) -> u32 {
    let mut h = a ^ 0x9e37_79b9;
    for v in [b, c] {
        h = (h ^ v).wrapping_mul(0x85eb_ca6b);
        h ^= h >> 13;
    }
    h
}

pub fn base_speed(d: f64) -> f64 {
    (11.0 + d * 0.0035).min(21.0)
}

impl Run {
    pub fn new(save: &RunnerSave, cfg: &Config) -> Run {
        let neutral = cfg.ranked;
        let lvl = |id: &str| if neutral { 0.0 } else { save.skill(id) as f64 };
        let mut r = Run {
            mode: cfg.mode,
            seed: cfg.seed,
            ranked: cfg.ranked,
            vanara: save.hero == "vanara",
            agility: 1.0 + 0.1 * lvl("agility"),
            grip_skill: lvl("grip"),
            focus: lvl("focus"),
            gloves: !neutral && save.owned.contains("t_gloves"),
            boots: !neutral && save.owned.contains("t_boots"),
            wings: !neutral && save.owned.contains("t_wings"),
            glide: 0.0,
            glided: false,
            vault: 0.0,
            time: 0.0,
            acc: 0.0,
            d: 0.0,
            x: 0.0,
            y: 0.0,
            vy: 0.0,
            lane: 0,
            slide: 0.0,
            state: State::Run,
            pick: 0,
            stumble: 0.0,
            over: false,
            revived: false,
            cause: "",
            coins_got: 0,
            bonus: 0.0,
            combo: 0,
            combo_t: 0.0,
            best_combo: 0,
            transfers: 0,
            dodges: 0,
            turns: 0,
            magnet: 0.0,
            shield: 0.0,
            board: 0.0,
            double: 0.0,
            safe: 0.0,
            segs: Vec::new(),
            obstacles: Vec::new(),
            ravines: Vec::new(),
            platforms: Vec::new(),
            coins: Vec::new(),
            powers: Vec::new(),
            seen: 0,
            safe_lane: 0,
            ev: Vec::new(),
        };
        if cfg.mode == Mode::Tutorial {
            r.build_tutorial();
        } else {
            r.add_segment(0, 0.0, JUNGLE, false);
        }
        r
    }

    /// Nothing ends the run while practising.
    fn practice(&self) -> bool {
        matches!(self.mode, Mode::Lab | Mode::Tutorial)
    }

    // ------------------------------------------------------------------ tutorial

    fn build_tutorial(&mut self) {
        let exit = |dir, biome| Exit {
            dir,
            biome,
            risky: false,
        };
        self.push_segment(Segment {
            index: 0,
            start: 0.0,
            end: TUT_END,
            biome: JUNGLE,
            weather: 0,
            tod: 0,
            risky: false,
            turn: 0,
            locked: false,
            exits: [exit(-1, ROAD), exit(0, SNOW), exit(1, DESERT)],
        });
        let wall = |d, x, kind| Obstacle {
            d,
            x,
            kind,
            from: 0.0,
            done: false,
        };
        self.obstacles.push(wall(30.0, 0.0, WALL));
        for x in [-LANE, 0.0, LANE] {
            self.obstacles.push(wall(65.0, x, LOW));
            self.obstacles.push(wall(100.0, x, HIGH));
            self.obstacles.push(wall(135.0, x, LOW));
        }
        let anchors = (0..3)
            .map(|step| Anchor {
                d: 173.0 + step as f64 * 6.5,
                x: 0.0,
                weak: false,
                step,
            })
            .collect();
        self.ravines.push(Ravine {
            from: 170.0,
            to: 192.5,
            anchors,
            zip: None,
        });
        self.powers.push((220.0, 0.0, P_SHIELD));
        for k in 0..14 {
            self.coins.push([228.0 + k as f64 * 2.0, 0.0, 0.6]);
        }
    }

    /// The action the lesson is waiting for. The world stands still until it arrives.
    pub fn wait(&self) -> Option<&'static str> {
        if self.mode != Mode::Tutorial || self.over {
            return None;
        }
        if matches!(self.state, State::Hang { .. }) {
            return Some("tap");
        }
        if self.state != State::Run {
            return None;
        }
        let d = self.d;
        let ground = self.y < 0.05 && self.vy <= 0.0;
        let at = |from: f64, to: f64| d >= from && d < to;
        if at(23.0, 29.0) && self.lane == 0 {
            Some("lr")
        } else if (at(60.5, 64.0) || at(130.5, 134.0) || at(165.5, 169.0)) && ground {
            Some("up")
        } else if at(95.5, 99.0) && self.slide <= 0.0 {
            Some("down")
        } else if at(131.0, 150.0) && self.y > 1.0 && !self.glided {
            Some("up")
        } else if at(TUT_END - 18.0, TUT_END - LOCK) && !self.current().locked && self.pick == 0 {
            Some("lr")
        } else {
            None
        }
    }

    fn lesson(&self) -> (&'static str, usize) {
        const L: [(&str, f64); 8] = [
            ("lane", 48.0),
            ("jump", 82.0),
            ("slide", 115.0),
            ("glide", 155.0),
            ("branch", 198.0),
            ("power", 262.0),
            ("route", TUT_END),
            ("chase", f64::MAX),
        ];
        let i = L.iter().position(|l| self.d < l.1).unwrap_or(L.len() - 1);
        (L[i].0, i)
    }

    pub fn current(&self) -> &Segment {
        self.segs
            .iter()
            .find(|s| self.d < s.end)
            .unwrap_or_else(|| &self.segs[self.segs.len() - 1])
    }

    fn biome(&self) -> &'static Biome {
        &BIOMES[self.current().biome as usize]
    }

    /// How long a grip lasts. Room races are equal for both heroes.
    pub fn hang_max(&self) -> f64 {
        let hero = if self.vanara && !self.ranked {
            1.0
        } else {
            0.0
        };
        3.0 + hero + 0.4 * self.grip_skill + if self.gloves { 0.6 } else { 0.0 }
    }

    fn add_segment(&mut self, index: u32, start: f64, biome: u8, risky: bool) {
        let mut rng = Rng::new(mix(self.seed, index, (biome as u32) * 2 + risky as u32));
        // About a minute in one world before the next choice of route.
        let len = 640.0 + rng.below(8) as f64 * 20.0;
        let end = start + len;
        let weather = if index == 0 { 0 } else { rng.below(3) as u8 };
        let tod = if index == 0 { 0 } else { rng.below(3) as u8 };
        // Three different neighbouring biomes; one side route is the risky, coin-rich one.
        let mut pool: Vec<u8> = (0..BIOMES.len() as u8).filter(|&b| b != biome).collect();
        let risky_dir = if rng.below(2) == 0 { -1 } else { 1 };
        let mut exits = [Exit {
            dir: 0,
            biome,
            risky: false,
        }; 3];
        for (k, dir) in [-1i32, 0, 1].into_iter().enumerate() {
            let b = pool.remove(rng.below(pool.len()));
            exits[k] = Exit {
                dir,
                biome: b,
                risky: dir == risky_dir,
            };
        }
        self.push_segment(Segment {
            index,
            start,
            end,
            biome,
            weather,
            tod,
            risky,
            turn: 0,
            locked: false,
            exits,
        });
        if self.mode != Mode::Tutorial {
            self.fill(&mut rng, start, end, biome, risky, index);
        }
    }

    fn push_segment(&mut self, s: Segment) {
        self.seen |= 1 << s.biome;
        self.segs.push(s);
        if self.segs.len() > 3 {
            self.segs.remove(0);
        }
    }

    /// Builds rows so that there is always at least one lane with a fair answer.
    fn fill(&mut self, rng: &mut Rng, start: f64, end: f64, biome: u8, risky: bool, index: u32) {
        let b = &BIOMES[biome as usize];
        let half = b.lanes / 2;
        let mut at = start + if index == 0 { 40.0 } else { 26.0 };
        let stop = end - WINDOW - 6.0;
        // Gaps come back every so often: branches in the jungle, ziplines in the mountains.
        let gaps = biome == JUNGLE || biome == MOUNTAIN;
        let mut next_gap = start
            + if index == 0 {
                90.0
            } else {
                70.0 + rng.below(50) as f64
            };
        let mut row = 0;
        self.safe_lane = self.safe_lane.clamp(-half, half);
        while at < stop {
            if gaps && at >= next_gap - 14.0 && next_gap < stop - 50.0 {
                let g = next_gap.max(at + 12.0);
                let zip = biome == MOUNTAIN || rng.below(4) == 0;
                at = if zip {
                    self.add_zip(g)
                } else {
                    self.add_ravine(rng, g, half)
                } + 16.0;
                next_gap = at + 150.0 + rng.below(80) as f64;
                continue;
            }
            // Safe lane moves at most one step per row.
            self.safe_lane = (self.safe_lane + rng.below(3) as i32 - 1).clamp(-half, half);
            let sx = self.safe_lane as f64 * LANE;
            let level = (at / 1500.0).min(1.0);
            let density = 0.3 + 0.3 * level + if risky { 0.15 } else { 0.0 };
            for l in -half..=half {
                if l == self.safe_lane {
                    continue;
                }
                if rng.next() < density {
                    let roll = rng.below(10);
                    let kind = match roll {
                        0..=4 => WALL,
                        5 => LOW,
                        6 => HIGH,
                        7 => HOLE,
                        _ => {
                            if at > 250.0 {
                                MOVER
                            } else {
                                WALL
                            }
                        }
                    };
                    let from = if l >= 0 { 1.0 } else { -1.0 };
                    self.obstacles.push(Obstacle {
                        d: at,
                        x: l as f64 * LANE,
                        kind,
                        from,
                        done: false,
                    });
                }
            }
            // The safe lane may still ask for a jump or a slide.
            let ask = if row > 1 && rng.next() < 0.35 + 0.25 * level {
                Some([LOW, HIGH, LOW, HOLE][rng.below(4)])
            } else {
                None
            };
            if let Some(kind) = ask {
                self.obstacles.push(Obstacle {
                    d: at,
                    x: sx,
                    kind,
                    from: 0.0,
                    done: false,
                });
            }
            // A high branch / ledge with bonus coins.
            if (biome == JUNGLE || biome == ROAD) && ask.is_none() && rng.next() < 0.1 {
                self.platforms.push(Platform {
                    from: at + 3.0,
                    to: at + 11.0,
                    x: sx,
                    h: 1.25,
                });
                for k in 0..4 {
                    self.coins.push([at + 4.0 + k as f64 * 1.8, sx, 1.9]);
                }
            } else {
                let n = if risky { 6 } else { 3 };
                for k in 0..n {
                    let y = if ask == Some(LOW) || ask == Some(HOLE) {
                        0.6 + if k == n / 2 { 0.5 } else { 0.0 }
                    } else {
                        0.6
                    };
                    self.coins.push([at + 1.0 + k as f64 * 1.4, sx, y]);
                }
            }
            // Low gravity means long jumps, so rows are spread further apart.
            let gap = base_speed(at) * b.speed * if b.gravity < 15.0 { 1.55 } else { 1.0 };
            // At least 0.95 s between rows, so a jump always lands before the next answer is due.
            let step = gap * (1.15 - 0.2 * level) + rng.below(6) as f64;
            if row % 9 == 6 {
                let kind = [P_MAGNET, P_SHIELD, P_BOARD, P_DOUBLE][rng.below(4)];
                self.powers.push((at + step * 0.75, sx, kind));
            }
            at += step.max(13.0);
            row += 1;
        }
    }

    fn add_ravine(&mut self, rng: &mut Rng, from: f64, half: i32) -> f64 {
        let steps = 3 + rng.below(3);
        let mut anchors = Vec::new();
        let mut lane = self.safe_lane.clamp(-half, half);
        for step in 0..steps {
            let d = from + 3.0 + step as f64 * 6.5;
            if step > 0 {
                lane = (lane + rng.below(3) as i32 - 1).clamp(-half, half);
            }
            anchors.push(Anchor {
                d,
                x: lane as f64 * LANE,
                weak: false,
                step,
            });
            // Fork in the canopy: a second, weak branch carrying extra coins.
            if step > 0 && step + 1 < steps && rng.next() < 0.35 {
                let other = if lane >= half { lane - 1 } else { lane + 1 };
                anchors.push(Anchor {
                    d,
                    x: other as f64 * LANE,
                    weak: true,
                    step,
                });
                self.coins.push([d, other as f64 * LANE, 1.6]);
                self.coins.push([d + 0.8, other as f64 * LANE, 1.6]);
            }
            self.coins.push([d + 3.0, lane as f64 * LANE, 2.0]);
        }
        let to = from + 3.0 + steps as f64 * 6.5;
        self.safe_lane = lane;
        self.ravines.push(Ravine {
            from,
            to,
            anchors,
            zip: None,
        });
        to
    }

    fn add_zip(&mut self, from: f64) -> f64 {
        let to = from + 30.0;
        let x = self.safe_lane as f64 * LANE;
        for k in 0..8 {
            self.coins.push([from + 4.0 + k as f64 * 3.0, x, 2.2]);
        }
        self.ravines.push(Ravine {
            from,
            to,
            anchors: Vec::new(),
            zip: Some(x),
        });
        to
    }

    // ------------------------------------------------------------------ input

    fn in_window(&self) -> bool {
        let s = self.current();
        !s.locked && self.d > s.end - WINDOW
    }

    fn steer(&mut self, dir: i32) {
        match self.state {
            State::Run => {
                if self.in_window() {
                    let end = self.current().end;
                    self.pick = (self.pick + dir).clamp(-1, 1);
                    let pick = self.pick;
                    if let Some(s) = self.segs.iter_mut().find(|s| s.end == end) {
                        s.turn = pick;
                    }
                    self.ev.push("pick");
                } else {
                    let half = self.biome().lanes / 2;
                    let next = (self.lane + dir).clamp(-half, half);
                    if next != self.lane {
                        self.lane = next;
                        self.ev.push("lane");
                    }
                }
            }
            State::Hang { .. } => {
                // Choose which branch of a fork to reach for.
                let half = self.biome().lanes / 2;
                self.lane = (self.lane + dir).clamp(-half, half);
                self.ev.push("lane");
            }
            State::Swing { .. } | State::Zip { .. } => {}
        }
    }

    /// The branch the next transfer will reach: nearest to the chosen lane, strong one on a tie.
    pub fn target(&self) -> Option<(usize, usize)> {
        let (r, i) = match self.state {
            State::Hang { r, i, .. } => (r, i),
            _ => return None,
        };
        let rv = &self.ravines[r];
        let step = rv.anchors[i].step + 1;
        let want = self.lane as f64 * LANE;
        rv.anchors
            .iter()
            .enumerate()
            .filter(|(_, a)| a.step == step)
            .min_by(|(_, a), (_, b)| {
                let ka = (a.x - want).abs() + if a.weak { 0.1 } else { 0.0 };
                let kb = (b.x - want).abs() + if b.weak { 0.1 } else { 0.0 };
                ka.total_cmp(&kb)
            })
            .map(|(k, _)| (r, k))
    }

    pub fn act(&mut self, a: Act) {
        if self.over {
            return;
        }
        if let Some(need) = self.wait() {
            let ok = match need {
                "lr" => matches!(a, Act::Left | Act::Right),
                "up" => a == Act::Up,
                "down" => a == Act::Down,
                _ => matches!(a, Act::Tap | Act::Up),
            };
            if !ok {
                return;
            }
        }
        match a {
            Act::Left => self.steer(-1),
            Act::Right => self.steer(1),
            Act::Up | Act::Tap => match self.state {
                State::Run => {
                    let near_ravine = self
                        .ravines
                        .iter()
                        .any(|r| self.d > r.from - 5.0 && self.d < r.from);
                    let air = self.y > self.floor() + 0.3;
                    if a == Act::Up && air && !self.glided && !is_water(self.current().biome) {
                        self.glided = true;
                        self.glide = if self.wings { 1.7 } else { 0.9 };
                        self.ev.push("glide");
                    } else if a == Act::Up || near_ravine {
                        self.jump();
                    }
                }
                State::Hang { r, t, .. } => {
                    let to = self.target().map(|x| x.1);
                    // Timing bonus: release on the forward part of the swing.
                    if (t * 4.2).sin() > 0.35 {
                        self.style(10.0);
                        self.ev.push("perfect");
                    }
                    let (from_d, from_x) = (self.d, self.x);
                    self.state = State::Swing {
                        r,
                        to,
                        t: 0.0,
                        from_d,
                        from_x,
                    };
                    self.ev.push("swing");
                }
                State::Swing { .. } | State::Zip { .. } => {}
            },
            Act::Down => {
                if self.state == State::Run {
                    if self.y > self.floor() + 0.05 {
                        self.vy = -14.0;
                    }
                    self.slide = SLIDE_T;
                    self.glide = 0.0;
                    self.ev.push("slide");
                }
            }
        }
    }

    fn jump(&mut self) {
        if self.y <= self.floor() + 0.08 && self.vy <= 0.0 {
            self.vy = JUMP_V * if self.board > 0.0 { 1.1 } else { 1.0 };
            self.slide = 0.0;
            self.ev.push("jump");
            // Jumping right at a low obstacle is a vault: faster looking and worth style.
            let (d, x) = (self.d, self.x);
            if self.obstacles.iter().any(|o| {
                !o.done && o.kind == LOW && o.d > d && o.d - d < 2.6 && (o.x - x).abs() < 0.95
            }) {
                self.vault = 0.5;
                self.style(8.0);
                self.ev.push("vault");
            }
        }
    }

    /// Height of whatever is under the hero right now.
    fn floor(&self) -> f64 {
        self.platforms
            .iter()
            .find(|p| {
                self.d >= p.from
                    && self.d <= p.to
                    && (p.x - self.x).abs() < 0.9
                    && self.y >= p.h - 0.35
            })
            .map_or(0.0, |p| p.h)
    }

    fn style(&mut self, pts: f64) {
        self.combo = if self.combo_t > 0.0 {
            (self.combo + 1).min(20)
        } else {
            1
        };
        self.combo_t = 3.5;
        self.best_combo = self.best_combo.max(self.combo);
        let mult = 1.0 + (self.combo.min(10) as f64) * 0.1;
        self.bonus += pts * mult * if self.double > 0.0 { 2.0 } else { 1.0 };
    }

    pub fn score(&self) -> i64 {
        (self.d + self.bonus) as i64
    }

    /// Small wallet reward (the daily cap is applied by the save).
    pub fn reward(&self) -> i64 {
        if self.practice() || self.ranked {
            0
        } else {
            ((self.coins_got as i64) / 8 + (self.d as i64) / 300).min(super::RUN_COIN_CAP)
        }
    }

    // ------------------------------------------------------------------ step

    pub fn take_events(&mut self) -> Vec<&'static str> {
        std::mem::take(&mut self.ev)
    }

    pub fn step(&mut self, dt: f64) {
        self.ev.clear();
        if self.wait().is_some() && !matches!(self.state, State::Hang { .. }) {
            self.acc = 0.0;
            return;
        }
        self.acc += dt.clamp(0.0, 0.1);
        while self.acc >= DT && !self.over {
            self.acc -= DT;
            self.tick();
            if self.wait().is_some() && !matches!(self.state, State::Hang { .. }) {
                self.acc = 0.0;
            }
        }
    }

    fn fail(&mut self, cause: &'static str) {
        self.over = true;
        self.cause = cause;
        self.ev.push("die");
    }

    fn finish(&mut self, cause: &'static str) {
        self.over = true;
        self.cause = cause;
        self.ev.push("finish");
    }

    fn tick(&mut self) {
        self.time += DT;
        if self.mode == Mode::Time && self.time >= 90.0 {
            self.fail("time");
            return;
        }
        if self.mode == Mode::Sprint && self.d >= SPRINT_M {
            self.finish("finish");
            return;
        }
        if self.mode == Mode::Tutorial && self.d >= TUT_END + 70.0 {
            self.finish("tutorial");
            return;
        }
        for t in [
            &mut self.magnet,
            &mut self.shield,
            &mut self.board,
            &mut self.double,
            &mut self.safe,
            &mut self.stumble,
            &mut self.combo_t,
            &mut self.slide,
            &mut self.glide,
            &mut self.vault,
        ] {
            *t = (*t - DT).max(0.0);
        }
        if self.combo_t <= 0.0 {
            self.combo = 0;
        }
        match self.state.clone() {
            State::Run => self.tick_run(),
            State::Hang { r, i, t } => {
                let t = t + DT;
                let a = self.ravines[r].anchors[i].clone();
                self.d = a.d;
                self.x = a.x;
                self.y = HANG_Y;
                let max = if a.weak { 1.1 } else { self.hang_max() };
                if t >= max && !self.practice() {
                    self.fell(r, "grip");
                } else {
                    self.state = State::Hang {
                        r,
                        i,
                        t: t.min(max),
                    };
                }
            }
            State::Swing {
                r,
                to,
                t,
                from_d,
                from_x,
            } => {
                let t = t + DT;
                let k = (t / 0.4).min(1.0);
                let (td, tx) = match to {
                    Some(j) => (self.ravines[r].anchors[j].d, self.ravines[r].anchors[j].x),
                    None => (self.ravines[r].to + 1.5, from_x),
                };
                self.d = from_d + (td - from_d) * k;
                self.x = from_x + (tx - from_x) * k;
                let end_y = if to.is_some() { HANG_Y } else { 0.0 };
                self.y = HANG_Y + (end_y - HANG_Y) * k + (k * std::f64::consts::PI).sin() * 0.8;
                if k >= 1.0 {
                    self.transfers += 1;
                    self.style(15.0);
                    match to {
                        Some(j) => {
                            self.lane = (tx / LANE).round() as i32;
                            self.state = State::Hang { r, i: j, t: 0.0 };
                            self.ev.push("grab");
                        }
                        None => {
                            self.lane = (tx / LANE).round() as i32;
                            self.y = 0.0;
                            self.vy = 0.0;
                            self.safe = 0.5;
                            self.state = State::Run;
                            self.ev.push("land");
                        }
                    }
                } else {
                    self.state = State::Swing {
                        r,
                        to,
                        t,
                        from_d,
                        from_x,
                    };
                }
            }
            State::Zip { r } => {
                let x = self.ravines[r].zip.unwrap_or(0.0);
                self.d += base_speed(self.d) * 1.2 * DT;
                self.x += (x - self.x).clamp(-9.0 * DT, 9.0 * DT);
                self.y = HANG_Y - 0.6;
                if self.d >= self.ravines[r].to + 1.0 {
                    self.transfers += 1;
                    self.style(20.0);
                    self.lane = (x / LANE).round() as i32;
                    self.y = 0.0;
                    self.vy = 0.0;
                    self.safe = 0.8;
                    self.state = State::Run;
                    self.ev.push("land");
                }
            }
        }
        self.collect();
    }

    /// Fell into a ravine: a shield carries the hero across, Move Lab always does.
    fn fell(&mut self, r: usize, cause: &'static str) {
        if self.practice() || self.mode == Mode::Sprint || self.shield > 0.0 {
            if self.mode == Mode::Sprint {
                self.stumble = STUMBLE_T;
                self.time += 3.0; // penalty
            }
            self.shield = 0.0;
            self.d = self.ravines[r].to + 1.0;
            self.y = 0.0;
            self.vy = 0.0;
            self.safe = 1.5;
            self.state = State::Run;
            self.ev.push("save");
        } else {
            self.fail(cause);
        }
    }

    fn tick_run(&mut self) {
        let b = self.biome();
        let weather = self.current().weather;
        let mut grip = b.grip * if weather == 1 { 0.85 } else { 1.0 };
        if self.boots {
            grip = grip.max(0.8);
        }
        let mut speed = base_speed(self.d) * b.speed;
        if self.board > 0.0 {
            speed *= 1.12;
        }
        if self.stumble > STUMBLE_T - 0.8 {
            speed *= 0.75;
        }
        let prev = self.d;
        self.d += speed * DT;

        let half = b.lanes / 2;
        self.lane = self.lane.clamp(-half, half);
        let tx = self.lane as f64 * LANE;
        let side = 13.0 * grip.max(0.45) * self.agility * DT;
        self.x += (tx - self.x).clamp(-side, side);

        // vertical
        let floor = self.floor();
        if self.y > floor || self.vy > 0.0 {
            self.vy -= b.gravity * DT;
            if self.glide > 0.0 {
                self.vy = self.vy.max(-1.6);
            }
            self.y += self.vy * DT;
            if self.y <= floor && self.vy <= 0.0 {
                self.y = floor;
                self.vy = 0.0;
                self.glide = 0.0;
                self.glided = false;
                self.ev.push("land");
            }
        } else {
            self.y = floor;
            self.vy = 0.0;
            self.glided = false;
        }

        // route choice
        let cur = self.current().clone();
        if !cur.locked && prev < cur.end - WINDOW && self.d >= cur.end - WINDOW {
            self.lane = 0;
            self.pick = 0;
            self.ev.push("junction");
        }
        if !cur.locked && self.d >= cur.end - LOCK {
            let exit = cur.exits[(cur.turn + 1) as usize];
            if let Some(s) = self.segs.iter_mut().find(|s| s.index == cur.index) {
                s.locked = true;
            }
            self.add_segment(cur.index + 1, cur.end, exit.biome, exit.risky);
        }
        let crossed = self
            .segs
            .iter()
            .find(|s| prev < s.end && self.d >= s.end)
            .map(|s| s.turn);
        if let Some(turn) = crossed {
            if turn != 0 {
                self.turns += 1;
                self.style(20.0);
                self.ev.push("turn");
            }
            self.pick = 0;
            self.ev.push("biome");
        }

        // ravines
        if let Some(r) = self
            .ravines
            .iter()
            .position(|r| prev < r.from && self.d >= r.from)
        {
            if self.y > 0.05 {
                // Airborne at the edge: catch the cable or the first branch.
                if self.ravines[r].zip.is_some() {
                    self.state = State::Zip { r };
                    self.slide = 0.0;
                    self.glide = 0.0;
                    self.ev.push("grab");
                    return;
                }
                let first = self.ravines[r].anchors[0].clone();
                let (from_d, from_x) = (self.d, self.x);
                self.lane = (first.x / LANE).round() as i32;
                self.state = State::Hang { r, i: 0, t: 0.0 };
                self.d = from_d.max(first.d - 3.0);
                self.x = from_x;
                self.slide = 0.0;
                self.ev.push("grab");
            } else {
                self.fell(r, "fall");
            }
            return;
        }

        self.hits(prev);
    }

    fn hits(&mut self, prev: f64) {
        let mut hit: Option<u8> = None;
        for o in self.obstacles.iter_mut() {
            if o.done {
                continue;
            }
            let reach = if o.kind == HOLE { 0.7 } else { 0.55 };
            if o.d + reach < prev {
                o.done = true;
                continue;
            }
            if (o.d - self.d).abs() > reach {
                continue;
            }
            let dx = (o.x_at(self.d) - self.x).abs();
            if dx > 0.95 {
                continue;
            }
            let collide = match o.kind {
                LOW => self.y < 0.55,
                HIGH => self.slide <= 0.0 && self.y < 1.9,
                HOLE => self.y < 0.05,
                _ => self.y < 2.2,
            };
            if collide {
                o.done = true;
                hit = Some(o.kind);
                break;
            }
        }
        // Clean pass: the row is behind us and nothing was touched.
        let passed = self.obstacles.iter().any(|o| {
            !o.done
                && o.d < self.d
                && o.d >= prev
                && (o.x_at(self.d) - self.x).abs() < 0.95
                && o.kind != WALL
        });
        if passed && hit.is_none() {
            self.dodges += 1;
            self.style(5.0);
            self.ev.push("clean");
        }
        let kind = match hit {
            Some(k) => k,
            None => return,
        };
        if self.safe > 0.0 {
            return;
        }
        self.combo = 0;
        self.combo_t = 0.0;
        if self.shield > 0.0 {
            self.shield = 0.0;
            self.safe = 1.0;
            self.ev.push("shield_break");
        } else if self.board > 0.0 {
            self.board = 0.0;
            self.safe = 1.0;
            self.ev.push("board_break");
        } else if self.practice() || (self.mode == Mode::Sprint && self.stumble > 0.0) {
            self.stumble = if self.mode == Mode::Sprint {
                STUMBLE_T
            } else {
                self.stumble
            };
            self.safe = 0.6;
            self.ev.push("hit");
        } else if kind == HOLE && self.mode != Mode::Sprint {
            self.fail("fall");
        } else if self.stumble > 0.0 {
            self.fail("caught");
        } else {
            self.stumble = STUMBLE_T;
            self.safe = 0.9;
            self.ev.push("hit");
        }
    }

    fn collect(&mut self) {
        let (d, x, y) = (self.d, self.x, self.y);
        let magnet = self.magnet > 0.0;
        let reach = if magnet { 7.0 } else { 0.8 };
        let mut got = 0;
        self.coins.retain(|c| {
            let near = (c[0] - d).abs() < reach
                && (magnet || ((c[1] - x).abs() < 0.9 && (c[2] - (y + 0.7)).abs() < 1.2));
            if near {
                got += 1;
            }
            !near && c[0] > d - 8.0
        });
        if got > 0 {
            self.coins_got += got;
            self.bonus += got as f64 * if self.double > 0.0 { 10.0 } else { 5.0 };
            self.ev.push("coin");
        }
        let mut picked = 0;
        self.powers.retain(|p| {
            let near = (p.0 - d).abs() < 0.9 && (p.1 - x).abs() < 0.9 && y < 2.2;
            if near {
                picked = p.2 + 1;
            }
            !near && p.0 > d - 8.0
        });
        if picked > 0 {
            let extra = 1.0 + 0.2 * self.focus;
            match picked - 1 {
                P_MAGNET => self.magnet = 8.0 * extra,
                P_SHIELD => self.shield = 12.0 * extra,
                P_BOARD => self.board = 10.0 * extra,
                _ => self.double = 10.0 * extra,
            }
            self.ev.push("power");
        }
        self.obstacles.retain(|o| o.d > d - 8.0);
        self.platforms.retain(|p| p.to > d - 8.0);
        let keep = match self.state {
            State::Run => self.ravines.iter().filter(|r| r.to < d - 10.0).count(),
            _ => 0,
        };
        self.ravines.drain(0..keep);
    }

    pub fn revive(&mut self) -> bool {
        let done = matches!(self.cause, "time" | "finish" | "tutorial");
        if !self.over || self.revived || self.ranked || done {
            return false;
        }
        self.revived = true;
        self.over = false;
        self.cause = "";
        if let Some(r) = self
            .ravines
            .iter()
            .find(|r| self.d >= r.from - 1.0 && self.d <= r.to)
        {
            self.d = r.to + 1.0;
        }
        let d = self.d;
        self.obstacles.retain(|o| o.d > d + 30.0 || o.d < d - 1.0);
        self.state = State::Run;
        self.y = 0.0;
        self.vy = 0.0;
        self.stumble = 0.0;
        self.safe = 2.0;
        true
    }

    // ------------------------------------------------------------------ view

    pub fn view(&self) -> Value {
        let d = self.d;
        let near = |z: f64| z > d - 8.0 && z < d + 95.0;
        let r2 = |v: f64| (v * 100.0).round() / 100.0;
        let seg = self.current();
        let (pose, pose_t) = match &self.state {
            State::Hang { t, .. } => ("hang", *t),
            State::Swing { t, .. } => ("swing", *t),
            State::Zip { .. } => ("zip", 0.0),
            State::Run => {
                if self.over {
                    ("fall", 0.0)
                } else if self.slide > 0.0 {
                    (
                        if is_water(seg.biome) { "dive" } else { "slide" },
                        self.slide,
                    )
                } else if self.y > self.floor() + 0.02 {
                    if self.glide > 0.0 {
                        ("glide", self.glide)
                    } else if self.vault > 0.0 {
                        ("vault", self.vault)
                    } else {
                        ("jump", self.vy)
                    }
                } else if self.board > 0.0 {
                    ("ride", 0.0)
                } else if is_water(seg.biome) {
                    ("swim", 0.0)
                } else {
                    ("run", 0.0)
                }
            }
        };
        let (grip, weak) = match self.state {
            State::Hang { r, i, t } => {
                let weak = self.ravines[r].anchors[i].weak;
                let max = if weak { 1.1 } else { self.hang_max() };
                ((1.0 - t / max).clamp(0.0, 1.0), weak)
            }
            _ => (1.0, false),
        };
        let target = self.target().map(|(r, k)| {
            let a = &self.ravines[r].anchors[k];
            json!([a.d, a.x])
        });
        let junction = if !seg.locked && d > seg.end - WINDOW - 25.0 {
            json!({"dist": r2(seg.end - d), "pick": seg.turn, "open": d > seg.end - WINDOW,
                   "exits": seg.exits.iter().map(|e| json!([e.dir, e.biome, e.risky])).collect::<Vec<_>>()})
        } else {
            Value::Null
        };
        let tut = if self.mode == Mode::Tutorial {
            let (id, i) = self.lesson();
            json!({"id": id, "i": i, "n": 8, "wait": self.wait()})
        } else {
            Value::Null
        };
        json!({
            "tut": tut,
            "over": self.over, "cause": self.cause, "revived": self.revived, "ranked": self.ranked,
            "mode": self.mode.as_str(), "vanara": self.vanara,
            "t": r2(self.time), "d": r2(d), "x": r2(self.x), "y": r2(self.y), "pose": pose, "poseT": r2(pose_t),
            "score": self.score(), "coins_got": self.coins_got, "combo": self.combo,
            "chase": r2(self.stumble / STUMBLE_T), "safe": r2(self.safe),
            "magnet": r2(self.magnet), "shield": r2(self.shield), "board": r2(self.board), "double": r2(self.double),
            "grip": r2(grip), "weak": weak, "target": target,
            "biome": seg.biome, "weather": seg.weather, "tod": seg.tod, "lanes": BIOMES[seg.biome as usize].lanes,
            "segs": self.segs.iter().map(|s| json!([r2(s.start), r2(s.end), s.biome, s.turn, s.locked, s.weather, s.tod])).collect::<Vec<_>>(),
            "obs": self.obstacles.iter().filter(|o| near(o.d)).map(|o| json!([r2(o.d), r2(o.x_at(d)), o.kind])).collect::<Vec<_>>(),
            "coins": self.coins.iter().filter(|c| near(c[0])).map(|c| json!([r2(c[0]), r2(c[1]), r2(c[2])])).collect::<Vec<_>>(),
            "pows": self.powers.iter().filter(|p| near(p.0)).map(|p| json!([r2(p.0), r2(p.1), p.2])).collect::<Vec<_>>(),
            "ravines": self.ravines.iter().filter(|r| r.to > d - 12.0 && r.from < d + 95.0).map(|r| json!({
                "from": r2(r.from), "to": r2(r.to), "zip": r.zip,
                "a": r.anchors.iter().map(|a| json!([r2(a.d), r2(a.x), a.weak])).collect::<Vec<_>>()})).collect::<Vec<_>>(),
            "plats": self.platforms.iter().filter(|p| p.to > d - 8.0 && p.from < d + 95.0).map(|p| json!([r2(p.from), r2(p.to), r2(p.x), p.h])).collect::<Vec<_>>(),
            "junction": junction,
            "ev": self.ev,
        })
    }
}
