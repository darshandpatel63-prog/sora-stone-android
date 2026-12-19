//! AeroFlock Arena – endless one-tap flying arcade.
//!
//! * `mod.rs`  – data-driven catalog (birds, chirplets, skins, worlds), save data, loadout validator.
//! * `sim.rs`  – deterministic flight simulation (fixed 60 Hz ticks, seeded RNG) incl. the Coin Rush state machine.
//!
//! Everything balance-related lives in the `const` tables below so new birds/skills are data, not code.
pub mod sim;

use serde::{Deserialize, Serialize};

pub const SAVE_VERSION: u32 = 1;
/// Max coins one run may pay into the shared wallet, and per-day cap (economy is deliberately tight).
pub const RUN_COIN_CAP: i64 = 40;
pub const DAILY_COIN_CAP: i64 = 150;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Active,
    Passive,
    Triggered,
    Utility,
}
impl Kind {
    pub fn as_str(self) -> &'static str {
        match self {
            Kind::Active => "active",
            Kind::Passive => "passive",
            Kind::Triggered => "triggered",
            Kind::Utility => "utility",
        }
    }
}

pub struct SkillDef {
    pub id: &'static str,
    pub name: &'static str,
    pub kind: Kind,
    pub desc: &'static str,
    /// Base cooldown in seconds (0 = none).
    pub cd: f64,
}

pub const SKILLS: &[SkillDef] = &[
    SkillDef {
        id: "lucky_coins",
        name: "Lucky Coins",
        kind: Kind::Passive,
        desc: "Coins are worth +15%",
        cd: 0.0,
    },
    SkillDef {
        id: "featherfall",
        name: "Featherfall",
        kind: Kind::Passive,
        desc: "Gravity −15%: softer falls",
        cd: 0.0,
    },
    SkillDef {
        id: "magnet",
        name: "Coin Magnet",
        kind: Kind::Passive,
        desc: "Pulls nearby coins to you",
        cd: 0.0,
    },
    SkillDef {
        id: "dash",
        name: "Sky Dash",
        kind: Kind::Active,
        desc: "0.6 s invulnerable burst",
        cd: 8.0,
    },
    SkillDef {
        id: "rush_extend",
        name: "Long Rush",
        kind: Kind::Utility,
        desc: "Coin Rush lasts +2 s",
        cd: 0.0,
    },
    SkillDef {
        id: "near_miss_slow",
        name: "Time Sense",
        kind: Kind::Triggered,
        desc: "A near miss slows time briefly",
        cd: 6.0,
    },
    SkillDef {
        id: "glide",
        name: "Glide",
        kind: Kind::Active,
        desc: "2.5 s of almost-no gravity",
        cd: 9.0,
    },
    SkillDef {
        id: "shield",
        name: "Wing Shield",
        kind: Kind::Triggered,
        desc: "Absorbs one hit, recharges",
        cd: 20.0,
    },
    SkillDef {
        id: "phoenix_flame",
        name: "Phoenix Flame",
        kind: Kind::Triggered,
        desc: "Rise again once per run",
        cd: 0.0,
    },
];

pub fn skill(id: &str) -> Option<&'static SkillDef> {
    SKILLS.iter().find(|s| s.id == id)
}

/// rarity: 0 Common · 1 Rare · 2 Epic · 3 Legendary
pub struct BirdDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub skill: &'static str,
    pub coins: i64,
    pub diamonds: i64,
    pub color: &'static str,
}

pub const BIRDS: &[BirdDef] = &[
    BirdDef {
        id: "sparrow",
        name: "Sparrow",
        rarity: 0,
        skill: "lucky_coins",
        coins: 0,
        diamonds: 0,
        color: "#c98b4a",
    },
    BirdDef {
        id: "robin",
        name: "Robin",
        rarity: 0,
        skill: "featherfall",
        coins: 250,
        diamonds: 0,
        color: "#e8663d",
    },
    BirdDef {
        id: "finch",
        name: "Finch",
        rarity: 0,
        skill: "magnet",
        coins: 250,
        diamonds: 0,
        color: "#e8c53d",
    },
    BirdDef {
        id: "swallow",
        name: "Swallow",
        rarity: 1,
        skill: "dash",
        coins: 800,
        diamonds: 0,
        color: "#3d7be8",
    },
    BirdDef {
        id: "kingfisher",
        name: "Kingfisher",
        rarity: 1,
        skill: "rush_extend",
        coins: 800,
        diamonds: 0,
        color: "#18b6c9",
    },
    BirdDef {
        id: "swift",
        name: "Swift",
        rarity: 1,
        skill: "near_miss_slow",
        coins: 800,
        diamonds: 0,
        color: "#7a7f8f",
    },
    BirdDef {
        id: "falcon",
        name: "Falcon",
        rarity: 2,
        skill: "glide",
        coins: 2000,
        diamonds: 0,
        color: "#8a5cf0",
    },
    BirdDef {
        id: "owl",
        name: "Owl",
        rarity: 2,
        skill: "shield",
        coins: 2000,
        diamonds: 0,
        color: "#a0896b",
    },
    BirdDef {
        id: "phoenix",
        name: "Phoenix",
        rarity: 3,
        skill: "phoenix_flame",
        coins: 0,
        diamonds: 40,
        color: "#ff5a1f",
    },
];

pub fn bird(id: &str) -> Option<&'static BirdDef> {
    BIRDS.iter().find(|b| b.id == id)
}

/// Chirplet = baby-bird companion, passive effects only. Numeric fields are additive bonuses.
pub struct ChirpDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub desc: &'static str,
    pub coins: i64,
    pub diamonds: i64,
    pub coin_mul: f64,
    pub magnet: f64,
    pub near_score: i64,
    pub cd_mul: f64,
    pub coin_score: i64,
}

pub const CHIRPS: &[ChirpDef] = &[
    ChirpDef {
        id: "pip",
        name: "Pip",
        rarity: 0,
        desc: "Coins +10%",
        coins: 150,
        diamonds: 0,
        coin_mul: 0.10,
        magnet: 0.0,
        near_score: 0,
        cd_mul: 1.0,
        coin_score: 0,
    },
    ChirpDef {
        id: "dot",
        name: "Dot",
        rarity: 0,
        desc: "Tiny coin magnet",
        coins: 150,
        diamonds: 0,
        coin_mul: 0.0,
        magnet: 6.0,
        near_score: 0,
        cd_mul: 1.0,
        coin_score: 0,
    },
    ChirpDef {
        id: "zip",
        name: "Zip",
        rarity: 1,
        desc: "Near miss +5 score, cooldowns −10%",
        coins: 600,
        diamonds: 0,
        coin_mul: 0.0,
        magnet: 0.0,
        near_score: 5,
        cd_mul: 0.9,
        coin_score: 0,
    },
    ChirpDef {
        id: "nova",
        name: "Nova",
        rarity: 2,
        desc: "+1 score per coin, small magnet",
        coins: 1500,
        diamonds: 0,
        coin_mul: 0.0,
        magnet: 4.0,
        near_score: 0,
        cd_mul: 1.0,
        coin_score: 1,
    },
    ChirpDef {
        id: "aurora",
        name: "Aurora",
        rarity: 3,
        desc: "Coins +15%, +1 score per coin, cooldowns −10%",
        coins: 0,
        diamonds: 35,
        coin_mul: 0.15,
        magnet: 0.0,
        near_score: 0,
        cd_mul: 0.9,
        coin_score: 1,
    },
];

pub fn chirp(id: &str) -> Option<&'static ChirpDef> {
    CHIRPS.iter().find(|c| c.id == id)
}

/// Skins change the flight FX (trail + colours) only. Legendary skins cost diamonds only, more for higher tiers.
pub struct SkinDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub coins: i64,
    pub diamonds: i64,
    /// trail style: 0 none, 1 soft, 2 sparks, 3 snow, 4 lightning, 5 stars, 6 flame, 7 rainbow, 8 void
    pub trail: u8,
    pub c1: &'static str,
    pub c2: &'static str,
}

pub const SKINS: &[SkinDef] = &[
    SkinDef {
        id: "classic",
        name: "Classic",
        rarity: 0,
        coins: 0,
        diamonds: 0,
        trail: 1,
        c1: "#ffffff",
        c2: "#cfe3ff",
    },
    SkinDef {
        id: "sunset",
        name: "Sunset",
        rarity: 0,
        coins: 120,
        diamonds: 0,
        trail: 1,
        c1: "#ffb36b",
        c2: "#ff6b8b",
    },
    SkinDef {
        id: "mint",
        name: "Mint",
        rarity: 0,
        coins: 120,
        diamonds: 0,
        trail: 1,
        c1: "#9bffd0",
        c2: "#3fd6a0",
    },
    SkinDef {
        id: "frost",
        name: "Frost",
        rarity: 1,
        coins: 300,
        diamonds: 0,
        trail: 3,
        c1: "#e6f6ff",
        c2: "#8fd0ff",
    },
    SkinDef {
        id: "ember",
        name: "Ember",
        rarity: 1,
        coins: 300,
        diamonds: 0,
        trail: 2,
        c1: "#ffd27a",
        c2: "#ff5a1f",
    },
    SkinDef {
        id: "storm",
        name: "Storm",
        rarity: 2,
        coins: 600,
        diamonds: 0,
        trail: 4,
        c1: "#fff7a8",
        c2: "#6a7bff",
    },
    SkinDef {
        id: "galaxy",
        name: "Galaxy",
        rarity: 2,
        coins: 600,
        diamonds: 0,
        trail: 5,
        c1: "#d9c2ff",
        c2: "#5b3bd6",
    },
    SkinDef {
        id: "solar",
        name: "Solar",
        rarity: 3,
        coins: 0,
        diamonds: 15,
        trail: 6,
        c1: "#fff1a0",
        c2: "#ff8a1f",
    },
    SkinDef {
        id: "prism",
        name: "Prism",
        rarity: 3,
        coins: 0,
        diamonds: 30,
        trail: 7,
        c1: "#ff9ad5",
        c2: "#7ad8ff",
    },
    SkinDef {
        id: "void",
        name: "Void",
        rarity: 3,
        coins: 0,
        diamonds: 50,
        trail: 8,
        c1: "#b46bff",
        c2: "#14002e",
    },
];

pub fn skin(id: &str) -> Option<&'static SkinDef> {
    SKINS.iter().find(|s| s.id == id)
}

/// Worlds cycle with distance; each has movement modifiers (gravity, flap power, speed) and a cosmetic theme.
pub struct WorldDef {
    pub id: &'static str,
    pub name: &'static str,
    pub gravity: f64,
    pub flap: f64,
    pub speed: f64,
    pub sky1: &'static str,
    pub sky2: &'static str,
}

pub const WORLDS: &[WorldDef] = &[
    WorldDef {
        id: "sky",
        name: "Sky Meadow",
        gravity: 1.0,
        flap: 1.0,
        speed: 1.0,
        sky1: "#6cc7ff",
        sky2: "#d8f1ff",
    },
    WorldDef {
        id: "forest",
        name: "Whisper Forest",
        gravity: 1.0,
        flap: 1.0,
        speed: 1.05,
        sky1: "#2f8f5b",
        sky2: "#bfe8a8",
    },
    WorldDef {
        id: "ocean",
        name: "Coral Ocean",
        gravity: 0.5,
        flap: 0.8,
        speed: 0.95,
        sky1: "#0a5f9e",
        sky2: "#6fd3e8",
    },
    WorldDef {
        id: "space",
        name: "Star Drift",
        gravity: 0.4,
        flap: 0.7,
        speed: 1.0,
        sky1: "#07031c",
        sky2: "#2b1b6b",
    },
    WorldDef {
        id: "neon",
        name: "Neon Grid",
        gravity: 1.1,
        flap: 1.05,
        speed: 1.12,
        sky1: "#12002b",
        sky2: "#ff2bd6",
    },
];
pub const WORLD_LEN: f64 = 700.0;

// ---------------------------------------------------------------- save

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(default)]
pub struct AeroSave {
    pub v: u32,
    pub birds: Vec<String>,
    pub skins: Vec<String>,
    pub chirps: Vec<String>,
    pub bird: String,
    pub skin: String,
    /// Three bird-skill slots hold *skill ids* collected from owned birds (free mixing).
    pub slots: Vec<String>,
    pub chirp: String,
    pub best_score: i64,
    pub best_dist: i64,
    pub runs: u32,
    pub total_coins: i64,
    pub paid_date: String,
    pub paid_today: i64,
}

impl Default for AeroSave {
    fn default() -> Self {
        AeroSave {
            v: SAVE_VERSION,
            birds: vec!["sparrow".into()],
            skins: vec!["classic".into()],
            chirps: vec![],
            bird: "sparrow".into(),
            skin: "classic".into(),
            slots: vec!["lucky_coins".into(), String::new(), String::new()],
            chirp: String::new(),
            best_score: 0,
            best_dist: 0,
            runs: 0,
            total_coins: 0,
            paid_date: String::new(),
            paid_today: 0,
        }
    }
}

impl AeroSave {
    /// (save, recovered) – a corrupt/empty string gives defaults; invalid fields are repaired.
    pub fn from_json(s: &str) -> (AeroSave, bool) {
        if s.trim().is_empty() {
            return (AeroSave::default(), false);
        }
        match serde_json::from_str::<AeroSave>(s) {
            Ok(mut a) => {
                a.sanitize();
                (a, false)
            }
            Err(_) => (AeroSave::default(), true),
        }
    }
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    fn sanitize(&mut self) {
        self.birds.retain(|b| bird(b).is_some());
        self.skins.retain(|b| skin(b).is_some());
        self.chirps.retain(|b| chirp(b).is_some());
        dedup(&mut self.birds);
        dedup(&mut self.skins);
        dedup(&mut self.chirps);
        if !self.birds.iter().any(|b| b == "sparrow") {
            self.birds.insert(0, "sparrow".into());
        }
        if !self.skins.iter().any(|b| b == "classic") {
            self.skins.insert(0, "classic".into());
        }
        if !self.birds.contains(&self.bird) {
            self.bird = "sparrow".into();
        }
        if !self.skins.contains(&self.skin) {
            self.skin = "classic".into();
        }
        self.slots.resize(3, String::new());
        self.slots.truncate(3);
        if !self.chirp.is_empty() && !self.chirps.contains(&self.chirp) {
            self.chirp.clear();
        }
        let slots = self.slots.clone();
        if validate_loadout(self, &slots, &self.chirp.clone()).is_err() {
            self.slots = vec!["lucky_coins".into(), String::new(), String::new()];
            self.chirp.clear();
        }
        self.best_score = self.best_score.max(0);
        self.best_dist = self.best_dist.max(0);
        self.paid_today = self.paid_today.clamp(0, DAILY_COIN_CAP);
    }

    pub fn owns_skill(&self, sk: &str) -> bool {
        self.birds
            .iter()
            .filter_map(|b| bird(b))
            .any(|b| b.skill == sk)
    }

    /// Skills active in a run: loadout slots (validated) – always including nothing else.
    pub fn loadout_skills(&self) -> Vec<&'static str> {
        self.slots
            .iter()
            .filter_map(|s| skill(s).map(|d| d.id))
            .collect()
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

/// Loadout rules: only owned skills, no duplicates, at most ONE Active skill overall, chirplet owned.
pub fn validate_loadout(save: &AeroSave, slots: &[String], chirp_id: &str) -> Result<(), String> {
    if slots.len() != 3 {
        return Err("Need exactly 3 bird-skill slots".into());
    }
    let mut seen: Vec<&str> = Vec::new();
    let mut actives = 0;
    for sl in slots.iter().filter(|s| !s.is_empty()) {
        let d = skill(sl).ok_or("Unknown skill")?;
        if !save.owns_skill(sl) {
            return Err("You don't own that bird skill yet".into());
        }
        if seen.contains(&d.id) {
            return Err("The same skill can't be used twice".into());
        }
        seen.push(d.id);
        if d.kind == Kind::Active {
            actives += 1;
        }
    }
    if actives > 1 {
        return Err("Only one Active skill per loadout".into());
    }
    if !chirp_id.is_empty() && !save.chirps.iter().any(|c| c == chirp_id) {
        return Err("You don't own that Chirplet".into());
    }
    Ok(())
}

/// What a purchase costs: legendary = diamonds only; everything else coins only.
pub fn price(kind: &str, id: &str) -> Option<(i64, i64)> {
    match kind {
        "bird" => bird(id).map(|b| (b.coins, b.diamonds)),
        "chirp" => chirp(id).map(|b| (b.coins, b.diamonds)),
        "skin" => skin(id).map(|b| (b.coins, b.diamonds)),
        _ => None,
    }
}

pub fn catalog_json() -> serde_json::Value {
    use serde_json::json;
    json!({
        "skills": SKILLS.iter().map(|s| json!({"id":s.id,"name":s.name,"kind":s.kind.as_str(),"desc":s.desc,"cd":s.cd})).collect::<Vec<_>>(),
        "birds": BIRDS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"skill":b.skill,"coins":b.coins,"diamonds":b.diamonds,"color":b.color})).collect::<Vec<_>>(),
        "chirps": CHIRPS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"desc":b.desc,"coins":b.coins,"diamonds":b.diamonds})).collect::<Vec<_>>(),
        "skins": SKINS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"coins":b.coins,"diamonds":b.diamonds,"trail":b.trail,"c1":b.c1,"c2":b.c2})).collect::<Vec<_>>(),
        "worlds": WORLDS.iter().map(|w| json!({"id":w.id,"name":w.name,"sky1":w.sky1,"sky2":w.sky2})).collect::<Vec<_>>(),
    })
}

#[cfg(test)]
mod tests;
