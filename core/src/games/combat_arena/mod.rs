//! Sora Stone Combat Arena: catalog, prices, save and rewards. Code-only 2D action game.
//! Phase 1-4 of the plan: offline engine, combat, team/FFA/Battle Royale with bots.
pub mod data;
pub mod geom;
pub mod map;
pub mod sim;
#[cfg(test)]
mod tests;

use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, BTreeSet};

/// Touch buttons that can be moved.
pub const PAD_IDS: &[&str] = &[
    "fire", "jump", "nade", "dodge", "reload", "swap", "punch", "kick", "block", "skill", "pet",
    "pick",
];

pub const MATCH_COIN_CAP: i64 = 40;
pub const DAILY_COIN_CAP: i64 = 150;

pub fn skin_price(kind: &str, id: &str) -> Option<(i64, i64)> {
    match kind {
        "skin" => data::SKINS.iter().find(|s| s.0 == id).map(|s| (s.2, s.3)),
        "wskin" => data::WSKINS.iter().find(|s| s.0 == id).map(|s| (s.2, s.3)),
        "pet" => data::PETS.iter().find(|p| p.0 == id).map(|p| (p.4, p.5)),
        _ => None,
    }
}

pub fn catalog_json() -> Value {
    json!({
        "weapons": data::WEAPONS.iter().map(|w| json!({"id":w.id,"name":w.name,"dmg":w.dmg * w.pellets as f64,"rate":(1.0/w.interval*10.0).round()/10.0,"mag":w.mag,"range":w.range,"pellets":w.pellets,"reload":w.reload,"blast":w.blast,"recoil":w.recoil})).collect::<Vec<_>>(),
        "skills": data::SKILLS.iter().map(|s| json!({"id":s.0,"name":s.1,"desc":s.2,"cd":s.3})).collect::<Vec<_>>(),
        "passives": data::PASSIVES.iter().map(|s| json!({"id":s.0,"name":s.1,"desc":s.2})).collect::<Vec<_>>(),
        "pets": data::PETS.iter().map(|p| json!({"id":p.0,"name":p.1,"desc":p.2,"cd":p.3,"coins":p.4,"dia":p.5})).collect::<Vec<_>>(),
        "skins": data::SKINS.iter().map(|s| json!({"id":s.0,"name":s.1,"coins":s.2,"dia":s.3})).collect::<Vec<_>>(),
        "wskins": data::WSKINS.iter().map(|s| json!({"id":s.0,"name":s.1,"coins":s.2,"dia":s.3})).collect::<Vec<_>>(),
        "attachments": data::ATTACHMENTS.iter().map(|a| json!({"id":a.0,"name":a.1,"desc":a.2})).collect::<Vec<_>>(),
        "nades": data::NADES.iter().map(|n| json!({"id":n.0,"name":n.1})).collect::<Vec<_>>(),
        "maps": map::MAPS.iter().filter(|m| m.0 != "wild" && m.0 != "training").map(|m| json!({"id":m.0,"name":m.1,"desc":m.2})).collect::<Vec<_>>(),
    })
}

#[derive(Serialize, Deserialize, Clone, Debug)]
#[serde(default)]
pub struct CombatSave {
    pub primary: String,
    pub nade: String,
    pub skill: String,
    pub passives: Vec<String>,
    pub pet: String,
    pub skin: String,
    pub wskin: String,
    /// Attachment on the main weapon.
    pub attach: String,
    /// Moved touch buttons: id -> position in thousandths of the screen (right-handed).
    pub layout: BTreeMap<String, [u16; 2]>,
    pub owned: BTreeSet<String>,
    pub mode: String,
    pub map: String,
    pub team_size: u8,
    pub difficulty: u8,
    pub assist: bool,
    pub left_hand: bool,
    pub shake: bool,
    /// Match time limit in seconds (0 = unlimited when kill_limit > 0).
    pub match_time: u16,
    /// Optional kill target (0 = auto default or no kill cap when match_time > 0).
    pub kill_limit: u16,
    /// Allow bots in Friends rooms (default false: players-only).
    pub room_bots: bool,
    /// Battle Royale squad size: 1, 2 or 4.
    pub br_squad: u8,
    /// Button size: 0 small, 1 normal, 2 large.
    pub buttons: u8,
    pub matches: u32,
    pub wins: u32,
    pub kills: u64,
    pub deaths: u64,
    pub headshots: u64,
    pub best_streak: u32,
    /// Kills per weapon id (plus "melee" and "grenade").
    pub mastery: BTreeMap<String, u64>,
    pub paid_date: String,
    pub paid_today: i64,
}

impl Default for CombatSave {
    fn default() -> Self {
        CombatSave {
            primary: "rifle".into(),
            nade: "frag".into(),
            skill: "dash".into(),
            passives: vec!["fleet".into(), "fuel".into()],
            pet: "drone".into(),
            skin: "s_cadet".into(),
            wskin: "w_steel".into(),
            attach: "none".into(),
            layout: BTreeMap::new(),
            owned: BTreeSet::new(),
            mode: "tdm".into(),
            map: "harbor".into(),
            team_size: 4,
            difficulty: 1,
            assist: true,
            left_hand: false,
            shake: true,
            match_time: 180,
            kill_limit: 0,
            room_bots: false,
            br_squad: 1,
            buttons: 1,
            matches: 0,
            wins: 0,
            kills: 0,
            deaths: 0,
            headshots: 0,
            best_streak: 0,
            mastery: BTreeMap::new(),
            paid_date: String::new(),
            paid_today: 0,
        }
    }
}

impl CombatSave {
    /// Returns (save, true when a corrupt save was replaced).
    pub fn from_json(s: &str) -> (CombatSave, bool) {
        if s.trim().is_empty() {
            return (CombatSave::default(), false);
        }
        match serde_json::from_str::<CombatSave>(s) {
            Ok(mut v) => {
                v.sanitize();
                (v, false)
            }
            Err(_) => (CombatSave::default(), true),
        }
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    pub fn owns(&self, kind: &str, id: &str) -> bool {
        matches!(skin_price(kind, id), Some((0, 0))) || self.owned.contains(id)
    }

    fn sanitize(&mut self) {
        let d = CombatSave::default();
        if !matches!(data::weapon_index(&self.primary), Some(i) if i != data::PISTOL) {
            self.primary = d.primary;
        }
        if !data::ATTACHMENTS.iter().any(|x| x.0 == self.attach) {
            self.attach = d.attach;
        }
        self.layout.retain(|k, _| PAD_IDS.contains(&k.as_str()));
        for p in self.layout.values_mut() {
            *p = [p[0].min(1000), p[1].min(1000)];
        }
        if !data::NADES.iter().any(|x| x.0 == self.nade) {
            self.nade = d.nade;
        }
        if !data::SKILLS.iter().any(|x| x.0 == self.skill) {
            self.skill = d.skill;
        }
        self.passives
            .retain(|p| data::PASSIVES.iter().any(|x| x.0 == p));
        self.passives.dedup();
        self.passives.truncate(2);
        if !self.pet.is_empty() && !self.owns("pet", &self.pet) {
            self.pet = d.pet;
        }
        if !self.owns("skin", &self.skin) {
            self.skin = d.skin;
        }
        if !self.owns("wskin", &self.wskin) {
            self.wskin = d.wskin;
        }
        if !["tdm", "ffa", "br", "training"].contains(&self.mode.as_str()) {
            self.mode = d.mode;
        }
        if !map::MAPS.iter().any(|m| m.0 == self.map) {
            self.map = d.map;
        }
        self.team_size = self.team_size.clamp(2, 5);
        self.difficulty = self.difficulty.min(2);
        if self.match_time > 1800 {
            self.match_time = 180;
        }
        if self.kill_limit > 100 {
            self.kill_limit = 0;
        }
        if ![1, 2, 4].contains(&self.br_squad) {
            self.br_squad = 1;
        }
        self.buttons = self.buttons.min(2);
    }

    /// Applies one loadout / setting choice. Returns false when not allowed.
    pub fn equip(&mut self, kind: &str, id: &str) -> bool {
        match kind {
            "primary" if matches!(data::weapon_index(id), Some(i) if i != data::PISTOL) => {
                self.primary = id.into()
            }
            "attach" if data::ATTACHMENTS.iter().any(|x| x.0 == id) => self.attach = id.into(),
            "nade" if data::NADES.iter().any(|x| x.0 == id) => self.nade = id.into(),
            "skill" if data::SKILLS.iter().any(|x| x.0 == id) => self.skill = id.into(),
            "passive" if data::PASSIVES.iter().any(|x| x.0 == id) => {
                if let Some(i) = self.passives.iter().position(|p| p == id) {
                    self.passives.remove(i);
                } else {
                    self.passives.push(id.into());
                    if self.passives.len() > 2 {
                        self.passives.remove(0);
                    }
                }
            }
            "pet" if id.is_empty() || self.owns("pet", id) => self.pet = id.into(),
            "skin" if self.owns("skin", id) => self.skin = id.into(),
            "wskin" if self.owns("wskin", id) => self.wskin = id.into(),
            _ => return false,
        }
        true
    }

    /// A friend's loadout from the network. Unknown ids fall back to the defaults;
    /// cosmetics are looks only, so they are shown as the friend sent them.
    pub fn guest_loadout(v: &Value) -> sim::Loadout {
        let text = |k: &str| v.get(k).and_then(|x| x.as_str()).unwrap_or("").to_string();
        let mut g = CombatSave {
            primary: text("primary"),
            nade: text("nade"),
            skill: text("skill"),
            attach: text("attach"),
            pet: text("pet"),
            skin: text("skin"),
            wskin: text("wskin"),
            ..CombatSave::default()
        };
        if let Some(list) = v.get("passives").and_then(|x| x.as_array()) {
            g.passives = list
                .iter()
                .take(2)
                .filter_map(|x| x.as_str().map(String::from))
                .collect();
        }
        for id in [g.pet.clone(), g.skin.clone(), g.wskin.clone()] {
            g.owned.insert(id);
        }
        g.sanitize();
        g.loadout()
    }

    pub fn loadout(&self) -> sim::Loadout {
        sim::Loadout {
            primary: data::weapon_index(&self.primary).unwrap_or(2),
            nade: data::NADES
                .iter()
                .position(|x| x.0 == self.nade)
                .unwrap_or(0),
            skill: data::SKILLS
                .iter()
                .position(|x| x.0 == self.skill)
                .unwrap_or(0),
            passives: self.passives.clone(),
            attach: data::ATTACHMENTS
                .iter()
                .position(|x| x.0 == self.attach)
                .unwrap_or(0),
            pet: data::PETS.iter().position(|x| x.0 == self.pet),
            skin: data::SKINS
                .iter()
                .position(|x| x.0 == self.skin)
                .unwrap_or(0),
            wskin: data::WSKINS
                .iter()
                .position(|x| x.0 == self.wskin)
                .unwrap_or(0),
        }
    }

    pub fn paid(&self, date: &str) -> i64 {
        if self.paid_date == date {
            self.paid_today
        } else {
            0
        }
    }

    /// Records a finished match and returns the coins to pay (capped per match and per day).
    pub fn finish(&mut self, run: &sim::Run, date: &str) -> i64 {
        if run.mode == sim::Mode::Training {
            return 0;
        }
        let me = &run.f[0];
        let win = run.result()["win"].as_bool().unwrap_or(false);
        self.matches += 1;
        self.wins += u32::from(win);
        self.kills += me.kills as u64;
        self.deaths += me.deaths as u64;
        self.headshots += me.headshots as u64;
        self.best_streak = self.best_streak.max(me.best_streak);
        for (i, &n) in run.kills_by.iter().enumerate() {
            if n > 0 {
                let key = match i {
                    data::MELEE_KILL_IDX => "melee",
                    data::NADE_KILL_IDX => "grenade",
                    k if k < data::WEAPONS.len() => data::WEAPONS[k].id,
                    _ => continue,
                };
                *self.mastery.entry(key.into()).or_insert(0) += n as u64;
            }
        }
        // a match shorter than 30 seconds pays nothing (no farming by dying quickly)
        if run.time < 30.0 {
            return 0;
        }
        let want = 4 + me.kills as i64 * 2 + if win { 12 } else { 0 };
        let pay = want
            .min(MATCH_COIN_CAP)
            .min((DAILY_COIN_CAP - self.paid(date)).max(0));
        self.paid_today = self.paid(date) + pay;
        self.paid_date = date.to_string();
        pay
    }
}
