//! A chess match: rules state, clocks, results, draw offers, save/restore. No networking, no bot
//! search (those live elsewhere); the same object serves Bot, Same-phone and Local-Wi-Fi matches.

use super::pos::{parse_uci, Move, Position, START_FEN};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

pub const SAVE_VERSION: u32 = 1;
pub const THEMES: u32 = 6;
pub const PIECE_SETS: u32 = 6;
pub const STICKERS: u32 = 10;

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct ChessSettings {
    pub theme: u32,
    pub pieces: u32,
    pub sticker_white: u32,
    pub sticker_black: u32,
    pub sound: bool,
    pub haptics: bool,
    pub reduced_motion: bool,
    pub show_hints: bool,
}

impl Default for ChessSettings {
    fn default() -> Self {
        ChessSettings {
            theme: 0,
            pieces: 0,
            sticker_white: 1,
            sticker_black: 2,
            sound: true,
            haptics: true,
            reduced_motion: false,
            show_hints: true,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize, PartialEq)]
#[serde(default)]
pub struct MatchConfig {
    /// 0 = bot, 1 = two players on one phone, 2 = two phones on local Wi-Fi
    pub mode: u8,
    pub human_white: bool,
    pub level: u8,
    /// 0 = Unlimited Time
    pub base_ms: i64,
    pub inc_ms: i64,
    pub names: [String; 2],
    pub casual_undo: bool,
    pub hide_board: bool,
    pub auto_flip: bool,
}

impl Default for MatchConfig {
    fn default() -> Self {
        MatchConfig {
            mode: 1,
            human_white: true,
            level: 2,
            base_ms: 0,
            inc_ms: 0,
            names: ["White".into(), "Black".into()],
            casual_undo: false,
            hide_board: false,
            auto_flip: false,
        }
    }
}

#[derive(Clone, Debug, Serialize, Deserialize)]
#[serde(default)]
pub struct ChessGame {
    pub version: u32,
    pub active: bool,
    pub cfg: MatchConfig,
    pub uci: Vec<String>,
    pub san: Vec<String>,
    pub start_fen: String,
    pub white_ms: i64,
    pub black_ms: i64,
    pub last_tick: i64,
    /// "1-0", "0-1", "1/2-1/2" once finished
    pub result: String,
    pub reason: String,
    /// 0 none, 1 offered by white, 2 offered by black
    pub draw_offer: u8,
    pub started_ms: i64,
    pub finished_ms: i64,
    pub played: u32,
    pub settings: ChessSettings,
    #[serde(skip)]
    pub pos: Position,
    #[serde(skip)]
    pub keys: Vec<u64>,
}

impl Default for ChessGame {
    fn default() -> Self {
        let pos = Position::default();
        ChessGame {
            version: SAVE_VERSION,
            active: false,
            cfg: MatchConfig::default(),
            uci: vec![],
            san: vec![],
            start_fen: START_FEN.into(),
            white_ms: 0,
            black_ms: 0,
            last_tick: 0,
            result: String::new(),
            reason: String::new(),
            draw_offer: 0,
            started_ms: 0,
            finished_ms: 0,
            played: 0,
            settings: ChessSettings::default(),
            keys: vec![pos.key()],
            pos,
        }
    }
}

pub struct Played {
    pub san: String,
    pub mv: Move,
    pub capture: bool,
    pub check: bool,
    pub castle: bool,
    pub promo: bool,
}

impl ChessGame {
    /// Restores a saved match (replaying the moves). Corrupt data → fresh default (flag true).
    pub fn from_json(saved: &str) -> (ChessGame, bool) {
        if saved.trim().is_empty() {
            return (ChessGame::default(), false);
        }
        match serde_json::from_str::<ChessGame>(saved) {
            Ok(mut g) => {
                if g.rebuild() {
                    g.settings.theme %= THEMES;
                    g.settings.pieces %= PIECE_SETS;
                    g.settings.sticker_white %= STICKERS;
                    g.settings.sticker_black %= STICKERS;
                    (g, false)
                } else {
                    let s = g.settings.clone();
                    (
                        ChessGame {
                            settings: s,
                            ..Default::default()
                        },
                        true,
                    )
                }
            }
            Err(_) => (ChessGame::default(), true),
        }
    }

    pub fn to_json(&self) -> String {
        serde_json::to_string(self).unwrap_or_default()
    }

    /// Re-creates position + repetition keys from the move list; false if any stored move is illegal.
    fn rebuild(&mut self) -> bool {
        let Some(mut p) = Position::from_fen(&self.start_fen) else {
            return false;
        };
        let mut keys = vec![p.key()];
        let mut sans = Vec::new();
        for u in &self.uci {
            let Some(m) = parse_uci(u) else { return false };
            if !p.legal_moves().contains(&m) {
                return false;
            }
            sans.push(p.san(m));
            p = p.make(m);
            keys.push(p.key());
        }
        self.pos = p;
        self.keys = keys;
        self.san = sans;
        true
    }

    pub fn new_match(&mut self, cfg: MatchConfig, now: i64) {
        self.cfg = cfg;
        self.active = true;
        self.start_fen = START_FEN.into();
        self.pos = Position::default();
        self.keys = vec![self.pos.key()];
        self.uci.clear();
        self.san.clear();
        self.white_ms = self.cfg.base_ms;
        self.black_ms = self.cfg.base_ms;
        self.last_tick = now;
        self.result.clear();
        self.reason.clear();
        self.draw_offer = 0;
        self.started_ms = now;
        self.finished_ms = 0;
    }

    pub fn timed(&self) -> bool {
        self.cfg.base_ms > 0
    }

    pub fn finished(&self) -> bool {
        !self.result.is_empty()
    }

    fn running(&self) -> bool {
        self.active && !self.finished() && self.timed()
    }

    /// Charges the elapsed (monotonic) time to the side to move; flags the game on timeout.
    pub fn tick(&mut self, now: i64) {
        if !self.running() {
            self.last_tick = now;
            return;
        }
        let elapsed = (now - self.last_tick).max(0);
        self.last_tick = now;
        let white = self.pos.white;
        let rem = if white {
            &mut self.white_ms
        } else {
            &mut self.black_ms
        };
        *rem -= elapsed;
        if *rem <= 0 {
            *rem = 0;
            // timeout: win for the opponent unless the opponent can never mate
            if self.pos.has_mating_material(!white) {
                self.finish(if white { "0-1" } else { "1-0" }, "timeout", now);
            } else {
                self.finish("1/2-1/2", "timeout vs insufficient material", now);
            }
        }
    }

    fn finish(&mut self, result: &str, reason: &str, now: i64) {
        if self.finished() {
            return;
        }
        self.result = result.into();
        self.reason = reason.into();
        self.draw_offer = 0;
        self.finished_ms = now;
        self.played += 1;
    }

    pub fn legal_uci(&self) -> Vec<String> {
        if !self.active || self.finished() {
            return vec![];
        }
        self.pos.legal_moves().iter().map(|m| m.uci()).collect()
    }

    /// Plays one move for the side to move. An illegal / out-of-turn / post-game move changes NOTHING.
    pub fn play(&mut self, uci: &str, now: i64) -> Result<Played, &'static str> {
        if !self.active {
            return Err("no match");
        }
        self.tick(now);
        if self.finished() {
            return Err("game over");
        }
        let m = parse_uci(uci).ok_or("bad move")?;
        if !self.pos.legal_moves().contains(&m) {
            return Err("illegal move");
        }
        let mover_white = self.pos.white;
        let san = self.pos.san(m);
        let capture = self.pos.board[m.to as usize] != 0
            || (self.pos.board[m.from as usize].abs() == 1 && m.from % 8 != m.to % 8);
        let castle =
            self.pos.board[m.from as usize].abs() == 6 && (m.to as i32 - m.from as i32).abs() == 2;
        self.pos = self.pos.make(m);
        self.keys.push(self.pos.key());
        self.uci.push(m.uci());
        self.san.push(san.clone());
        self.draw_offer = 0;
        if self.timed() {
            if mover_white {
                self.white_ms += self.cfg.inc_ms;
            } else {
                self.black_ms += self.cfg.inc_ms;
            }
        }
        self.last_tick = now;
        let check = self.pos.in_check();
        if self.pos.legal_moves().is_empty() {
            if check {
                self.finish(if mover_white { "1-0" } else { "0-1" }, "checkmate", now);
            } else {
                self.finish("1/2-1/2", "stalemate", now);
            }
        } else if self.pos.insufficient_material() {
            self.finish("1/2-1/2", "dead position (insufficient material)", now);
        } else if self.repetitions() >= 5 {
            self.finish("1/2-1/2", "fivefold repetition", now);
        } else if self.pos.halfmove >= 150 {
            self.finish("1/2-1/2", "75-move rule", now);
        }
        Ok(Played {
            san,
            mv: m,
            capture,
            check,
            castle,
            promo: m.promo != 0,
        })
    }

    pub fn repetitions(&self) -> usize {
        let k = *self.keys.last().unwrap_or(&0);
        self.keys.iter().filter(|&&x| x == k).count()
    }

    pub fn can_claim_draw(&self) -> bool {
        self.active && !self.finished() && (self.repetitions() >= 3 || self.pos.halfmove >= 100)
    }

    pub fn claim_draw(&mut self, now: i64) -> bool {
        if !self.can_claim_draw() {
            return false;
        }
        let why = if self.repetitions() >= 3 {
            "threefold repetition"
        } else {
            "50-move rule"
        };
        self.finish("1/2-1/2", why, now);
        true
    }

    pub fn resign(&mut self, white: bool, now: i64) {
        if self.active && !self.finished() {
            self.finish(if white { "0-1" } else { "1-0" }, "resignation", now);
        }
    }

    pub fn abandon(&mut self, white_left: bool, now: i64) {
        if self.active && !self.finished() {
            self.finish(
                if white_left { "0-1" } else { "1-0" },
                "opponent disconnected",
                now,
            );
        }
    }

    pub fn offer_draw(&mut self, white: bool) {
        if self.active && !self.finished() {
            self.draw_offer = if white { 1 } else { 2 };
        }
    }

    /// Accept is only valid for the side that did NOT make the offer.
    pub fn accept_draw(&mut self, white: bool, now: i64) -> bool {
        let ok = (self.draw_offer == 1 && !white) || (self.draw_offer == 2 && white);
        if ok {
            self.finish("1/2-1/2", "agreement", now);
        }
        ok
    }

    pub fn reject_draw(&mut self) {
        self.draw_offer = 0;
    }

    /// Casual undo (only when both players enabled it). Removes `plies` half-moves.
    pub fn undo(&mut self, plies: usize) -> bool {
        if !self.active
            || self.finished()
            || !self.cfg.casual_undo
            || self.uci.len() < plies
            || plies == 0
        {
            return false;
        }
        let keep = self.uci.len() - plies;
        self.uci.truncate(keep);
        self.draw_offer = 0;
        self.rebuild()
    }

    pub fn pgn(&self) -> String {
        let mut s = String::from("[Event \"Sora Stone Chess\"]\n[Site \"Local\"]\n");
        s.push_str(&format!(
            "[White \"{}\"]\n[Black \"{}\"]\n",
            self.cfg.names[0], self.cfg.names[1]
        ));
        let res = if self.result.is_empty() {
            "*"
        } else {
            &self.result
        };
        s.push_str(&format!("[Result \"{}\"]\n\n", res));
        for (i, m) in self.san.iter().enumerate() {
            if i % 2 == 0 {
                s.push_str(&format!("{}. ", i / 2 + 1));
            }
            s.push_str(m);
            s.push(' ');
        }
        s.push_str(res);
        s
    }

    pub fn view(&self, now: i64) -> Value {
        let (mut w, mut b) = (self.white_ms, self.black_ms);
        if self.running() {
            let el = (now - self.last_tick).max(0);
            if self.pos.white {
                w = (w - el).max(0);
            } else {
                b = (b - el).max(0);
            }
        }
        let last = self.uci.last().cloned().unwrap_or_default();
        json!({
            "active": self.active, "mode": self.cfg.mode, "humanWhite": self.cfg.human_white, "level": self.cfg.level,
            "board": self.pos.board.to_vec(), "whiteToMove": self.pos.white, "check": self.active && self.pos.in_check(),
            "fen": self.pos.to_fen(), "legal": self.legal_uci(), "last": last,
            "moves": self.san, "ply": self.uci.len(),
            "timed": self.timed(), "baseMs": self.cfg.base_ms, "incMs": self.cfg.inc_ms,
            "whiteMs": w, "blackMs": b, "clockRunning": self.running() && !self.uci.is_empty() || self.running(),
            "result": self.result, "reason": self.reason, "finished": self.finished(),
            "drawOffer": self.draw_offer, "canClaim": self.can_claim_draw(),
            "names": self.cfg.names, "casualUndo": self.cfg.casual_undo, "hideBoard": self.cfg.hide_board, "autoFlip": self.cfg.auto_flip,
            "elapsedMs": if self.finished_ms > 0 { self.finished_ms - self.started_ms } else { (now - self.started_ms).max(0) },
            "played": self.played,
            "settings": {"theme": self.settings.theme, "pieces": self.settings.pieces, "stickerWhite": self.settings.sticker_white,
                "stickerBlack": self.settings.sticker_black, "sound": self.settings.sound, "haptics": self.settings.haptics,
                "reducedMotion": self.settings.reduced_motion, "showHints": self.settings.show_hints},
        })
    }
}
