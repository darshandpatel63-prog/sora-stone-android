//! Gravity Flip – one-tap side-scrolling gravity runner with a Coin Rush bonus phase.
//!
//! * `mod.rs` – data tables (characters, abilities, trails, worlds), save data, loadout validator, catalog.
//! * `sim.rs` – deterministic 60 Hz simulation, chunk generator, Coin Rush state machine, lookahead planner.
pub mod sim;

use serde::{Deserialize, Serialize};

pub const SAVE_VERSION: u32 = 1;
/// Max coins one run may pay into the shared wallet, and per-day cap (tight economy).
pub const RUN_COIN_CAP: i64 = 30;
pub const DAILY_COIN_CAP: i64 = 120;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Active,
    Passive,
    Triggered,
}
impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Active => "active",
            Kind::Passive => "passive",
            Kind::Triggered => "triggered",
        }
    }
}

pub struct AbilityDef {
    pub id: &'static str,
    pub name: &'static str,
    pub kind: Kind,
    pub desc: &'static str,
    /// cooldown / recharge seconds (0 = none)
    pub cd: f64,
}

pub const ABILITIES: &[AbilityDef] = &[
    AbilityDef {
        id: "balanced",
        name: "Balanced",
        kind: Kind::Passive,
        desc: "No special power: pure skill",
        cd: 0.0,
    },
    AbilityDef {
        id: "coin_magnet",
        name: "Coin Magnet",
        kind: Kind::Passive,
        desc: "Coins within 3 units fly to you",
        cd: 0.0,
    },
    AbilityDef {
        id: "hazard_sense",
        name: "Hazard Sense",
        kind: Kind::Passive,
        desc: "Marks hazards 1.2 s before you reach them",
        cd: 0.0,
    },
    AbilityDef {
        id: "small_body",
        name: "Small Body",
        kind: Kind::Passive,
        desc: "Hitbox 15% smaller",
        cd: 0.0,
    },
    AbilityDef {
        id: "shield",
        name: "Shield",
        kind: Kind::Triggered,
        desc: "Absorbs one hit, recharges in 25 s",
        cd: 25.0,
    },
    AbilityDef {
        id: "ghost_path",
        name: "Ghost Path",
        kind: Kind::Passive,
        desc: "Shows where to flip next (a guide, not auto-play)",
        cd: 0.0,
    },
    AbilityDef {
        id: "time_focus",
        name: "Time Focus",
        kind: Kind::Active,
        desc: "World slows to 70% for 2 s (cooldown 14 s)",
        cd: 14.0,
    },
];

pub fn ability(id: &str) -> Option<&'static AbilityDef> {
    ABILITIES.iter().find(|a| a.id == id)
}

/// rarity: 0 Common · 1 Rare · 2 Epic · 3 Legendary (diamonds only).
/// Every character has a `[signature, borrowable]` pair: `sig` is always active while the character is
/// selected, `borrow` is the ability other characters may borrow through the loadout `extra` slot
/// (nova's signature is "balanced"; its borrowable is `coin_magnet`).
pub struct CharDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub sig: &'static str,
    pub borrow: &'static str,
    pub coins: i64,
    pub diamonds: i64,
    pub c1: &'static str,
    pub c2: &'static str,
}

pub const CHARACTERS: &[CharDef] = &[
    CharDef {
        id: "nova",
        name: "Nova",
        rarity: 0,
        sig: "balanced",
        borrow: "coin_magnet",
        coins: 0,
        diamonds: 0,
        c1: "#7ad8ff",
        c2: "#3d7be8",
    },
    CharDef {
        id: "pulse",
        name: "Pulse",
        rarity: 1,
        sig: "hazard_sense",
        borrow: "hazard_sense",
        coins: 500,
        diamonds: 0,
        c1: "#ff9ad5",
        c2: "#d6336c",
    },
    CharDef {
        id: "kite",
        name: "Kite",
        rarity: 1,
        sig: "small_body",
        borrow: "small_body",
        coins: 500,
        diamonds: 0,
        c1: "#ffe08a",
        c2: "#e0a31f",
    },
    CharDef {
        id: "atlas",
        name: "Atlas",
        rarity: 2,
        sig: "shield",
        borrow: "shield",
        coins: 1200,
        diamonds: 0,
        c1: "#b8c4d4",
        c2: "#4b5a70",
    },
    CharDef {
        id: "echo",
        name: "Echo",
        rarity: 2,
        sig: "ghost_path",
        borrow: "ghost_path",
        coins: 1200,
        diamonds: 0,
        c1: "#c9b6ff",
        c2: "#7552d6",
    },
    CharDef {
        id: "aurora",
        name: "Aurora",
        rarity: 3,
        sig: "time_focus",
        borrow: "time_focus",
        coins: 0,
        diamonds: 40,
        c1: "#9bffd0",
        c2: "#6a7bff",
    },
];

pub fn character(id: &str) -> Option<&'static CharDef> {
    CHARACTERS.iter().find(|c| c.id == id)
}

pub struct TrailDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub coins: i64,
    pub diamonds: i64,
    /// 0 none, 1 soft, 2 pixels, 3 sparks, 4 ribbon, 5 rainbow, 6 lightning, 7 stardust, 8 plasma
    pub style: u8,
    pub c1: &'static str,
    pub c2: &'static str,
}

pub const TRAILS: &[TrailDef] = &[
    TrailDef {
        id: "none",
        name: "Plain",
        rarity: 0,
        coins: 0,
        diamonds: 0,
        style: 0,
        c1: "#ffffff",
        c2: "#ffffff",
    },
    TrailDef {
        id: "soft",
        name: "Soft Glow",
        rarity: 0,
        coins: 100,
        diamonds: 0,
        style: 1,
        c1: "#ffffff",
        c2: "#cfe3ff",
    },
    TrailDef {
        id: "pixels",
        name: "Pixels",
        rarity: 0,
        coins: 100,
        diamonds: 0,
        style: 2,
        c1: "#9bffd0",
        c2: "#3fd6a0",
    },
    TrailDef {
        id: "sparks",
        name: "Sparks",
        rarity: 1,
        coins: 250,
        diamonds: 0,
        style: 3,
        c1: "#ffd27a",
        c2: "#ff5a1f",
    },
    TrailDef {
        id: "ribbon",
        name: "Ribbon",
        rarity: 1,
        coins: 250,
        diamonds: 0,
        style: 4,
        c1: "#ff9ad5",
        c2: "#7ad8ff",
    },
    TrailDef {
        id: "rainbow",
        name: "Rainbow",
        rarity: 2,
        coins: 500,
        diamonds: 0,
        style: 5,
        c1: "#ff6b6b",
        c2: "#6b8bff",
    },
    TrailDef {
        id: "lightning",
        name: "Lightning",
        rarity: 2,
        coins: 500,
        diamonds: 0,
        style: 6,
        c1: "#fff7a8",
        c2: "#6a7bff",
    },
    TrailDef {
        id: "stardust",
        name: "Stardust",
        rarity: 3,
        coins: 0,
        diamonds: 20,
        style: 7,
        c1: "#d9c2ff",
        c2: "#5b3bd6",
    },
    TrailDef {
        id: "plasma",
        name: "Plasma",
        rarity: 3,
        coins: 0,
        diamonds: 35,
        style: 8,
        c1: "#ff2bd6",
        c2: "#2bffe0",
    },
];

pub fn trail(id: &str) -> Option<&'static TrailDef> {
    TRAILS.iter().find(|b| b.id == id)
}

/// Cosmetic worlds, one per 600 m, cycling.
pub struct WorldDef {
    pub id: &'static str,
    pub name: &'static str,
    pub sky1: &'static str,
    pub sky2: &'static str,
}

pub const WORLDS: &[WorldDef] = &[
    WorldDef {
        id: "neon_lab",
        name: "Neon Lab",
        sky1: "#12002b",
        sky2: "#ff2bd6",
    },
    WorldDef {
        id: "rooftop",
        name: "Rooftop",
        sky1: "#1c2b4a",
        sky2: "#ff9a5c",
    },
    WorldDef {
        id: "ruins",
        name: "Ruins",
        sky1: "#3b2f2a",
        sky2: "#c9a46a",
    },
    WorldDef {
        id: "sky_islands",
        name: "Sky Islands",
        sky1: "#4aa8ff",
        sky2: "#e8f6ff",
    },
    WorldDef {
        id: "underwater",
        name: "Underwater",
        sky1: "#04476b",
        sky2: "#4fd0c8",
    },
    WorldDef {
        id: "cosmic",
        name: "Cosmic",
        sky1: "#07031c",
        sky2: "#5b3bd6",
    },
];
pub const WORLD_LEN: f64 = 600.0;

// ---------------------------------------------------------------- save

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(default)]
pub struct GravitySave {
    pub v: u32,
    pub chars: Vec<String>,
    pub trails: Vec<String>,
    pub character: String,
    /// Borrowed ability id (from an owned character) or empty.
    pub extra: String,
    pub trail: String,
    pub best_dist: i64,
    pub best_score: i64,
    pub runs: u32,
    pub rushes: u32,
    pub total_coins: i64,
    pub paid_date: String,
    pub paid_today: i64,
}

impl Default for GravitySave {
    fn default() -> Self {
        GravitySave {
            v: SAVE_VERSION,
            chars: vec!["nova".into()],
            trails: vec!["none".into()],
            character: "nova".into(),
            extra: String::new(),
            trail: "none".into(),
            best_dist: 0,
            best_score: 0,
            runs: 0,
            rushes: 0,
            total_coins: 0,
            paid_date: String::new(),
            paid_today: 0,
        }
    }
}

impl GravitySave {
    pub fn from_json(s: &str) -> (GravitySave, bool) {
        if s.trim().is_empty() {
            return (GravitySave::default(), false);
        }
        match serde_json::from_str::<GravitySave>(s) {
            Ok(mut a) => {
                a.sanitize();
                (a, false)
            }
            Err(_) => (GravitySave::default(), true),
        }
    }
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    fn sanitize(&mut self) {
        self.chars.retain(|b| character(b).is_some());
        self.trails.retain(|b| trail(b).is_some());
        dedup(&mut self.chars);
        dedup(&mut self.trails);
        if !self.chars.iter().any(|b| b == "nova") {
            self.chars.insert(0, "nova".into());
        }
        if !self.trails.iter().any(|b| b == "none") {
            self.trails.insert(0, "none".into());
        }
        if !self.chars.contains(&self.character) {
            self.character = "nova".into();
        }
        if !self.trails.contains(&self.trail) {
            self.trail = "none".into();
        }
        if validate_loadout(self, &self.character.clone(), &self.extra.clone()).is_err() {
            self.extra.clear();
        }
        self.best_dist = self.best_dist.max(0);
        self.best_score = self.best_score.max(0);
        self.total_coins = self.total_coins.max(0);
        self.paid_today = self.paid_today.clamp(0, DAILY_COIN_CAP);
    }

    pub fn owns(&self, kind: &str, id: &str) -> bool {
        match kind {
            "char" => self.chars.iter().any(|b| b == id),
            "trail" => self.trails.iter().any(|b| b == id),
            _ => false,
        }
    }

    /// Abilities that may be borrowed: the `borrow` ability of each OWNED character.
    pub fn borrowable(&self) -> Vec<&'static str> {
        let mut v: Vec<&'static str> = Vec::new();
        for c in self.chars.iter().filter_map(|c| character(c)) {
            if !v.contains(&c.borrow) {
                v.push(c.borrow);
            }
        }
        v
    }

    pub fn grant(&mut self, kind: &str, id: &str) -> Result<(), String> {
        if price(kind, id).is_none() {
            return Err("Unknown item".into());
        }
        if !self.owns(kind, id) {
            match kind {
                "char" => self.chars.push(id.to_string()),
                _ => self.trails.push(id.to_string()),
            }
        }
        Ok(())
    }

    pub fn equip(&mut self, kind: &str, id: &str) -> Result<(), String> {
        if !self.owns(kind, id) {
            return Err("You don't own that yet".into());
        }
        match kind {
            "char" => {
                let old = std::mem::replace(&mut self.character, id.to_string());
                if validate_loadout(self, id, &self.extra.clone()).is_err() {
                    self.extra.clear();
                    let _ = old;
                }
            }
            _ => self.trail = id.to_string(),
        }
        Ok(())
    }

    /// Sets the borrowed ability after validating the loadout.
    pub fn set_extra(&mut self, extra: &str) -> Result<(), String> {
        validate_loadout(self, &self.character.clone(), extra)?;
        self.extra = extra.to_string();
        Ok(())
    }

    /// Records a finished run; returns coins to pay into the wallet (run + daily caps). Call once per run.
    pub fn finish_run(&mut self, run: &sim::Run, date: &str) -> i64 {
        if self.paid_date != date {
            self.paid_date = date.to_string();
            self.paid_today = 0;
        }
        self.runs += 1;
        self.rushes += run.rushes;
        if !run.ranked {
            self.best_dist = self.best_dist.max(run.dist as i64);
            self.best_score = self.best_score.max(run.score());
        }
        let pay = run
            .reward_coins()
            .min((DAILY_COIN_CAP - self.paid_today).max(0))
            .max(0);
        self.paid_today += pay;
        self.total_coins += pay;
        pay
    }
}

fn dedup(v: &mut Vec<String>) {
    let mut seen: Vec<String> = Vec::new();
    v.retain(|x| {
        if seen.contains(x) {
            false
        } else {
            seen.push(x.clone());
            true
        }
    });
}

/// Loadout rules: owned character; `extra` (optional) must be the borrowable ability of an OWNED
/// character, must differ from the character's own signature, and at most one *active* ability overall.
pub fn validate_loadout(save: &GravitySave, character_id: &str, extra: &str) -> Result<(), String> {
    let c = character(character_id).ok_or("Unknown character")?;
    if !save.owns("char", character_id) {
        return Err("You don't own that character".into());
    }
    if extra.is_empty() {
        return Ok(());
    }
    let a = ability(extra).ok_or("Unknown ability")?;
    if !save.borrowable().contains(&a.id) {
        return Err("You don't own a character with that ability".into());
    }
    if a.id == c.sig {
        return Err("The character already has that ability".into());
    }
    let sig_active = ability(c.sig).is_some_and(|s| s.kind == Kind::Active);
    if sig_active && a.kind == Kind::Active {
        return Err("Only one Active ability per loadout".into());
    }
    Ok(())
}

pub fn price(kind: &str, id: &str) -> Option<(i64, i64)> {
    match kind {
        "char" => character(id).map(|b| (b.coins, b.diamonds)),
        "trail" => trail(id).map(|b| (b.coins, b.diamonds)),
        _ => None,
    }
}

pub fn catalog_json() -> serde_json::Value {
    use serde_json::json;
    json!({
        "abilities": ABILITIES.iter().map(|a| json!({"id":a.id,"name":a.name,"kind":a.kind.as_str(),"desc":a.desc,"cd":a.cd})).collect::<Vec<_>>(),
        "characters": CHARACTERS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"sig":b.sig,"borrow":b.borrow,"coins":b.coins,"diamonds":b.diamonds,"c1":b.c1,"c2":b.c2})).collect::<Vec<_>>(),
        "trails": TRAILS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"coins":b.coins,"diamonds":b.diamonds,"style":b.style,"c1":b.c1,"c2":b.c2})).collect::<Vec<_>>(),
        "worlds": WORLDS.iter().map(|w| json!({"id":w.id,"name":w.name,"sky1":w.sky1,"sky2":w.sky2})).collect::<Vec<_>>(),
        "modes": ["endless","daily","coin_rush","time","practice"],
        "rushMilestones": sim::RUSH_MILESTONES,
        "worldLen": WORLD_LEN,
        "runCap": RUN_COIN_CAP,
        "dailyCap": DAILY_COIN_CAP,
    })
}

#[cfg(test)]
mod tests;
