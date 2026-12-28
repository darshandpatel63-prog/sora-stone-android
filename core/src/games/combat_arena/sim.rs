//! Authoritative, deterministic combat simulation (fixed 60 Hz). The UI only sends intentions
//! (`Input`) and draws the returned view; it never decides hits, damage, ammo or results.
//! Bots drive the very same `Input`, so they follow the same rules as the player.
use super::data::*;
use super::geom::{dist, seg_box};
use super::map::{build, Kind, Map};
use crate::rng::Rng;
use serde_json::{json, Value};
use std::f64::consts::PI;

pub const DT: f64 = 1.0 / 60.0;
const HALF: f64 = 9.0;
const STAND: f64 = 46.0;
const CROUCH: f64 = 32.0;
const RUN: f64 = 215.0;
const JUMP: f64 = 500.0;

pub const HEAD: u8 = 0;
pub const TORSO: u8 = 1;
pub const ARM: u8 = 2;
pub const LEG: u8 = 3;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    Tdm,
    Ffa,
    Br,
    Training,
}

impl Mode {
    pub fn parse(s: &str) -> Mode {
        match s {
            "ffa" => Mode::Ffa,
            "br" => Mode::Br,
            "training" => Mode::Training,
            _ => Mode::Tdm,
        }
    }
    pub fn id(&self) -> &'static str {
        match self {
            Mode::Tdm => "tdm",
            Mode::Ffa => "ffa",
            Mode::Br => "br",
            Mode::Training => "training",
        }
    }
}

#[derive(Clone, Debug)]
pub struct Loadout {
    pub primary: usize,
    pub nade: usize,
    pub skill: usize,
    pub passives: Vec<String>,
    pub pet: Option<usize>,
    pub skin: usize,
    pub wskin: usize,
    pub attach: usize,
}

impl Default for Loadout {
    fn default() -> Self {
        Loadout {
            primary: 2,
            nade: 0,
            skill: 0,
            passives: vec!["fleet".into(), "fuel".into()],
            pet: Some(0),
            skin: 0,
            wskin: 0,
            attach: 0,
        }
    }
}

#[derive(Clone, Debug)]
pub struct Config {
    pub mode: Mode,
    pub map: String,
    pub seed: u32,
    /// Fighters per team in TDM.
    pub team_size: usize,
    /// 0 easy, 1 normal, 2 hard: changes reaction and aim error only, never health or damage.
    pub difficulty: u8,
    pub assist: bool,
    /// Battle Royale squad size: 1 solo, 2 duo, 4 squad.
    pub br_squad: usize,
    pub loadout: Loadout,
    /// Friends who joined the room (empty for a match against bots).
    pub guests: Vec<Guest>,
    /// Name shown for the host in a room match.
    pub host_name: String,
    /// Room Team Deathmatch: all friends on one side against bots.
    pub coop: bool,
    /// Fill empty slots with bots (false = humans only in friends rooms).
    pub bots: bool,
    /// Optional match time limit in seconds (Some(0.0) = unlimited).
    pub limit_sec: Option<f64>,
    /// Optional kill target to win (Some(0) = no kill cap).
    pub kill_target: Option<u32>,
}

#[derive(Clone, Debug)]
pub struct Guest {
    pub name: String,
    pub loadout: Loadout,
}

/// Most people in one room match (host included).
pub const MAX_HUMANS: usize = 8;

/// Player or bot intentions for one step.
#[derive(Clone, Debug, Default)]
pub struct Input {
    pub mx: f64,
    pub my: f64,
    pub aim: Option<f64>,
    pub fire: bool,
    pub jump: bool,
    pub block: bool,
    /// Fire button held without dragging: aim at the nearest visible enemy and shoot.
    pub auto: bool,
    pub acts: Vec<String>,
}

impl Input {
    pub fn from_json(v: &Value) -> Input {
        let f = |k: &str| {
            v.get(k)
                .and_then(|x| x.as_f64())
                .filter(|x| x.is_finite())
                .unwrap_or(0.0)
                .clamp(-1.0, 1.0)
        };
        let b = |k: &str| v.get(k).and_then(|x| x.as_bool()).unwrap_or(false);
        let (ax, ay) = (f("ax"), f("ay"));
        Input {
            mx: f("mx"),
            my: f("my"),
            aim: (ax * ax + ay * ay > 0.01).then(|| ay.atan2(ax)),
            fire: b("fire"),
            jump: b("jump"),
            block: b("block"),
            auto: b("auto"),
            acts: v
                .get("a")
                .and_then(|x| x.as_array())
                .map(|a| {
                    a.iter()
                        .take(6)
                        .filter_map(|x| x.as_str().map(String::from))
                        .collect()
                })
                .unwrap_or_default(),
        }
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Gun {
    pub w: usize,
    /// Index into `ATTACHMENTS` (0 = none).
    pub att: usize,
    pub ammo: u32,
    pub reserve: u32,
}

impl Gun {
    fn full(w: usize) -> Gun {
        Gun::with(w, 0)
    }

    fn with(w: usize, att: usize) -> Gun {
        let mut g = Gun {
            w,
            att,
            ammo: 0,
            reserve: WEAPONS[w].reserve,
        };
        g.ammo = g.mag();
        g
    }

    pub fn mag(&self) -> u32 {
        let base = WEAPONS[self.w].mag;
        match self.att {
            2 => (base * 7).div_ceil(5),
            4 => (base * 17 / 20).max(1),
            _ => base,
        }
    }

    fn reload_time(&self) -> f64 {
        WEAPONS[self.w].reload * [1.0, 1.0, 1.15, 1.0, 0.7][self.att.min(4)]
    }

    fn interval(&self) -> f64 {
        WEAPONS[self.w].interval * if self.att == 1 { 1.08 } else { 1.0 }
    }

    fn spread_mul(&self) -> f64 {
        [1.0, 0.65, 1.0, 0.9, 1.0][self.att.min(4)]
    }

    fn kick_mul(&self) -> f64 {
        if self.att == 3 {
            0.45
        } else {
            1.0
        }
    }

    fn range_mul(&self) -> f64 {
        [1.0, 1.15, 1.0, 0.92, 1.0][self.att.min(4)]
    }
}

#[derive(Clone, Copy, Debug)]
struct Swing {
    mv: usize,
    t: f64,
    done: bool,
}

#[derive(Clone, Debug, Default)]
struct Brain {
    seen: f64,
    think: f64,
    err: f64,
    strafe: f64,
    stuck: f64,
    detour: f64,
    melee_cd: f64,
}

#[derive(Clone, Debug)]
pub struct Fighter {
    pub team: u8,
    pub name: String,
    pub x: f64,
    pub y: f64,
    pub vx: f64,
    pub vy: f64,
    pub face: f64,
    pub aim: f64,
    pub crouch: bool,
    pub ground: bool,
    pub hp: f64,
    pub vest: f64,
    pub helm: f64,
    pub alive: bool,
    pub respawn: f64,
    pub protect: f64,
    pub guns: Vec<Gun>,
    pub cur: usize,
    fire_cd: f64,
    pub reload: f64,
    recoil: f64,
    pub fuel: f64,
    jet: bool,
    jump_was: bool,
    crouch_t: f64,
    drop_t: f64,
    pub stamina: f64,
    swing: Option<Swing>,
    combo: usize,
    combo_t: f64,
    block: bool,
    block_t: f64,
    stun: f64,
    stun_immune: f64,
    invuln: f64,
    dash: f64,
    slow: f64,
    pub skill: usize,
    pub skill_cd: f64,
    pub pet: Option<usize>,
    pub pet_cd: f64,
    pub shield: f64,
    shield_t: f64,
    heal_t: f64,
    reveal_t: f64,
    blind: f64,
    ping_t: f64,
    pub nades: u32,
    pub nade_kind: usize,
    pub passives: Vec<String>,
    pub skin: usize,
    pub wskin: usize,
    pub kills: u32,
    pub deaths: u32,
    pub headshots: u32,
    pub damage: f64,
    streak: u32,
    pub best_streak: u32,
    /// 0 = human, 1 = bot, 2 = standing dummy, 3 = moving dummy.
    pub kind: u8,
    pub place: u32,
    killer: Option<usize>,
    last_attacker: Option<(usize, f64)>,
    last_hurt: f64,
    /// Seconds left before a knocked-down squad member is gone (0 = standing).
    pub downed: f64,
    revive: f64,
    /// Where this fighter will come back, chosen the moment they fall.
    next_spawn: Option<(f64, f64)>,
    brain: Brain,
}

impl Fighter {
    fn height(&self) -> f64 {
        if self.crouch {
            CROUCH
        } else {
            STAND
        }
    }
    fn has(&self, p: &str) -> bool {
        self.passives.iter().any(|x| x == p)
    }
    fn fuel_max(&self) -> f64 {
        if self.has("fuel") {
            130.0
        } else {
            100.0
        }
    }
    pub fn gun(&self) -> Gun {
        self.guns[self.cur.min(self.guns.len() - 1)]
    }
}

#[derive(Clone, Debug)]
struct Bullet {
    x: f64,
    y: f64,
    vx: f64,
    vy: f64,
    owner: usize,
    w: usize,
    travelled: f64,
    /// Range multiplier of the gun that fired it.
    reach: f64,
}

#[derive(Clone, Debug)]
struct Nade {
    x: f64,
    y: f64,
    vx: f64,
    vy: f64,
    owner: usize,
    kind: usize,
    fuse: f64,
}

/// Loot kinds: 0 weapon, 1 ammo, 2 medkit, 3 vest, 4 helmet, 5 grenade.
#[derive(Clone, Debug)]
pub struct Loot {
    pub x: f64,
    pub y: f64,
    pub kind: u8,
    pub w: usize,
    pub taken: bool,
}

#[derive(Clone, Debug)]
pub struct Zone {
    pub x0: f64,
    pub x1: f64,
    from: (f64, f64),
    to: (f64, f64),
    pub phase: u32,
    pub t: f64,
    pub shrinking: bool,
}

pub struct Run {
    pub mode: Mode,
    pub map: Map,
    pub f: Vec<Fighter>,
    bullets: Vec<Bullet>,
    nades: Vec<Nade>,
    smoke: Vec<(f64, f64, f64)>,
    pub loot: Vec<Loot>,
    pub zone: Zone,
    pub score: [u32; 2],
    pub target: u32,
    pub limit: f64,
    pub time: f64,
    pub over: bool,
    acc: f64,
    rng: Rng,
    ev: Vec<Value>,
    pub difficulty: u8,
    assist: bool,
    /// Player kills per weapon index; 7 = melee, 8 = grenade.
    pub kills_by: [u32; KILLS_BY_LEN],
    /// A match with friends: pays nothing and keeps no personal record.
    pub room: bool,
    /// Latest buttons of the friends, by fighter index.
    remote: Vec<Input>,
    /// Events the friends have not been sent yet (their screens go out less often).
    backlog: Vec<Value>,
}

const BOT_NAMES: &[&str] = &[
    "Arjun", "Meera", "Kabir", "Tara", "Veer", "Diya", "Neel", "Isha", "Rudra", "Anaya", "Dev",
    "Kiara", "Om", "Riya", "Yash", "Nisha",
];

impl Run {
    pub fn new(cfg: &Config) -> Run {
        let map_id = match cfg.mode {
            Mode::Br => "wild",
            Mode::Training => "training",
            _ if cfg.map == "wild" || cfg.map == "training" => "harbor",
            _ => cfg.map.as_str(),
        };
        let map = build(map_id, cfg.seed);
        let mut rng = Rng::new(cfg.seed | 1);
        let humans = 1 + cfg.guests.len().min(MAX_HUMANS - 1);
        let room = humans > 1;
        let fill_bots = !room || cfg.bots || cfg.coop;
        let mut n = cfg.team_size.clamp(2, 5);
        if room {
            n = if fill_bots {
                n.max(if cfg.coop { humans } else { humans.div_ceil(2) })
            } else {
                humans.div_ceil(2)
            };
        }
        // friends take turns between the two sides; bots fill empty places only when enabled
        let mut friends_team0 = 0;
        let mut sides: Vec<u8> = Vec::new();
        if room && cfg.mode == Mode::Tdm {
            for i in 0..humans {
                let side = if cfg.coop { 0 } else { (i % 2) as u8 };
                friends_team0 += usize::from(side == 0);
                sides.push(side);
            }
            if fill_bots {
                let zeros = n.saturating_sub(friends_team0);
                sides.extend((humans..n * 2).map(|i| u8::from(i >= humans + zeros)));
            }
        }
        let count = match cfg.mode {
            Mode::Tdm => {
                if fill_bots {
                    n * 2
                } else {
                    humans
                }
            }
            Mode::Ffa => {
                if fill_bots {
                    8.max(humans)
                } else {
                    humans
                }
            }
            Mode::Br => {
                if cfg.br_squad == 4 {
                    16
                } else {
                    14
                }
            }
            Mode::Training => 5,
        };
        let mut f = Vec::with_capacity(count);
        for i in 0..count {
            let me = i == 0;
            let guest = if i > 0 && i < humans {
                cfg.guests.get(i - 1)
            } else {
                None
            };
            let team = match cfg.mode {
                Mode::Tdm => sides.get(i).copied().unwrap_or(u8::from(i >= n)),
                Mode::Training => u8::from(!me),
                Mode::Br => (i / cfg.br_squad.clamp(1, 4)) as u8,
                _ => i as u8,
            };
            let lo = if me {
                cfg.loadout.clone()
            } else if let Some(g) = guest {
                g.loadout.clone()
            } else {
                Loadout {
                    primary: if cfg.difficulty == 0 {
                        1 + rng.below(2)
                    } else {
                        1 + rng.below(5)
                    },
                    nade: 0,
                    skill: rng.below(SKILLS.len()),
                    passives: vec!["fleet".into(), "hands".into()],
                    pet: None,
                    skin: rng.below(4),
                    wskin: 0,
                    attach: 0,
                }
            };
            let kind = match cfg.mode {
                _ if me || guest.is_some() => 0,
                Mode::Training => {
                    if i % 2 == 0 {
                        3
                    } else {
                        2
                    }
                }
                _ => 1,
            };
            let name = if let Some(g) = guest {
                g.name.clone()
            } else if me && room {
                cfg.host_name.clone()
            } else if me {
                "You".to_string()
            } else if cfg.mode == Mode::Training {
                format!("Target {i}")
            } else {
                BOT_NAMES[(i + cfg.seed as usize) % BOT_NAMES.len()].to_string()
            };
            let guns = if cfg.mode == Mode::Br {
                vec![Gun::full(PISTOL)]
            } else {
                vec![Gun::with(lo.primary, lo.attach), Gun::full(PISTOL)]
            };
            f.push(Fighter {
                team,
                name,
                x: 0.0,
                y: 0.0,
                vx: 0.0,
                vy: 0.0,
                face: 1.0,
                aim: 0.0,
                crouch: false,
                ground: false,
                hp: 100.0,
                vest: 0.0,
                helm: 0.0,
                alive: true,
                respawn: 0.0,
                protect: 0.0,
                guns,
                cur: 0,
                fire_cd: 0.0,
                reload: 0.0,
                recoil: 0.0,
                fuel: 100.0,
                jet: false,
                jump_was: false,
                crouch_t: 0.0,
                drop_t: 0.0,
                stamina: 100.0,
                swing: None,
                combo: 0,
                combo_t: 0.0,
                block: false,
                block_t: 0.0,
                stun: 0.0,
                stun_immune: 0.0,
                invuln: 0.0,
                dash: 0.0,
                slow: 0.0,
                skill: lo.skill.min(SKILLS.len() - 1),
                skill_cd: 0.0,
                pet: lo.pet,
                pet_cd: 0.0,
                shield: 0.0,
                shield_t: 0.0,
                heal_t: 0.0,
                reveal_t: 0.0,
                blind: 0.0,
                ping_t: 0.0,
                nades: if cfg.mode == Mode::Br { 0 } else { 2 },
                nade_kind: lo.nade.min(NADES.len() - 1),
                passives: lo.passives,
                skin: lo.skin,
                wskin: lo.wskin,
                kills: 0,
                deaths: 0,
                headshots: 0,
                damage: 0.0,
                streak: 0,
                best_streak: 0,
                kind,
                place: 0,
                killer: None,
                last_attacker: None,
                last_hurt: -99.0,
                downed: 0.0,
                revive: 0.0,
                next_spawn: None,
                brain: Brain {
                    strafe: 1.0,
                    ..Brain::default()
                },
            });
        }
        let mut loot = vec![];
        if cfg.mode == Mode::Br {
            for &(x, y) in &map.loot {
                let kind = [0, 0, 0, 1, 2, 3, 4, 5][rng.below(8)];
                loot.push(Loot {
                    x,
                    y,
                    kind,
                    w: 1 + rng.below(6),
                    taken: false,
                });
            }
        }
        let zone = Zone {
            x0: 0.0,
            x1: map.w,
            from: (0.0, map.w),
            to: (0.0, map.w),
            phase: 0,
            t: 25.0,
            shrinking: false,
        };
        let mut run = Run {
            mode: cfg.mode,
            zone,
            f,
            bullets: vec![],
            nades: vec![],
            smoke: vec![],
            loot,
            score: [0, 0],
            target: match cfg.mode {
                Mode::Tdm | Mode::Ffa => match cfg.kill_target {
                    Some(0) => 0,
                    Some(k) => k.min(100),
                    None => {
                        if cfg.mode == Mode::Tdm {
                            (n * 5) as u32
                        } else {
                            12
                        }
                    }
                },
                _ => 0,
            },
            limit: match cfg.mode {
                Mode::Tdm | Mode::Ffa => match cfg.limit_sec {
                    Some(s) if s <= 0.0 => 0.0,
                    Some(s) => s.min(1800.0),
                    None => 180.0,
                },
                _ => 0.0,
            },
            time: 0.0,
            over: false,
            acc: 0.0,
            rng,
            ev: vec![],
            difficulty: cfg.difficulty.min(2),
            assist: cfg.assist,
            kills_by: [0; KILLS_BY_LEN],
            room,
            remote: vec![Input::default(); count],
            backlog: vec![],
            map,
        };
        for i in 0..run.f.len() {
            run.spawn(i, true);
        }
        run
    }

    fn spawn(&mut self, i: usize, first: bool) {
        let pos = match self.f[i].next_spawn.take() {
            Some(p) if !first => p,
            _ => self.spawn_point(i, first),
        };
        self.place(i, pos, first);
    }

    fn spawn_point(&mut self, i: usize, first: bool) -> (f64, f64) {
        let sp = &self.map.spawns;
        let n = sp.len().max(1);
        if self.mode == Mode::Br {
            // spread the squads over the land, members of a squad land together
            let team = self.f[i].team as usize;
            let teams = self.f.last().map_or(1, |m| m.team as usize + 1);
            let k = self.f[..i]
                .iter()
                .filter(|o| o.team as usize == team)
                .count();
            sp.get((team * n / teams.max(1) + k + self.map.seed as usize % 2) % n)
                .copied()
                .unwrap_or((100.0, 800.0))
        } else if self.mode == Mode::Training {
            const T: [(f64, f64); 5] = [
                (90.0, 600.0),
                (620.0, 600.0),
                (840.0, 340.0),
                (1280.0, 470.0),
                (1450.0, 600.0),
            ];
            T[i.min(4)]
        } else if first && self.mode == Mode::Tdm {
            let half = n / 2;
            let t = self.f[i].team as usize;
            let k = self.f[..i]
                .iter()
                .filter(|o| o.team == self.f[i].team)
                .count();
            sp[t * half + k % half.max(1)]
        } else if first {
            sp[i % n]
        } else {
            // farthest from living enemies, with a little randomness
            let team = self.f[i].team;
            let mut best = (f64::MIN, sp[0]);
            for &(x, y) in sp {
                let near = self
                    .f
                    .iter()
                    .enumerate()
                    .filter(|(j, o)| *j != i && o.alive && o.team != team)
                    .map(|(_, o)| dist(x, y, o.x, o.y))
                    .fold(2000.0, f64::min);
                let v = near + self.rng.next() * 120.0;
                if v > best.0 {
                    best = (v, (x, y));
                }
            }
            best.1
        }
    }

    fn place(&mut self, i: usize, pos: (f64, f64), first: bool) {
        let br = self.mode == Mode::Br;
        let bare_head = self.f[i].kind != 0 && self.difficulty < 2;
        let w = self.map.w;
        let m = &mut self.f[i];
        m.x = pos.0;
        m.y = pos.1;
        m.vx = 0.0;
        m.vy = 0.0;
        m.hp = 100.0;
        m.alive = true;
        m.crouch = false;
        m.ground = true;
        m.face = if pos.0 < w / 2.0 { 1.0 } else { -1.0 };
        m.aim = if m.face > 0.0 { 0.0 } else { PI };
        m.vest = if br { 0.0 } else { 40.0 };
        m.helm = if br || bare_head { 0.0 } else { 25.0 };
        if m.has("padded") {
            m.vest += 20.0;
        }
        if !br {
            for g in m.guns.iter_mut() {
                *g = Gun::with(g.w, g.att);
            }
            m.cur = 0;
            m.nades = 2;
        }
        m.reload = 0.0;
        m.swing = None;
        m.stun = 0.0;
        m.blind = 0.0;
        m.shield = 0.0;
        m.heal_t = 0.0;
        m.fuel = m.fuel_max();
        m.stamina = 100.0;
        m.protect = match (first, m.kind) {
            (true, 0) => 2.0,
            (true, _) => 0.0,
            (false, 0) => 3.0,
            _ => 1.5,
        };
        m.downed = 0.0;
        m.revive = 0.0;
        m.last_hurt = -99.0;
        m.killer = None;
        m.last_attacker = None;
    }

    /// Advances by real time `dt` using fixed steps. Long pauses are clamped.
    pub fn step(&mut self, dt: f64, input: &Input) {
        if self.room && self.backlog.len() < 120 {
            self.backlog.append(&mut self.ev);
        }
        self.ev.clear();
        if self.over || !dt.is_finite() || dt <= 0.0 {
            return;
        }
        self.acc = (self.acc + dt).min(DT * 6.0);
        let mut first = true;
        let mut inp = input.clone();
        if input.acts.len() > 6 {
            inp.acts.truncate(6);
        }
        // Keep button presses until a fixed step actually runs.
        while self.acc + 1e-9 >= DT && !self.over {
            self.acc -= DT;
            if !first {
                inp.acts.clear();
            }
            first = false;
            self.tick(&inp);
        }
        if first {
            // no step ran this frame: apply the presses now so taps are never lost
            for a in input.acts.iter().take(6) {
                self.act(0, a);
            }
        }
    }

    /// Buttons of a friend. Presses are kept until a fixed step has used them.
    pub fn set_remote(&mut self, i: usize, mut input: Input) {
        if i == 0 || i >= self.f.len() || self.f[i].kind != 0 {
            return;
        }
        let mut acts = std::mem::take(&mut self.remote[i].acts);
        acts.append(&mut input.acts);
        acts.truncate(6);
        input.acts = acts;
        self.remote[i] = input;
    }

    /// A friend left: a bot takes over the fighter.
    pub fn drop_human(&mut self, i: usize) {
        if i > 0 && i < self.f.len() && self.f[i].kind == 0 {
            self.f[i].kind = 1;
        }
    }

    /// Screens for every friend still playing, with everything since the last call.
    /// Call after the host's own view has been taken.
    pub fn remote_views(&mut self) -> Vec<(usize, Value)> {
        self.remote_and_watch_views(&[]).0
    }

    /// [`Run::remote_views`] plus the screens of the fighters that spectators follow.
    /// Watching a fighter never changes the match.
    #[allow(clippy::type_complexity)]
    pub fn remote_and_watch_views(
        &mut self,
        watch: &[usize],
    ) -> (Vec<(usize, Value)>, Vec<(usize, Value)>) {
        let mut all = std::mem::take(&mut self.backlog);
        all.append(&mut self.ev);
        self.ev = all;
        let out = self
            .humans()
            .into_iter()
            .filter(|&i| i > 0)
            .map(|i| (i, self.view_for(i)))
            .collect();
        let mut seats: Vec<usize> = watch
            .iter()
            .copied()
            .filter(|&i| i < self.f.len())
            .collect();
        seats.sort_unstable();
        seats.dedup();
        let watched = seats.into_iter().map(|i| (i, self.view_for(i))).collect();
        self.ev.clear();
        (out, watched)
    }

    pub fn humans(&self) -> Vec<usize> {
        (0..self.f.len()).filter(|&i| self.f[i].kind == 0).collect()
    }

    fn tick(&mut self, input: &Input) {
        self.time += DT;
        self.move_platforms();
        for i in 0..self.f.len() {
            let inp = match self.f[i].kind {
                0 if i == 0 => input.clone(),
                0 => {
                    let x = self.remote[i].clone();
                    self.remote[i].acts.clear();
                    x
                }
                1 => self.think(i),
                3 => {
                    let mut x = Input::default();
                    if (self.time * 0.6 + i as f64).sin() > 0.0 {
                        x.mx = 0.45;
                    } else {
                        x.mx = -0.45;
                    }
                    x
                }
                _ => Input::default(),
            };
            self.control(i, &inp);
        }
        self.move_bullets();
        self.move_nades();
        for s in self.smoke.iter_mut() {
            s.2 -= DT;
        }
        self.smoke.retain(|s| s.2 > 0.0);
        if self.mode == Mode::Br {
            self.squad_tick();
            self.br_tick();
        }
        self.check_end();
    }

    fn check_end(&mut self) {
        match self.mode {
            Mode::Tdm => {
                let hit_k = self.target > 0 && self.score.iter().any(|&s| s >= self.target);
                let hit_t = (self.limit > 0.0 && self.time >= self.limit)
                    || (self.limit <= 0.0 && self.target == 0 && self.time >= 1800.0);
                if hit_k || hit_t {
                    self.over = true;
                }
            }
            Mode::Ffa => {
                let hit_k = self.target > 0 && self.f.iter().any(|m| m.kills >= self.target);
                let hit_t = (self.limit > 0.0 && self.time >= self.limit)
                    || (self.limit <= 0.0 && self.target == 0 && self.time >= 1800.0);
                if hit_k || hit_t {
                    self.over = true;
                }
            }
            Mode::Br => {
                if self.teams_left() <= 1 {
                    if let Some(t) = self.f.iter().find(|m| m.alive).map(|m| m.team) {
                        for m in self.f.iter_mut().filter(|m| m.team == t) {
                            m.place = 1;
                        }
                    }
                    self.over = true;
                }
            }
            Mode::Training => {}
        }
        if self.over {
            self.ev.push(json!(["over"]));
        }
    }

    // ------------------------------------------------------------------ actions

    fn can_act(&self, i: usize) -> bool {
        let m = &self.f[i];
        m.alive && m.stun <= 0.0 && m.downed <= 0.0
    }

    /// Squads that still have somebody on their feet or waiting for help.
    pub fn teams_left(&self) -> usize {
        let mut t: Vec<u8> = self.f.iter().filter(|m| m.alive).map(|m| m.team).collect();
        t.sort_unstable();
        t.dedup();
        t.len()
    }

    fn standing_mate(&self, i: usize) -> bool {
        let team = self.f[i].team;
        self.f
            .iter()
            .enumerate()
            .any(|(j, m)| j != i && m.team == team && m.alive && m.downed <= 0.0)
    }

    /// Knocked-down fighters bleed out unless a squad mate stays beside them for 3 seconds.
    fn squad_tick(&mut self) {
        for i in 0..self.f.len() {
            let m = &self.f[i];
            if !m.alive || m.downed <= 0.0 {
                continue;
            }
            let (x, y, team) = (m.x, m.y, m.team);
            let helper = self.f.iter().enumerate().any(|(j, o)| {
                j != i
                    && o.team == team
                    && o.alive
                    && o.downed <= 0.0
                    && (o.x - x).abs() < 30.0
                    && (o.y - y).abs() < 30.0
            });
            if !self.standing_mate(i) {
                self.kill(i, None, "Bled out", false, NONE_KILL_IDX);
                continue;
            }
            let m = &mut self.f[i];
            if helper {
                m.revive += DT;
                if m.revive >= 3.0 {
                    m.downed = 0.0;
                    m.revive = 0.0;
                    m.hp = 40.0;
                    m.protect = 1.0;
                    self.ev.push(json!(["revive", x.round(), y.round(), i]));
                }
            } else {
                m.revive = 0.0;
                m.downed -= DT;
                if m.downed <= 0.0 {
                    m.downed = 0.001;
                    self.kill(i, None, "Bled out", false, NONE_KILL_IDX);
                }
            }
        }
    }

    fn move_platforms(&mut self) {
        for k in 0..self.map.movers.len() {
            let mv = self.map.movers[k];
            let s = (self.time * std::f64::consts::TAU / mv.period).sin();
            let old = self.map.rects[mv.rect];
            let (nx, ny) = (mv.x + mv.dx * s, mv.y + mv.dy * s);
            // carry whoever stands on it
            for m in self.f.iter_mut() {
                if m.alive
                    && m.ground
                    && (m.y - old.y).abs() < 1.0
                    && m.x + HALF > old.x
                    && m.x - HALF < old.x + old.w
                {
                    m.x = (m.x + nx - old.x).clamp(HALF, self.map.w - HALF);
                    m.y = ny;
                }
            }
            self.map.rects[mv.rect].x = nx;
            self.map.rects[mv.rect].y = ny;
        }
    }

    /// Nearest enemy the fighter can really see (used by the fire button).
    pub fn visible_enemy(&self, i: usize) -> Option<usize> {
        let me = &self.f[i];
        let (sx, sy) = (me.x, me.y - me.height() * 0.65);
        (0..self.f.len())
            .filter(|&j| {
                let o = &self.f[j];
                let (tx, ty) = (o.x, o.y - o.height() * 0.6);
                o.alive
                    && o.team != me.team
                    && o.protect <= 0.0
                    && (tx - sx).abs() < 520.0
                    && (ty - sy).abs() < 260.0
                    && !self.hidden(tx, ty)
                    && self.clear(sx, sy, tx, ty)
            })
            .min_by(|&a, &b| {
                dist(sx, sy, self.f[a].x, self.f[a].y).total_cmp(&dist(
                    sx,
                    sy,
                    self.f[b].x,
                    self.f[b].y,
                ))
            })
    }

    fn act(&mut self, i: usize, a: &str) {
        if !self.can_act(i) {
            return;
        }
        match a {
            "reload" => self.start_reload(i),
            "swap" => {
                let m = &mut self.f[i];
                if m.guns.len() > 1 {
                    m.cur = (m.cur + 1) % m.guns.len();
                    m.reload = 0.0;
                    m.fire_cd = 0.25;
                }
            }
            "punch" => {
                let m = &self.f[i];
                let mv = if m.combo_t > 0.0 {
                    m.combo.min(UPPERCUT)
                } else {
                    JAB
                };
                self.swing(i, mv);
            }
            "kick" => {
                let m = &self.f[i];
                let mv = if !m.ground {
                    SIDE_KICK
                } else if m.crouch {
                    LOW_KICK
                } else {
                    FRONT_KICK
                };
                self.swing(i, mv);
            }
            "dodge" => {
                let m = &mut self.f[i];
                if m.stamina >= 30.0 && m.dash <= 0.0 {
                    m.stamina -= 30.0;
                    m.vx = m.face * 520.0;
                    m.dash = 0.16;
                    m.invuln = 0.2;
                    m.swing = None;
                    self.ev.push(json!(["dodge", m.x.round(), m.y.round()]));
                }
            }
            "nade" => self.throw_nade(i),
            "skill" => self.use_skill(i),
            "pet" => self.use_pet(i),
            "pick" => self.pick_weapon(i),
            _ => {}
        }
    }

    fn start_reload(&mut self, i: usize) {
        let m = &mut self.f[i];
        let g = m.gun();
        if m.reload > 0.0 || g.ammo >= g.mag() || (g.reserve == 0 && g.w != PISTOL) {
            return;
        }
        m.reload = g.reload_time() * if m.has("hands") { 0.82 } else { 1.0 };
        self.ev.push(json!(["reload", i]));
    }

    fn swing(&mut self, i: usize, mv: usize) {
        let m = &mut self.f[i];
        let d = &MOVES[mv];
        if m.swing.is_some() || m.stamina < d.stamina || m.block {
            return;
        }
        m.stamina -= d.stamina;
        m.swing = Some(Swing {
            mv,
            t: 0.0,
            done: false,
        });
        m.reload = 0.0;
        self.ev.push(json!(["swing", d.name, i]));
    }

    fn throw_nade(&mut self, i: usize) {
        let m = &mut self.f[i];
        if m.nades == 0 || m.fire_cd > 0.3 {
            return;
        }
        m.nades -= 1;
        m.fire_cd = 0.45;
        m.protect = 0.0;
        let (s, c) = m.aim.sin_cos();
        let n = Nade {
            x: m.x,
            y: m.y - m.height() * 0.7,
            vx: c * 520.0 + m.vx * 0.3,
            vy: s * 520.0 - 110.0,
            owner: i,
            kind: m.nade_kind,
            fuse: 1.5,
        };
        self.nades.push(n);
    }

    fn use_skill(&mut self, i: usize) {
        let m = &mut self.f[i];
        if m.skill_cd > 0.0 {
            return;
        }
        let s = &SKILLS[m.skill];
        m.skill_cd = s.3;
        match s.0 {
            "dash" => {
                m.vx = m.face * 700.0;
                m.vy = m.vy.min(0.0) * 0.3 - 60.0;
                m.dash = 0.18;
            }
            "shield" => {
                m.shield = 60.0;
                m.shield_t = 4.0;
            }
            "pulse" => m.reveal_t = 3.0,
            _ => m.heal_t = 3.0,
        }
        self.ev
            .push(json!(["skill", s.0, m.x.round(), m.y.round(), i]));
    }

    fn use_pet(&mut self, i: usize) {
        let m = &mut self.f[i];
        let Some(p) = m.pet else { return };
        if m.pet_cd > 0.0 {
            return;
        }
        let pet = &PETS[p.min(PETS.len() - 1)];
        m.pet_cd = pet.3;
        match pet.0 {
            "drone" => {
                let c = m.cur.min(m.guns.len() - 1);
                let w = &WEAPONS[m.guns[c].w];
                m.guns[c].reserve = (m.guns[c].reserve + w.mag).min(w.reserve * 2);
            }
            "beetle" => {
                m.shield = m.shield.max(30.0);
                m.shield_t = 4.0;
            }
            "fox" => m.ping_t = 3.0,
            _ => m.hp = (m.hp + 20.0).min(100.0),
        }
        self.ev
            .push(json!(["pet", pet.0, m.x.round(), m.y.round(), i]));
    }

    /// Weapon loot under the player's feet (Battle Royale).
    fn weapon_here(&self, i: usize) -> Option<usize> {
        let m = &self.f[i];
        self.loot.iter().position(|l| {
            !l.taken && l.kind == 0 && (l.x - m.x).abs() < 26.0 && (l.y - m.y).abs() < 30.0
        })
    }

    fn pick_weapon(&mut self, i: usize) {
        let Some(k) = self.weapon_here(i) else { return };
        let w = self.loot[k].w;
        let m = &mut self.f[i];
        if m.guns[0].w == PISTOL {
            m.guns.insert(0, Gun::full(w));
            m.cur = 0;
            self.loot[k].taken = true;
        } else {
            let old = m.guns[0].w;
            m.guns[0] = Gun::full(w);
            m.cur = 0;
            self.loot[k].w = old;
        }
        m.reload = 0.0;
        self.ev.push(json!(["pickup", WEAPONS[w].name, i]));
    }

    // ------------------------------------------------------------------ control + physics

    fn control(&mut self, i: usize, inp: &Input) {
        if !self.f[i].alive {
            let waits = self.mode != Mode::Br;
            let m = &mut self.f[i];
            if waits && m.respawn > 0.0 {
                m.respawn -= DT;
                if m.respawn <= 0.0 {
                    self.spawn(i, false);
                }
            }
            return;
        }
        {
            let m = &mut self.f[i];
            for t in [
                &mut m.fire_cd,
                &mut m.protect,
                &mut m.drop_t,
                &mut m.combo_t,
                &mut m.stun,
                &mut m.stun_immune,
                &mut m.invuln,
                &mut m.dash,
                &mut m.slow,
                &mut m.skill_cd,
                &mut m.pet_cd,
                &mut m.reveal_t,
                &mut m.blind,
                &mut m.ping_t,
            ] {
                *t = (*t - DT).max(0.0);
            }
            if m.shield_t > 0.0 {
                m.shield_t -= DT;
                if m.shield_t <= 0.0 {
                    m.shield = 0.0;
                }
            }
            if m.heal_t > 0.0 {
                m.heal_t -= DT;
                m.hp = (m.hp + 12.0 * DT).min(100.0);
            }
            m.recoil *= 0.90;
            // out of the fight for a moment: health comes back (never in Battle Royale)
            if self.mode != Mode::Br && self.time - m.last_hurt > 4.0 {
                m.hp = (m.hp + 14.0 * DT).min(100.0);
            }
            if m.swing.is_none() && !m.block {
                let k = if m.has("fighter") { 1.4 } else { 1.0 };
                m.stamina = (m.stamina + 28.0 * k * DT).min(100.0);
            }
        }
        let auto = if inp.auto && inp.aim.is_none() {
            self.visible_enemy(i).map(|j| {
                let (m, o) = (&self.f[i], &self.f[j]);
                (o.y - o.height() * 0.6 - (m.y - m.height() * 0.65)).atan2(o.x - m.x)
            })
        } else {
            None
        };
        if let Some(a) = auto {
            let m = &mut self.f[i];
            m.aim = a;
            m.face = if a.cos() >= 0.0 { 1.0 } else { -1.0 };
        } else if let Some(a) = inp.aim {
            let mut a = a;
            if self.f[i].kind == 0 && self.assist {
                a = self.assisted(i, a);
            }
            let m = &mut self.f[i];
            m.aim = a;
            m.face = if a.cos() >= 0.0 { 1.0 } else { -1.0 };
        } else if inp.mx.abs() > 0.2 {
            let m = &mut self.f[i];
            m.face = inp.mx.signum();
            m.aim = if m.face > 0.0 { 0.0 } else { PI };
        }
        let want_block = inp.block && self.can_act(i) && self.f[i].swing.is_none();
        {
            let m = &mut self.f[i];
            if want_block && m.stamina > 1.0 {
                if !m.block {
                    m.block_t = 0.0;
                }
                m.block = true;
                m.block_t += DT;
                m.stamina = (m.stamina - 6.0 * DT).max(0.0);
            } else {
                m.block = false;
            }
        }
        for a in &inp.acts {
            self.act(i, a);
        }
        self.physics(i, inp);
        if !self.f[i].alive {
            return;
        }
        if self.f[i].downed > 0.0 {
            return;
        }
        self.weapon_tick(i, inp.fire || inp.auto);
        self.melee_tick(i);
        if self.mode != Mode::Training {
            self.auto_loot(i);
        }
    }

    fn assisted(&self, i: usize, a: f64) -> f64 {
        let me = &self.f[i];
        let mut best = (0.17, a);
        for o in self.f.iter() {
            if !o.alive || o.team == me.team {
                continue;
            }
            let (sx, sy) = (me.x, me.y - me.height() * 0.65);
            let (tx, ty) = (o.x, o.y - o.height() * 0.6);
            if dist(sx, sy, tx, ty) > 600.0 || !self.clear(sx, sy, tx, ty) {
                continue;
            }
            let want = (ty - sy).atan2(tx - sx);
            let d = wrap(want - a);
            if d.abs() < best.0 {
                // bounded pull: never more than 0.11 rad
                best = (d.abs(), a + d.clamp(-0.11, 0.11));
            }
        }
        best.1
    }

    fn blocked(&self, x: f64, y: f64, h: f64) -> Option<usize> {
        self.map.rects.iter().position(|r| {
            r.kind == Kind::Solid
                && x + HALF > r.x
                && x - HALF < r.x + r.w
                && y > r.y
                && y - h < r.y + r.h
        })
    }

    fn physics(&mut self, i: usize, inp: &Input) {
        let gravity = self.map.gravity;
        let ice = self.map.ice;
        let free = self.can_act(i);
        let want_crouch = free && inp.my > 0.55 && self.f[i].ground;
        {
            let can_stand = self
                .blocked(self.f[i].x, self.f[i].y - 0.01, STAND)
                .is_none();
            let m = &mut self.f[i];
            if want_crouch {
                m.crouch = true;
                m.crouch_t += DT;
                if m.crouch_t > 0.35 && inp.my > 0.9 {
                    m.drop_t = 0.22;
                }
            } else {
                m.crouch_t = 0.0;
                if m.crouch && can_stand {
                    m.crouch = false;
                }
            }
        }
        let m = &mut self.f[i];
        let mut speed = RUN;
        if m.has("fleet") {
            speed *= 1.07;
        }
        if m.crouch {
            speed *= 0.45;
        }
        if m.block {
            speed *= 0.3;
        }
        if m.slow > 0.0 {
            speed *= 0.75;
        }
        if m.downed > 0.0 {
            speed *= 0.25;
        }
        if m.gun().w >= 5 {
            speed *= 0.86;
        }
        let target = if free { inp.mx * speed } else { 0.0 };
        if m.dash <= 0.0 {
            let acc = if m.ground {
                if ice {
                    420.0
                } else {
                    2000.0
                }
            } else {
                1100.0
            };
            let d = target - m.vx;
            m.vx += d.clamp(-acc * DT, acc * DT);
        }
        let jump = free && (inp.jump || inp.my < -0.55);
        m.jet = false;
        if jump && !m.jump_was && m.ground {
            m.vy = -JUMP;
            m.ground = false;
            self.ev.push(json!(["jump", i]));
        } else if jump && !m.ground && m.vy > -240.0 && m.fuel > 0.0 {
            m.vy = (m.vy - (gravity + 950.0) * DT).max(-260.0);
            m.fuel = (m.fuel - 40.0 * DT).max(0.0);
            m.jet = true;
        }
        if !m.jet {
            let rate = if m.ground { 34.0 } else { 9.0 };
            m.fuel = (m.fuel + rate * DT).min(m.fuel_max());
        }
        m.jump_was = jump;
        m.vy = (m.vy + gravity * DT).min(720.0);
        let h = m.height();
        let (x0, y0, vx, vy, drop) = (m.x, m.y, m.vx, m.vy, m.drop_t > 0.0);

        // horizontal
        let mut x = (x0 + vx * DT).clamp(HALF, self.map.w - HALF);
        if let Some(k) = self.blocked(x, y0 - 0.01, h) {
            let r = self.map.rects[k];
            // small ledges are stepped over, walls stop the fighter
            if y0 - r.y <= 12.0 && self.blocked(x, r.y - 0.02, h).is_none() {
                self.f[i].y = r.y;
            } else {
                x = if vx > 0.0 {
                    r.x - HALF
                } else {
                    r.x + r.w + HALF
                };
                self.f[i].vx = 0.0;
            }
        }
        // vertical
        let y1 = self.f[i].y;
        let mut y = y1 + vy * DT;
        let mut ground = false;
        let mut nvy = vy;
        for r in &self.map.rects {
            if x + HALF <= r.x || x - HALF >= r.x + r.w {
                continue;
            }
            match r.kind {
                Kind::Solid => {
                    if y > r.y && y - h < r.y + r.h {
                        if vy >= 0.0 && y1 <= r.y + 1.0 {
                            y = r.y;
                            ground = true;
                            nvy = 0.0;
                        } else if vy < 0.0 && y1 - h >= r.y + r.h - 1.0 {
                            y = r.y + r.h + h;
                            nvy = 0.0;
                        }
                    }
                }
                Kind::OneWay => {
                    if !drop && vy >= 0.0 && y1 <= r.y + 0.5 && y >= r.y {
                        y = r.y;
                        ground = true;
                        nvy = 0.0;
                    }
                }
                Kind::Hazard => {}
            }
        }
        if y - h < 0.0 {
            y = h;
            nvy = 0.0;
        }
        let hazard = self.map.rects.iter().any(|r| {
            r.kind == Kind::Hazard
                && x + HALF > r.x
                && x - HALF < r.x + r.w
                && y > r.y
                && y - h < r.y + r.h
        });
        let fell = y > self.map.h + 60.0;
        let m = &mut self.f[i];
        m.x = x;
        m.y = y;
        m.vy = nvy;
        m.ground = ground;
        if fell {
            self.kill(i, None, "Fall", false, NONE_KILL_IDX);
        } else if hazard {
            let m = &mut self.f[i];
            m.hp -= 45.0 * DT;
            m.vy = m.vy.min(60.0);
            if m.hp <= 0.0 {
                self.kill(i, None, "Hazard", false, NONE_KILL_IDX);
            }
        }
    }

    // ------------------------------------------------------------------ guns

    fn weapon_tick(&mut self, i: usize, fire: bool) {
        if self.f[i].reload > 0.0 {
            let m = &mut self.f[i];
            m.reload -= DT;
            if m.reload <= 0.0 {
                m.reload = 0.0;
                let c = m.cur.min(m.guns.len() - 1);
                let g = &mut m.guns[c];
                let need = g.mag().saturating_sub(g.ammo);
                if g.w == PISTOL {
                    g.ammo += need; // sidearm never runs dry
                } else {
                    let take = need.min(g.reserve);
                    g.ammo += take;
                    g.reserve -= take;
                }
            }
            return;
        }
        let m = &self.f[i];
        if !fire || m.fire_cd > 0.0 || m.swing.is_some() || m.block || m.stun > 0.0 || m.blind > 0.6
        {
            return;
        }
        let g = m.gun();
        if g.ammo == 0 {
            if g.reserve > 0 || g.w == PISTOL {
                self.start_reload(i);
            } else {
                let m = &mut self.f[i];
                m.cur = (m.cur + 1) % m.guns.len();
                m.fire_cd = 0.25;
            }
            return;
        }
        let w = &WEAPONS[g.w];
        let (sx, sy) = (m.x, m.y - m.height() * 0.65);
        let mut spread = (w.spread + m.recoil) * g.spread_mul();
        if !m.ground {
            spread += 0.02;
        }
        if m.crouch {
            spread *= 0.6;
        }
        let aim = m.aim;
        let (mx, my) = (sx + aim.cos() * 17.0, sy + aim.sin() * 17.0);
        let wall = !self.clear(sx, sy, mx, my);
        {
            let m = &mut self.f[i];
            let c = m.cur.min(m.guns.len() - 1);
            m.guns[c].ammo -= 1;
            m.fire_cd = g.interval();
            m.recoil = (m.recoil + w.recoil * g.kick_mul()).min(0.16);
            m.protect = 0.0;
        }
        if !wall {
            for p in 0..w.pellets {
                let base = if w.pellets > 1 {
                    (p as f64 / (w.pellets - 1) as f64 - 0.5) * w.spread * 1.4
                } else {
                    0.0
                };
                let a = aim
                    + base
                    + (self.rng.next() - 0.5) * spread * if w.pellets > 1 { 0.5 } else { 1.0 };
                self.bullets.push(Bullet {
                    x: mx,
                    y: my,
                    vx: a.cos() * w.speed,
                    vy: a.sin() * w.speed,
                    owner: i,
                    w: g.w,
                    travelled: 0.0,
                    reach: g.range_mul(),
                });
            }
        }
        self.ev
            .push(json!(["shot", g.w, mx.round(), my.round(), i]));
    }

    /// Line of sight through solid geometry.
    pub fn clear(&self, x0: f64, y0: f64, x1: f64, y1: f64) -> bool {
        !self.map.rects.iter().any(|r| {
            r.kind == Kind::Solid && seg_box(x0, y0, x1 - x0, y1 - y0, r.x, r.y, r.w, r.h).is_some()
        })
    }

    /// First body region crossed by a segment. Regions scale down when crouching.
    pub fn region_hit(m: &Fighter, x: f64, y: f64, dx: f64, dy: f64) -> Option<(f64, u8)> {
        let k = m.height() / STAND;
        let boxes: [(f64, f64, f64, f64, u8); 5] = [
            (-6.0, -47.0, 12.0, 12.0, HEAD),
            (-6.0, -35.0, 12.0, 17.0, TORSO),
            (-11.0, -34.0, 5.0, 15.0, ARM),
            (6.0, -34.0, 5.0, 15.0, ARM),
            (-7.0, -18.0, 14.0, 18.0, LEG),
        ];
        let mut best: Option<(f64, u8)> = None;
        for (bx, by, bw, bh, reg) in boxes {
            if let Some(t) = seg_box(x, y, dx, dy, m.x + bx, m.y + by * k, bw, bh * k) {
                if best.is_none_or(|b| t < b.0) {
                    best = Some((t, reg));
                }
            }
        }
        best
    }

    fn move_bullets(&mut self) {
        let mut list = std::mem::take(&mut self.bullets);
        list.retain_mut(|b| {
            let w = &WEAPONS[b.w];
            let (dx, dy) = (b.vx * DT, b.vy * DT);
            let mut wall = f64::MAX;
            for r in &self.map.rects {
                if r.kind == Kind::Solid {
                    if let Some(t) = seg_box(b.x, b.y, dx, dy, r.x, r.y, r.w, r.h) {
                        wall = wall.min(t);
                    }
                }
            }
            let team = self.f[b.owner].team;
            let mut hit: Option<(f64, usize, u8)> = None;
            for (j, m) in self.f.iter().enumerate() {
                if j == b.owner || !m.alive || m.team == team || m.invuln > 0.0 {
                    continue;
                }
                if let Some((t, reg)) = Run::region_hit(m, b.x, b.y, dx, dy) {
                    if t <= wall && hit.is_none_or(|h| t < h.0) {
                        hit = Some((t, j, reg));
                    }
                }
            }
            let stop = hit.map(|h| h.0).unwrap_or(wall);
            if stop <= 1.0 {
                let (px, py) = (b.x + dx * stop, b.y + dy * stop);
                if w.blast > 0.0 {
                    let (ex, ey) = (px - dx * 0.05, py - dy * 0.05);
                    self.explode(ex, ey, w.blast, w.dmg, b.owner, w.name, b.w);
                } else if let Some((_, j, reg)) = hit {
                    // damage falls to 60% past 60% of the range
                    let d = b.travelled + (dx * dx + dy * dy).sqrt() * stop;
                    let fall = 1.0 - ((d / (w.range * b.reach) - 0.6) / 0.4).clamp(0.0, 1.0) * 0.4;
                    self.damage(j, w.dmg * fall, Some(reg), Some(b.owner), w.name, b.w);
                } else {
                    self.ev.push(json!(["spark", px.round(), py.round()]));
                }
                return false;
            }
            b.x += dx;
            b.y += dy;
            b.travelled += (dx * dx + dy * dy).sqrt();
            let alive = b.travelled < w.range * b.reach
                && b.x > -50.0
                && b.x < self.map.w + 50.0
                && b.y > -200.0
                && b.y < self.map.h + 100.0;
            if !alive && w.blast > 0.0 {
                self.explode(b.x, b.y, w.blast, w.dmg, b.owner, w.name, b.w);
            }
            alive
        });
        list.append(&mut self.bullets);
        self.bullets = list;
    }

    #[allow(clippy::too_many_arguments)]
    fn explode(
        &mut self,
        x: f64,
        y: f64,
        radius: f64,
        dmg: f64,
        owner: usize,
        name: &str,
        wi: usize,
    ) {
        self.ev
            .push(json!(["boom", x.round(), y.round(), radius.round()]));
        let team = self.f[owner].team;
        for j in 0..self.f.len() {
            let m = &self.f[j];
            if !m.alive || (j != owner && m.team == team) || m.invuln > 0.0 {
                continue;
            }
            let (cx, cy) = (m.x, m.y - m.height() * 0.5);
            let d = dist(x, y, cx, cy);
            if d > radius + 10.0 || !self.clear(x, y, cx, cy) {
                continue;
            }
            let k = 1.0 - (d / (radius + 10.0)) * 0.6;
            let self_k = if j == owner { 0.45 } else { 1.0 };
            let m = &mut self.f[j];
            let dir = if cx >= x { 1.0 } else { -1.0 };
            m.vx += dir * 260.0 * k;
            m.vy -= 220.0 * k;
            m.ground = false;
            self.damage(j, dmg * k * self_k, None, Some(owner), name, wi);
        }
    }

    fn move_nades(&mut self) {
        let mut list = std::mem::take(&mut self.nades);
        let g = self.map.gravity * 0.75;
        list.retain_mut(|n| {
            n.fuse -= DT;
            n.vy += g * DT;
            let nx = n.x + n.vx * DT;
            if self.map.rects.iter().any(|r| {
                r.kind == Kind::Solid && nx > r.x && nx < r.x + r.w && n.y > r.y && n.y < r.y + r.h
            }) {
                n.vx *= -0.5;
            } else {
                n.x = nx.clamp(0.0, self.map.w);
            }
            let ny = n.y + n.vy * DT;
            let floor = self.map.rects.iter().any(|r| {
                r.kind != Kind::Hazard
                    && n.x > r.x
                    && n.x < r.x + r.w
                    && ny > r.y
                    && ny < r.y + r.h
                    && (r.kind == Kind::Solid || (n.vy > 0.0 && n.y <= r.y))
            });
            if floor {
                n.vy *= -0.42;
                n.vx *= 0.7;
            } else {
                n.y = ny;
            }
            if n.fuse > 0.0 {
                return true;
            }
            match n.kind {
                0 => self.explode(n.x, n.y - 4.0, 100.0, 90.0, n.owner, "Frag", NADE_KILL_IDX),
                1 => {
                    self.smoke.push((n.x, n.y - 20.0, 7.0));
                    self.ev.push(json!(["smoke", n.x.round(), n.y.round()]));
                }
                _ => {
                    let team = self.f[n.owner].team;
                    for j in 0..self.f.len() {
                        let m = &self.f[j];
                        let (cx, cy) = (m.x, m.y - 30.0);
                        if m.alive
                            && (j == n.owner || m.team != team)
                            && dist(n.x, n.y, cx, cy) < 190.0
                            && self.clear(n.x, n.y - 4.0, cx, cy)
                        {
                            self.f[j].blind = if j == n.owner { 0.6 } else { 1.8 };
                        }
                    }
                    self.ev.push(json!(["flash", n.x.round(), n.y.round()]));
                }
            }
            false
        });
        self.nades = list;
    }

    // ------------------------------------------------------------------ melee + damage

    fn melee_tick(&mut self, i: usize) {
        let Some(mut s) = self.f[i].swing else { return };
        let d = &MOVES[s.mv];
        if self.f[i].stun > 0.0 {
            self.f[i].swing = None;
            return;
        }
        s.t += DT;
        if !s.done && s.t >= d.startup && s.t <= d.startup + d.active {
            let a = &self.f[i];
            let (ax, ay, face, team) = (a.x, a.y, a.face, a.team);
            let target = (0..self.f.len()).find(|&j| {
                let o = &self.f[j];
                let fwd = (o.x - ax) * face;
                j != i
                    && o.alive
                    && o.team != team
                    && o.invuln <= 0.0
                    && (-6.0..=d.reach + HALF).contains(&fwd)
                    && (o.y - ay).abs() < 36.0
            });
            if let Some(j) = target {
                s.done = true;
                self.melee_hit(i, j, s.mv);
            }
        }
        if s.t >= d.startup + d.active + d.recovery {
            let m = &mut self.f[i];
            m.swing = None;
            // jab -> cross -> hook -> uppercut while pressed in time
            if s.mv < UPPERCUT {
                m.combo = s.mv + 1;
                m.combo_t = 0.35;
            } else {
                m.combo_t = 0.0;
            }
        } else if self.f[i].swing.is_some() {
            self.f[i].swing = Some(s);
        }
    }

    fn melee_hit(&mut self, a: usize, t: usize, mv: usize) {
        let d = &MOVES[mv];
        let face = self.f[a].face;
        let (tx, ty) = (self.f[t].x.round(), self.f[t].y.round());
        let front = self.f[t].face * face < 0.0;
        if self.f[t].block && front {
            if self.f[t].block_t < 0.16 {
                let m = &mut self.f[a];
                if m.stun_immune <= 0.0 {
                    m.stun = 0.6;
                    m.stun_immune = 1.8;
                }
                m.swing = None;
                self.ev.push(json!(["parry", tx, ty]));
                return;
            }
            let m = &mut self.f[t];
            m.stamina -= d.dmg;
            m.vx += face * d.push * 0.3;
            if m.stamina <= 0.0 && m.stun_immune <= 0.0 {
                m.stamina = 0.0;
                m.stun = 0.5;
                m.stun_immune = 1.7;
                m.block = false;
            }
            self.ev.push(json!(["block", tx, ty]));
            self.damage(t, d.dmg * 0.2, None, Some(a), d.name, MELEE_KILL_IDX);
            return;
        }
        {
            let m = &mut self.f[t];
            m.vx += face * d.push;
            if d.lift > 0.0 {
                m.vy -= d.lift;
                m.ground = false;
            }
            if mv >= 2 && mv != LOW_KICK && m.stun_immune <= 0.0 {
                m.stun = 0.25;
                m.stun_immune = 1.4;
            }
            if mv == LOW_KICK {
                m.slow = 0.8;
            }
        }
        self.ev.push(json!(["thud", tx, ty, mv]));
        self.damage(t, d.dmg, None, Some(a), d.name, MELEE_KILL_IDX);
    }

    fn damage(
        &mut self,
        t: usize,
        amount: f64,
        region: Option<u8>,
        by: Option<usize>,
        what: &str,
        wi: usize,
    ) {
        // bot level: easy bots hurt the player less and fall faster
        let level = self.difficulty as usize;
        let human = |k: usize| self.f[k].kind == 0;
        let scale = match by {
            Some(a) if human(a) && !human(t) && self.mode != Mode::Training => {
                [1.6, 1.25, 1.0][level]
            }
            Some(a) if !human(a) && human(t) => [0.35, 0.6, 1.0][level],
            _ => 1.0,
        };
        let amount = amount * scale;
        let now = self.time;
        let m = &mut self.f[t];
        if !m.alive || m.protect > 0.0 {
            return;
        }
        m.last_hurt = now;
        let mut d = amount
            * match region {
                Some(HEAD) => 2.0,
                Some(ARM) => 0.75,
                Some(LEG) => 0.8,
                _ => 1.0,
            };
        match region {
            Some(HEAD) => {
                let a = (d * 0.5).min(m.helm);
                m.helm -= a;
                d -= a;
            }
            Some(TORSO) | None => {
                let a = (d * 0.4).min(m.vest);
                m.vest -= a;
                d -= a;
            }
            Some(ARM) => m.recoil = (m.recoil + 0.03).min(0.16),
            Some(_) => m.slow = m.slow.max(0.35),
        }
        let s = d.min(m.shield);
        m.shield -= s;
        d -= s;
        let dealt = d.min(m.hp);
        m.hp -= d;
        let dead = m.hp <= 0.0;
        let (x, y) = (m.x.round(), (m.y - m.height()).round());
        if let Some(a) = by {
            if a != t {
                m.last_attacker = Some((a, self.time));
                self.f[a].damage += dealt;
            }
        }
        self.ev.push(json!([
            "hit",
            x,
            y,
            (d + s).round(),
            region.map_or(-1, |r| r as i32),
            by.map_or(-1, |a| a as i64),
            t
        ]));
        if dead {
            if self.mode == Mode::Br && self.f[t].downed <= 0.0 && self.standing_mate(t) {
                let m = &mut self.f[t];
                m.hp = 45.0;
                m.downed = 20.0;
                m.swing = None;
                m.reload = 0.0;
                m.protect = 0.6;
                if let Some(a) = by {
                    m.last_attacker = Some((a, now));
                }
                self.ev.push(json!(["down", x, y, t]));
            } else {
                self.kill(t, by, what, region == Some(HEAD), wi);
            }
        }
    }

    fn kill(&mut self, t: usize, by: Option<usize>, what: &str, head: bool, wi: usize) {
        if !self.f[t].alive {
            return;
        }
        // a fall right after being hit counts for the attacker
        let by = by.or(self.f[t]
            .last_attacker
            .filter(|a| self.time - a.1 < 4.0)
            .map(|a| a.0));
        let killer = by.filter(|&a| a != t);
        let left = self.teams_left() as u32;
        let (x, y) = (self.f[t].x.round(), self.f[t].y.round());
        {
            let m = &mut self.f[t];
            m.alive = false;
            m.hp = 0.0;
            m.downed = 0.0;
            m.deaths += 1;
            m.streak = 0;
            m.swing = None;
            m.killer = killer;
            m.respawn = if self.mode == Mode::Training {
                1.5
            } else {
                3.0
            };
            if self.mode == Mode::Br {
                m.respawn = 0.0;
            }
        }
        if self.mode == Mode::Br {
            // the whole squad shares the place once nobody of it is left
            let team = self.f[t].team;
            if !self.f.iter().any(|m| m.alive && m.team == team) {
                for m in self.f.iter_mut().filter(|m| m.team == team) {
                    m.place = left;
                }
            }
        } else if self.mode != Mode::Training {
            let p = self.spawn_point(t, false);
            self.f[t].next_spawn = Some(p);
        }
        if let Some(a) = killer {
            let m = &mut self.f[a];
            m.kills += 1;
            m.streak += 1;
            m.best_streak = m.best_streak.max(m.streak);
            if head {
                m.headshots += 1;
            }
            let team = m.team as usize;
            if a == 0 && wi < KILLS_BY_LEN {
                self.kills_by[wi] += 1;
            }
            if self.mode == Mode::Tdm {
                self.score[team.min(1)] += 1;
            }
        }
        if self.mode != Mode::Training {
            // fallen fighters drop their weapon, ammo, medkit, and grenade in ALL combat modes
            let g = self.f[t].guns[0].w;
            let (dx, dy) = (self.f[t].x, self.f[t].y);
            if g != PISTOL {
                self.loot.push(Loot {
                    x: dx - 10.0,
                    y: dy,
                    kind: 0,
                    w: g,
                    taken: false,
                });
            }
            self.loot.push(Loot {
                x: dx + 6.0,
                y: dy,
                kind: 1,
                w: 0,
                taken: false,
            });
            self.loot.push(Loot {
                x: dx + 20.0,
                y: dy,
                kind: 2,
                w: 0,
                taken: false,
            });
            if self.f[t].nades > 0 || self.mode != Mode::Br {
                self.loot.push(Loot {
                    x: dx - 22.0,
                    y: dy,
                    kind: 5,
                    w: 0,
                    taken: false,
                });
            }
            if self.loot.len() > 80 {
                let drop = self.loot.len() - 60;
                self.loot.drain(0..drop);
            }
        }
        let kn = killer.map(|a| self.f[a].name.clone()).unwrap_or_default();
        self.ev.push(json!([
            "kill",
            kn,
            self.f[t].name,
            what,
            head,
            killer.map_or(-1, |a| a as i64),
            t,
            x,
            y
        ]));
    }

    // ------------------------------------------------------------------ Battle Royale

    fn auto_loot(&mut self, i: usize) {
        if !self.f[i].alive {
            return;
        }
        if self.f[i].kind == 1 && self.f[i].guns[0].w == PISTOL {
            self.pick_weapon(i);
        }
        let (x, y) = (self.f[i].x, self.f[i].y);
        for k in 0..self.loot.len() {
            let l = &self.loot[k];
            if l.taken || l.kind == 0 || (l.x - x).abs() > 22.0 || (l.y - y).abs() > 30.0 {
                continue;
            }
            let m = &mut self.f[i];
            let took = match l.kind {
                1 => {
                    let w = &WEAPONS[m.guns[0].w];
                    let ok = m.guns[0].w != PISTOL && m.guns[0].reserve < w.reserve;
                    if ok {
                        m.guns[0].reserve = (m.guns[0].reserve + w.mag).min(w.reserve);
                    }
                    ok
                }
                2 => {
                    let ok = m.hp < 100.0;
                    if ok {
                        m.hp = (m.hp + 45.0).min(100.0);
                    }
                    ok
                }
                3 => {
                    let ok = m.vest < 60.0;
                    m.vest = m.vest.max(60.0);
                    ok
                }
                4 => {
                    let ok = m.helm < 40.0;
                    m.helm = m.helm.max(40.0);
                    ok
                }
                _ => {
                    let ok = m.nades < 3;
                    if ok {
                        m.nades += 1;
                    }
                    ok
                }
            };
            if took {
                let label =
                    ["", "Ammo", "Medkit", "Vest", "Helmet", "Grenade"][l.kind.min(5) as usize];
                self.loot[k].taken = true;
                self.ev.push(json!(["pickup", label, i]));
            }
        }
    }

    fn br_tick(&mut self) {
        let w = self.map.w;
        self.zone.t -= DT;
        if self.zone.shrinking {
            let k = 1.0 - (self.zone.t / 18.0).clamp(0.0, 1.0);
            self.zone.x0 = self.zone.from.0 + (self.zone.to.0 - self.zone.from.0) * k;
            self.zone.x1 = self.zone.from.1 + (self.zone.to.1 - self.zone.from.1) * k;
            if self.zone.t <= 0.0 {
                self.zone.shrinking = false;
                self.zone.t = 16.0;
            }
        } else if self.zone.t <= 0.0 && self.zone.phase < 5 {
            self.zone.phase += 1;
            let size =
                [w, w * 0.6, w * 0.36, w * 0.2, 560.0, 220.0][self.zone.phase.min(5) as usize];
            let width = self.zone.x1 - self.zone.x0;
            let left = self.zone.x0 + self.rng.next() * (width - size).max(0.0);
            self.zone.from = (self.zone.x0, self.zone.x1);
            self.zone.to = (left, left + size.min(width));
            self.zone.shrinking = true;
            self.zone.t = 18.0;
            self.ev.push(json!(["zone", self.zone.phase]));
        }
        // the longer the match, the harder the outside hurts; the last circle also closes in
        let dps = 3.0 + 3.0 * self.zone.phase as f64;
        let sudden = self.zone.phase >= 5 && !self.zone.shrinking;
        for i in 0..self.f.len() {
            let m = &mut self.f[i];
            if !m.alive {
                continue;
            }
            if m.x < self.zone.x0 || m.x > self.zone.x1 || (sudden && self.zone.t < 0.0) {
                m.hp -= dps * DT;
                if m.hp <= 0.0 {
                    self.kill(i, None, "Zone", false, NONE_KILL_IDX);
                }
            }
        }
    }

    // ------------------------------------------------------------------ bots

    fn hidden(&self, x: f64, y: f64) -> bool {
        self.smoke.iter().any(|s| dist(x, y, s.0, s.1) < 80.0)
    }

    fn think(&mut self, i: usize) -> Input {
        let mut out = Input::default();
        if !self.f[i].alive {
            return out;
        }
        if self.f[i].downed > 0.0 {
            return out;
        }
        let diff = self.difficulty as usize;
        let react = [1.3, 0.65, 0.22][diff];
        let error = [0.3, 0.15, 0.05][diff] * if self.mode == Mode::Br { 1.5 } else { 1.0 };
        let me = &self.f[i];
        let (x, y, team, hp) = (me.x, me.y, me.team, me.hp);
        let gun = WEAPONS[me.gun().w].range;
        let pref = match me.gun().w {
            3 => 90.0,
            4 => 480.0,
            6 => 300.0,
            1 => 150.0,
            _ => 230.0,
        };
        let mut near: Option<(f64, usize)> = None;
        let mut seen: Option<(f64, usize)> = None;
        for (j, o) in self.f.iter().enumerate() {
            if j == i || !o.alive || o.team == team {
                continue;
            }
            let d = dist(x, y, o.x, o.y);
            if near.is_none_or(|n| d < n.0) {
                near = Some((d, j));
            }
            let (sx, sy, tx, ty) = (x, y - 30.0, o.x, o.y - 28.0);
            let sight = if self.mode == Mode::Br { 380.0 } else { 620.0 };
            if d < sight
                && (tx - sx).abs() < 520.0
                && seen.is_none_or(|n| d < n.0)
                && !self.hidden(tx, ty)
                && self.clear(sx, sy, tx, ty)
            {
                seen = Some((d, j));
            }
        }
        let br = self.mode == Mode::Br;
        // Battle Royale: the first seconds are for landing and looting
        let calm = br && self.time < 12.0;
        if calm {
            seen = None;
        }
        // where to walk
        let mut goal = near
            .map(|(_, j)| (self.f[j].x, self.f[j].y))
            .unwrap_or((x, y));
        if br {
            let centre = (self.zone.x0 + self.zone.x1) / 2.0;
            let outside = x < self.zone.x0 + 80.0 || x > self.zone.x1 - 80.0;
            if outside {
                goal = (centre, y - 1.0);
            } else if seen.is_none() {
                // hunt only enemies that are close, otherwise drift to the middle of the circle
                if calm || near.is_none_or(|n| n.0 > 600.0) {
                    let spread =
                        ((i as f64 * 0.618).fract() - 0.5) * (self.zone.x1 - self.zone.x0) * 0.8;
                    goal = (centre + spread, y);
                }
                let want_gun = me.guns[0].w == PISTOL;
                let l = self
                    .loot
                    .iter()
                    .filter(|l| {
                        !l.taken && ((want_gun && l.kind == 0) || (hp < 70.0 && l.kind == 2))
                    })
                    .filter(|l| {
                        l.x > self.zone.x0 && l.x < self.zone.x1 && dist(x, y, l.x, l.y) < 700.0
                    })
                    .min_by(|a, b| dist(x, y, a.x, a.y).total_cmp(&dist(x, y, b.x, b.y)));
                if let Some(l) = l {
                    goal = (l.x, l.y);
                }
            }
        }
        // go and help a knocked-down squad mate when nobody is in sight
        if br && seen.is_none() {
            if let Some(o) = self
                .f
                .iter()
                .find(|o| o.alive && o.downed > 0.0 && o.team == team)
            {
                goal = (o.x, o.y);
            }
        }
        let r1 = self.rng.next();
        let r2 = self.rng.next();
        let target = seen.map(|(d, j)| {
            let o = &self.f[j];
            (d, o.x, o.y - o.height() * 0.62, o.swing.is_some())
        });
        let solid_at = |px: f64, py: f64| {
            self.map.rects.iter().any(|r| {
                r.kind == Kind::Solid && px > r.x && px < r.x + r.w && py > r.y && py < r.y + r.h
            })
        };
        let floor_below = |px: f64| {
            self.map.rects.iter().any(|r| {
                r.kind != Kind::Hazard
                    && px > r.x
                    && px < r.x + r.w
                    && r.y >= y - 4.0
                    && r.y < y + 200.0
            })
        };
        let m = &self.f[i];
        let mut b = m.brain.clone();
        b.think -= DT;
        b.melee_cd -= DT;
        b.detour -= DT;
        if b.think <= 0.0 {
            b.think = 0.35 + r1 * 0.5;
            b.err = (r2 - 0.5) * 2.0 * error;
            b.strafe = if r1 < 0.5 { -1.0 } else { 1.0 };
        }
        let mut mx;
        let mut up;
        if let Some((d, tx, ty, swinging)) = target {
            b.seen += DT;
            let sy = y - m.height() * 0.65;
            if b.seen > react && m.blind <= 0.0 {
                out.aim = Some((ty - sy).atan2(tx - x) + b.err);
                // easy and normal bots shoot in bursts and leave gaps
                let burst = (self.time * 2.2 + i as f64 * 1.7).sin();
                out.fire = d < gun * 0.92 && burst > [0.35, -0.3, -1.1][diff];
            }
            let dir = (tx - x).signum();
            mx = if hp < 30.0 {
                -dir
            } else if d > pref + 60.0 {
                dir
            } else if d < pref - 60.0 {
                -dir * 0.7
            } else {
                b.strafe * 0.6
            };
            up = ty < sy - 50.0 || (r1 < 0.01 * (1.0 + diff as f64));
            if d < 40.0 && (ty - sy).abs() < 40.0 {
                out.fire = out.fire && diff < 2;
                mx = if d > 26.0 { dir } else { 0.0 };
                if swinging && r2 < 0.02 + 0.03 * diff as f64 {
                    out.block = true;
                } else if b.melee_cd <= 0.0 && b.seen > react {
                    b.melee_cd = [1.8, 0.8, 0.4][diff];
                    out.acts.push(if r2 < 0.65 {
                        "punch".into()
                    } else {
                        "kick".into()
                    });
                    out.aim = Some(if dir >= 0.0 { 0.0 } else { PI });
                    out.fire = false;
                }
            }
            if diff > 0 && m.nades > 0 && (140.0..320.0).contains(&d) && r1 < 0.0025 {
                out.aim = Some((ty - sy).atan2(tx - x) - 0.25 * dir);
                out.acts.push("nade".into());
            }
        } else {
            b.seen = (b.seen - DT).max(0.0);
            let d = goal.0 - x;
            mx = if d.abs() > 12.0 { d.signum() } else { 0.0 };
            up = goal.1 < y - 60.0 && d.abs() < 260.0;
            if m.gun().ammo < m.gun().mag() / 2 {
                out.acts.push("reload".into());
            }
        }
        if hp < 55.0 && m.skill_cd <= 0.0 && target.is_some() {
            out.acts.push("skill".into());
        }
        // navigation: walls and gaps are flown over with the jetpack
        if mx != 0.0 {
            let ahead = x + mx.signum() * 20.0;
            if solid_at(ahead, y - 8.0) || solid_at(ahead, y - 28.0) || solid_at(ahead, y - 44.0) {
                up = true;
            }
            let far = x + mx.signum() * 34.0;
            if !floor_below(far) && goal.1 <= y + 40.0 {
                up = true;
            }
            if m.vx.abs() < 20.0 {
                b.stuck += DT;
            } else {
                b.stuck = 0.0;
            }
            if b.stuck > 0.8 {
                b.stuck = 0.0;
                b.detour = 0.6;
            }
        }
        if b.detour > 0.0 {
            mx = -mx;
            up = true;
        }
        if !m.ground && m.vy > 120.0 && !floor_below(x) {
            up = true;
        }
        out.mx = mx;
        // release for one step now and then so a new ground jump can start
        out.jump = up && !(m.ground && m.jump_was);
        self.f[i].brain = b;
        out
    }

    // ------------------------------------------------------------------ view

    pub fn names(&self) -> Vec<String> {
        self.f.iter().map(|m| m.name.clone()).collect()
    }

    pub fn map_json(&self) -> Value {
        json!({
            "id": self.map.id, "name": self.map.name, "w": self.map.w, "h": self.map.h,
            "theme": self.map.theme, "seed": self.map.seed, "ice": self.map.ice,
            "rects": self.map.rects.iter().map(|r| json!([r.x, r.y, r.w, r.h, match r.kind { Kind::Solid => 0, Kind::OneWay => 1, Kind::Hazard => 2 }])).collect::<Vec<_>>(),
        })
    }

    /// Fighter the camera should follow (the player, or whoever eliminated the player).
    fn focus(&self, v: usize) -> usize {
        if self.f[v].alive || self.mode != Mode::Br {
            return v;
        }
        // watch a squad mate first
        if let Some(j) = self
            .f
            .iter()
            .position(|m| m.alive && m.team == self.f[v].team)
        {
            return j;
        }
        let mut k = self.f[v].killer;
        for _ in 0..self.f.len() {
            match k {
                Some(j) if !self.f[j].alive => k = self.f[j].killer,
                _ => break,
            }
        }
        k.filter(|&j| self.f[j].alive)
            .or_else(|| self.f.iter().position(|m| m.alive))
            .unwrap_or(v)
    }

    #[cfg(test)]
    pub fn test_hit(&mut self, t: usize, dmg: f64, by: usize) {
        self.damage(t, dmg, None, Some(by), "Test", 2);
    }

    pub fn view(&self) -> Value {
        self.view_for(0)
    }

    /// Events as seen by fighter `v`: actor numbers become "was it me" flags.
    fn events_for(&self, v: usize) -> Vec<Value> {
        let is = |x: &Value| json!(x.as_u64() == Some(v as u64));
        self.ev
            .iter()
            .filter_map(|e| {
                let mut e = e.clone();
                let kind = e[0].as_str().unwrap_or("").to_string();
                let flags: &[usize] = match kind.as_str() {
                    "revive" | "down" => &[3],
                    "shot" | "skill" | "pet" => &[4],
                    "hit" | "kill" => &[5, 6],
                    _ => &[],
                };
                for &k in flags {
                    let f = is(&e[k]);
                    e[k] = f;
                }
                // private sounds and messages
                let owner = match kind.as_str() {
                    "reload" | "jump" => Some(1),
                    "swing" | "pickup" => Some(2),
                    _ => None,
                };
                match owner {
                    Some(k) if e[k].as_u64() != Some(v as u64) => None,
                    _ => Some(e),
                }
            })
            .collect()
    }

    pub fn view_for(&self, v: usize) -> Value {
        let v = v.min(self.f.len() - 1);
        let me = &self.f[v];
        let r = |v: f64| (v * 10.0).round() / 10.0;
        let fighters: Vec<Value> = self
            .f
            .iter()
            .enumerate()
            .map(|(i, m)| {
                let flags = u32::from(m.alive)
                    | u32::from(m.crouch) << 1
                    | u32::from(m.ground) << 2
                    | u32::from(m.block) << 3
                    | u32::from(m.jet) << 4
                    | u32::from(m.stun > 0.0) << 5
                    | u32::from(m.protect > 0.0) << 6
                    | u32::from(m.reload > 0.0) << 7
                    | u32::from(
                        me.reveal_t > 0.0
                            && m.team != me.team
                            && dist(m.x, m.y, me.x, me.y) < 450.0,
                    ) << 8
                    | u32::from(i != v && m.team != me.team && self.hidden(m.x, m.y - 24.0)) << 9
                    | u32::from(m.dash > 0.0) << 10
                    | u32::from(m.downed > 0.0) << 11;
                let (mv, p) = m.swing.map_or((-1, 0.0), |s| {
                    let d = &MOVES[s.mv];
                    (s.mv as i32, s.t / (d.startup + d.active + d.recovery))
                });
                json!([
                    i,
                    m.team,
                    r(m.x),
                    r(m.y),
                    m.face,
                    (m.aim * 100.0).round() / 100.0,
                    flags,
                    m.hp.ceil(),
                    m.vest.ceil(),
                    m.helm.ceil(),
                    m.gun().w,
                    mv,
                    (p * 100.0).round() / 100.0,
                    m.vx.round(),
                    m.skin,
                    m.wskin,
                    m.pet.map_or(-1, |p| p as i32),
                    m.shield.round()
                ])
            })
            .collect();
        let g = me.gun();
        let focus = self.focus(v);
        let ping = (me.ping_t > 0.0)
            .then(|| {
                self.f
                    .iter()
                    .filter(|o| o.alive && o.team != me.team)
                    .min_by(|a, b| {
                        dist(me.x, me.y, a.x, a.y).total_cmp(&dist(me.x, me.y, b.x, b.y))
                    })
                    .map(|o| json!([o.x.round(), o.y.round()]))
            })
            .flatten();
        let reload_total = g.reload_time() * if me.has("hands") { 0.82 } else { 1.0 };
        let leader = self
            .f
            .iter()
            .enumerate()
            .filter(|(i, _)| *i != v)
            .map(|(_, m)| m.kills)
            .max()
            .unwrap_or(0);
        json!({
            "you": v,
            "result": (self.room && self.over).then(|| self.result_for(v)),
            "t": r(self.time), "over": self.over, "mode": self.mode.id(),
            "left": if self.limit > 0.0 { (self.limit - self.time).max(0.0).ceil() } else { -1.0 },
            "sc": self.score, "target": self.target, "leader": leader,
            "alive": self.f.iter().filter(|m| m.alive).count(),
            "teams": self.teams_left(),
            "mv": self.map.movers.iter().map(|m| json!([m.rect, r(self.map.rects[m.rect].x), r(self.map.rects[m.rect].y)])).collect::<Vec<_>>(),
            "focus": focus,
            "me": {
                "alive": me.alive, "hp": me.hp.ceil(), "vest": me.vest.ceil(), "helm": me.helm.ceil(),
                "w": g.w, "ammo": g.ammo, "res": if g.w == PISTOL { -1i64 } else { g.reserve as i64 },
                "reload": if me.reload > 0.0 { 1.0 - me.reload / reload_total } else { 0.0 },
                "fuel": me.fuel / me.fuel_max(), "stam": me.stamina / 100.0, "nades": me.nades,
                "skill": me.skill, "skillCd": me.skill_cd, "pet": me.pet.map_or(-1, |p| p as i32), "petCd": me.pet_cd,
                "blind": me.blind, "respawn": me.respawn,
                "spawn": me.next_spawn.map(|p| json!([p.0, p.1])),
                "downed": me.downed, "revive": me.revive / 3.0,
                "target": self.visible_enemy(v).map(|j| json!([self.f[j].x.round(), (self.f[j].y - self.f[j].height() * 0.6).round()])), "kills": me.kills, "deaths": me.deaths, "place": me.place,
                "pick": self.weapon_here(v).map(|k| WEAPONS[self.loot[k].w].name),
                "ping": ping,
            },
            "f": fighters,
            "b": self.bullets.iter().map(|b| json!([b.x.round(), b.y.round(), (b.vx * 0.016).round(), (b.vy * 0.016).round(), b.w, self.f[b.owner].wskin])).collect::<Vec<_>>(),
            "g": self.nades.iter().map(|n| json!([n.x.round(), n.y.round(), n.kind])).collect::<Vec<_>>(),
            "sm": self.smoke.iter().map(|s| json!([s.0.round(), s.1.round(), r(s.2)])).collect::<Vec<_>>(),
            "l": self.loot.iter().filter(|l| !l.taken && (l.x - self.f[focus].x).abs() < 900.0).map(|l| json!([l.x.round(), l.y.round(), l.kind, l.w])).collect::<Vec<_>>(),
            "z": if self.mode == Mode::Br { json!([self.zone.x0.round(), self.zone.x1.round(), self.zone.shrinking, self.zone.t.ceil()]) } else { Value::Null },
            "ev": self.events_for(v),
        })
    }

    /// Final result of a finished match.
    pub fn result(&self) -> Value {
        self.result_for(0)
    }

    pub fn result_for(&self, v: usize) -> Value {
        let v = v.min(self.f.len() - 1);
        let me = &self.f[v];
        let mine = usize::from(me.team.min(1));
        let win = match self.mode {
            Mode::Tdm => self.score[mine] > self.score[1 - mine],
            Mode::Ffa => self
                .f
                .iter()
                .enumerate()
                .all(|(i, m)| i == v || m.kills < me.kills),
            Mode::Br => me.place == 1,
            Mode::Training => false,
        };
        let draw = self.mode == Mode::Tdm && self.score[0] == self.score[1];
        let mut board: Vec<&Fighter> = self.f.iter().collect();
        board.sort_by(|a, b| {
            b.kills
                .cmp(&a.kills)
                .then(a.deaths.cmp(&b.deaths))
                .then(b.damage.total_cmp(&a.damage))
        });
        let place = if me.place > 0 {
            me.place
        } else if self.mode == Mode::Br {
            self.teams_left() as u32
        } else {
            0
        };
        json!({
            "mode": self.mode.id(), "win": win, "team": me.team, "draw": draw, "kills": me.kills, "deaths": me.deaths,
            "headshots": me.headshots, "damage": me.damage.round(), "streak": me.best_streak,
            "place": place, "players": if self.mode == Mode::Br { self.f.last().map_or(1, |m| m.team as usize + 1) } else { self.f.len() }, "score": self.score, "time": self.time.round(),
            "mvp": board.first().map(|m| m.name.clone()),
            "board": board.iter().map(|m| json!([m.name, m.team, m.kills, m.deaths, m.damage.round(), std::ptr::eq(*m, me)])).collect::<Vec<_>>(),
        })
    }
}

fn wrap(a: f64) -> f64 {
    let mut a = (a + PI) % (2.0 * PI);
    if a < 0.0 {
        a += 2.0 * PI;
    }
    a - PI
}
