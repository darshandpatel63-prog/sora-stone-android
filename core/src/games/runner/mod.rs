//! Sora Runner 3D: catalog (heroes, skins, skills, pursuers), prices and the separate save.
pub mod sim;
#[cfg(test)]
mod tests;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};

pub const RUN_COIN_CAP: i64 = 40;
pub const DAILY_COIN_CAP: i64 = 150;
pub const SKILL_MAX: u8 = 3;

/// (id, hero, name, coins, diamonds). Legendary = diamonds only. Cosmetic only.
pub const SKINS: &[(&str, &str, &str, i64, i64)] = &[
    ("h_explorer", "human", "Explorer", 0, 0),
    ("h_road", "human", "Road Runner", 400, 0),
    ("h_sea", "human", "Sea Adventurer", 700, 0),
    ("h_space", "human", "Space Explorer", 1200, 0),
    ("h_surya", "human", "Surya Warrior", 0, 25),
    ("v_forest", "vanara", "Forest Vanara", 0, 0),
    ("v_snow", "vanara", "Snow Vanara", 500, 0),
    ("v_ember", "vanara", "Ember Vanara", 900, 0),
    ("v_lunar", "vanara", "Lunar Vanara", 1500, 0),
    ("v_suvarna", "vanara", "Suvarna Vanara", 0, 40),
];

/// (id, name, description, coin price per level)
pub const SKILLS: &[(&str, &str, &str, [i64; 3])] = &[
    (
        "agility",
        "Agility",
        "Quicker lane changes",
        [300, 800, 1800],
    ),
    ("grip", "Grip", "Hang longer on branches", [300, 800, 1800]),
    ("focus", "Focus", "Power-ups last longer", [400, 1000, 2200]),
];

/// Gear: (id, name, description, coins, diamonds). Not used in room races.
pub const GEAR: &[(&str, &str, &str, i64, i64)] = &[
    ("t_gloves", "Grip gloves", "Hang 0.6 s longer", 600, 0),
    (
        "t_boots",
        "Ice boots",
        "No slipping on snow and water",
        800,
        0,
    ),
    ("t_wings", "Wind cape", "Glide almost twice as long", 0, 15),
];

/// Pets only follow the hero; they change nothing in the rules.
pub const PETS: &[(&str, &str, i64, i64)] = &[
    ("pet_parrot", "Parrot", 900, 0),
    ("pet_firefly", "Firefly", 1500, 0),
    ("pet_garuda", "Golden Garuda", 0, 30),
];

pub fn item_price(kind: &str, id: &str) -> Option<(i64, i64)> {
    match kind {
        "gear" => GEAR.iter().find(|g| g.0 == id).map(|g| (g.3, g.4)),
        "pet" => PETS.iter().find(|p| p.0 == id).map(|p| (p.2, p.3)),
        _ => None,
    }
}

pub const PURSUERS: &[(&str, &str)] = &[("hunter", "Hunter"), ("chudel", "Chudel")];

pub fn skin_price(id: &str) -> Option<(i64, i64)> {
    SKINS.iter().find(|s| s.0 == id).map(|s| (s.3, s.4))
}

pub fn catalog_json() -> Value {
    json!({
        "skins": SKINS.iter().map(|s| json!({"id":s.0,"hero":s.1,"name":s.2,"coins":s.3,"dia":s.4})).collect::<Vec<_>>(),
        "gear": GEAR.iter().map(|g| json!({"id":g.0,"name":g.1,"desc":g.2,"coins":g.3,"dia":g.4})).collect::<Vec<_>>(),
        "pets": PETS.iter().map(|p| json!({"id":p.0,"name":p.1,"coins":p.2,"dia":p.3})).collect::<Vec<_>>(),
        "skills": SKILLS.iter().map(|s| json!({"id":s.0,"name":s.1,"desc":s.2,"prices":s.3})).collect::<Vec<_>>(),
        "pursuers": PURSUERS.iter().map(|p| json!({"id":p.0,"name":p.1})).collect::<Vec<_>>(),
        "biomes": sim::BIOMES.iter().map(|b| json!({"id":b.id,"name":b.name})).collect::<Vec<_>>(),
    })
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(default)]
pub struct RunnerSave {
    pub hero: String,
    pub human_skin: String,
    pub vanara_skin: String,
    pub pursuer: String,
    pub owned: BTreeSet<String>,
    pub skills: BTreeMap<String, u8>,
    pub quality: u8,
    pub buttons: bool,
    pub shake: bool,
    pub sensitivity: u8,
    pub best_score: i64,
    pub best_dist: i64,
    pub runs: u32,
    pub total_coins: u64,
    pub transfers: u64,
    pub biomes: u32,
    pub paid_date: String,
    pub paid_today: i64,
    pub daily_date: String,
    pub daily_best: i64,
    pub tutorial_done: bool,
    /// Lesson language: 0 = Gujarati, 1 = English.
    pub lang: u8,
    pub left_hand: bool,
    pub pet: String,
}

impl Default for RunnerSave {
    fn default() -> Self {
        RunnerSave {
            hero: "human".into(),
            human_skin: "h_explorer".into(),
            vanara_skin: "v_forest".into(),
            pursuer: "hunter".into(),
            owned: BTreeSet::new(),
            skills: BTreeMap::new(),
            quality: 1,
            buttons: false,
            shake: true,
            sensitivity: 1,
            best_score: 0,
            best_dist: 0,
            runs: 0,
            total_coins: 0,
            transfers: 0,
            biomes: 0,
            paid_date: String::new(),
            paid_today: 0,
            daily_date: String::new(),
            daily_best: 0,
            tutorial_done: false,
            lang: 0,
            left_hand: false,
            pet: String::new(),
        }
    }
}

impl RunnerSave {
    /// Returns (save, true when a corrupt save was replaced).
    pub fn from_json(s: &str) -> (RunnerSave, bool) {
        if s.trim().is_empty() {
            return (RunnerSave::default(), false);
        }
        match serde_json::from_str::<RunnerSave>(s) {
            Ok(mut v) => {
                v.sanitize();
                (v, false)
            }
            Err(_) => (RunnerSave::default(), true),
        }
    }

    fn sanitize(&mut self) {
        let d = RunnerSave::default();
        if self.hero != "vanara" {
            self.hero = d.hero;
        }
        if !self.owns(&self.human_skin) {
            self.human_skin = d.human_skin;
        }
        if !self.owns(&self.vanara_skin) {
            self.vanara_skin = d.vanara_skin;
        }
        if !PURSUERS.iter().any(|p| p.0 == self.pursuer) {
            self.pursuer = d.pursuer;
        }
        self.quality = self.quality.min(2);
        self.sensitivity = self.sensitivity.min(2);
        self.lang = self.lang.min(1);
        if !self.pet.is_empty() && !self.owned.contains(&self.pet) {
            self.pet.clear();
        }
        for v in self.skills.values_mut() {
            *v = (*v).min(SKILL_MAX);
        }
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    pub fn owns(&self, skin: &str) -> bool {
        matches!(skin_price(skin), Some((0, 0))) || self.owned.contains(skin)
    }

    pub fn skill(&self, id: &str) -> u8 {
        self.skills.get(id).copied().unwrap_or(0).min(SKILL_MAX)
    }

    /// Coin price of the next level, `None` when maxed or unknown.
    pub fn skill_price(&self, id: &str) -> Option<i64> {
        let s = SKILLS.iter().find(|s| s.0 == id)?;
        s.3.get(self.skill(id) as usize).copied()
    }

    pub fn equip(&mut self, kind: &str, id: &str) -> bool {
        match kind {
            "hero" if id == "human" || id == "vanara" => self.hero = id.into(),
            "pursuer" if PURSUERS.iter().any(|p| p.0 == id) => self.pursuer = id.into(),
            "pet"
                if id.is_empty()
                    || (item_price("pet", id).is_some() && self.owned.contains(id)) =>
            {
                self.pet = id.into()
            }
            "skin" if self.owns(id) => match SKINS.iter().find(|s| s.0 == id).map(|s| s.1) {
                Some("human") => self.human_skin = id.into(),
                Some(_) => self.vanara_skin = id.into(),
                None => return false,
            },
            _ => return false,
        }
        true
    }

    /// Records a finished run and returns the coins to pay (daily cap applied).
    pub fn finish_run(&mut self, r: &sim::Run, date: &str) -> i64 {
        if r.mode == sim::Mode::Tutorial {
            self.tutorial_done = true;
            return 0;
        }
        if r.mode == sim::Mode::Lab {
            return 0;
        }
        self.runs += 1;
        self.best_score = self.best_score.max(r.score());
        self.best_dist = self.best_dist.max(r.d as i64);
        self.total_coins += r.coins_got as u64;
        self.transfers += r.transfers as u64;
        self.biomes |= r.seen;
        if r.mode == sim::Mode::Daily {
            if self.daily_date != date {
                self.daily_date = date.into();
                self.daily_best = 0;
            }
            self.daily_best = self.daily_best.max(r.score());
        }
        if self.paid_date != date {
            self.paid_date = date.into();
            self.paid_today = 0;
        }
        let pay = r.reward().min((DAILY_COIN_CAP - self.paid_today).max(0));
        self.paid_today += pay;
        pay
    }
}
