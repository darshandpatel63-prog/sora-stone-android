//! A `Session` owns the whole game: profile + current run. The UI layer (Kotlin) talks to it
//! through one command entry point (`call`) and receives a JSON "view model" back.
//! Port of the state machine that lived in `App.tsx`.

use crate::catalog::*;
use crate::engine::*;
use crate::games::aeroflock::{self, sim::Input as AeroInput, sim::Run as AeroRun, AeroSave};
use crate::games::chess::game::{ChessGame, MatchConfig};
use crate::games::game_2048::{movement::Dir, Game2048};
use crate::games::number_merge::{
    board as nmb, Commit, NumberMerge, Settled, BIG_BLOCK_INTERSTITIAL_MIN,
};
use crate::pieces::shapes;
use crate::profile::Profile;
use crate::rng::{date_seed, Rng};
use serde_json::{json, Map, Value};

mod ext;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Screen {
    Title,
    Playing,
    GameOver,
    Game2048,
    NumberMerge,
    Chess,
    Aero,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Mode {
    Zen,
    Daily,
}

impl Mode {
    fn as_str(&self) -> &'static str {
        match self {
            Mode::Zen => "zen",
            Mode::Daily => "daily",
        }
    }
}

#[derive(Clone, Debug)]
struct Charges {
    undo: u32,
    hint: u32,
    bomb: u32,
    lightning: u32,
    prism: u32,
    hammer: u32,
    refresh: u32,
}

#[derive(Clone, Debug)]
struct UndoRec {
    board: Board,
    tray: Vec<TrayPiece>,
    score: i64,
    streak: u32,
    lines: u32,
    blossoms: u32,
    moves: u32,
}

#[derive(Clone, Debug)]
struct Run {
    mode: Mode,
    board: Board,
    tray: Vec<TrayPiece>,
    score: i64,
    streak: u32,
    max_streak: u32,
    lines: u32,
    run_coins: i64,
    run_diamonds: i64,
    moves: u32,
    blossom_target: u32,
    blossoms: u32,
    charges: Charges,
    tool: Tool,
    revive_used: bool,
    revive_offer: bool,
    double_claimed: bool,
    undo: Vec<UndoRec>,
    hint: Option<Hint>,
    best_at_start: i64,
}

#[derive(Clone, Debug)]
struct Snapshot {
    mode: Mode,
    victory: bool,
    score: i64,
    best: i64,
    new_best: bool,
    lines: u32,
    max_streak: u32,
    coins: i64,
    diamonds: i64,
    blossoms: u32,
    blossom_target: u32,
    moves: u32,
}

pub struct Session {
    pub profile: Profile,
    screen: Screen,
    run: Option<Run>,
    snapshot: Option<Snapshot>,
    zen_rng: Rng,
    daily_rng: Rng,
    now: i64,
    date: String,
    events: Vec<Value>,
    g2048: Game2048,
    /// Rewarded ad currently being shown (guards against duplicate / unrequested grants).
    pending_ad: Option<String>,
    /// Coins/diamonds a room stake has taken out of the profile (not persisted: leaving or closing the app forfeits it).
    escrow: (i64, i64),
    g2048_hint: Option<i64>,
    g2048_rounds_since_ad: u32,
    nm: NumberMerge,
    chess: ChessGame,
    aero: AeroSave,
    aero_run: Option<AeroRun>,
    /// Result of the last finished AeroFlock run (paid once).
    aero_last: Option<Value>,
    aero_double_ok: bool,
    ext: ext::Ext,
    gm_last_merges: i64,
}

/// App-wide interstitial cadence: at most one every 15 minutes (record-block interstitials of Number Merge are the only exception).
/// Diamonds per extra tool use (rewarded ads stay the main way: diamonds are deliberately scarce).
pub const TOOL_DIAMOND_PRICE: i64 = 100;
pub const INTERSTITIAL_INTERVAL_MS: i64 = 15 * 60 * 1000;

/// Minimum completed 2048 rounds and cooldown before an interstitial may be requested.
pub const G2048_INTERSTITIAL_MIN_ROUNDS: u32 = 2;
pub const G2048_INTERSTITIAL_COOLDOWN_MS: i64 = 15 * 60 * 1000;

fn s<'a>(v: &'a Value, k: &str) -> &'a str {
    v.get(k).and_then(|x| x.as_str()).unwrap_or("")
}
fn i(v: &Value, k: &str) -> i64 {
    v.get(k).and_then(|x| x.as_i64()).unwrap_or(0)
}

/// `gc_<game>` is the rewarded ad that pays that game's own coins.
fn coin_ad_wallet(purpose: &str) -> Option<&'static str> {
    let id = purpose.strip_prefix("gc_")?;
    crate::wallet::RATES
        .iter()
        .map(|(k, _)| *k)
        .find(|k| *k == id)
}

impl Session {
    /// `saved` = profile JSON produced by `save()` (may be empty for a new player).
    pub fn new(saved: &str, now_ms: i64, date_key: &str) -> Session {
        let mut profile: Profile = if saved.trim().is_empty() {
            Profile::default()
        } else {
            serde_json::from_str(saved).unwrap_or_default()
        };
        profile.sanitize();
        profile.rollover(date_key);
        profile.prune_expired_trials(now_ms);
        Session {
            profile,
            screen: Screen::Title,
            run: None,
            snapshot: None,
            zen_rng: Rng::new((now_ms as u64 ^ (now_ms as u64 >> 32)) as u32 ^ 0x9e37_79b9),
            daily_rng: Rng::new(date_seed(date_key) ^ 0x2299_aa11),
            now: now_ms,
            date: date_key.to_string(),
            events: Vec::new(),
            g2048: Game2048::from_json("", (now_ms as u64 ^ (now_ms as u64 >> 32)) as u32 ^ 0x2048)
                .0,
            pending_ad: None,
            escrow: (0, 0),
            g2048_hint: None,
            g2048_rounds_since_ad: 0,
            chess: ChessGame::default(),
            aero: AeroSave::default(),
            aero_run: None,
            aero_last: None,
            aero_double_ok: false,
            ext: ext::Ext::default(),
            gm_last_merges: 0,
            nm: NumberMerge::from_json("", (now_ms as u64 ^ (now_ms as u64 >> 32)) as u32 ^ 0x4e4d)
                .0,
        }
    }

    /// Loads the separate Number Merge save (`sora_stone_numbermerge_v1`). True = corrupt save replaced.
    pub fn load_nm(&mut self, saved: &str, now_ms: i64) -> bool {
        let (g, rec) = NumberMerge::from_json(
            saved,
            (now_ms as u64 ^ (now_ms as u64 >> 32)) as u32 ^ 0x4e4d,
        );
        self.nm = g;
        rec
    }

    /// Separate Chess save (`sora_stone_chess_v1`). True = corrupt save replaced.
    pub fn load_chess(&mut self, saved: &str) -> bool {
        let (g, rec) = ChessGame::from_json(saved);
        self.chess = g;
        rec
    }

    pub fn save_chess(&self) -> String {
        self.chess.to_json()
    }

    /// Separate AeroFlock save (`sora_stone_aeroflock_v1`). True = corrupt save replaced.
    pub fn load_aero(&mut self, saved: &str) -> bool {
        let (a, rec) = AeroSave::from_json(saved);
        self.aero = a;
        rec
    }

    pub fn save_aero(&self) -> String {
        self.aero.to_json()
    }

    /// Per-frame flight step (called through a light JNI call, not the heavy JSON command path).
    pub fn aero_step(&mut self, dt: f64, flap: bool, active: bool, target: f64) -> String {
        let inp = AeroInput {
            flap,
            active,
            target,
        };
        match self.aero_run.as_mut() {
            Some(r) => {
                r.step(dt, &inp);
                r.view().to_string()
            }
            None => "{}".to_string(),
        }
    }

    pub fn save_nm(&self) -> String {
        self.nm.to_json()
    }

    /// Loads the separate 2048 save (namespace `sora_stone_2048_v1`). Returns true if a corrupt save was replaced.
    pub fn load_2048(&mut self, saved: &str, now_ms: i64) -> bool {
        let (g, recovered) = Game2048::from_json(
            saved,
            (now_ms as u64 ^ (now_ms as u64 >> 32)) as u32 ^ 0x2048,
        );
        self.g2048 = g;
        self.g2048_hint = None;
        recovered
    }

    pub fn save_2048(&self) -> String {
        self.g2048.to_json()
    }

    pub fn save(&self) -> String {
        serde_json::to_string(&self.profile).unwrap_or_default()
    }

    // ------------------------------------------------------------ events

    fn ev(&mut self, v: Value) {
        self.events.push(v);
    }
    fn sound(&mut self, n: &str) {
        self.ev(json!({"t":"sound","n":n}));
    }
    fn haptic(&mut self, n: &str) {
        self.ev(json!({"t":"haptic","n":n}));
    }
    fn notice(&mut self, m: &str) {
        self.ev(json!({"t":"notice","msg":m}));
    }
    fn celebrate(&mut self, kind: &str, title: &str, sub: &str, amount: &str) {
        self.ev(json!({"t":"celebrate","kind":kind,"title":title,"sub":sub,"amount":amount}));
    }
    fn ad_request(&mut self, purpose: &str) {
        self.ev(json!({"t":"ad_request","purpose":purpose}));
    }

    fn tray_for(&mut self, board: &Board, mode: Mode) -> Vec<TrayPiece> {
        match mode {
            Mode::Daily => generate_fair_tray(board, &mut self.daily_rng),
            Mode::Zen => generate_fair_tray(board, &mut self.zen_rng),
        }
    }

    // ------------------------------------------------------------ command entry

    pub fn call(&mut self, cmd: &str, args: &Value, now_ms: i64, date_key: &str) -> String {
        self.now = now_ms;
        if self.date != date_key {
            self.date = date_key.to_string();
            self.profile.rollover(date_key);
        }
        self.profile.prune_expired_trials(now_ms);
        self.events.clear();

        if cmd == "x_catalog"
            || cmd == "gm_claim"
            || cmd.starts_with("tb_")
            || cmd.starts_with("bf_")
            || cmd.starts_with("gf_")
            || cmd.starts_with("rn_")
            || cmd.starts_with("cb_")
        {
            let out = self.cmd_ext(cmd, args);
            // Commands that change wallet/missions also return the fresh view so the UI can refresh.
            if cmd == "gm_claim"
                || cmd.ends_with("_buy")
                || cmd.ends_with("_done")
                || cmd == "bf_finish"
                || cmd == "gf_finish"
                || cmd == "rn_finish"
                || cmd == "rn_equip"
                || cmd == "rn_settings"
                || cmd == "cb_finish"
                || cmd == "cb_equip"
                || cmd == "cb_settings"
            {
                let mut o = out;
                o["view"] = self.view();
                return o.to_string();
            }
            let mut o = out;
            o["events"] = json!(self.events);
            return o.to_string();
        }
        let before = self.snap();
        if cmd == "preview" {
            return self.preview(args).to_string();
        }
        if cmd == "catalog" {
            return catalog().raw.to_string();
        }

        match cmd {
            "state" => {}
            "new_run" => self.new_run(if s(args, "mode") == "daily" {
                Mode::Daily
            } else {
                Mode::Zen
            }),
            "place" => self.place(
                i(args, "piece") as usize,
                i(args, "row") as i32,
                i(args, "col") as i32,
            ),
            "booster" => self.booster(s(args, "kind")),
            "skill" => self.skill(i(args, "row") as i32, i(args, "col") as i32),
            "cancel_tool" => {
                if let Some(r) = self.run.as_mut() {
                    r.tool = Tool::Place;
                }
            }
            "revive_decline" => self.decline_revive(),
            c if c.starts_with("2048_") => self.cmd_2048(&c[5..], args),
            c if c.starts_with("nm_") => self.cmd_nm(&c[3..], args),
            c if c.starts_with("chess_") => self.cmd_chess(&c[6..], args),
            c if c.starts_with("af_") => self.cmd_aero(&c[3..], args),
            "buy_tool" => self.buy_tool(args),
            "wallet_convert" => self.wallet_convert(args),
            c if c.starts_with("room_stake_") => self.room_stake(&c[11..], args),
            // Multiplayer room finished/left: one interstitial, same global 15-minute cadence as everywhere else.
            "room_break" => {
                if self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
                    self.profile.last_interstitial_at_ms = self.now;
                    self.ev(json!({"t":"interstitial","reason":"Room · results"}));
                }
            }
            "goto_title" => {
                self.aero_run = None;
                self.screen = Screen::Title;
                self.run = None;
                self.snapshot = None;
            }
            "request_ad" => self.request_ad(s(args, "purpose")),
            "reward_complete" => self.reward_complete(s(args, "purpose")),
            "claim_task" => self.claim_any(s(args, "id"), 1),
            "claim_login" => self.claim_login(),
            "buy" => self.buy(s(args, "category"), s(args, "id"), s(args, "currency")),
            "equip" => {
                if !self
                    .profile
                    .equip(s(args, "category"), s(args, "id"), now_ms)
                {
                    self.sound("soft");
                } else {
                    self.sound("tap");
                }
            }
            "settings" => self.update_settings(args.get("patch").unwrap_or(&Value::Null)),
            "mark_interstitial" => {
                self.profile.last_interstitial_at_ms = now_ms;
            }
            _ => self.notice("Unknown command"),
        }
        self.gm_hooks(&before, cmd);
        self.view().to_string()
    }

    // ------------------------------------------------------------ run lifecycle

    fn new_run(&mut self, mode: Mode) {
        let (board, target) = match mode {
            Mode::Daily => daily_board(&self.date),
            Mode::Zen => (empty_board(), DAILY_BLOSSOM_TARGET),
        };
        self.daily_rng = Rng::new(date_seed(&self.date) ^ 0x2299_aa11);
        let tray = self.tray_for(&board, mode);
        self.run = Some(Run {
            mode,
            board,
            tray,
            score: 0,
            streak: 0,
            max_streak: 0,
            lines: 0,
            run_coins: 0,
            run_diamonds: 0,
            moves: 0,
            blossom_target: target,
            blossoms: 0,
            charges: Charges {
                undo: 1,
                hint: 1,
                bomb: STARTING_BOMB,
                lightning: STARTING_LIGHTNING,
                prism: STARTING_PRISM,
                hammer: STARTING_HAMMER,
                refresh: 1,
            },
            tool: Tool::Place,
            revive_used: false,
            revive_offer: false,
            double_claimed: false,
            undo: Vec::new(),
            hint: None,
            best_at_start: self.profile.best_zen_score,
        });
        self.snapshot = None;
        self.screen = Screen::Playing;
        if self.profile.last_interstitial_at_ms == 0 {
            self.profile.last_interstitial_at_ms = self.now;
        }
        self.sound("start");
    }

    /// Diminishing returns: `tiers` = (run total below which this multiplier applies, multiplier).
    /// Above the last tier nothing more is earned in this run.
    fn run_reward(run_total: &mut i64, raw: i64, tiers: &[(i64, f64)]) -> i64 {
        if raw <= 0 {
            return 0;
        }
        let factor = tiers
            .iter()
            .find(|(limit, _)| *run_total < *limit)
            .map_or(0.0, |(_, f)| *f);
        let granted = (raw as f64 * factor).round() as i64;
        *run_total += granted;
        granted
    }

    fn with_run<F: FnOnce(&mut Self, &mut Run)>(&mut self, f: F) {
        if let Some(mut run) = self.run.take() {
            f(self, &mut run);
            self.run = Some(run);
        }
    }

    fn push_undo(run: &mut Run) {
        if run.undo.len() >= 8 {
            run.undo.remove(0);
        }
        run.undo.push(UndoRec {
            board: run.board,
            tray: run.tray.clone(),
            score: run.score,
            streak: run.streak,
            lines: run.lines,
            blossoms: run.blossoms,
            moves: run.moves,
        });
    }

    fn finalize(&mut self, run: &mut Run, victory: bool) {
        let bonus_coins = if victory { 25 } else { 3 };
        let bonus_diamonds = if victory { 2 } else { 0 };
        let is_new_best = run.mode == Mode::Zen && run.score > run.best_at_start && run.score > 0;
        let next_best = if run.mode == Mode::Zen {
            self.profile.best_zen_score.max(run.score)
        } else {
            self.profile.best_zen_score
        };
        self.snapshot = Some(Snapshot {
            mode: run.mode,
            victory,
            score: run.score,
            best: next_best,
            new_best: is_new_best,
            lines: run.lines,
            max_streak: run.max_streak,
            coins: run.run_coins + bonus_coins,
            diamonds: run.run_diamonds + bonus_diamonds,
            blossoms: run.blossoms,
            blossom_target: run.blossom_target,
            moves: run.moves,
        });
        run.revive_offer = false;
        run.tool = Tool::Place;
        self.screen = Screen::GameOver;

        self.profile.advance(&[("runs_completed", 1)]);
        self.profile.coins += bonus_coins;
        self.profile.diamonds += bonus_diamonds;
        if run.mode == Mode::Zen {
            self.profile.best_zen_score = self.profile.best_zen_score.max(run.score);
        }
        if victory && run.mode == Mode::Daily {
            if self.profile.last_daily_completed_date.as_deref() != Some(self.date.as_str()) {
                self.profile.daily_streak += 1;
            }
            self.profile.last_daily_completed_date = Some(self.date.clone());
        }
        self.profile.runs_completed += 1;
        if victory || is_new_best {
            self.sound("celebrate");
        }
        if self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
            self.profile.last_interstitial_at_ms = self.now;
            self.ev(json!({"t":"interstitial","reason": if victory {"Daily Calm Victory Break"} else {"Session Summary Break"}}));
        }
    }

    fn decline_revive(&mut self) {
        self.with_run(|me, run| {
            if run.revive_offer {
                me.finalize(run, false);
            }
        });
    }

    // ------------------------------------------------------------ placing

    fn place(&mut self, pi: usize, row: i32, col: i32) {
        if self.screen != Screen::Playing {
            return;
        }
        self.with_run(|me, run| {
            if run.revive_offer {
                return;
            }
            let piece = match run.tray.get(pi) {
                Some(p) if !p.used => p.clone(),
                _ => return,
            };
            let shape = &shapes()[piece.shape];
            let outcome = match place_piece(&run.board, shape, piece.color, row, col, run.streak) {
                Some(o) => o,
                None => {
                    me.sound("soft");
                    return;
                }
            };
            Self::push_undo(run);

            run.board = outcome.board;
            run.score += outcome.points;
            run.streak = outcome.next_streak;
            run.max_streak = run.max_streak.max(outcome.next_streak);
            run.lines += outcome.clear.groups;
            run.moves += 1;
            run.blossoms += outcome.clear.blossoms;
            run.tray[pi].used = true;
            if run.tray.iter().all(|t| t.used) {
                let board = run.board;
                run.tray = me.tray_for(&board, run.mode);
            }
            run.hint = None;

            // wallet + missions (run rewards have diminishing returns, see `run_reward`)
            let coins = Self::run_reward(&mut run.run_coins, outcome.coins, &[(40, 1.0), (80, 0.5), (120, 0.2)]);
            let diamonds = Self::run_reward(&mut run.run_diamonds, outcome.diamonds, &[(2, 1.0)]);
            me.profile.advance(&[
                ("blocks_placed", 1),
                ("lines_cleared", outcome.clear.groups as i64),
                ("multi_clears", if outcome.clear.groups >= 2 { 1 } else { 0 }),
                ("score_points", outcome.points),
            ]);
            me.profile.coins += coins;
            me.profile.diamonds += diamonds;
            if run.mode == Mode::Zen {
                me.profile.best_zen_score = me.profile.best_zen_score.max(run.score);
            }

            if outcome.clear.groups > 0 {
                me.ev(json!({"t":"sound","n":"clear","v":outcome.clear.groups,"streak":outcome.next_streak}));
                me.haptic(if outcome.clear.groups >= 2 { "heavy" } else { "medium" });
                let style = me.profile.settings.presentation_style.clone();
                let co = callout(&outcome.clear, outcome.next_streak, &style);
                let (label, sub, prio) = match co {
                    Some((h, sub, p)) => (
                        h,
                        sub.unwrap_or_else(|| {
                            format!(
                                "+{}🪙{}",
                                coins,
                                if diamonds > 0 { format!(" +{}💎", diamonds) } else { String::new() }
                            )
                        }),
                        p,
                    ),
                    None => ("NICE!".to_string(), String::new(), 1),
                };
                let cells: Vec<Value> = outcome.clear.cells.iter().map(|&(r, c)| json!([r, c])).collect();
                me.ev(json!({
                    "t":"clear","cells":cells,"label":label,"sub":sub,"priority":prio,
                    "color":piece.color,"perfect":outcome.clear.perfect,"kind":"line",
                    "cr": row as f64 + shape.rows as f64 / 2.0 - 0.5,
                    "cc": col as f64 + shape.cols as f64 / 2.0 - 0.5,
                    "rows":outcome.clear.rows,"cols":outcome.clear.cols
                }));
            } else {
                me.ev(json!({"t":"sound","n":"place","v":shape.cells.len()}));
                me.haptic("light");
            }

            if run.mode == Mode::Daily && count_blossoms(&run.board) == 0 {
                run.blossoms = run.blossom_target;
                me.finalize(run, true);
                return;
            }
            if !has_any_valid_move(&run.board, &run.tray) {
                if !run.revive_used {
                    run.revive_offer = true;
                } else {
                    me.finalize(run, false);
                }
            }
        });
    }

    fn preview(&mut self, args: &Value) -> Value {
        let run = match self.run.as_ref() {
            Some(r) => r,
            None => return json!({"valid":false}),
        };
        let (row, col) = (i(args, "row") as i32, i(args, "col") as i32);
        if s(args, "what") == "skill" {
            let cells: Vec<Value> = skill_cells(run.tool, row, col)
                .iter()
                .map(|&(r, c)| json!([r, c]))
                .collect();
            return json!({"valid": true, "cells": cells});
        }
        let pi = i(args, "piece") as usize;
        let piece = match run.tray.get(pi) {
            Some(p) if !p.used => p,
            _ => return json!({"valid":false}),
        };
        let shape = &shapes()[piece.shape];
        match preview_clears(&run.board, shape, piece.color, row, col) {
            Some(cl) => {
                let cells: Vec<Value> = cl.cells.iter().map(|&(r, c)| json!([r, c])).collect();
                json!({"valid":true,"clears":cl.groups,"cells":cells})
            }
            None => json!({"valid":false}),
        }
    }

    // ------------------------------------------------------------ boosters & skills

    fn exec_undo(&mut self, run: &mut Run) -> bool {
        match run.undo.pop() {
            None => {
                self.notice("Place a stone first to use Undo");
                false
            }
            Some(u) => {
                run.board = u.board;
                run.tray = u.tray;
                run.score = u.score;
                run.streak = u.streak;
                run.lines = u.lines;
                run.blossoms = u.blossoms;
                run.moves = u.moves;
                run.hint = None;
                run.tool = Tool::Place;
                self.sound("undo");
                true
            }
        }
    }

    fn exec_hint(&mut self, run: &mut Run) -> bool {
        match best_hint(&run.board, &run.tray) {
            None => {
                self.notice("No legal move — use a Tactical Skill or Refresh");
                false
            }
            Some(h) => {
                run.hint = Some(h);
                run.tool = Tool::Place;
                self.sound("hint");
                true
            }
        }
    }

    fn exec_refresh(&mut self, run: &mut Run) -> bool {
        let board = run.board;
        run.tray = self.tray_for(&board, run.mode);
        run.hint = None;
        run.tool = Tool::Place;
        self.sound("refresh");
        self.notice("Fresh tray dealt");
        true
    }

    fn booster(&mut self, kind: &str) {
        if self.screen != Screen::Playing {
            return;
        }
        let kind = kind.to_string();
        self.with_run(|me, run| {
            if run.revive_offer {
                return;
            }
            if kind == "undo" && run.undo.is_empty() {
                me.sound("soft");
                me.notice("Place a stone first to use Undo");
                return;
            }
            // Tools that arm the board for a tap
            let armed = |tool: Tool, charges: u32| -> (Tool, u32) { (tool, charges) };
            let simple = match kind.as_str() {
                "bomb" => Some(armed(Tool::Bomb, run.charges.bomb)),
                "prism" => Some(armed(Tool::Prism, run.charges.prism)),
                "hammer" => Some(armed(Tool::Hammer, run.charges.hammer)),
                _ => None,
            };
            if let Some((tool, charges)) = simple {
                if run.tool == tool {
                    run.tool = Tool::Place;
                    me.sound("tap");
                } else if charges > 0 {
                    run.tool = tool;
                    run.hint = None;
                    me.sound("tap");
                    let msg = match tool {
                        Tool::Bomb => format!(
                            "💣 Bomb armed ({} left) — tap any block to blast 3×3",
                            charges
                        ),
                        Tool::Prism => format!(
                            "🌈 Rainbow Prism armed ({} left) — tap board for a 9-cell star blast",
                            charges
                        ),
                        _ => format!(
                            "🔨 Stone Hammer armed ({} left) — tap any single stone to shatter",
                            charges
                        ),
                    };
                    me.notice(&msg);
                } else {
                    me.sound("tap");
                    me.ad_request(&kind);
                }
                return;
            }
            if kind == "lightning" {
                if run.charges.lightning == 0 {
                    me.sound("tap");
                    me.ad_request("lightning");
                    return;
                }
                run.hint = None;
                me.sound("tap");
                match run.tool {
                    Tool::LightningRow => {
                        run.tool = Tool::LightningCol;
                        me.notice(
                            "⚡ Lightning Column armed — tap any column (tap ⚡ again to cancel)",
                        );
                    }
                    Tool::LightningCol => run.tool = Tool::Place,
                    _ => {
                        run.tool = Tool::LightningRow;
                        me.notice("⚡ Lightning Row armed — tap a row (tap ⚡ again for Column)");
                    }
                }
                return;
            }
            let have = match kind.as_str() {
                "undo" => run.charges.undo,
                "hint" => run.charges.hint,
                "refresh" => run.charges.refresh,
                _ => return,
            };
            if have > 0 {
                let ok = match kind.as_str() {
                    "undo" => me.exec_undo(run),
                    "hint" => me.exec_hint(run),
                    _ => me.exec_refresh(run),
                };
                if ok {
                    match kind.as_str() {
                        "undo" => run.charges.undo -= 1,
                        "hint" => run.charges.hint -= 1,
                        _ => run.charges.refresh -= 1,
                    }
                }
            } else {
                me.sound("tap");
                me.ad_request(&kind);
            }
        });
    }

    fn skill(&mut self, row: i32, col: i32) {
        if self.screen != Screen::Playing {
            return;
        }
        self.with_run(|me, run| {
            let tool = run.tool;
            if tool == Tool::Place || run.revive_offer {
                return;
            }
            let res = apply_skill(&run.board, tool, row, col);
            if res.cleared.is_empty() {
                me.sound("soft");
                me.notice("Tap on placed stones to trigger this skill");
                return;
            }
            Self::push_undo(run);
            run.board = res.board;
            run.score += res.points;
            let coins = Self::run_reward(
                &mut run.run_coins,
                res.coins,
                &[(40, 1.0), (80, 0.5), (120, 0.2)],
            );
            run.blossoms += res.blossoms;
            run.tool = Tool::Place;
            run.hint = None;
            match tool {
                Tool::Bomb => run.charges.bomb = run.charges.bomb.saturating_sub(1),
                Tool::LightningRow | Tool::LightningCol => {
                    run.charges.lightning = run.charges.lightning.saturating_sub(1)
                }
                Tool::Prism => run.charges.prism = run.charges.prism.saturating_sub(1),
                _ => run.charges.hammer = run.charges.hammer.saturating_sub(1),
            }
            let (label, sound, color) = match tool {
                Tool::Bomb => ("BOMB BLAST!", "bomb", "#FF6B35"),
                Tool::LightningRow => ("LIGHTNING ROW!", "lightning", "#38F2FF"),
                Tool::LightningCol => ("LIGHTNING COL!", "lightning", "#38F2FF"),
                Tool::Prism => ("RAINBOW PRISM!", "prism", "#F5B841"),
                _ => ("CRACKED!", "hammer", "#D4B996"),
            };
            me.sound(sound);
            me.haptic(if tool == Tool::Hammer {
                "medium"
            } else {
                "heavy"
            });
            let cells: Vec<Value> = res.cleared.iter().map(|&(r, c)| json!([r, c])).collect();
            me.ev(json!({
                "t":"clear","cells":cells,"label":label,
                "sub":format!("+{} pts", res.points),"priority":3,
                "color":-1,"colorHex":color,"perfect":false,"kind":tool.as_str(),
                "cr":row,"cc":col,
                "rows": if tool==Tool::LightningRow {vec![row]} else {vec![]},
                "cols": if tool==Tool::LightningCol {vec![col]} else {vec![]}
            }));
            me.profile.advance(&[
                ("bombs_used", if tool == Tool::Bomb { 1 } else { 0 }),
                ("skills_used", 1),
                ("score_points", res.points),
            ]);
            me.profile.coins += coins;
            if run.mode == Mode::Zen {
                me.profile.best_zen_score = me.profile.best_zen_score.max(run.score);
            }
            if run.mode == Mode::Daily && count_blossoms(&run.board) == 0 {
                run.blossoms = run.blossom_target;
                me.finalize(run, true);
            }
        });
    }

    // ------------------------------------------------------------ rewarded ads

    fn wallet_convert(&mut self, args: &Value) {
        let get = |k: &str| args.get(k).and_then(|v| v.as_str()).unwrap_or("");
        let amount = args.get("amount").and_then(|v| v.as_i64()).unwrap_or(0);
        match self.profile.convert(get("from"), get("to"), amount) {
            Some((spent, got)) => {
                self.sound("coins");
                self.notice(&format!("Exchanged {} → {}", spent, got));
            }
            None => {
                self.sound("soft");
                self.notice("Not enough to exchange");
            }
        }
    }

    fn request_ad(&mut self, purpose: &str) {
        match purpose {
            "watch_diamonds" => {
                let (can, _, _, cd) = self.profile.ladder_status(self.now);
                if !can {
                    self.sound("soft");
                    let mins = (cd as f64 / 60000.0).ceil() as i64;
                    self.notice(&format!("Diamond Ladder cooling down ({}m left)", mins));
                    return;
                }
            }
            "double_run_rewards" => {
                if self.snapshot.is_none() || self.run.as_ref().map_or(true, |r| r.double_claimed) {
                    return;
                }
            }
            p if p.starts_with("trial:") => {
                let parts: Vec<&str> = p.split(':').collect();
                if parts.len() != 3
                    || catalog().find_item(parts[1], parts[2]).is_none()
                    || self.profile.is_owned(parts[1], parts[2])
                {
                    return;
                }
            }
            p if p.starts_with("double_task:") => {}
            "tb_hint" if !self.tb_can_hint() => return,
            p if p == "watch_coins" || coin_ad_wallet(p).is_some() => {
                let ready = self.profile.coin_ad_at_ms + COIN_AD_COOLDOWN_MS;
                if self.now < ready {
                    self.sound("soft");
                    let mins = ((ready - self.now) as f64 / 60000.0).ceil() as i64;
                    self.notice(&format!("Next coin ad in {}m", mins));
                    return;
                }
            }
            _ => {}
        }
        self.sound("tap");
        self.pending_ad = Some(purpose.to_string());
        self.ad_request(purpose);
    }

    fn claim_any(&mut self, id: &str, mult: i64) {
        if let Some(lid) = id.strip_prefix("milestone:") {
            let title = self
                .profile
                .milestone_ladders
                .iter()
                .find(|l| l.id == lid)
                .map(|l| format!("{} · Stage {}", l.title, l.stage))
                .unwrap_or_else(|| "Milestone Complete!".into());
            if let Some((c, d)) = self.profile.claim_milestone(lid, mult) {
                self.sound("diamonds");
                let head = if mult == 2 {
                    "2× Milestone Claimed!"
                } else {
                    "Milestone Reached!"
                };
                self.celebrate(
                    if d > 0 { "diamonds" } else { "coins" },
                    head,
                    &title,
                    &format!(
                        "+{} 🪙{}",
                        c,
                        if d > 0 {
                            format!("  +{} 💎", d)
                        } else {
                            String::new()
                        }
                    ),
                );
            }
            return;
        }
        if let Some((c, d, title)) = self.profile.claim_task(id, mult) {
            self.sound("diamonds");
            let head = if mult == 2 {
                "2× Mission Bonus!"
            } else {
                "Mission Completed!"
            };
            self.celebrate("diamonds", head, &title, &format!("+{} 🪙  +{} 💎", c, d));
        }
    }

    fn claim_login(&mut self) {
        match self.profile.claim_login(self.now, &self.date.clone()) {
            Some(day) => {
                self.sound("celebrate");
                self.celebrate(
                    "diamonds",
                    &format!("Day {} Login Gift!", day),
                    "Come back tomorrow to keep your 7-day reward streak going",
                    &format!("Day {} Claimed", day),
                );
            }
            None => self.sound("soft"),
        }
    }

    fn reward_complete(&mut self, purpose: &str) {
        if let Some(what) = purpose.strip_prefix("rn_") {
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_runner(what);
            return;
        }
        if purpose == "tb_hint" {
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_tb_hint();
            return;
        }
        if let Some(what) = purpose.strip_prefix("gf_") {
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_gravity(what);
            return;
        }
        if let Some(what) = purpose.strip_prefix("af_") {
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_aero(what);
            return;
        }
        if let Some(what) = purpose.strip_prefix("nm_") {
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_nm(what);
            return;
        }
        if purpose.starts_with("2048_") {
            // Only a previously requested, still-pending ad may grant a reward, exactly once.
            if self.pending_ad.as_deref() != Some(purpose) {
                return;
            }
            self.pending_ad = None;
            self.profile.last_rewarded_at_ms = self.now;
            self.profile.rewarded_ads_watched += 1;
            self.grant_2048(&purpose[5..]);
            return;
        }
        // Coin ads grant only when this exact ad was requested (which enforces the cooldown).
        if (purpose == "watch_coins" || coin_ad_wallet(purpose).is_some())
            && self.pending_ad.as_deref() != Some(purpose)
        {
            return;
        }
        self.pending_ad = None;
        let now = self.now;
        self.profile.last_rewarded_at_ms = now;
        self.profile.rewarded_ads_watched += 1;
        let purpose = purpose.to_string();

        match purpose.as_str() {
            "revive" => {
                self.with_run(|me, run| {
                    let board = run.board;
                    let (nb, tray, cleared) = match run.mode {
                        Mode::Daily => second_breath(&board, &mut me.daily_rng),
                        Mode::Zen => second_breath(&board, &mut me.zen_rng),
                    };
                    run.board = nb;
                    run.tray = tray;
                    run.revive_used = true;
                    run.revive_offer = false;
                    me.sound("bomb");
                    let cells: Vec<Value> = cleared.iter().map(|&(r, c)| json!([r, c])).collect();
                    me.ev(json!({"t":"clear","cells":cells,"label":"SECOND BREATH!","sub":"Courtyard Cleared","priority":3,
                        "color":-1,"colorHex":"#FF6B35","perfect":false,"kind":"bomb","cr":4,"cc":4,"rows":[],"cols":[]}));
                    me.notice("Center courtyard cleared — breathe easy");
                });
            }
            "bomb" | "lightning" | "prism" | "hammer" => {
                let p = purpose.clone();
                self.with_run(|me, run| {
                    let (tool, label, sub, icon) = match p.as_str() {
                        "bomb" => {
                            run.charges.bomb += 1;
                            (
                                Tool::Bomb,
                                "+1 Bomb Blast Ready!",
                                "Tap any block cluster to blast 3×3",
                                "+1 💣",
                            )
                        }
                        "lightning" => {
                            run.charges.lightning += 1;
                            (
                                Tool::LightningRow,
                                "+1 Lightning Ray Ready!",
                                "Tap a row or toggle to column",
                                "+1 ⚡",
                            )
                        }
                        "prism" => {
                            run.charges.prism += 1;
                            (
                                Tool::Prism,
                                "+1 Rainbow Prism Ready!",
                                "Tap board for a 9-cell star blast",
                                "+1 🌈",
                            )
                        }
                        _ => {
                            run.charges.hammer += 1;
                            (
                                Tool::Hammer,
                                "+1 Stone Hammer Ready!",
                                "Tap any single stone to shatter",
                                "+1 🔨",
                            )
                        }
                    };
                    run.tool = tool;
                    me.sound("coins");
                    me.celebrate("unlock", label, sub, icon);
                });
            }
            "undo" => self.with_run(|me, run| {
                me.exec_undo(run);
            }),
            "hint" => self.with_run(|me, run| {
                me.exec_hint(run);
            }),
            "refresh" => self.with_run(|me, run| {
                me.exec_refresh(run);
            }),
            "watch_diamonds" => {
                let (granted, cooldown) = self.profile.claim_ladder(now);
                if granted > 0 {
                    let (_, _, next, _) = self.profile.ladder_status(now);
                    self.sound("diamonds");
                    let sub = if cooldown {
                        "3/3 Ladder Complete! Next cycle resets in 60 min".to_string()
                    } else {
                        format!("Next ladder ad awards +{} 💎", next)
                    };
                    self.celebrate(
                        "diamonds",
                        &format!("+{} Diamonds Claimed!", granted),
                        &sub,
                        &format!("+{} 💎", granted),
                    );
                }
            }
            p if coin_ad_wallet(p).is_some() => {
                let game = coin_ad_wallet(p).unwrap_or(crate::wallet::MAIN);
                let n = crate::wallet::price(game, REWARDED_COIN_PACK);
                self.profile.coin_ad_at_ms = now;
                self.profile.add_coins(game, n);
                self.sound("coins");
                self.celebrate(
                    "coins",
                    "Coins Added!",
                    "Spend them in this game's shop",
                    &format!("+{} coins", n),
                );
            }
            "watch_coins" => {
                self.profile.coin_ad_at_ms = now;
                self.profile.coins += REWARDED_COIN_PACK;
                self.sound("coins");
                self.celebrate(
                    "coins",
                    "Coins Added!",
                    "Spend them in the shop",
                    &format!("+{} 🪙", REWARDED_COIN_PACK),
                );
            }
            "double_run_rewards" => {
                let mut add: Option<(i64, i64)> = None;
                if let (Some(snap), Some(run)) = (self.snapshot.as_mut(), self.run.as_mut()) {
                    if !run.double_claimed {
                        let c = snap.coins.max(25);
                        let d = snap.diamonds;
                        run.double_claimed = true;
                        snap.coins += c;
                        snap.diamonds += d;
                        add = Some((c, d));
                    }
                }
                if let Some((c, d)) = add {
                    self.profile.coins += c;
                    self.profile.diamonds += d;
                    self.sound("coins");
                    self.celebrate(
                        "coins",
                        "2× Session Rewards!",
                        "Doubled coins & diamonds added to wallet",
                        &format!(
                            "+{} 🪙{}",
                            c,
                            if d > 0 {
                                format!(" +{} 💎", d)
                            } else {
                                String::new()
                            }
                        ),
                    );
                }
            }
            p if p.starts_with("double_task:") => {
                let id = p.trim_start_matches("double_task:").to_string();
                self.claim_any(&id, 2);
            }
            p if p.starts_with("trial:") => {
                let parts: Vec<&str> = p.split(':').collect();
                if parts.len() == 3 {
                    if let Some(item) = catalog().find_item(parts[1], parts[2]) {
                        let rarity = item.rarity.clone();
                        let hours = trial_duration_ms(&rarity) / 3_600_000;
                        self.profile
                            .grant_trial(parts[1], parts[2], &rarity, now, None);
                        self.sound("diamonds");
                        self.celebrate(
                            "unlock",
                            &format!("{}h Trial Activated!", hours),
                            "Equipped immediately — unlock permanently anytime",
                            &format!("{}h Trial", hours),
                        );
                    }
                }
            }
            _ => {}
        }
    }

    // ------------------------------------------------------------ shop / settings

    fn buy(&mut self, category: &str, id: &str, currency: &str) {
        let item = match catalog().find_item(category, id) {
            Some(i) => i.clone(),
            None => return,
        };
        if self.profile.is_owned(category, id) {
            return;
        }
        if currency == "coins" {
            let cost = item.coin_cost.unwrap_or(0);
            if cost <= 0 || self.profile.coins < cost {
                self.sound("soft");
                return;
            }
            self.profile.coins -= cost;
            self.profile.unlock_permanently(category, id);
            self.sound("coins");
            self.celebrate(
                "coins",
                &format!("{} Unlocked!", item.name),
                "Permanent unlock equipped",
                &format!("-{} 🪙", cost),
            );
        } else {
            let cost = item.diamond_cost.unwrap_or(0);
            if cost <= 0 || self.profile.diamonds < cost {
                self.sound("soft");
                return;
            }
            self.profile.diamonds -= cost;
            self.profile.unlock_permanently(category, id);
            self.sound("diamonds");
            self.celebrate(
                "diamonds",
                &format!("{} Owned Forever!", item.name),
                "Permanent Diamond unlock — never expires",
                &format!("-{} 💎", cost),
            );
        }
    }

    fn update_settings(&mut self, patch: &Value) {
        let mut cur =
            serde_json::to_value(&self.profile.settings).unwrap_or(Value::Object(Map::new()));
        if let (Some(c), Some(p)) = (cur.as_object_mut(), patch.as_object()) {
            for (k, v) in p {
                c.insert(k.clone(), v.clone());
            }
        }
        if let Ok(st) = serde_json::from_value(cur) {
            self.profile.settings = st;
        }
        if let Some(b) = patch.get("soundEnabled").and_then(|x| x.as_bool()) {
            self.profile.sound_enabled = b;
        }
    }

    // ------------------------------------------------------------ view model

    // ------------------------------------------------------------ Chess

    /// Interstitial only when a FINISHED match is left for a new match / the menu (never mid-game).
    fn chess_break_ad(&mut self) {
        if self.chess.finished()
            && self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS
        {
            self.profile.last_interstitial_at_ms = self.now;
            self.ev(json!({"t":"interstitial","reason":"Chess · between matches"}));
        }
    }

    fn cmd_chess(&mut self, cmd: &str, args: &Value) {
        let now = self.now;
        if cmd != "setup" && cmd != "open" {
            self.chess.tick(now);
        }
        match cmd {
            "open" => {
                self.screen = Screen::Chess;
                self.run = None;
                self.snapshot = None;
            }
            "setup" => {
                self.chess_break_ad();
                let color = i(args, "color");
                let human_white = match color {
                    0 => true,
                    1 => false,
                    _ => (now / 7) % 2 == 0,
                };
                let name = |k: &str, d: &str| {
                    let n = s(args, k).trim().chars().take(14).collect::<String>();
                    if n.is_empty() {
                        d.to_string()
                    } else {
                        n
                    }
                };
                let mode = i(args, "mode").clamp(0, 2) as u8;
                let mut names = [name("nameW", "White"), name("nameB", "Black")];
                if mode == 0 {
                    names = if human_white {
                        ["You".into(), "Bot".into()]
                    } else {
                        ["Bot".into(), "You".into()]
                    };
                }
                let cfg = MatchConfig {
                    mode,
                    human_white,
                    level: i(args, "level").clamp(0, 4) as u8,
                    base_ms: i(args, "baseMin").clamp(0, 60) * 60_000,
                    inc_ms: i(args, "incSec").clamp(0, 30) * 1000,
                    names,
                    casual_undo: mode == 1
                        && args
                            .get("casualUndo")
                            .and_then(|x| x.as_bool())
                            .unwrap_or(false),
                    hide_board: args
                        .get("hideBoard")
                        .and_then(|x| x.as_bool())
                        .unwrap_or(false),
                    auto_flip: args
                        .get("autoFlip")
                        .and_then(|x| x.as_bool())
                        .unwrap_or(false),
                };
                self.chess.new_match(cfg, now);
                self.screen = Screen::Chess;
                self.sound("start");
            }
            "play" => {
                let uci = s(args, "uci").to_string();
                match self.chess.play(&uci, now) {
                    Ok(pl) => {
                        self.ev(json!({"t":"chess_move","uci":uci,"san":pl.san,"capture":pl.capture,"check":pl.check,"castle":pl.castle,"promo":pl.promo}));
                        self.sound(if self.chess.finished() {
                            "ch_end"
                        } else if pl.check {
                            "ch_check"
                        } else if pl.capture {
                            "ch_capture"
                        } else {
                            "ch_move"
                        });
                        self.haptic(if pl.capture || pl.check {
                            "heavy"
                        } else {
                            "light"
                        });
                        if self.chess.finished() {
                            self.ev(json!({"t":"chess_end"}));
                        }
                    }
                    Err(_) => self.sound("soft"),
                }
            }
            "tick" => {
                if self.chess.finished() && self.chess.reason.starts_with("timeout") {
                    self.ev(json!({"t":"chess_end"}));
                    self.sound("ch_end");
                }
            }
            "resign" => {
                self.chess.resign(
                    args.get("white")
                        .and_then(|x| x.as_bool())
                        .unwrap_or(self.chess.pos.white),
                    now,
                );
                if self.chess.finished() {
                    self.ev(json!({"t":"chess_end"}));
                    self.sound("ch_end");
                }
            }
            "draw_offer" => self.chess.offer_draw(
                args.get("white")
                    .and_then(|x| x.as_bool())
                    .unwrap_or(self.chess.pos.white),
            ),
            "draw_accept" => {
                if self.chess.accept_draw(
                    args.get("white")
                        .and_then(|x| x.as_bool())
                        .unwrap_or(self.chess.pos.white),
                    now,
                ) {
                    self.ev(json!({"t":"chess_end"}));
                    self.sound("ch_end");
                }
            }
            "draw_reject" => self.chess.reject_draw(),
            "claim" => {
                if self.chess.claim_draw(now) {
                    self.ev(json!({"t":"chess_end"}));
                    self.sound("ch_end");
                } else {
                    self.notice("No draw can be claimed now");
                }
            }
            "abandon" => {
                self.chess.abandon(
                    args.get("white").and_then(|x| x.as_bool()).unwrap_or(false),
                    now,
                );
                if self.chess.finished() {
                    self.ev(json!({"t":"chess_end"}));
                }
            }
            "undo" => {
                let plies = if self.chess.cfg.mode == 0 { 2 } else { 1 };
                if !self.chess.undo(plies) {
                    self.notice("Undo is not available");
                }
            }
            "rematch" => {
                self.chess_break_ad();
                let mut cfg = self.chess.cfg.clone();
                cfg.human_white = !cfg.human_white;
                cfg.names.swap(0, 1);
                self.chess.new_match(cfg, now);
                self.sound("start");
            }
            "menu" | "leave" => {
                self.chess_break_ad();
                if cmd == "leave" {
                    self.screen = Screen::Title;
                }
                if self.chess.finished()
                    || args.get("end").and_then(|x| x.as_bool()).unwrap_or(false)
                {
                    self.chess.active = false;
                }
            }
            "settings" => {
                let p = args.get("patch").unwrap_or(&Value::Null);
                let st = &mut self.chess.settings;
                let num =
                    |k: &str, m: u32| p.get(k).and_then(|x| x.as_u64()).map(|v| (v as u32) % m);
                if let Some(v) = num("theme", crate::games::chess::game::THEMES) {
                    st.theme = v;
                }
                if let Some(v) = num("pieces", crate::games::chess::game::PIECE_SETS) {
                    st.pieces = v;
                }
                if let Some(v) = num("stickerWhite", crate::games::chess::game::STICKERS) {
                    st.sticker_white = v;
                }
                if let Some(v) = num("stickerBlack", crate::games::chess::game::STICKERS) {
                    st.sticker_black = v;
                }
                for (k, slot) in [
                    ("sound", 0),
                    ("haptics", 1),
                    ("reducedMotion", 2),
                    ("showHints", 3),
                ] {
                    if let Some(v) = p.get(k).and_then(|x| x.as_bool()) {
                        match slot {
                            0 => st.sound = v,
                            1 => st.haptics = v,
                            2 => st.reduced_motion = v,
                            _ => st.show_hints = v,
                        }
                    }
                }
            }
            _ => self.notice("Unknown command"),
        }
    }

    // ------------------------------------------------------------ Number Merge

    fn nm_seed(&self) -> u32 {
        (self.now as u64 ^ (self.now as u64 >> 29)) as u32
            ^ self.nm.merges.wrapping_mul(0x9e37_79b1)
            ^ 0x4e4d_0002
    }

    fn nm_fx(&mut self, kind: &str, st: &Settled, extra: Value) {
        let labels: Vec<String> = st
            .before
            .iter()
            .map(|&v| crate::games::number_merge::format::format_value(v))
            .collect();
        let falls: Vec<Value> = st.falls.iter().map(|f| json!([f.0, f.1])).collect();
        let spawns: Vec<Value> = st.spawns.iter().map(|s| json!([s.0, s.2])).collect();
        self.ev(json!({"t":"nm_fx","kind":kind,"before":st.before,"beforeLabels":labels,"falls":falls,"spawns":spawns,
            "removed":st.removed,"extra":extra}));
    }

    /// Interstitial only at a natural break (after a merge resolved). Record blocks >= 1000 always
    /// trigger one; otherwise the app-wide 15 minute cadence applies.
    fn nm_interstitial(&mut self, record_block: bool) {
        if record_block
            || self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS
        {
            self.profile.last_interstitial_at_ms = self.now;
            self.ev(json!({"t":"interstitial","reason": if record_block {"Number Merge · new biggest block"} else {"Number Merge · 15 minute break"}}));
        }
    }

    fn nm_after_commit(&mut self, c: &Commit, path: &[usize]) {
        self.nm_fx("merge", &c.settled, json!({"path":path,"anchor":c.anchor,"value":c.value,"size":c.size,"gained":c.gained,"newMax":c.new_max}));
        self.ev(json!({"t":"sound","n":"nm_merge","v":c.size}));
        self.haptic(if c.size >= 6 { "heavy" } else { "light" });
        if c.new_max && c.value >= 16 {
            self.ev(json!({"t":"nm_newmax"}));
        }
        for &t in &c.targets {
            self.ev(json!({"t":"nm_target","value":t,"label":crate::games::number_merge::format::format_value(t)}));
            self.sound("nm_target");
        }
        if let Some(s) = &c.suffix_intro {
            self.notice(&format!("New unit unlocked: {}", s));
        }
        if c.over {
            self.sound("g_over");
            self.ev(json!({"t":"nm_over"}));
        }
        let record = c.new_max && c.value >= BIG_BLOCK_INTERSTITIAL_MIN;
        self.nm_interstitial(record);
    }

    fn cmd_nm(&mut self, cmd: &str, args: &Value) {
        match cmd {
            "open" => {
                self.screen = Screen::NumberMerge;
                self.run = None;
                self.snapshot = None;
                if self.profile.last_interstitial_at_ms == 0 {
                    self.profile.last_interstitial_at_ms = self.now;
                }
            }
            "new" => {
                let seed = self.nm_seed();
                self.nm.new_game(seed);
                self.screen = Screen::NumberMerge;
                self.sound("start");
            }
            "reset_all" => {
                let seed = self.nm_seed();
                self.nm.reset_all(seed);
                self.screen = Screen::NumberMerge;
                self.sound("start");
            }
            "commit" => {
                let path: Vec<usize> = args
                    .get("path")
                    .and_then(|p| p.as_array())
                    .map(|a| {
                        a.iter()
                            .filter_map(|x| x.as_u64())
                            .map(|x| x as usize)
                            .collect()
                    })
                    .unwrap_or_default();
                match self.nm.commit(&path) {
                    Ok(c) => self.nm_after_commit(&c, &path),
                    Err(_) => self.sound("soft"),
                }
            }
            "undo" => {
                if !self.nm.can_undo() {
                    self.sound("soft");
                } else if self.nm.charges.undo > 0 {
                    self.nm.charges.undo -= 1;
                    self.nm_do_undo();
                } else {
                    self.request_nm_ad("nm_undo");
                }
            }
            "hint" => {
                if self.nm.over {
                    return;
                }
                if self.nm.charges.hint > 0 {
                    self.nm.charges.hint -= 1;
                    self.nm.find_hint();
                    self.sound("tap");
                } else {
                    self.request_nm_ad("nm_hint");
                }
            }
            // Multiplayer extra life (a room friend allowed it; the client then runs the rewarded ad).
            "life" => {
                if self.nm.over {
                    self.request_nm_ad("nm_life");
                }
            }
            "shuffle" => {
                if self.nm.charges.shuffle > 0 {
                    self.nm.charges.shuffle -= 1;
                    self.nm_do_shuffle();
                } else {
                    self.request_nm_ad("nm_shuffle");
                }
            }
            "tool" => {
                let kind = s(args, "kind").to_string();
                let have = match kind.as_str() {
                    "remove" => self.nm.charges.remove,
                    "bomb" => self.nm.charges.bomb,
                    "swap2" => self.nm.charges.swap2,
                    "swap4" => self.nm.charges.swap4,
                    _ => return,
                };
                if self.nm.over {
                    return;
                }
                if have > 0 {
                    self.nm.tool = if self.nm.tool == kind {
                        String::new()
                    } else {
                        kind
                    };
                    self.sound("tap");
                } else {
                    self.request_nm_ad(&format!("nm_{}", kind));
                }
            }
            "tap" => {
                let cell = i(args, "cell");
                if cell < 0 || cell as usize >= nmb::CELLS {
                    return;
                }
                let cell = cell as usize;
                let tool = self.nm.tool.clone();
                if tool == "swap2" || tool == "swap4" {
                    self.nm_swap_tap(&tool, cell);
                    return;
                }
                let cells: Vec<usize> = match tool.as_str() {
                    "remove" => vec![cell],
                    "bomb" => std::iter::once(cell).chain(nmb::neighbors(cell)).collect(),
                    _ => return,
                };
                if let Some(st) = self.nm.remove_cells(&cells) {
                    if tool == "remove" {
                        self.nm.charges.remove -= 1;
                    } else {
                        self.nm.charges.bomb -= 1;
                    }
                    self.nm.tool.clear();
                    self.nm_fx(&tool, &st, json!({"cell":cell}));
                    self.sound(if tool == "bomb" { "bomb" } else { "hammer" });
                    self.haptic("heavy");
                    if self.nm.over {
                        self.ev(json!({"t":"nm_over"}));
                    }
                }
            }
            "cancel_tool" => {
                self.nm.tool.clear();
                self.nm.sel.clear();
            }
            "cancel_ad" => self.pending_ad = None,
            "settings" => {
                let p = args.get("patch").unwrap_or(&Value::Null);
                let st = &mut self.nm.settings;
                let num =
                    |k: &str, m: u32| p.get(k).and_then(|x| x.as_u64()).map(|v| (v as u32) % m);
                if let Some(v) = num("theme", crate::games::number_merge::THEMES) {
                    st.theme = v;
                }
                if let Some(v) = num("palette", crate::games::number_merge::PALETTES) {
                    st.palette = v;
                }
                if let Some(v) = num("sticker", crate::games::number_merge::STICKERS) {
                    st.sticker = v;
                }
                if let Some(v) = num("effect", crate::games::number_merge::EFFECTS) {
                    st.effect = v;
                }
                if let Some(v) = p.get("sound").and_then(|x| x.as_bool()) {
                    st.sound = v;
                }
                if let Some(v) = p.get("haptics").and_then(|x| x.as_bool()) {
                    st.haptics = v;
                }
                if let Some(v) = p.get("reducedMotion").and_then(|x| x.as_bool()) {
                    st.reduced_motion = v;
                }
            }
            _ => self.notice("Unknown command"),
        }
    }

    fn nm_swap_tap(&mut self, tool: &str, cell: usize) {
        let need = if tool == "swap2" { 2 } else { 4 };
        if let Some(p) = self.nm.sel.iter().position(|&c| c == cell) {
            self.nm.sel.remove(p);
            self.sound("tap");
            return;
        }
        if need == 2 && self.nm.sel.len() == 1 && !nmb::adjacent(self.nm.sel[0], cell) {
            self.nm.sel.clear(); // second tile must touch the first: restart the pair from this tile
        }
        self.nm.sel.push(cell);
        self.sound("tap");
        if self.nm.sel.len() < need {
            return;
        }
        let cells = self.nm.sel.clone();
        let before = self.nm.board.clone();
        match self.nm.swap_cells(&cells) {
            Some(moves) => {
                if tool == "swap2" {
                    self.nm.charges.swap2 -= 1;
                } else {
                    self.nm.charges.swap4 -= 1;
                }
                self.nm.tool.clear();
                self.nm.sel.clear();
                let st = Settled {
                    before,
                    falls: moves.iter().map(|m| (m.0, m.1, 0)).collect(),
                    ..Default::default()
                };
                self.nm_fx("swap", &st, json!({"cells": cells}));
                self.sound("refresh");
                self.haptic("light");
                if self.nm.over {
                    self.ev(json!({"t":"nm_over"}));
                }
            }
            None => {
                self.nm.sel.clear();
                self.notice("Those tiles are already equal – pick different ones");
            }
        }
    }

    /// Spend diamonds on extra tool uses (100 💎 = 1 use, 200 💎 = 2 uses) instead of watching an ad.
    /// Friends-room bets (host-chosen stake). Zero-sum between phones: the only way coins/diamonds
    /// come back is `settle`, capped by what was staked × max players.
    fn room_stake(&mut self, cmd: &str, args: &Value) {
        const MAX_COINS: i64 = 500;
        const MAX_DIAMONDS: i64 = 10;
        const MAX_PLAYERS: i64 = 150;
        match cmd {
            "lock" => {
                let c = i(args, "coins").clamp(0, MAX_COINS);
                let d = i(args, "diamonds").clamp(0, MAX_DIAMONDS);
                if self.escrow != (0, 0) || (c == 0 && d == 0) {
                    return;
                }
                if self.profile.coins < c || self.profile.diamonds < d {
                    self.notice("Not enough coins/diamonds for this stake");
                    self.sound("soft");
                    return;
                }
                self.profile.coins -= c;
                self.profile.diamonds -= d;
                self.escrow = (c, d);
                self.notice(&format!("Stake locked: {} 🪙 {} 💎", c, d));
            }
            "refund" => {
                self.profile.coins += self.escrow.0;
                self.profile.diamonds += self.escrow.1;
                if self.escrow != (0, 0) {
                    self.notice("Stake refunded");
                }
                self.escrow = (0, 0);
            }
            "settle" => {
                let (ec, ed) = self.escrow;
                if (ec, ed) == (0, 0) {
                    return;
                }
                let c = i(args, "coins").clamp(0, ec * MAX_PLAYERS);
                let d = i(args, "diamonds").clamp(0, ed * MAX_PLAYERS);
                self.profile.coins += c;
                self.profile.diamonds += d;
                self.escrow = (0, 0);
                self.sound("diamonds");
                self.notice(&format!("🏆 You won the pot: +{} 🪙 +{} 💎", c, d));
            }
            "forfeit" => {
                if self.escrow != (0, 0) {
                    self.notice("Stake lost");
                }
                self.escrow = (0, 0);
            }
            _ => {}
        }
    }

    fn buy_tool(&mut self, args: &Value) {
        let purpose = s(args, "purpose").to_string();
        let qty = i(args, "qty").clamp(1, 2);
        let cost = TOOL_DIAMOND_PRICE * qty;
        if self.profile.diamonds < cost {
            self.notice(&format!(
                "Need {} 💎 (you have {})",
                cost, self.profile.diamonds
            ));
            self.sound("soft");
            return;
        }
        let q = qty as u32;
        let ok = match purpose.as_str() {
            "nm_undo" => {
                self.nm.charges.undo += q;
                true
            }
            "nm_hint" => {
                self.nm.charges.hint += q;
                true
            }
            "nm_shuffle" => {
                self.nm.charges.shuffle += q;
                true
            }
            "nm_remove" => {
                self.nm.charges.remove += q;
                true
            }
            "nm_bomb" => {
                self.nm.charges.bomb += q;
                true
            }
            "nm_swap2" => {
                self.nm.charges.swap2 += q;
                true
            }
            "nm_swap4" => {
                self.nm.charges.swap4 += q;
                true
            }
            "2048_undo" => {
                self.g2048.undo_charges += q;
                true
            }
            "2048_hint" => {
                self.g2048.hint_charges += q;
                true
            }
            _ => false,
        };
        if !ok {
            return;
        }
        self.profile.diamonds -= cost;
        self.pending_ad = None;
        self.sound("coins");
        self.notice(&format!("+{} use(s) added  (−{} 💎)", qty, cost));
    }

    fn nm_do_undo(&mut self) {
        let before = self.nm.board.clone();
        if self.nm.undo_move() {
            let st = Settled {
                before,
                ..Default::default()
            };
            self.nm_fx("undo", &st, json!({}));
            self.sound("g_undo");
        }
    }

    fn nm_do_shuffle(&mut self) {
        let before = self.nm.board.clone();
        self.nm.shuffle();
        let st = Settled {
            before,
            ..Default::default()
        };
        self.nm_fx("shuffle", &st, json!({}));
        self.sound("refresh");
        if self.nm.over {
            self.notice("No groups possible even after shuffle");
        }
    }

    fn request_nm_ad(&mut self, purpose: &str) {
        self.sound("tap");
        self.pending_ad = Some(purpose.to_string());
        self.ad_request(purpose);
    }

    /// Only after a verified reward for a pending ad.
    fn grant_nm(&mut self, what: &str) {
        match what {
            "undo" => self.nm_do_undo(),
            "hint" => {
                self.nm.find_hint();
                self.sound("coins");
            }
            "shuffle" => self.nm_do_shuffle(),
            "life" => {
                let before = self.nm.board.clone();
                self.nm.revive();
                let st = Settled {
                    before,
                    ..Default::default()
                };
                self.nm_fx("shuffle", &st, json!({}));
                self.sound("refresh");
            }
            "remove" => {
                self.nm.charges.remove += 1;
                self.nm.tool = "remove".into();
                self.sound("coins");
            }
            "swap2" | "swap4" => {
                if what == "swap2" {
                    self.nm.charges.swap2 += 1;
                } else {
                    self.nm.charges.swap4 += 1;
                }
                self.nm.tool = what.into();
                self.nm.sel.clear();
                self.sound("coins");
            }
            "bomb" => {
                self.nm.charges.bomb += 1;
                self.nm.tool = "bomb".into();
                self.sound("coins");
            }
            _ => {}
        }
    }

    // ------------------------------------------------------------ 2048

    fn cmd_2048(&mut self, cmd: &str, args: &Value) {
        match cmd {
            "open" => {
                self.screen = Screen::Game2048;
                self.run = None;
                self.snapshot = None;
            }
            "new" => {
                let was_over = self.g2048.over;
                if was_over {
                    self.g2048_rounds_since_ad += 1;
                }
                let seed = (self.now as u64 ^ (self.now as u64 >> 29)) as u32
                    ^ self.g2048.moves.wrapping_mul(0x9e37_79b1)
                    ^ 0x2048_0001;
                self.g2048.new_game(seed);
                self.g2048_hint = None;
                self.screen = Screen::Game2048;
                self.sound("start");
                // Interstitial: only at a natural stop (new game after Game Over), never forced.
                if was_over
                    && self.g2048_rounds_since_ad >= G2048_INTERSTITIAL_MIN_ROUNDS
                    && self.now - self.profile.last_interstitial_at_ms
                        >= G2048_INTERSTITIAL_COOLDOWN_MS
                {
                    self.g2048_rounds_since_ad = 0;
                    self.profile.last_interstitial_at_ms = self.now;
                    self.ev(json!({"t":"interstitial","reason":"2048 Round Break"}));
                }
            }
            "move" => {
                self.g2048_hint = None;
                let Some(dir) = Dir::from_i64(i(args, "dir")) else {
                    return;
                };
                if let Some(r) = self.g2048.step(dir) {
                    let moves: Vec<Value> = r
                        .outcome
                        .moves
                        .iter()
                        .map(|m| json!([m.from, m.to, m.value]))
                        .collect();
                    let merged: Vec<Value> =
                        r.outcome.merged.iter().map(|m| json!([m.0, m.1])).collect();
                    let big = r.outcome.merged.iter().map(|m| m.1).max().unwrap_or(0);
                    self.ev(json!({"t":"g2048_move","moves":moves,"merged":merged,
                        "spawn": r.spawned.map(|(c, v)| json!([c, v])), "gained": r.outcome.gained, "big": big}));
                    if r.won {
                        self.sound("g_win");
                        self.haptic("success");
                        self.ev(json!({"t":"g2048_win"}));
                    } else if r.over {
                        self.sound("g_over");
                        self.haptic("error");
                        self.ev(json!({"t":"g2048_over"}));
                    } else if !r.outcome.merged.is_empty() {
                        self.sound(if big >= 128 { "g_big" } else { "g_merge" });
                        self.haptic(if big >= 128 { "heavy" } else { "light" });
                    } else {
                        self.sound("g_move");
                    }
                }
            }
            "undo" => {
                if !self.g2048.can_undo() {
                    self.sound("soft");
                    return;
                }
                if self.g2048.undo_charges > 0 {
                    self.g2048.undo_charges -= 1;
                    self.g2048.undo_move();
                    self.g2048_hint = None;
                    self.sound("g_undo");
                } else {
                    self.request_2048_ad("2048_undo");
                }
            }
            "hint" => {
                if self.g2048.over || self.g2048.won_pending {
                    return;
                }
                if self.g2048.hint_charges > 0 {
                    self.g2048.hint_charges -= 1;
                    self.g2048_hint = self.g2048.best_direction().map(|d| d.as_i64());
                    self.sound("tap");
                } else {
                    self.request_2048_ad("2048_hint");
                }
            }
            "revive" => {
                if self.g2048.over && self.g2048.revives_left() > 0 {
                    self.request_2048_ad("2048_revive");
                } else {
                    self.sound("soft");
                }
            }
            "continue" => {
                self.g2048.continue_playing();
                self.sound("tap");
            }
            "settings" => {
                let p = args.get("patch").unwrap_or(&Value::Null);
                let st = &mut self.g2048.settings;
                if let Some(v) = p.get("theme").and_then(|x| x.as_u64()) {
                    st.theme = (v as u32) % crate::games::game_2048::THEME_COUNT;
                }
                if let Some(v) = p.get("sound").and_then(|x| x.as_bool()) {
                    st.sound = v;
                }
                if let Some(v) = p.get("haptics").and_then(|x| x.as_bool()) {
                    st.haptics = v;
                }
                if let Some(v) = p.get("reducedMotion").and_then(|x| x.as_bool()) {
                    st.reduced_motion = v;
                }
            }
            "cancel_ad" => self.pending_ad = None,
            _ => self.notice("Unknown command"),
        }
    }

    fn request_2048_ad(&mut self, purpose: &str) {
        self.sound("tap");
        self.pending_ad = Some(purpose.to_string());
        self.ad_request(purpose);
    }

    /// Called only after a verified reward callback for a pending 2048 rewarded ad.
    fn grant_2048(&mut self, what: &str) {
        match what {
            "undo" => {
                if self.g2048.undo_move() {
                    self.sound("g_undo");
                    self.g2048_hint = None;
                }
            }
            "hint" => {
                self.g2048_hint = self.g2048.best_direction().map(|d| d.as_i64());
                self.sound("coins");
            }
            "revive" => {
                if self.g2048.revive() {
                    self.g2048_hint = None;
                    self.sound("bomb");
                    self.notice("Extra life! Smallest tiles cleared");
                }
            }
            _ => {}
        }
    }

    fn view(&self) -> Value {
        let (can_watch, step, next_reward, cd) = self.profile.ladder_status(self.now);
        let profile = serde_json::to_value(&self.profile).unwrap_or(Value::Null);
        let run = self.run.as_ref().map(|r| {
            let mut board: Vec<i32> = Vec::with_capacity(81);
            for row in r.board.iter() {
                for c in row.iter() {
                    board.push(if c.filled { c.color as i32 + 1 + if c.blossom { 10 } else { 0 } } else { 0 });
                }
            }
            let all = shapes();
            let tray: Vec<Value> = r
                .tray
                .iter()
                .map(|t| {
                    let sh = &all[t.shape];
                    json!({"cells":sh.cells,"rows":sh.rows,"cols":sh.cols,"color":t.color,"used":t.used,"name":sh.name})
                })
                .collect();
            json!({
                "mode": r.mode.as_str(), "board": board, "tray": tray,
                "score": r.score, "streak": r.streak, "maxStreak": r.max_streak, "lines": r.lines,
                "runCoins": r.run_coins, "runDiamonds": r.run_diamonds, "moves": r.moves,
                "blossomTarget": r.blossom_target, "blossoms": r.blossoms,
                "remainingBlossoms": count_blossoms(&r.board),
                "charges": {"undo":r.charges.undo,"hint":r.charges.hint,"bomb":r.charges.bomb,
                            "lightning":r.charges.lightning,"prism":r.charges.prism,"hammer":r.charges.hammer,"refresh":r.charges.refresh},
                "tool": r.tool.as_str(), "reviveUsed": r.revive_used, "reviveOffer": r.revive_offer,
                "doubleClaimed": r.double_claimed, "canUndo": !r.undo.is_empty(),
                "hint": r.hint.as_ref().map(|h| json!({"piece":h.piece,"row":h.row,"col":h.col})),
            })
        });
        let snap = self.snapshot.as_ref().map(|x| {
            json!({"mode":x.mode.as_str(),"victory":x.victory,"score":x.score,"best":x.best,"newBest":x.new_best,
                   "lines":x.lines,"maxStreak":x.max_streak,"coins":x.coins,"diamonds":x.diamonds,
                   "blossoms":x.blossoms,"blossomTarget":x.blossom_target,"moves":x.moves})
        });
        let mut g2048_view = self.g2048.view();
        g2048_view["hint"] = self.g2048_hint.map_or(Value::Null, |d| json!(d));
        json!({
            "screen": match self.screen { Screen::Aero=>"aero", Screen::Title=>"title", Screen::Playing=>"playing", Screen::GameOver=>"gameover", Screen::Game2048=>"g2048", Screen::NumberMerge=>"nm", Screen::Chess=>"chess" },
            "chess": self.chess.view(self.now),
            "aero": self.aero_view(),
            "nm": self.nm.view(),
            "g2048": g2048_view,
            "profile": profile,
            "tbHints": self.ext.hint_left.get("local").copied().unwrap_or(0),
            "walletRates": crate::wallet::RATES.iter().map(|(k, r)| (k.to_string(), json!(r))).collect::<serde_json::Map<_, _>>(),
            "roomEscrow": [self.escrow.0, self.escrow.1],
            "x": self.ext_view(),
            "derived": {
                "ladder": {"canWatch":can_watch,"step":step,"nextReward":next_reward,"cooldownMs":cd},
                "loginCanClaim": self.profile.can_claim_login(self.now, &self.date),
                "today": self.date,
                "dailyDone": self.profile.last_daily_completed_date.as_deref() == Some(self.date.as_str()),
                "trialLeft": self.profile.active_trials.iter().map(|(k,&v)| (k.clone(), json!((v-self.now).max(0)))).collect::<Map<String,Value>>(),
                "ladderRewards": self.profile.milestone_ladders.iter().map(|l| {
                    let (c, d) = Profile::ladder_rewards(l);
                    (l.id.clone(), json!([c, d]))
                }).collect::<Map<String,Value>>(),
            },
            "run": run, "snapshot": snap, "events": self.events,
        })
    }
}

// ---------------------------------------------------------------- AeroFlock Arena
impl Session {
    fn aero_view(&self) -> Value {
        json!({
            "save": serde_json::to_value(&self.aero).unwrap_or(Value::Null),
            "last": self.aero_last,
            "doubleOk": self.aero_double_ok,
            "cat": aeroflock::catalog_json(),
            "running": self.aero_run.as_ref().map_or(false, |r| !r.over),
        })
    }

    fn cmd_aero(&mut self, cmd: &str, args: &Value) {
        match cmd {
            "open" => {
                self.screen = Screen::Aero;
                self.run = None;
                self.snapshot = None;
                if self.profile.last_interstitial_at_ms == 0 {
                    self.profile.last_interstitial_at_ms = self.now;
                }
            }
            "start" => {
                let seed = if i(args, "seed") != 0 {
                    i(args, "seed") as u32
                } else {
                    (self.now as u64 ^ (self.now as u64 >> 32)) as u32 ^ 0xaef0
                };
                let mut run = AeroRun::new(&self.aero, seed);
                if let Some(g) = args.get("grace").and_then(|v| v.as_f64()) {
                    run.set_grace(g);
                }
                self.aero_run = Some(run);
                self.aero_last = None;
                self.aero_double_ok = false;
            }
            "quit" => {
                self.aero_run = None;
            }
            "finish" => self.aero_finish(),
            "break" => {
                if self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
                    self.profile.last_interstitial_at_ms = self.now;
                    self.ev(json!({"t":"interstitial","reason":"AeroFlock · results"}));
                }
            }
            "buy" => self.aero_buy(s(args, "kind"), s(args, "id")),
            "equip" => {
                let id = s(args, "id").to_string();
                match s(args, "kind") {
                    "bird" if self.aero.birds.contains(&id) => self.aero.bird = id,
                    "skin" if self.aero.skins.contains(&id) => self.aero.skin = id,
                    _ => {}
                }
                self.sound("tap");
            }
            "loadout" => {
                let slots: Vec<String> = args
                    .get("slots")
                    .and_then(|v| v.as_array())
                    .map(|a| {
                        a.iter()
                            .map(|x| x.as_str().unwrap_or("").to_string())
                            .collect()
                    })
                    .unwrap_or_default();
                let ch = s(args, "chirp").to_string();
                match aeroflock::validate_loadout(&self.aero, &slots, &ch) {
                    Ok(()) => {
                        self.aero.slots = slots;
                        self.aero.chirp = ch;
                        self.sound("tap");
                    }
                    Err(m) => {
                        self.sound("soft");
                        self.notice(&m);
                    }
                }
            }
            "revive" => {
                let ok = self
                    .aero_run
                    .as_ref()
                    .map_or(false, |r| r.over && !r.revived);
                if ok {
                    self.request_nm_ad("af_revive");
                }
            }
            "double" => {
                if self.aero_double_ok {
                    self.request_nm_ad("af_double");
                }
            }
            "cancel_ad" => self.pending_ad = None,
            // "sync": no-op that just refreshes the view/state on the UI side
            "sync" => {}
            _ => {}
        }
    }

    fn aero_buy(&mut self, kind: &str, id: &str) {
        let (c, d) = match aeroflock::price(kind, id) {
            Some(p) => p,
            None => return,
        };
        let owned = match kind {
            "bird" => self.aero.birds.iter().any(|x| x == id),
            "chirp" => self.aero.chirps.iter().any(|x| x == id),
            _ => self.aero.skins.iter().any(|x| x == id),
        };
        if owned {
            return;
        }
        // Legendary items carry only a diamond price; everything else only a coin price.
        if d > 0 {
            if self.profile.diamonds < d {
                self.sound("soft");
                self.notice("Not enough 💎");
                return;
            }
            self.profile.diamonds -= d;
        } else {
            if self.profile.pay_game("aero", c).is_none() {
                self.sound("soft");
                self.notice("Not enough coins");
                return;
            }
        }
        match kind {
            "bird" => self.aero.birds.push(id.to_string()),
            "chirp" => self.aero.chirps.push(id.to_string()),
            _ => self.aero.skins.push(id.to_string()),
        }
        self.sound(if d > 0 { "diamonds" } else { "coins" });
        self.notice("Unlocked!");
    }

    fn aero_finish(&mut self) {
        if self.aero_last.is_some() {
            return;
        }
        let (score, dist, coins, near, rushes, reward) = match self.aero_run.as_ref() {
            Some(r) if r.over => (
                r.score(),
                r.dist as i64,
                r.coins(),
                r.near_misses,
                r.rushes,
                r.reward_coins(),
            ),
            _ => return,
        };
        let new_best = score > self.aero.best_score;
        self.aero.best_score = self.aero.best_score.max(score);
        self.aero.best_dist = self.aero.best_dist.max(dist);
        self.aero.runs += 1;
        if self.aero.paid_date != self.date {
            self.aero.paid_date = self.date.clone();
            self.aero.paid_today = 0;
        }
        let pay = reward.max(0);
        self.aero.paid_today += pay;
        self.aero.total_coins += coins;
        self.profile.add_coins("aero", pay);
        self.aero_double_ok = pay > 0;
        self.aero_last = Some(json!({
            "score": score, "dist": dist, "coins": coins, "near": near, "rushes": rushes,
            "reward": pay, "newBest": new_best, "best": self.aero.best_score, "doubled": false,
        }));
        if pay > 0 {
            self.sound("coins");
        }
    }

    fn grant_aero(&mut self, what: &str) {
        match what {
            "revive" => {
                if let Some(r) = self.aero_run.as_mut() {
                    if r.revive() {
                        self.sound("celebrate");
                    }
                }
            }
            "double" => {
                if !self.aero_double_ok {
                    return;
                }
                let pay = self
                    .aero_last
                    .as_ref()
                    .and_then(|v| v.get("reward"))
                    .and_then(|v| v.as_i64())
                    .unwrap_or(0);
                let extra = pay.max(0);
                self.aero.paid_today += extra;
                self.profile.add_coins("aero", extra);
                self.aero_double_ok = false;
                if let Some(l) = self.aero_last.as_mut() {
                    l["reward"] = json!(pay + extra);
                    l["doubled"] = json!(true);
                }
                self.sound("coins");
            }
            _ => {}
        }
    }
}
