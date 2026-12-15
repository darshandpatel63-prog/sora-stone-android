//! Static game catalog (themes, palettes, frames, town buildings, login rewards, tasks).
//! Source of truth is `data/catalog.json`, generated from the web game by `tools/`.

use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::sync::OnceLock;

pub const REWARDED_COIN_PACK: i64 = 150;
pub const STARTING_BOMB: u32 = 4;
pub const STARTING_LIGHTNING: u32 = 2;
pub const STARTING_PRISM: u32 = 1;
pub const STARTING_HAMMER: u32 = 3;
pub const DIAMOND_AD_LADDER_REWARDS: [i64; 3] = [10, 30, 50];
pub const DIAMOND_AD_COOLDOWN_MS: i64 = 60 * 60 * 1000;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ShopItem {
    pub id: String,
    pub name: String,
    pub subtitle: String,
    pub rarity: String,
    pub coin_cost: Option<i64>,
    pub diamond_cost: Option<i64>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LoginReward {
    pub day: u32,
    pub coins: i64,
    pub diamonds: i64,
    pub trial_theme: Option<String>,
    pub trial_hours: i64,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TownBuilding {
    pub id: String,
    pub max_level: u32,
    pub upgrade_costs: Vec<i64>,
    pub diamond_cost: Option<i64>,
    pub coins_per_level: i64,
    pub xp_per_upgrade: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Task {
    pub id: String,
    pub title: String,
    pub period: String,
    pub metric: String,
    pub target: i64,
    pub progress: i64,
    pub reward_coins: i64,
    pub reward_diamonds: i64,
    pub claimed: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Ladder {
    pub id: String,
    pub title: String,
    pub metric: String,
    pub lifetime_progress: i64,
    pub stage: i64,
    pub base_target: i64,
    pub step_increment: i64,
    pub next_milestone: i64,
    pub base_coin_reward: i64,
    pub diamond_every_stages: i64,
    pub diamond_reward: i64,
}

pub struct Catalog {
    /// Raw JSON handed to the UI layer as-is (colors, names, ...).
    pub raw: Value,
    pub theme_items: Vec<ShopItem>,
    pub palette_items: Vec<ShopItem>,
    pub frame_items: Vec<ShopItem>,
    pub login: Vec<LoginReward>,
    pub town: Vec<TownBuilding>,
    pub daily: Vec<Task>,
    pub weekly: Vec<Task>,
    pub monthly: Vec<Task>,
    pub milestones: Vec<Ladder>,
}

static CATALOG: OnceLock<Catalog> = OnceLock::new();

fn list<T: for<'de> Deserialize<'de>>(raw: &Value, key: &str) -> Vec<T> {
    serde_json::from_value(raw[key].clone()).unwrap_or_else(|e| panic!("catalog.{} invalid: {}", key, e))
}

pub fn catalog() -> &'static Catalog {
    CATALOG.get_or_init(|| {
        let raw: Value = serde_json::from_str(include_str!("../data/catalog.json")).expect("catalog.json invalid");
        Catalog {
            theme_items: list(&raw, "themes"),
            palette_items: list(&raw, "palettes"),
            frame_items: list(&raw, "frames"),
            login: list(&raw, "login"),
            town: list(&raw, "town"),
            daily: list(&raw, "daily"),
            weekly: list(&raw, "weekly"),
            monthly: list(&raw, "monthly"),
            milestones: list(&raw, "milestones"),
            raw,
        }
    })
}

impl Catalog {
    pub fn items(&self, category: &str) -> Option<&Vec<ShopItem>> {
        match category {
            "theme" => Some(&self.theme_items),
            "frame" => Some(&self.frame_items),
            "palette" => Some(&self.palette_items),
            _ => None,
        }
    }
    pub fn find_item(&self, category: &str, id: &str) -> Option<&ShopItem> {
        self.items(category)?.iter().find(|i| i.id == id)
    }
    pub fn building(&self, id: &str) -> Option<&TownBuilding> {
        self.town.iter().find(|b| b.id == id)
    }
}

/// Trial duration by rarity, in milliseconds (ultra 24h, others 48h).
pub fn trial_duration_ms(rarity: &str) -> i64 {
    let hours = if rarity == "ultra" { 24 } else { 48 };
    hours * 3600 * 1000
}
