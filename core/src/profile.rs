//! Persistent player profile: wallet, unlocks, missions, login calendar, ad ladder, village.
//! Port of `profileMigration.ts` (the parts used by the native build).

use crate::catalog::*;
use serde::{Deserialize, Serialize};
use std::collections::HashMap;

pub const SCHEMA_VERSION: u32 = 5;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Settings {
    pub presentation_style: String,
    pub reduced_motion: bool,
    pub master_volume: f64,
    pub sfx_volume: f64,
    pub haptics_enabled: bool,
    pub text_callouts_enabled: bool,
    pub interstitial_interval_minutes: i64,
}

impl Default for Settings {
    fn default() -> Self {
        Settings {
            presentation_style: "balanced".into(),
            reduced_motion: false,
            master_volume: 0.85,
            sfx_volume: 0.9,
            haptics_enabled: true,
            text_callouts_enabled: true,
            interstitial_interval_minutes: 18,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct LoginCalendar {
    pub current_day: u32,
    pub last_claim_date_key: Option<String>,
    pub last_claim_at_ms: i64,
    pub claimed_days: Vec<u32>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase", default)]
pub struct DiamondLadder {
    pub step: u32,
    pub cooldown_ends_at: i64,
    pub last_claim_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Profile {
    pub schema_version: u32,
    pub best_zen_score: i64,
    pub coins: i64,
    pub diamonds: i64,
    /// Coins of individual games (see `wallet`); `coins` is the universal coin.
    pub game_coins: std::collections::BTreeMap<String, i64>,
    pub daily_streak: u32,
    pub last_daily_completed_date: Option<String>,

    pub unlocked_themes: Vec<String>,
    pub active_theme: String,
    pub unlocked_frames: Vec<String>,
    pub active_frame: String,
    pub unlocked_palettes: Vec<String>,
    pub active_palette: String,
    /// key = "category:id" -> expiry epoch ms
    pub active_trials: HashMap<String, i64>,

    pub tasks: Vec<Task>,
    pub tasks_date_key: String,
    pub weekly_tasks: Vec<Task>,
    pub tasks_week_key: String,
    pub monthly_tasks: Vec<Task>,
    pub tasks_month_key: String,
    pub milestone_ladders: Vec<Ladder>,
    pub login_calendar: LoginCalendar,
    pub diamond_ad_ladder: DiamondLadder,

    pub last_interstitial_at_ms: i64,
    pub gm: crate::gmissions::GameMissions,
    pub last_rewarded_at_ms: i64,
    pub coin_ad_at_ms: i64,
    pub sound_enabled: bool,
    pub settings: Settings,
    pub runs_completed: u32,
    pub rewarded_ads_watched: u32,
}

impl Default for Profile {
    fn default() -> Self {
        let cat = catalog();
        Profile {
            schema_version: SCHEMA_VERSION,
            best_zen_score: 0,
            coins: 120,
            diamonds: 5,
            game_coins: Default::default(),
            daily_streak: 0,
            last_daily_completed_date: None,
            unlocked_themes: vec!["hinoki".into()],
            active_theme: "hinoki".into(),
            unlocked_frames: vec!["classic".into()],
            active_frame: "classic".into(),
            unlocked_palettes: vec!["theme_default".into()],
            active_palette: "theme_default".into(),
            active_trials: HashMap::new(),
            tasks: cat.daily.clone(),
            tasks_date_key: String::new(),
            weekly_tasks: cat.weekly.clone(),
            tasks_week_key: String::new(),
            monthly_tasks: cat.monthly.clone(),
            tasks_month_key: String::new(),
            milestone_ladders: cat.milestones.clone(),
            login_calendar: LoginCalendar {
                current_day: 1,
                ..Default::default()
            },
            diamond_ad_ladder: DiamondLadder::default(),
            last_interstitial_at_ms: 0,
            gm: Default::default(),
            last_rewarded_at_ms: 0,
            coin_ad_at_ms: 0,
            sound_enabled: true,
            settings: Settings::default(),
            runs_completed: 0,
            rewarded_ads_watched: 0,
        }
    }
}

// ------------------------------------------------------------------ date keys

/// Days since 1970-01-01 for a civil date (Howard Hinnant's algorithm).
pub fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = (m + 9) % 12;
    let doy = (153 * mp + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

fn civil_from_days(z: i64) -> (i64, i64, i64) {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    (if m <= 2 { y + 1 } else { y }, m, d)
}

pub fn parse_date(key: &str) -> (i64, i64, i64) {
    let p: Vec<i64> = key.split('-').filter_map(|s| s.parse().ok()).collect();
    if p.len() == 3 {
        (p[0], p[1], p[2])
    } else {
        (1970, 1, 1)
    }
}

pub fn month_key(date_key: &str) -> String {
    let (y, m, _) = parse_date(date_key);
    format!("{}-{:02}", y, m)
}

/// ISO-8601 week key, identical to the web `getWeekKey`.
pub fn week_key(date_key: &str) -> String {
    let (y, m, d) = parse_date(date_key);
    let days = days_from_civil(y, m, d);
    let dow = (days + 4).rem_euclid(7); // 0 = Sunday
    let day_num = if dow == 0 { 7 } else { dow };
    let thursday = days + 4 - day_num;
    let (ty, _, _) = civil_from_days(thursday);
    let year_start = days_from_civil(ty, 1, 1);
    let week_no = (((thursday - year_start) as f64 + 1.0) / 7.0).ceil() as i64;
    format!("{}-W{:02}", ty, week_no)
}

// ------------------------------------------------------------------ helpers

pub fn trial_key(category: &str, id: &str) -> String {
    format!("{}:{}", category, id)
}

impl Profile {
    fn unlocked(&self, category: &str) -> Option<&Vec<String>> {
        match category {
            "theme" => Some(&self.unlocked_themes),
            "frame" => Some(&self.unlocked_frames),
            "palette" => Some(&self.unlocked_palettes),
            _ => None,
        }
    }

    pub fn is_owned(&self, category: &str, id: &str) -> bool {
        self.unlocked(category)
            .map_or(false, |v| v.iter().any(|x| x == id))
    }

    pub fn trial_remaining_ms(&self, category: &str, id: &str, now: i64) -> i64 {
        self.active_trials
            .get(&trial_key(category, id))
            .map_or(0, |&e| (e - now).max(0))
    }

    pub fn is_usable(&self, category: &str, id: &str, now: i64) -> bool {
        self.is_owned(category, id) || self.trial_remaining_ms(category, id, now) > 0
    }

    fn set_active(&mut self, category: &str, id: &str) {
        match category {
            "theme" => self.active_theme = id.into(),
            "frame" => self.active_frame = id.into(),
            "palette" => self.active_palette = id.into(),
            _ => {}
        }
    }

    pub fn equip(&mut self, category: &str, id: &str, now: i64) -> bool {
        if catalog().find_item(category, id).is_none() || !self.is_usable(category, id, now) {
            return false;
        }
        self.set_active(category, id);
        true
    }

    pub fn unlock_permanently(&mut self, category: &str, id: &str) {
        self.active_trials.remove(&trial_key(category, id));
        let list = match category {
            "theme" => &mut self.unlocked_themes,
            "frame" => &mut self.unlocked_frames,
            "palette" => &mut self.unlocked_palettes,
            _ => return,
        };
        if !list.iter().any(|x| x == id) {
            list.push(id.into());
        }
        self.set_active(category, id);
    }

    pub fn grant_trial(
        &mut self,
        category: &str,
        id: &str,
        rarity: &str,
        now: i64,
        hours: Option<i64>,
    ) {
        let dur = hours.map_or_else(|| trial_duration_ms(rarity), |h| h * 3600 * 1000);
        let key = trial_key(category, id);
        let existing = self.active_trials.get(&key).copied().unwrap_or(0);
        self.active_trials.insert(key, existing.max(now) + dur);
        self.equip(category, id, now);
    }

    /// Drops expired trials and reverts any active slot that is no longer usable.
    pub fn prune_expired_trials(&mut self, now: i64) {
        self.active_trials.retain(|_, &mut exp| exp > now);
        if !self.is_usable("theme", &self.active_theme.clone(), now) {
            self.active_theme = self
                .unlocked_themes
                .first()
                .cloned()
                .unwrap_or_else(|| "hinoki".into());
        }
        if !self.is_usable("frame", &self.active_frame.clone(), now) {
            self.active_frame = self
                .unlocked_frames
                .first()
                .cloned()
                .unwrap_or_else(|| "classic".into());
        }
        if !self.is_usable("palette", &self.active_palette.clone(), now) {
            self.active_palette = "theme_default".into();
        }
    }

    /// Reset daily/weekly/monthly missions when the calendar rolls over.
    pub fn rollover(&mut self, date_key: &str) {
        let cat = catalog();
        self.gm.rollover(date_key);
        if self.tasks_date_key != date_key {
            self.tasks = cat.daily.clone();
            self.tasks_date_key = date_key.into();
        }
        let wk = week_key(date_key);
        if self.tasks_week_key != wk {
            self.weekly_tasks = cat.weekly.clone();
            self.tasks_week_key = wk;
        }
        let mk = month_key(date_key);
        if self.tasks_month_key != mk {
            self.monthly_tasks = cat.monthly.clone();
            self.tasks_month_key = mk;
        }
    }

    /// Sanitize after loading an old/corrupt save.
    pub fn sanitize(&mut self) {
        let cat = catalog();
        if self.schema_version < 5 {
            // v5 rebalanced the economy: old saves had inflated wallets and the old (generous)
            // missions. Keep a small, fair starter wallet and restart missions/ladders.
            self.coins = self.coins.min(300);
            self.diamonds = self.diamonds.min(10);
            self.tasks = cat.daily.clone();
            self.weekly_tasks = cat.weekly.clone();
            self.monthly_tasks = cat.monthly.clone();
            self.tasks_date_key.clear();
            self.tasks_week_key.clear();
            self.tasks_month_key.clear();
            self.milestone_ladders = cat.milestones.clone();
            self.diamond_ad_ladder = DiamondLadder::default();
        }
        self.coins = self.coins.max(0);
        self.game_coins.values_mut().for_each(|v| *v = (*v).max(0));
        self.diamonds = self.diamonds.max(0);
        if self.login_calendar.current_day < 1 || self.login_calendar.current_day > 7 {
            self.login_calendar.current_day = 1;
        }
        if !self.unlocked_themes.iter().any(|t| t == "hinoki") {
            self.unlocked_themes.insert(0, "hinoki".into());
        }
        if !self.unlocked_frames.iter().any(|t| t == "classic") {
            self.unlocked_frames.insert(0, "classic".into());
        }
        if !self.unlocked_palettes.iter().any(|t| t == "theme_default") {
            self.unlocked_palettes.insert(0, "theme_default".into());
        }
        if self.milestone_ladders.is_empty() {
            self.milestone_ladders = cat.milestones.clone();
        }
        if self.diamond_ad_ladder.step > 2 {
            self.diamond_ad_ladder.step = 0;
        }
        self.schema_version = SCHEMA_VERSION;
    }

    // ------------------------------------------------------------ progress

    pub fn advance(&mut self, deltas: &[(&str, i64)]) {
        let add_for = |metric: &str| -> i64 {
            deltas
                .iter()
                .filter(|(m, _)| *m == metric)
                .map(|(_, v)| *v)
                .sum()
        };
        for list in [
            &mut self.tasks,
            &mut self.weekly_tasks,
            &mut self.monthly_tasks,
        ] {
            for t in list.iter_mut() {
                let add = add_for(&t.metric);
                if add > 0 && !t.claimed {
                    t.progress = (t.progress + add).min(t.target);
                }
            }
        }
        for l in self.milestone_ladders.iter_mut() {
            let add = add_for(&l.metric);
            if add > 0 {
                l.lifetime_progress += add;
            }
        }
    }

    pub fn ladder_rewards(l: &Ladder) -> (i64, i64) {
        // Small, capped rewards: playing longer must not farm the wallet.
        let coins = (l.base_coin_reward + (l.stage - 1) * 3).min(l.base_coin_reward + 30);
        let diamonds = if l.stage % l.diamond_every_stages.max(1) == 0 {
            l.diamond_reward
        } else {
            0
        };
        (coins, diamonds)
    }

    /// Returns (coins, diamonds) won, or None if the stage is not reached.
    pub fn claim_milestone(&mut self, id: &str, mult: i64) -> Option<(i64, i64)> {
        let idx = self.milestone_ladders.iter().position(|l| l.id == id)?;
        let l = &self.milestone_ladders[idx];
        if l.lifetime_progress < l.next_milestone {
            return None;
        }
        let (c, d) = Self::ladder_rewards(l);
        let (coins, diamonds) = (c * mult, d * mult);
        let l = &mut self.milestone_ladders[idx];
        l.stage += 1;
        // Geometric growth: each stage needs ~1.7x more progress than the previous one.
        l.next_milestone = (l.next_milestone as f64 * 1.7).round() as i64 + l.step_increment;
        self.coins += coins;
        self.diamonds += diamonds;
        Some((coins, diamonds))
    }

    /// Returns (coins, diamonds, title) when a mission was claimed.
    pub fn claim_task(&mut self, id: &str, mult: i64) -> Option<(i64, i64, String)> {
        for list in [
            &mut self.tasks,
            &mut self.weekly_tasks,
            &mut self.monthly_tasks,
        ] {
            if let Some(t) = list.iter_mut().find(|t| t.id == id) {
                if t.claimed || t.progress < t.target {
                    return None;
                }
                t.claimed = true;
                let (c, d, title) = (
                    t.reward_coins * mult,
                    t.reward_diamonds * mult,
                    t.title.clone(),
                );
                self.coins += c;
                self.diamonds += d;
                return Some((c, d, title));
            }
        }
        None
    }

    // ------------------------------------------------------------ login calendar

    pub fn can_claim_login(&self, now: i64, date_key: &str) -> bool {
        let cal = &self.login_calendar;
        if cal.last_claim_date_key.as_deref() == Some(date_key) {
            return false;
        }
        if cal.last_claim_at_ms > 0 && now < cal.last_claim_at_ms - 12 * 3600 * 1000 {
            return false;
        }
        true
    }

    /// Returns the claimed day number.
    pub fn claim_login(&mut self, now: i64, date_key: &str) -> Option<u32> {
        if !self.can_claim_login(now, date_key) {
            return None;
        }
        let cat = catalog();
        let day = self.login_calendar.current_day;
        let reward = cat
            .login
            .get(day as usize - 1)
            .unwrap_or(&cat.login[0])
            .clone();
        self.coins += reward.coins;
        self.diamonds += reward.diamonds;
        if day == 1 {
            self.login_calendar.claimed_days = vec![1];
        } else if !self.login_calendar.claimed_days.contains(&day) {
            self.login_calendar.claimed_days.push(day);
        }
        self.login_calendar.current_day = if day >= 7 { 1 } else { day + 1 };
        self.login_calendar.last_claim_date_key = Some(date_key.into());
        self.login_calendar.last_claim_at_ms = now.max(self.login_calendar.last_claim_at_ms);
        if let Some(theme) = &reward.trial_theme {
            self.grant_trial("theme", theme, "premium", now, Some(reward.trial_hours));
        }
        self.advance(&[("login_days", 1)]);
        Some(day)
    }

    // ------------------------------------------------------------ diamond ad ladder

    /// (can_watch, step_index, next_reward, cooldown_remaining_ms)
    pub fn ladder_status(&self, now: i64) -> (bool, usize, i64, i64) {
        let l = &self.diamond_ad_ladder;
        let eff = now.max(l.last_claim_at_ms);
        if l.cooldown_ends_at > eff {
            return (
                false,
                0,
                DIAMOND_AD_LADDER_REWARDS[0],
                l.cooldown_ends_at - eff,
            );
        }
        let step = if l.cooldown_ends_at > 0 && eff >= l.cooldown_ends_at {
            0
        } else {
            l.step as usize
        };
        let step = step.min(2);
        (true, step, DIAMOND_AD_LADDER_REWARDS[step], 0)
    }

    /// Returns (granted diamonds, entered cooldown).
    pub fn claim_ladder(&mut self, now: i64) -> (i64, bool) {
        let (can, step, reward, _) = self.ladder_status(now);
        if !can {
            return (0, true);
        }
        let eff = now.max(self.diamond_ad_ladder.last_claim_at_ms);
        if step >= 2 {
            self.diamond_ad_ladder = DiamondLadder {
                step: 0,
                cooldown_ends_at: eff + DIAMOND_AD_COOLDOWN_MS,
                last_claim_at_ms: eff,
            };
            self.diamonds += reward;
            return (reward, true);
        }
        self.diamond_ad_ladder = DiamondLadder {
            step: step as u32 + 1,
            cooldown_ends_at: 0,
            last_claim_at_ms: eff,
        };
        self.diamonds += reward;
        (reward, false)
    }
}
