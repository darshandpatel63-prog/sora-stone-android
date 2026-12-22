//! Bottle Flip – deterministic 2-D rigid-body flip-and-land game.
//!
//! * `mod.rs` – data tables (bottles, trails, powers), save data, price/equip helpers, catalog JSON.
//! * `sim.rs` – fixed 1/240 s physics + the `Run` state machine (see the doc block in `sim.rs`).
pub mod sim;

use serde::{Deserialize, Serialize};

pub const SAVE_VERSION: u32 = 1;
/// Max coins one run may pay into the shared wallet, and per-day cap (tight economy).
pub const RUN_COIN_CAP: i64 = 20;
pub const DAILY_COIN_CAP: i64 = 100;

/// rarity: 0 Common · 1 Rare · 2 Epic · 3 Legendary (diamonds only)
pub struct BottleDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub coins: i64,
    pub diamonds: i64,
    /// default water level 0.2..0.6
    pub fill: f64,
    /// restitution offset (tiny)
    pub rest: f64,
    pub c1: &'static str,
    pub c2: &'static str,
    pub note: &'static str,
}

pub const BOTTLES: &[BottleDef] = &[
    BottleDef {
        id: "water",
        name: "Water Bottle",
        rarity: 0,
        coins: 0,
        diamonds: 0,
        fill: 0.35,
        rest: 0.0,
        c1: "#9fd8ff",
        c2: "#3d8bd9",
        note: "Balanced. Fill 0.35, standard bounce.",
    },
    BottleDef {
        id: "sports",
        name: "Sports Bottle",
        rarity: 0,
        coins: 150,
        diamonds: 0,
        fill: 0.40,
        rest: -0.02,
        c1: "#ff9a5c",
        c2: "#d9481e",
        note: "Fill 0.40, bounce -0.02: calmer landings.",
    },
    BottleDef {
        id: "glass",
        name: "Glass Bottle",
        rarity: 0,
        coins: 150,
        diamonds: 0,
        fill: 0.30,
        rest: 0.03,
        c1: "#d6f5e6",
        c2: "#7fc9a5",
        note: "Fill 0.30, bounce +0.03: livelier.",
    },
    BottleDef {
        id: "mini",
        name: "Mini Bottle",
        rarity: 1,
        coins: 300,
        diamonds: 0,
        fill: 0.25,
        rest: 0.02,
        c1: "#ffe08a",
        c2: "#e0a31f",
        note: "Fill 0.25, bounce +0.02: light and twitchy.",
    },
    BottleDef {
        id: "flask",
        name: "Flask",
        rarity: 1,
        coins: 300,
        diamonds: 0,
        fill: 0.45,
        rest: -0.03,
        c1: "#c9b6ff",
        c2: "#7552d6",
        note: "Fill 0.45, bounce -0.03: heavy base.",
    },
    BottleDef {
        id: "fantasy",
        name: "Fantasy Potion",
        rarity: 2,
        coins: 700,
        diamonds: 0,
        fill: 0.38,
        rest: 0.0,
        c1: "#ff9ad5",
        c2: "#8a3fd6",
        note: "Fill 0.38, standard bounce.",
    },
    BottleDef {
        id: "robot",
        name: "Robo Can",
        rarity: 2,
        coins: 700,
        diamonds: 0,
        fill: 0.42,
        rest: -0.04,
        c1: "#b8c4d4",
        c2: "#4b5a70",
        note: "Fill 0.42, bounce -0.04: dead-weight landings.",
    },
    BottleDef {
        id: "aurora_vial",
        name: "Aurora Vial",
        rarity: 3,
        coins: 0,
        diamonds: 30,
        fill: 0.38,
        rest: -0.02,
        c1: "#9bffd0",
        c2: "#6a7bff",
        note: "Legendary. Fill 0.38, bounce -0.02.",
    },
    BottleDef {
        id: "void_flask",
        name: "Void Flask",
        rarity: 3,
        coins: 0,
        diamonds: 50,
        fill: 0.40,
        rest: -0.04,
        c1: "#b46bff",
        c2: "#14002e",
        note: "Legendary. Fill 0.40, bounce -0.04.",
    },
];

pub fn bottle(id: &str) -> Option<&'static BottleDef> {
    BOTTLES.iter().find(|b| b.id == id)
}

pub struct TrailDef {
    pub id: &'static str,
    pub name: &'static str,
    pub rarity: u8,
    pub coins: i64,
    pub diamonds: i64,
    /// 0 none, 1 soft, 2 bubbles, 3 sparks, 4 comet, 5 rainbow, 6 lightning, 7 stardust, 8 neon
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
        id: "bubbles",
        name: "Bubbles",
        rarity: 0,
        coins: 100,
        diamonds: 0,
        style: 2,
        c1: "#d6f1ff",
        c2: "#7ad0ff",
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
        id: "comet",
        name: "Comet",
        rarity: 1,
        coins: 250,
        diamonds: 0,
        style: 4,
        c1: "#e6f6ff",
        c2: "#5b8cff",
    },
    TrailDef {
        id: "rainbow",
        name: "Rainbow",
        rarity: 2,
        coins: 500,
        diamonds: 0,
        style: 5,
        c1: "#ff9ad5",
        c2: "#7ad8ff",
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
        id: "neon",
        name: "Neon Ribbon",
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

pub struct PowerDef {
    pub id: &'static str,
    pub name: &'static str,
    pub desc: &'static str,
    /// uses per run
    pub uses: i32,
}

pub const POWERS: &[PowerDef] = &[
    PowerDef {
        id: "stable_base",
        name: "Stable Base",
        desc: "Next throw: stable tilt tolerance 12° → 20°",
        uses: 2,
    },
    PowerDef {
        id: "soft_bounce",
        name: "Soft Bounce",
        desc: "Next throw: first impact bounces half as much",
        uses: 2,
    },
    PowerDef {
        id: "air_brake",
        name: "Air Brake",
        desc: "Mid-flight: halves the spin",
        uses: 3,
    },
    PowerDef {
        id: "focus",
        name: "Focus",
        desc: "Next throw: shows the predicted path",
        uses: 3,
    },
    PowerDef {
        id: "lucky_recovery",
        name: "Lucky Recovery",
        desc: "An edge/side landing is retried once",
        uses: 1,
    },
];

pub fn power(id: &str) -> Option<&'static PowerDef> {
    POWERS.iter().find(|p| p.id == id)
}

// ---------------------------------------------------------------- save

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(default)]
pub struct BottleSave {
    pub v: u32,
    pub bottles: Vec<String>,
    pub trails: Vec<String>,
    pub bottle: String,
    pub trail: String,
    /// Unlocked powers (all free; only usable in casual = non-ranked modes).
    pub powers: Vec<String>,
    pub best_streak: u32,
    pub best_score: i64,
    pub best_landings: u32,
    pub runs: u32,
    pub perfects: u32,
    pub total_coins: i64,
    pub paid_date: String,
    pub paid_today: i64,
}

impl Default for BottleSave {
    fn default() -> Self {
        BottleSave {
            v: SAVE_VERSION,
            bottles: vec!["water".into()],
            trails: vec!["none".into()],
            bottle: "water".into(),
            trail: "none".into(),
            powers: POWERS.iter().map(|p| p.id.to_string()).collect(),
            best_streak: 0,
            best_score: 0,
            best_landings: 0,
            runs: 0,
            perfects: 0,
            total_coins: 0,
            paid_date: String::new(),
            paid_today: 0,
        }
    }
}

impl BottleSave {
    /// (save, recovered) – a corrupt string gives defaults; invalid fields are repaired.
    pub fn from_json(s: &str) -> (BottleSave, bool) {
        if s.trim().is_empty() {
            return (BottleSave::default(), false);
        }
        match serde_json::from_str::<BottleSave>(s) {
            Ok(mut a) => {
                a.sanitize();
                (a, false)
            }
            Err(_) => (BottleSave::default(), true),
        }
    }
    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    fn sanitize(&mut self) {
        self.bottles.retain(|b| bottle(b).is_some());
        self.trails.retain(|b| trail(b).is_some());
        self.powers.retain(|b| power(b).is_some());
        dedup(&mut self.bottles);
        dedup(&mut self.trails);
        dedup(&mut self.powers);
        if !self.bottles.iter().any(|b| b == "water") {
            self.bottles.insert(0, "water".into());
        }
        if !self.trails.iter().any(|b| b == "none") {
            self.trails.insert(0, "none".into());
        }
        // powers are free: every power is always unlocked
        self.powers = POWERS.iter().map(|p| p.id.to_string()).collect();
        if !self.bottles.contains(&self.bottle) {
            self.bottle = "water".into();
        }
        if !self.trails.contains(&self.trail) {
            self.trail = "none".into();
        }
        self.best_score = self.best_score.max(0);
        self.total_coins = self.total_coins.max(0);
        self.paid_today = self.paid_today.clamp(0, DAILY_COIN_CAP);
    }

    pub fn owns(&self, kind: &str, id: &str) -> bool {
        match kind {
            "bottle" => self.bottles.iter().any(|b| b == id),
            "trail" => self.trails.iter().any(|b| b == id),
            _ => false,
        }
    }

    /// Adds an item (after the host charged the wallet). Err on unknown kind/id.
    pub fn grant(&mut self, kind: &str, id: &str) -> Result<(), String> {
        if price(kind, id).is_none() {
            return Err("Unknown item".into());
        }
        if !self.owns(kind, id) {
            match kind {
                "bottle" => self.bottles.push(id.to_string()),
                _ => self.trails.push(id.to_string()),
            }
        }
        Ok(())
    }

    /// Equips an OWNED item.
    pub fn equip(&mut self, kind: &str, id: &str) -> Result<(), String> {
        if !self.owns(kind, id) {
            return Err("You don't own that yet".into());
        }
        match kind {
            "bottle" => self.bottle = id.to_string(),
            _ => self.trail = id.to_string(),
        }
        Ok(())
    }

    /// Records a finished run and returns the coins to pay into the wallet (run + daily caps).
    /// `date` = `YYYY-MM-DD`; call exactly once per run.
    pub fn finish_run(&mut self, run: &sim::Run, date: &str) -> i64 {
        if self.paid_date != date {
            self.paid_date = date.to_string();
            self.paid_today = 0;
        }
        self.runs += 1;
        self.perfects += run.perfects;
        if !run.ranked {
            self.best_streak = self.best_streak.max(run.best_streak);
            self.best_score = self.best_score.max(run.score);
            self.best_landings = self.best_landings.max(run.landings);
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

/// (coins, diamonds). Legendary = diamonds only; everything else coins only.
pub fn price(kind: &str, id: &str) -> Option<(i64, i64)> {
    match kind {
        "bottle" => bottle(id).map(|b| (b.coins, b.diamonds)),
        "trail" => trail(id).map(|b| (b.coins, b.diamonds)),
        _ => None,
    }
}

pub fn catalog_json() -> serde_json::Value {
    use serde_json::json;
    json!({
        "bottles": BOTTLES.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"coins":b.coins,"diamonds":b.diamonds,"fill":b.fill,"rest":b.rest,"c1":b.c1,"c2":b.c2,"note":b.note})).collect::<Vec<_>>(),
        "trails": TRAILS.iter().map(|b| json!({"id":b.id,"name":b.name,"rarity":b.rarity,"coins":b.coins,"diamonds":b.diamonds,"style":b.style,"c1":b.c1,"c2":b.c2})).collect::<Vec<_>>(),
        "powers": POWERS.iter().map(|p| json!({"id":p.id,"name":p.name,"desc":p.desc,"uses":p.uses})).collect::<Vec<_>>(),
        "modes": ["endless","target","time","practice","daily"],
        "runCap": RUN_COIN_CAP,
        "dailyCap": DAILY_COIN_CAP,
    })
}

#[cfg(test)]
mod tests;
