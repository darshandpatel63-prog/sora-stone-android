//! Session extensions: the shared-table games (`tb_*`), Bottle Flip (`bf_*`), Gravity Flip (`gf_*`),
//! per-game missions / daily challenges (`gm_*`) and the game-end mission hooks of the older games.
use super::*;
use crate::games::bottle::{self, sim::Run as BRun, BottleSave};
use crate::games::combat_arena::{
    self as combat,
    sim::{
        Config as CConfig, Guest as CGuest, Input as CInput, Mode as CMode, Run as CRun, MAX_HUMANS,
    },
    CombatSave,
};
use crate::games::gravity::{
    self,
    sim::{Input as GInput, Run as GRun},
    GravitySave,
};
use crate::games::runner::{
    self,
    sim::{Act as RAct, Config as RConfig, Mode as RMode, Run as RRun},
    RunnerSave,
};
use crate::games::table::{self, Engine, TableSave};
use crate::gmissions;

/// State owned by the extensions (kept in one struct so `Session::new` stays small).
#[derive(Default)]
pub struct Ext {
    pub tables: std::collections::HashMap<String, Box<dyn Engine>>,
    pub tdone: std::collections::BTreeSet<String>,
    /// table slots in which a hint was taken
    pub thint: std::collections::BTreeSet<String>,
    /// hints still available in each table slot
    pub hint_left: std::collections::BTreeMap<String, u32>,
    pub tsave: TableSave,
    pub bsave: BottleSave,
    pub brun: Option<BRun>,
    pub blast: Option<Value>,
    pub gsave: GravitySave,
    pub grun: Option<GRun>,
    pub glast: Option<Value>,
    pub rsave: RunnerSave,
    pub rrun: Option<RRun>,
    pub rlast: Option<Value>,
    pub csave: CombatSave,
    pub crun: Option<CRun>,
    pub clast: Option<Value>,
}

/// Values of the older games used to detect "a game just ended" after any command.
#[derive(Default, Clone, PartialEq)]
pub struct Snap {
    g2048_rounds: i64,
    g2048_over: bool,
    nm_rounds: i64,
    chess_done: bool,
    aero_runs: u32,
}

fn num(v: &Value, k: &str) -> i64 {
    v.get(k).and_then(|x| x.as_i64()).unwrap_or(0)
}

impl Session {
    pub fn load_x(&mut self, name: &str, saved: &str) -> bool {
        match name {
            "table" => {
                let (t, r) = TableSave::from_json(saved);
                self.ext.tsave = t;
                r
            }
            "bottle" => {
                let (t, r) = BottleSave::from_json(saved);
                self.ext.bsave = t;
                r
            }
            "gravity" => {
                let (t, r) = GravitySave::from_json(saved);
                self.ext.gsave = t;
                r
            }
            "runner" => {
                let (t, r) = RunnerSave::from_json(saved);
                self.ext.rsave = t;
                r
            }
            "combat" => {
                let (t, r) = CombatSave::from_json(saved);
                self.ext.csave = t;
                r
            }
            _ => false,
        }
    }

    pub fn save_x(&self, name: &str) -> String {
        match name {
            "table" => self.ext.tsave.to_json(),
            "bottle" => self.ext.bsave.to_json(),
            "gravity" => self.ext.gsave.to_json(),
            "runner" => self.ext.rsave.to_json(),
            "combat" => self.ext.csave.to_json(),
            _ => String::new(),
        }
    }

    /// Light per-frame step for Bottle Flip / Gravity Flip (no heavy command path, returns the run view).
    pub fn sim_step(&mut self, game: &str, dt: f64, arg: &str) -> String {
        match game {
            "bottle" => match self.ext.brun.as_mut() {
                Some(r) => {
                    r.step(dt);
                    r.view().to_string()
                }
                None => "{}".into(),
            },
            "gravity" => {
                let inp = serde_json::from_str::<Value>(arg)
                    .ok()
                    .and_then(|v| GInput::from_json(&v).ok())
                    .unwrap_or_default();
                match self.ext.grun.as_mut() {
                    Some(r) => {
                        r.step(dt, &inp);
                        r.view().to_string()
                    }
                    None => "{}".into(),
                }
            }
            "runner" => match self.ext.rrun.as_mut() {
                Some(r) => {
                    // arg: {"a":["left","up",...]} = gestures since the last frame.
                    r.take_events(); // already sent with the previous frame
                    if let Ok(v) = serde_json::from_str::<Value>(arg) {
                        if let Some(list) = v.get("a").and_then(|x| x.as_array()) {
                            for a in list.iter().take(8).filter_map(|x| x.as_str()) {
                                if let Some(a) = RAct::parse(a) {
                                    r.act(a);
                                }
                            }
                        }
                    }
                    // Events raised by the gestures must survive the step (which clears them).
                    let before = r.take_events();
                    r.step(dt);
                    let mut view = r.view();
                    if let Some(ev) = view["ev"].as_array_mut() {
                        ev.extend(before.iter().map(|e| json!(e)));
                    }
                    view.to_string()
                }
                None => "{}".into(),
            },
            "hockey" | "sumo" => {
                let v = serde_json::from_str::<Value>(arg).unwrap_or(Value::Null);
                let slot = if v["slot"] == "room" { "room" } else { "local" };
                self.ext
                    .tables
                    .get_mut(slot)
                    .and_then(|e| e.tick(dt, &v))
                    .map_or_else(|| "{}".into(), |view| view.to_string())
            }
            "combat" => match self.ext.crun.as_mut() {
                Some(r) => {
                    let v = serde_json::from_str::<Value>(arg).unwrap_or(Value::Null);
                    // room host: friends' buttons, leavers, and their screens
                    if let Some(list) = v.get("r").and_then(|x| x.as_array()) {
                        for e in list.iter().take(MAX_HUMANS) {
                            if let Some(i) = e.get("i").and_then(|x| x.as_u64()) {
                                r.set_remote(i as usize, CInput::from_json(e));
                            }
                        }
                    }
                    if let Some(list) = v.get("drop").and_then(|x| x.as_array()) {
                        for i in list.iter().filter_map(|x| x.as_u64()) {
                            r.drop_human(i as usize);
                        }
                    }
                    r.step(dt, &CInput::from_json(&v));
                    let mut view = r.view();
                    if v.get("all").and_then(|x| x.as_bool()) == Some(true) {
                        let watch: Vec<usize> = v
                            .get("watch")
                            .and_then(|x| x.as_array())
                            .map(|l| {
                                l.iter()
                                    .take(32)
                                    .filter_map(|x| x.as_u64())
                                    .map(|x| x as usize)
                                    .collect()
                            })
                            .unwrap_or_default();
                        let (others, watched) = r.remote_and_watch_views(&watch);
                        let pairs = |l: Vec<(usize, Value)>| {
                            l.into_iter()
                                .map(|(i, v)| json!([i, v]))
                                .collect::<Vec<Value>>()
                        };
                        view["vs"] = json!(pairs(others));
                        view["ws"] = json!(pairs(watched));
                    }
                    view.to_string()
                }
                None => "{}".into(),
            },
            _ => "{}".into(),
        }
    }

    pub(super) fn snap(&self) -> Snap {
        let g = self.g2048.view();
        let n = self.nm.view();
        let c = self.chess.view(self.now);
        Snap {
            g2048_rounds: num(&g, "rounds"),
            g2048_over: g.get("over").and_then(|x| x.as_bool()).unwrap_or(false),
            nm_rounds: num(&n, "rounds"),
            chess_done: c.get("finished").and_then(|x| x.as_bool()).unwrap_or(false),
            aero_runs: self.aero.runs,
        }
    }

    /// Mission / daily hooks for the older games, called after every command with the state before it.
    pub(super) fn gm_hooks(&mut self, before: &Snap, cmd: &str) {
        let now = self.snap();
        if cmd.starts_with("2048_") {
            let g = self.g2048.view();
            self.profile
                .gm
                .event("2048", "max_tile", num(&g, "maxTile"));
            self.profile.gm.event("2048", "max_score", num(&g, "score"));
            if now.g2048_rounds > before.g2048_rounds || (now.g2048_over && !before.g2048_over) {
                self.profile.gm.event("2048", "games", 1);
            }
        } else if cmd.starts_with("nm_") {
            let n = self.nm.view();
            self.profile.gm.event("nm", "max_score", num(&n, "score"));
            if now.nm_rounds > before.nm_rounds {
                self.profile.gm.event("nm", "games", 1);
            }
            let merges = num(&n, "merges");
            let prev = self.gm_last_merges;
            if merges > prev {
                self.profile.gm.event("nm", "merges", merges - prev);
            }
            self.gm_last_merges = merges;
        } else if cmd.starts_with("chess_") {
            let c = self.chess.view(self.now);
            if now.chess_done && !before.chess_done {
                self.profile.gm.event("chess", "games", 1);
                let res = c.get("result").and_then(|x| x.as_str()).unwrap_or("");
                let hw = c
                    .get("humanWhite")
                    .and_then(|x| x.as_bool())
                    .unwrap_or(true);
                let bot = c.get("mode").and_then(|x| x.as_str()).unwrap_or("") == "bot";
                if bot && ((res == "1-0" && hw) || (res == "0-1" && !hw)) {
                    self.profile.gm.event("chess", "wins", 1);
                }
                self.profile.gm.event("chess", "moves", num(&c, "ply") / 2);
            }
        } else if cmd.starts_with("af_") && now.aero_runs > before.aero_runs {
            self.profile.gm.event("aero", "games", 1);
            if let Some(l) = self.aero_last.clone() {
                self.profile.gm.event("aero", "max_dist", num(&l, "dist"));
                self.profile.gm.event("aero", "coins", num(&l, "coins"));
            }
        }
        self.gm_after();
    }

    /// Pays newly completed daily challenges.
    pub(super) fn gm_after(&mut self) {
        let date = self.date.clone();
        for g in self.profile.gm.check_daily(&date) {
            self.profile.coins += gmissions::DAILY_COINS;
            let name = gmissions::GAMES
                .iter()
                .find(|x| x.0 == g)
                .map_or("Game", |x| x.1);
            self.notice(&format!(
                "Daily challenge done: {} +{} 🪙",
                name,
                gmissions::DAILY_COINS
            ));
            self.sound("coins");
        }
    }

    pub(super) fn cmd_ext(&mut self, cmd: &str, args: &Value) -> Value {
        match cmd {
            "x_catalog" => json!({"xcat": {
                "table": table::catalog_json(),
                "bottle": bottle::catalog_json(),
                "gravity": gravity::catalog_json(),
                "runner": runner::catalog_json(),
                "combat": combat::catalog_json(),
            }}),
            "gm_claim" => {
                let game = s(args, "game");
                let game = if game.is_empty() { "all" } else { game };
                let period = args.get("period").and_then(|x| x.as_i64()).map(|p| p as u8);
                let id = args.get("id").and_then(|x| x.as_str());
                let (c, d, n) = self.profile.gm.claim(game, period, id);
                if n > 0 {
                    self.profile.coins += c;
                    self.profile.diamonds += d;
                    self.sound("coins");
                    self.notice(&format!("Collected {} missions: +{} 🪙 +{} 💎", n, c, d));
                } else {
                    self.sound("soft");
                    self.notice("Nothing to collect yet");
                }
                json!({"gm": {"claimed": n, "coins": c, "dia": d}})
            }
            c if c.starts_with("tb_") => {
                let mut out = self.cmd_tb(&c[3..], args);
                let left = self.ext.hint_left.get(s(args, "slot")).copied();
                if let (Some(n), Some(tb)) = (left, out["tb"].as_object_mut()) {
                    tb.insert("hints".into(), json!(n));
                }
                out
            }
            c if c.starts_with("bf_") => self.cmd_bf(&c[3..], args),
            c if c.starts_with("gf_") => self.cmd_gf(&c[3..], args),
            c if c.starts_with("rn_") => self.cmd_rn(&c[3..], args),
            c if c.starts_with("cb_") => self.cmd_cb(&c[3..], args),
            _ => json!({"error": "unknown"}),
        }
    }

    // ------------------------------------------------------------------ table games
    fn tb_pack(e: &dyn Engine, vseat: i32, ev: Vec<Value>, ok: bool, err: &str) -> Value {
        json!({"tb": {"ok": ok, "err": err, "ev": ev, "view": e.view(vseat),
                      "turn": e.current(), "winner": e.winner()}})
    }

    /// One interstitial when a FINISHED match is left for a new one or the menu (never mid-game),
    /// on the same 15-minute cadence as everywhere else. Rooms have their own `room_break`.
    fn tb_break(&mut self, slot: &str) {
        let finished = slot == "local"
            && self
                .ext
                .tables
                .get(slot)
                .is_some_and(|e| e.current().is_none());
        if finished && self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
            self.profile.last_interstitial_at_ms = self.now;
            self.ev(json!({"t":"interstitial","reason":"Board games · between matches"}));
        }
    }

    /// True while a hint ad makes sense: a local match that is still being played.
    pub(super) fn tb_can_hint(&self) -> bool {
        self.ext
            .tables
            .get("local")
            .is_some_and(|e| e.current().is_some())
    }

    /// Reward of the "tb_hint" ad.
    pub(super) fn grant_tb_hint(&mut self) {
        if let Some(e) = self.ext.tables.get_mut("local") {
            let n = table::hint_pack(e.id());
            e.add_hints(n);
            let left = self.ext.hint_left.entry("local".into()).or_insert(0);
            *left = left.saturating_add(n);
            self.notice(&format!("+{n} hint 💡"));
        }
    }

    fn cmd_tb(&mut self, cmd: &str, args: &Value) -> Value {
        let slot = s(args, "slot").to_string();
        let vseat = args
            .get("vseat")
            .or_else(|| args.get("seat"))
            .and_then(|x| x.as_i64())
            .unwrap_or(-1) as i32;
        match cmd {
            "new" => {
                let game = s(args, "game");
                let mut cfg = args.get("cfg").cloned().unwrap_or(Value::Null);
                // the daily puzzle or course comes from the date, so it is the same on every phone
                if (game == "sudoku" || game == "golf") && cfg["opts"]["daily"] == true {
                    cfg["seed"] = json!(crate::rng::date_seed(&self.date));
                }
                // the session counts the hints, so the puzzle itself never runs out first
                if table::is_puzzle(game) {
                    if !cfg.is_object() {
                        cfg = json!({});
                    }
                    cfg["opts"]["hints"] = json!(if slot == "room" { 0 } else { 99 });
                }
                self.tb_break(&slot);
                match table::create(game, &cfg) {
                    Ok(e) => {
                        self.ext.tdone.remove(&slot);
                        self.ext.thint.remove(&slot);
                        self.ext
                            .hint_left
                            .insert(slot.clone(), table::hint_pack(e.id()));
                        let mut out = Self::tb_pack(e.as_ref(), vseat, vec![], true, "");
                        out["tb"]["rules"] = json!(e.rules());
                        self.ext.tables.insert(slot, e);
                        out
                    }
                    Err(m) => json!({"tb": {"ok": false, "err": m}}),
                }
            }
            "geom" => match table::create(s(args, "game"), &json!({})) {
                Ok(e) => json!({"tb": {"ok": true, "geom": e.geometry(), "rules": e.rules()}}),
                Err(m) => json!({"tb": {"ok": false, "err": m}}),
            },
            "view" => match self.ext.tables.get(&slot) {
                Some(e) => Self::tb_pack(e.as_ref(), vseat, vec![], true, ""),
                None => json!({"tb": {"ok": false, "err": "no table"}}),
            },
            "act" => match self.ext.tables.get_mut(&slot) {
                Some(e) => {
                    let seat = args.get("seat").and_then(|x| x.as_i64()).unwrap_or(-1);
                    let a = args.get("a").cloned().unwrap_or(Value::Null);
                    if seat < 0 {
                        return Self::tb_pack(e.as_ref(), vseat, vec![], false, "bad seat");
                    }
                    // a puzzle hint is an action: it needs one of the counted hints
                    let hinting = a["t"] == "hint";
                    let left = self.ext.hint_left.get(&slot).copied().unwrap_or(0);
                    if hinting && (slot == "room" || left == 0) {
                        return Self::tb_pack(e.as_ref(), vseat, vec![], false, "No hints left");
                    }
                    match e.act(seat as usize, &a) {
                        Ok(ev) => {
                            if hinting {
                                self.ext.hint_left.insert(slot.clone(), left - 1);
                            }
                            Self::tb_pack(e.as_ref(), vseat, ev, true, "")
                        }
                        Err(m) => Self::tb_pack(e.as_ref(), vseat, vec![], false, &m),
                    }
                }
                None => json!({"tb": {"ok": false, "err": "no table"}}),
            },
            "ai" => match self.ext.tables.get_mut(&slot) {
                Some(e) => {
                    let level = args.get("level").and_then(|x| x.as_i64()).unwrap_or(2) as u8;
                    let cur = match e.current() {
                        Some(c) => c,
                        None => return Self::tb_pack(e.as_ref(), vseat, vec![], false, "over"),
                    };
                    match e.ai(level.clamp(1, 3)) {
                        Some(a) => match e.act(cur, &a) {
                            Ok(ev) => {
                                let mut o = Self::tb_pack(e.as_ref(), vseat, ev, true, "");
                                o["tb"]["seat"] = json!(cur);
                                o
                            }
                            Err(m) => Self::tb_pack(e.as_ref(), vseat, vec![], false, &m),
                        },
                        None => Self::tb_pack(e.as_ref(), vseat, vec![], false, "no ai"),
                    }
                }
                None => json!({"tb": {"ok": false, "err": "no table"}}),
            },
            // the expert move for the player to look at (never in a Friends room); a hinted win pays
            // like a loss
            "hint" => match self.ext.tables.get_mut(&slot) {
                Some(e) => {
                    let seat = args
                        .get("seat")
                        .and_then(|x| x.as_u64())
                        .map(|x| x as usize);
                    // the puzzles count their own hints, so they have no free one here
                    let left = self.ext.hint_left.get(&slot).copied().unwrap_or(0);
                    let found = if slot == "room"
                        || left == 0
                        || table::is_puzzle(e.id())
                        || e.current() != seat
                        || seat.is_none()
                    {
                        None
                    } else {
                        e.ai(3)
                    };
                    match found {
                        Some(a) => {
                            self.ext.thint.insert(slot.clone());
                            self.ext.hint_left.insert(slot.clone(), left - 1);
                            json!({"tb": {"ok": true, "a": a}})
                        }
                        None => json!({"tb": {"ok": false, "err": "no hint"}}),
                    }
                }
                None => json!({"tb": {"ok": false, "err": "no table"}}),
            },
            "drop" => {
                self.tb_break(&slot);
                self.ext.hint_left.remove(&slot);
                self.ext.thint.remove(&slot);
                self.ext.tables.remove(&slot);
                json!({"tb": {"ok": true}})
            }
            "done" => self.tb_done(&slot, args),
            "buy" => {
                let id = s(args, "id").to_string();
                let (c, d) = match table::price(&id) {
                    Some(p) => p,
                    None => return json!({"tb": {"ok": false}}),
                };
                if self.ext.tsave.owns(&id) {
                    return json!({"tb": {"ok": true}});
                }
                if !self.pay("table", c, d) {
                    return json!({"tb": {"ok": false}});
                }
                self.ext.tsave.owned.insert(id);
                json!({"tb": {"ok": true}})
            }
            "equip" => {
                let id = s(args, "id");
                let parts: Vec<&str> = id.split('.').collect();
                if parts.len() == 3 && self.ext.tsave.owns(id) && table::price(id).is_some() {
                    if let Ok(idx) = parts[2].parse::<usize>() {
                        self.ext
                            .tsave
                            .equipped
                            .insert(format!("{}.{}", parts[0], parts[1]), idx);
                    }
                }
                json!({"tb": {"ok": true}})
            }
            _ => json!({"tb": {"ok": false, "err": "unknown"}}),
        }
    }

    /// End-of-match bookkeeping for the local human `seat` (once per table).
    /// kind: ai | room | pass | solo (counts for missions, pays nothing).
    fn tb_done(&mut self, slot: &str, args: &Value) -> Value {
        let seat = args
            .get("seat")
            .and_then(|x| x.as_i64())
            .unwrap_or(0)
            .max(0) as usize;
        let kind = s(args, "kind").to_string();
        let level = args
            .get("level")
            .and_then(|x| x.as_i64())
            .unwrap_or(1)
            .clamp(1, 3);
        if self.ext.tdone.contains(slot) {
            return json!({"tb": {"ok": true, "reward": 0, "dup": true}});
        }
        let (game, won, stats, assisted) = match self.ext.tables.get(slot) {
            Some(e) if e.winner().is_some() || e.current().is_none() => (
                e.id().to_string(),
                e.winner() == Some(seat),
                e.stats(seat),
                e.assisted() || self.ext.thint.contains(slot),
            ),
            _ => return json!({"tb": {"ok": false, "err": "not over"}}),
        };
        self.ext.tdone.insert(slot.to_string());
        let st = self.ext.tsave.stats.entry(game.clone()).or_insert([0, 0]);
        st[0] += 1;
        if won {
            st[1] += 1;
        }
        if kind != "pass" {
            self.profile.gm.event(&game, "games", 1);
            if let Some(o) = stats.as_object() {
                for (k, v) in o {
                    let n = v.as_i64().unwrap_or(0);
                    let key = if k == "won" { "wins" } else { k.as_str() };
                    self.profile.gm.event(&game, key, n);
                }
            }
        }
        let mut reward = 0;
        if kind == "ai" {
            if self.ext.tsave.paid_date != self.date {
                self.ext.tsave.paid_date = self.date.clone();
                self.ext.tsave.paid_today = 0;
            }
            let want = if won && !assisted {
                [0, 4, 8, 12][level as usize]
            } else {
                1
            };
            reward = want.min((table::DAILY_COIN_CAP - self.ext.tsave.paid_today).max(0));
            self.ext.tsave.paid_today += reward;
            self.profile.add_coins("table", reward);
            if reward > 0 {
                self.sound("coins");
            }
        }
        self.gm_after();
        json!({"tb": {"ok": true, "reward": reward, "won": won}})
    }

    // ------------------------------------------------------------------ Bottle Flip
    fn bf_pack(&self, ok: bool, err: &str) -> Value {
        json!({"bf": {"ok": ok, "err": err,
            "view": self.ext.brun.as_ref().map(|r| r.view()),
            "last": self.ext.blast}})
    }

    fn cmd_bf(&mut self, cmd: &str, args: &Value) -> Value {
        match cmd {
            "new" => {
                let cfg = args.get("cfg").cloned().unwrap_or(Value::Null);
                match BRun::new(&self.ext.bsave, &cfg) {
                    Ok(r) => {
                        self.ext.brun = Some(r);
                        self.ext.blast = None;
                        self.bf_pack(true, "")
                    }
                    Err(m) => self.bf_pack(false, &m),
                }
            }
            "act" => {
                let a = args.get("a").cloned().unwrap_or(Value::Null);
                match self.ext.brun.as_mut().map(|r| r.act(&a)) {
                    Some(Ok(())) => self.bf_pack(true, ""),
                    Some(Err(m)) => self.bf_pack(false, &m),
                    None => self.bf_pack(false, "no run"),
                }
            }
            "preview" => {
                let p = args.get("power").and_then(|x| x.as_f64()).unwrap_or(0.5);
                let a = args.get("angle").and_then(|x| x.as_f64()).unwrap_or(50.0);
                let sp = args.get("spin").and_then(|x| x.as_f64()).unwrap_or(0.6);
                let pts = self
                    .ext
                    .brun
                    .as_ref()
                    .map(|r| r.preview(p, a, sp))
                    .unwrap_or_default();
                json!({"bf": {"ok": true, "pts": pts}})
            }
            "finish" => {
                if self.ext.blast.is_none() {
                    if let Some(r) = self.ext.brun.as_mut() {
                        r.finish();
                        let date = self.date.clone();
                        let pay = self.ext.bsave.finish_run(r, &date);
                        let v = r.view();
                        let ranked = r.ranked;
                        self.profile.add_coins("bottle", pay);
                        self.ext.blast = Some(json!({"coins": pay, "score": num(&v, "score"),
                            "streak": num(&v, "best_streak"), "landings": num(&v, "landings")}));
                        if pay > 0 {
                            self.sound("coins");
                        }
                        self.profile
                            .gm
                            .event("bottle", "landings", num(&v, "landings"));
                        self.profile
                            .gm
                            .event("bottle", "perfects", num(&v, "perfects"));
                        self.profile
                            .gm
                            .event("bottle", "max_streak", num(&v, "best_streak"));
                        let _ = ranked;
                        self.gm_after();
                    }
                }
                self.bf_pack(true, "")
            }
            "view" => self.bf_pack(true, ""),
            "buy" => {
                let (kind, id) = (s(args, "kind").to_string(), s(args, "id").to_string());
                let (c, d) = match bottle::price(&kind, &id) {
                    Some(p) => p,
                    None => return self.bf_pack(false, "unknown"),
                };
                if !self.ext.bsave.owns(&kind, &id) && self.pay("bottle", c, d) {
                    let _ = self.ext.bsave.grant(&kind, &id);
                }
                self.bf_pack(true, "")
            }
            "equip" => {
                let _ = self.ext.bsave.equip(s(args, "kind"), s(args, "id"));
                self.bf_pack(true, "")
            }
            _ => self.bf_pack(false, "unknown"),
        }
    }

    /// Takes the price (legendary = diamonds only). Coin prices are the catalog price times the
    /// game's rate, paid from the game wallet first and universal coins for the rest.
    fn pay(&mut self, game: &str, coins: i64, dia: i64) -> bool {
        if dia > 0 {
            if self.profile.diamonds < dia {
                self.sound("soft");
                self.notice("Not enough 💎");
                return false;
            }
            self.profile.diamonds -= dia;
            self.sound("diamonds");
        } else {
            if self.profile.pay_game(game, coins).is_none() {
                self.sound("soft");
                self.notice("Not enough coins");
                return false;
            }
            self.sound("coins");
        }
        self.notice("Unlocked!");
        true
    }

    // ------------------------------------------------------------------ Gravity Flip
    fn gf_pack(&self, ok: bool, err: &str) -> Value {
        json!({"gf": {"ok": ok, "err": err,
            "view": self.ext.grun.as_ref().map(|r| r.view()),
            "last": self.ext.glast}})
    }

    fn cmd_gf(&mut self, cmd: &str, args: &Value) -> Value {
        match cmd {
            "new" => {
                let mut cfg = args.get("cfg").cloned().unwrap_or(Value::Null);
                if cfg.get("character").is_none() {
                    cfg["character"] = json!(self.ext.gsave.character);
                    cfg["extra"] = json!(self.ext.gsave.extra);
                }
                match GRun::new(&self.ext.gsave, &cfg) {
                    Ok(r) => {
                        self.ext.grun = Some(r);
                        self.ext.glast = None;
                        self.gf_pack(true, "")
                    }
                    Err(m) => self.gf_pack(false, &m),
                }
            }
            "revive" => {
                if self.ext.grun.as_ref().is_some_and(|r| r.over) {
                    self.request_nm_ad("gf_revive");
                }
                self.gf_pack(true, "")
            }
            "finish" => {
                if self.ext.glast.is_none() {
                    if let Some(r) = self.ext.grun.as_mut() {
                        r.finish();
                        let date = self.date.clone();
                        let pay = self.ext.gsave.finish_run(r, &date);
                        let v = r.view();
                        self.profile.add_coins("gravity", pay);
                        self.ext.glast = Some(json!({"coins": pay, "score": num(&v, "score"),
                            "dist": num(&v, "dist"), "got": num(&v, "coins_got")}));
                        if pay > 0 {
                            self.sound("coins");
                        }
                        self.profile.gm.event("gravity", "games", 1);
                        self.profile
                            .gm
                            .event("gravity", "max_dist", num(&v, "dist"));
                        self.profile
                            .gm
                            .event("gravity", "coins", num(&v, "coins_got"));
                        self.gm_after();
                    }
                }
                self.gf_pack(true, "")
            }
            "view" => self.gf_pack(true, ""),
            "buy" => {
                let (kind, id) = (s(args, "kind").to_string(), s(args, "id").to_string());
                let (c, d) = match gravity::price(&kind, &id) {
                    Some(p) => p,
                    None => return self.gf_pack(false, "unknown"),
                };
                if !self.ext.gsave.owns(&kind, &id) && self.pay("gravity", c, d) {
                    let _ = self.ext.gsave.grant(&kind, &id);
                }
                self.gf_pack(true, "")
            }
            "equip" => {
                let _ = self.ext.gsave.equip(s(args, "kind"), s(args, "id"));
                self.gf_pack(true, "")
            }
            "extra" => {
                if let Err(m) = self.ext.gsave.set_extra(s(args, "id")) {
                    self.notice(&m);
                }
                self.gf_pack(true, "")
            }
            _ => self.gf_pack(false, "unknown"),
        }
    }

    pub(super) fn grant_gravity(&mut self, what: &str) {
        if what == "revive" {
            if let Some(r) = self.ext.grun.as_mut() {
                if r.revive() {
                    self.sound("celebrate");
                }
            }
        }
    }

    // ------------------------------------------------------------------ Combat Arena
    fn cb_pack(&self, ok: bool) -> Value {
        json!({"cb": {"ok": ok, "last": self.ext.clast}})
    }

    fn cmd_cb(&mut self, cmd: &str, args: &Value) -> Value {
        match cmd {
            "new" => {
                let st = &self.ext.csave;
                let seed = match args.get("seed").and_then(|x| x.as_i64()).unwrap_or(0) {
                    0 => ((self.now as u64 ^ (self.now as u64 >> 32)) as u32 ^ 0xc0b7) | 1,
                    v => v as u32,
                };
                let cfg = CConfig {
                    mode: CMode::parse(&st.mode),
                    map: st.map.clone(),
                    seed,
                    team_size: st.team_size as usize,
                    difficulty: st.difficulty,
                    assist: st.assist,
                    br_squad: st.br_squad as usize,
                    loadout: st.loadout(),
                    guests: vec![],
                    host_name: String::new(),
                    coop: false,
                    bots: true,
                    limit_sec: Some(st.match_time as f64),
                    kill_target: if st.kill_limit > 0 {
                        Some(st.kill_limit as u32)
                    } else if st.match_time == 0 {
                        Some(12)
                    } else {
                        None
                    },
                };
                let run = CRun::new(&cfg);
                let out = json!({"cb": {
                    "ok": true, "map": run.map_json(), "names": run.names(), "view": run.view(),
                }});
                self.ext.crun = Some(run);
                self.ext.clast = None;
                out
            }
            // Host of a Friends room: one engine, several people.
            "room_new" => {
                let st = &self.ext.csave;
                let name = |v: Option<&Value>| -> String {
                    let n: String = v
                        .and_then(|x| x.as_str())
                        .unwrap_or("Friend")
                        .chars()
                        .filter(|c| !c.is_control())
                        .take(14)
                        .collect();
                    n
                };
                let guests: Vec<CGuest> = args
                    .get("guests")
                    .and_then(|x| x.as_array())
                    .map(|a| {
                        a.iter()
                            .take(MAX_HUMANS - 1)
                            .map(|g| CGuest {
                                name: name(g.get("name")),
                                loadout: CombatSave::guest_loadout(g.get("lo").unwrap_or(g)),
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                if guests.is_empty() {
                    return self.cb_pack(false);
                }
                let kind = s(args, "mode");
                let bots = args
                    .get("bots")
                    .and_then(|x| x.as_bool())
                    .unwrap_or(kind == "coop");
                let limit_sec = args
                    .get("limit_sec")
                    .and_then(|x| x.as_f64())
                    .or(Some(st.match_time as f64));
                // 0 from the room host means "Auto"; only a missing value uses the solo setting
                let kill_target = match args.get("kill_target").and_then(|x| x.as_u64()) {
                    Some(v) => (v > 0).then_some(v as u32),
                    None => (st.kill_limit > 0).then_some(st.kill_limit as u32),
                };
                let cfg = CConfig {
                    mode: CMode::parse(if kind == "ffa" { "ffa" } else { "tdm" }),
                    map: args
                        .get("map")
                        .and_then(|x| x.as_str())
                        .filter(|m| {
                            combat::map::MAPS
                                .iter()
                                .any(|x| x.0 == *m && x.0 != "wild" && x.0 != "training")
                        })
                        .map_or_else(|| st.map.clone(), String::from),
                    seed: ((self.now as u64 ^ (self.now as u64 >> 32)) as u32 ^ 0xc0b7) | 1,
                    team_size: st.team_size as usize,
                    difficulty: st.difficulty,
                    assist: st.assist,
                    br_squad: 1,
                    loadout: st.loadout(),
                    guests,
                    host_name: name(args.get("name")),
                    coop: kind == "coop",
                    bots,
                    limit_sec,
                    kill_target,
                };
                let run = CRun::new(&cfg);
                let out = json!({"cb": {
                    "ok": true, "map": run.map_json(), "names": run.names(), "view": run.view(),
                    "humans": run.humans(),
                }});
                self.ext.crun = Some(run);
                self.ext.clast = None;
                out
            }
            "finish" => {
                if let Some(run) = self.ext.crun.take() {
                    if run.room {
                        // friends' matches pay nothing, so they cannot be farmed
                        if run.over {
                            let mut res = run.result();
                            res["coins"] = json!(0);
                            self.ext.clast = Some(res);
                        }
                        return self.cb_pack(true);
                    }
                    // Leaving before the end pays nothing. In Battle Royale a fallen
                    // player may leave at once: the placement is already decided.
                    let team = run.f[0].team;
                    let squad_out = !run.f.iter().any(|m| m.alive && m.team == team);
                    let done = run.over || (run.mode == CMode::Br && squad_out);
                    if done && run.mode != CMode::Training {
                        let date = self.date.clone();
                        let pay = self.ext.csave.finish(&run, &date);
                        let mut res = run.result();
                        res["coins"] = json!(pay);
                        self.profile.add_coins("combat", pay);
                        if pay > 0 {
                            self.sound("coins");
                        }
                        if run.time >= 30.0 {
                            let kills = run.f[0].kills as i64;
                            self.profile.gm.event("combat", "games", 1);
                            self.profile.gm.event("combat", "kills", kills);
                            self.profile.gm.event("combat", "max_kills", kills);
                            if res["win"].as_bool() == Some(true) {
                                self.profile.gm.event("combat", "wins", 1);
                            }
                            self.gm_after();
                        }
                        self.ext.clast = Some(res);
                    }
                }
                self.cb_pack(true)
            }
            "buy" => {
                let id = s(args, "id").to_string();
                let kind = s(args, "kind").to_string();
                let ok = match combat::skin_price(&kind, &id) {
                    Some((c, d))
                        if !self.ext.csave.owns(&kind, &id) && self.pay("combat", c, d) =>
                    {
                        self.ext.csave.owned.insert(id);
                        true
                    }
                    _ => false,
                };
                self.cb_pack(ok)
            }
            "equip" => {
                let ok = self.ext.csave.equip(s(args, "kind"), s(args, "id"));
                self.cb_pack(ok)
            }
            "settings" => {
                let st = &mut self.ext.csave;
                if let Some(v) = args.get("mode").and_then(|x| x.as_str()) {
                    if ["tdm", "ffa", "br", "training"].contains(&v) {
                        st.mode = v.into();
                    }
                }
                if let Some(v) = args.get("map").and_then(|x| x.as_str()) {
                    if combat::map::MAPS.iter().any(|m| m.0 == v) {
                        st.map = v.into();
                    }
                }
                if let Some(v) = args.get("team_size").and_then(|x| x.as_u64()) {
                    st.team_size = v.clamp(2, 5) as u8;
                }
                if let Some(v) = args.get("difficulty").and_then(|x| x.as_u64()) {
                    st.difficulty = v.min(2) as u8;
                }
                if let Some(v) = args.get("assist").and_then(|x| x.as_bool()) {
                    st.assist = v;
                }
                if let Some(v) = args.get("br_squad").and_then(|x| x.as_u64()) {
                    if [1, 2, 4].contains(&v) {
                        st.br_squad = v as u8;
                    }
                }
                if let Some(v) = args.get("buttons").and_then(|x| x.as_u64()) {
                    st.buttons = v.min(2) as u8;
                }
                if let Some(id) = args.get("pad").and_then(|x| x.as_str()) {
                    let at = |k: &str| {
                        args.get(k)
                            .and_then(|x| x.as_u64())
                            .map(|v| v.min(1000) as u16)
                    };
                    if let (true, Some(x), Some(y)) =
                        (combat::PAD_IDS.contains(&id), at("x"), at("y"))
                    {
                        st.layout.insert(id.into(), [x, y]);
                    }
                }
                if args.get("layout_reset").and_then(|x| x.as_bool()) == Some(true) {
                    st.layout.clear();
                }
                if let Some(v) = args.get("left").and_then(|x| x.as_bool()) {
                    st.left_hand = v;
                }
                if let Some(v) = args.get("shake").and_then(|x| x.as_bool()) {
                    st.shake = v;
                }
                if let Some(v) = args.get("match_time").and_then(|x| x.as_u64()) {
                    st.match_time = v.min(1800) as u16;
                }
                if let Some(v) = args.get("kill_limit").and_then(|x| x.as_u64()) {
                    st.kill_limit = v.min(100) as u16;
                }
                if let Some(v) = args.get("room_bots").and_then(|x| x.as_bool()) {
                    st.room_bots = v;
                }
                self.cb_pack(true)
            }
            // Leaving the result screen: the app-wide 15 minute interstitial cadence.
            "break" => {
                if self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
                    self.profile.last_interstitial_at_ms = self.now;
                    self.ev(json!({"t":"interstitial","reason":"Combat Arena · results"}));
                }
                self.cb_pack(true)
            }
            _ => self.cb_pack(false),
        }
    }

    fn rn_pack(&self, ok: bool) -> Value {
        json!({"rn": {
            "ok": ok,
            "view": self.ext.rrun.as_ref().map(|r| r.view()),
            "last": self.ext.rlast,
        }})
    }

    fn cmd_rn(&mut self, cmd: &str, args: &Value) -> Value {
        match cmd {
            "new" => {
                let mode = RMode::parse(s(args, "mode"));
                let ranked = args
                    .get("ranked")
                    .and_then(|x| x.as_bool())
                    .unwrap_or(false);
                let seed = if mode == RMode::Daily {
                    date_seed(&self.date) | 1
                } else {
                    match args.get("seed").and_then(|x| x.as_i64()).unwrap_or(0) {
                        0 => ((self.now as u64 ^ (self.now as u64 >> 32)) as u32 ^ 0x5275) | 1,
                        v => v as u32,
                    }
                };
                let cfg = RConfig { mode, seed, ranked };
                self.ext.rrun = Some(RRun::new(&self.ext.rsave, &cfg));
                self.ext.rlast = None;
                self.rn_pack(true)
            }
            "revive" => {
                let can = self
                    .ext
                    .rrun
                    .as_ref()
                    .is_some_and(|r| r.over && !r.revived && !r.ranked);
                if can {
                    self.request_nm_ad("rn_revive");
                }
                self.rn_pack(can)
            }
            "finish" => {
                if self.ext.rlast.is_none() {
                    if let Some(r) = self.ext.rrun.as_mut() {
                        r.over = true;
                        let date = self.date.clone();
                        let best = self.ext.rsave.best_score;
                        let pay = self.ext.rsave.finish_run(r, &date);
                        let lab = matches!(r.mode, RMode::Lab | RMode::Tutorial);
                        let (dist, got, transfers) =
                            (r.d as i64, r.coins_got as i64, r.transfers as i64);
                        self.ext.rlast = Some(json!({
                            "coins": pay, "score": r.score(), "dist": dist, "got": got,
                            "transfers": transfers, "dodges": r.dodges, "turns": r.turns,
                            "combo": r.best_combo, "newBest": !lab && r.score() > best,
                        }));
                        self.profile.add_coins("runner", pay);
                        if pay > 0 {
                            self.sound("coins");
                        }
                        if !lab {
                            self.profile.gm.event("runner", "games", 1);
                            self.profile.gm.event("runner", "max_dist", dist);
                            self.profile.gm.event("runner", "transfers", transfers);
                            self.gm_after();
                        }
                    }
                }
                self.rn_pack(true)
            }
            "buy" => {
                let id = s(args, "id").to_string();
                let ok = match s(args, "kind") {
                    "skin" => match runner::skin_price(&id) {
                        Some((c, d)) if !self.ext.rsave.owns(&id) && self.pay("runner", c, d) => {
                            self.ext.rsave.owned.insert(id);
                            true
                        }
                        _ => false,
                    },
                    kind @ ("gear" | "pet") => match runner::item_price(kind, &id) {
                        Some((c, d))
                            if !self.ext.rsave.owned.contains(&id) && self.pay("runner", c, d) =>
                        {
                            self.ext.rsave.owned.insert(id);
                            true
                        }
                        _ => false,
                    },
                    "skill" => match self.ext.rsave.skill_price(&id) {
                        Some(c) if self.pay("runner", c, 0) => {
                            *self.ext.rsave.skills.entry(id).or_insert(0) += 1;
                            true
                        }
                        _ => false,
                    },
                    _ => false,
                };
                self.rn_pack(ok)
            }
            "equip" => {
                let ok = self.ext.rsave.equip(s(args, "kind"), s(args, "id"));
                self.rn_pack(ok)
            }
            "settings" => {
                let st = &mut self.ext.rsave;
                if let Some(v) = args.get("quality").and_then(|x| x.as_u64()) {
                    st.quality = v.min(2) as u8;
                }
                if let Some(v) = args.get("sensitivity").and_then(|x| x.as_u64()) {
                    st.sensitivity = v.min(2) as u8;
                }
                if let Some(v) = args.get("buttons").and_then(|x| x.as_bool()) {
                    st.buttons = v;
                }
                if let Some(v) = args.get("shake").and_then(|x| x.as_bool()) {
                    st.shake = v;
                }
                if let Some(v) = args.get("left").and_then(|x| x.as_bool()) {
                    st.left_hand = v;
                }
                if let Some(v) = args.get("lang").and_then(|x| x.as_u64()) {
                    st.lang = v.min(1) as u8;
                }
                if let Some(v) = args.get("tutorial_done").and_then(|x| x.as_bool()) {
                    st.tutorial_done = v;
                }
                self.rn_pack(true)
            }
            // Leaving the result screen: same app-wide 15 minute interstitial cadence as everywhere else.
            "break" => {
                if self.now - self.profile.last_interstitial_at_ms >= INTERSTITIAL_INTERVAL_MS {
                    self.profile.last_interstitial_at_ms = self.now;
                    self.ev(json!({"t":"interstitial","reason":"Sora Runner · results"}));
                }
                self.rn_pack(true)
            }
            _ => self.rn_pack(false),
        }
    }

    pub(super) fn grant_runner(&mut self, what: &str) {
        if what == "revive" {
            if let Some(r) = self.ext.rrun.as_mut() {
                if r.revive() {
                    self.sound("celebrate");
                }
            }
        }
    }

    pub(super) fn ext_view(&self) -> Value {
        json!({
            "gm": self.profile.gm.view(&self.date),
            "tsave": serde_json::to_value(&self.ext.tsave).unwrap_or(Value::Null),
            "tPaidLeft": (table::DAILY_COIN_CAP - if self.ext.tsave.paid_date == self.date { self.ext.tsave.paid_today } else { 0 }).max(0),
            "bsave": serde_json::to_value(&self.ext.bsave).unwrap_or(Value::Null),
            "gsave": serde_json::to_value(&self.ext.gsave).unwrap_or(Value::Null),
            "rsave": serde_json::to_value(&self.ext.rsave).unwrap_or(Value::Null),
            "csave": serde_json::to_value(&self.ext.csave).unwrap_or(Value::Null),
        })
    }
}
