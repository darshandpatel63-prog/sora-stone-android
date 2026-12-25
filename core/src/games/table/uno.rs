//! UNO engine (`id() == "uno"`), original-style 108-card deck.
//!
//! # CFG
//! `{"seats":2..=6 (default 4), "mode":"classic"|"house" (default "classic"), "seed":u32,
//!   "opts":{"stack":bool (default true), "seven_zero":bool (default true)}}`
//! `opts` are only used in mode "house"; classic always has both off.
//!
//! # CARDS
//! `{"c":"R"|"Y"|"G"|"B"|"W","v":"0".."9"|"skip"|"rev"|"d2"|"wild"|"d4"}` (wilds have c "W").
//!
//! # ACTIONS (`{"t":..}`)
//! * `{"t":"play","i":<hand index>,"color":"R|Y|G|B" (wilds only),"swap":<seat> (house 7 only, unless it is the
//!   last card),"uno":bool}` — turn seat only.
//! * `{"t":"draw"}`  turn seat. Draws 1 (playable -> phase "drawn", else the turn passes). With a stacked penalty
//!   (`pending_draw` > 0, phase "play") it takes the whole penalty and loses the turn.
//! * `{"t":"pass"}`  turn seat, only in phase "drawn".
//! * `{"t":"challenge"}` / `{"t":"accept"}`  turn seat, only in phase "challenge" (after a Wild Draw Four).
//! * `{"t":"uno"}`   ANY seat holding 1..=2 cards (also out of turn): sets `called`.
//! * `{"t":"catch","target":<seat>"}` ANY seat != target, out of turn allowed, while `catchable` contains target.
//!
//! # VIEW(seat) (seat < 0 = spectator: no hands at all)
//! `over, winner, turn, seats, phase ("play"|"drawn"|"challenge"|"over"), mode, stack, seven_zero,
//!  counts[seat], called[seat], catchable [seats], top (card), color ("R".."B"), dir (1|-1), draw_left,
//!  discard_left, pending_draw, hand (own cards; seat>=0 only), playable [hand idx] (only seat == turn),
//!  drawn_idx (only seat == turn, phase "drawn"), challenge {offender,prev_color} (phase "challenge", public),
//!  legal [verbs] (seat == turn: play/draw/pass/challenge/accept; any seat>=0: "uno" if it may call, "catch" if
//!  somebody else is catchable), points (winner's points when over), log (<= 6 strings)`
//!
//! # EVENTS
//! `play{seat,card,color}`, `draw{seat,n,penalty?}` (card identities are never published), `skip{seat}`,
//! `reverse{dir}`, `swap{seat,with}`, `rotate{dir}`, `uno{seat}`, `catch{seat,target}`,
//! `challenge{seat,target,success}`, `accept{seat}`, `pass{seat}`, `reshuffle`, `win{seat,points}`.
//!
//! # GEOMETRY (static)
//! `{"colors":["R","Y","G","B"],"values":["0".."9","skip","rev","d2"],"wilds":["wild","d4"],"deck":108}`
//!
//! See `NOTES.md` for rule decisions.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Map, Value};

const COLORS: [char; 4] = ['R', 'Y', 'G', 'B'];
const SKIP: u8 = 10;
const REV: u8 = 11;
const D2: u8 = 12;
const WILD: u8 = 13;
const D4: u8 = 14;
const VNAMES: [&str; 15] = [
    "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "skip", "rev", "d2", "wild", "d4",
];
const MAX_LOG: usize = 6;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
struct Card {
    /// 0..=3 colour, 4 = wild
    c: u8,
    v: u8,
}

impl Card {
    fn json(self) -> Value {
        let c = if self.c < 4 {
            COLORS[self.c as usize]
        } else {
            'W'
        };
        json!({"c": c.to_string(), "v": VNAMES[self.v as usize]})
    }
    fn points(self) -> u32 {
        match self.v {
            0..=9 => self.v as u32,
            SKIP..=D2 => 20,
            _ => 50,
        }
    }
    fn is_wild(self) -> bool {
        self.c == 4
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
enum Phase {
    Play,
    Drawn,
    Challenge,
}

#[derive(Clone, Default, Debug)]
struct St {
    cards_played: i64,
    draws: i64,
    uno_calls: i64,
    catches: i64,
    d4: i64,
    won: i64,
    points: i64,
    penalty_cards: i64,
}

pub struct Uno {
    n: usize,
    house: bool,
    stack: bool,
    seven_zero: bool,
    hands: Vec<Vec<Card>>,
    draw: Vec<Card>,
    discard: Vec<Card>,
    color: u8,
    dir: i8,
    turn: usize,
    phase: Phase,
    pending: u32,
    pending_kind: u8,
    drawn_idx: Option<usize>,
    called: Vec<bool>,
    catch: Option<usize>,
    ch_offender: usize,
    ch_illegal: bool,
    ch_prev: u8,
    over: bool,
    winner: Option<usize>,
    win_points: u32,
    rng: Rng,
    ai_rng: Rng,
    log: Vec<String>,
    st: Vec<St>,
}

fn color_idx(s: &str) -> Option<u8> {
    match s {
        "R" => Some(0),
        "Y" => Some(1),
        "G" => Some(2),
        "B" => Some(3),
        _ => None,
    }
}

fn opt_bool(opts: &Map<String, Value>, key: &str, def: bool) -> Result<bool, String> {
    match opts.get(key) {
        None | Some(Value::Null) => Ok(def),
        Some(Value::Bool(b)) => Ok(*b),
        _ => Err(format!("opts.{key} must be a boolean")),
    }
}

fn seed_of(cfg: &Value) -> Result<u32, String> {
    match cfg.get("seed") {
        None | Some(Value::Null) => Ok(1),
        Some(v) => {
            if let Some(u) = v.as_u64() {
                Ok(u as u32)
            } else if let Some(i) = v.as_i64() {
                Ok(i as u32)
            } else if let Some(f) = v.as_f64() {
                Ok(f as u32)
            } else {
                Err("seed must be a number".into())
            }
        }
    }
}

fn build_deck() -> Vec<Card> {
    let mut d = Vec::with_capacity(108);
    for c in 0..4u8 {
        d.push(Card { c, v: 0 });
        for v in 1..=D2 {
            d.push(Card { c, v });
            d.push(Card { c, v });
        }
    }
    for _ in 0..4 {
        d.push(Card { c: 4, v: WILD });
        d.push(Card { c: 4, v: D4 });
    }
    d
}

fn shuffle(v: &mut [Card], rng: &mut Rng) {
    for i in (1..v.len()).rev() {
        let j = rng.below(i + 1);
        v.swap(i, j);
    }
}

impl Uno {
    pub fn new(cfg: &Value) -> Result<Uno, String> {
        if !cfg.is_object() && !cfg.is_null() {
            return Err("cfg must be an object".into());
        }
        let n = match cfg.get("seats") {
            None | Some(Value::Null) => 4,
            Some(v) => v.as_u64().ok_or("seats must be a number")? as usize,
        };
        if !(2..=6).contains(&n) {
            return Err("seats must be 2..=6".into());
        }
        let house = match cfg.get("mode") {
            None | Some(Value::Null) => false,
            Some(Value::String(s)) if s == "classic" => false,
            Some(Value::String(s)) if s == "house" => true,
            _ => return Err("unknown mode".into()),
        };
        let seed = seed_of(cfg)?;
        let empty = Map::new();
        let opts = match cfg.get("opts") {
            None | Some(Value::Null) => &empty,
            Some(Value::Object(m)) => m,
            _ => return Err("opts must be an object".into()),
        };
        let stack = opt_bool(opts, "stack", true)?;
        let seven_zero = opt_bool(opts, "seven_zero", true)?;
        let mut rng = Rng::new(seed);
        let mut draw = build_deck();
        shuffle(&mut draw, &mut rng);
        let mut hands = vec![Vec::new(); n];
        for _ in 0..7 {
            for h in hands.iter_mut() {
                if let Some(c) = draw.pop() {
                    h.push(c);
                }
            }
        }
        // first discard: a plain number card; others go back at random places
        let mut first = Card { c: 0, v: 0 };
        for _ in 0..1000 {
            let Some(c) = draw.pop() else { break };
            if c.v <= 9 {
                first = c;
                break;
            }
            let at = rng.below(draw.len() + 1);
            draw.insert(at, c);
        }
        Ok(Uno {
            n,
            house,
            stack: house && stack,
            seven_zero: house && seven_zero,
            hands,
            draw,
            discard: vec![first],
            color: first.c,
            dir: 1,
            turn: 0,
            phase: Phase::Play,
            pending: 0,
            pending_kind: 0,
            drawn_idx: None,
            called: vec![false; n],
            catch: None,
            ch_offender: 0,
            ch_illegal: false,
            ch_prev: 0,
            over: false,
            winner: None,
            win_points: 0,
            rng,
            ai_rng: Rng::new(seed ^ 0x9e37_79b9),
            log: Vec::new(),
            st: vec![St::default(); n],
        })
    }

    fn push_log(&mut self, s: String) {
        self.log.push(s);
        if self.log.len() > MAX_LOG {
            self.log.remove(0);
        }
    }

    fn step(&self, from: usize, k: usize) -> usize {
        let n = self.n as i64;
        (((from as i64 + self.dir as i64 * k as i64) % n + n) % n) as usize
    }

    fn top(&self) -> Card {
        self.discard.last().copied().unwrap_or(Card { c: 0, v: 0 })
    }

    fn advance(&mut self, k: usize) {
        self.turn = self.step(self.turn, k);
        self.phase = Phase::Play;
        self.drawn_idx = None;
    }

    /// Draw up to `k` cards for `seat`; reshuffles the discard pile (keeping its top) when needed.
    fn draw_cards(&mut self, seat: usize, k: usize, ev: &mut Vec<Value>) -> usize {
        let mut got = 0;
        for _ in 0..k {
            if self.draw.is_empty() && self.discard.len() > 1 {
                let top = self.discard.pop();
                let mut rest = std::mem::take(&mut self.discard);
                shuffle(&mut rest, &mut self.rng);
                self.draw = rest;
                if let Some(t) = top {
                    self.discard.push(t);
                }
                ev.push(json!({"e":"reshuffle"}));
            }
            match self.draw.pop() {
                Some(c) => {
                    self.hands[seat].push(c);
                    got += 1;
                }
                None => break,
            }
        }
        if got > 0 {
            self.called[seat] = false;
            if self.catch == Some(seat) {
                self.catch = None;
            }
        }
        got
    }

    fn card_ok(&self, hand: &[Card], c: Card) -> bool {
        if c.v == D4 {
            return !hand.iter().any(|h| h.c == self.color);
        }
        c.is_wild() || c.c == self.color || c.v == self.top().v
    }

    fn playable(&self, seat: usize) -> Vec<usize> {
        if self.over || seat >= self.n {
            return vec![];
        }
        let hand = &self.hands[seat];
        match self.phase {
            Phase::Drawn => match self.drawn_idx {
                Some(i) if i < hand.len() => vec![i],
                _ => vec![],
            },
            _ if self.pending > 0 => {
                if !self.stack {
                    return vec![];
                }
                (0..hand.len())
                    .filter(|&i| hand[i].v == self.pending_kind)
                    .collect()
            }
            Phase::Challenge => vec![],
            Phase::Play => (0..hand.len())
                .filter(|&i| self.card_ok(hand, hand[i]))
                .collect(),
        }
    }

    #[cfg(test)]
    fn counts_ok(&self) -> usize {
        self.hands.iter().map(|h| h.len()).sum::<usize>() + self.draw.len() + self.discard.len()
    }

    fn do_play(
        &mut self,
        seat: usize,
        i: usize,
        chosen: u8,
        swap: Option<usize>,
        uno_flag: bool,
    ) -> Vec<Value> {
        let mut ev = Vec::new();
        self.catch = None;
        let was_pending = self.pending;
        let card = self.hands[seat].remove(i);
        self.discard.push(card);
        self.drawn_idx = None;
        self.phase = Phase::Play;
        self.st[seat].cards_played += 1;
        let prev_color = self.color;
        self.color = if card.is_wild() { chosen } else { card.c };
        ev.push(json!({"e":"play","seat":seat,"card":card.json(),
            "color":COLORS[self.color as usize].to_string()}));
        self.push_log(format!(
            "P{} plays {}",
            seat + 1,
            card_name(card, self.color)
        ));
        let declared = uno_flag || self.called[seat];
        if self.hands[seat].is_empty() {
            self.over = true;
            self.winner = Some(seat);
            let pts: u32 = self
                .hands
                .iter()
                .map(|h| h.iter().map(|c| c.points()).sum::<u32>())
                .sum();
            self.win_points = pts;
            self.st[seat].won = 1;
            self.st[seat].points = pts as i64;
            self.pending = 0;
            self.pending_kind = 0;
            ev.push(json!({"e":"win","seat":seat,"points":pts}));
            self.push_log(format!("P{} goes out! +{} pts", seat + 1, pts));
            return ev;
        }
        let own_after_removal = self.hands[seat].len();
        match card.v {
            SKIP => {
                let victim = self.step(seat, 1);
                ev.push(json!({"e":"skip","seat":victim}));
                self.advance(2);
            }
            REV => {
                self.dir = -self.dir;
                ev.push(json!({"e":"reverse","dir":self.dir}));
                if self.n == 2 {
                    ev.push(json!({"e":"skip","seat":self.step(seat, 1)}));
                    self.turn = seat;
                    self.advance(2);
                } else {
                    self.advance(1);
                }
            }
            D2 => {
                if self.stack {
                    self.pending += 2;
                    self.pending_kind = D2;
                    self.advance(1);
                } else {
                    let victim = self.step(seat, 1);
                    let n = self.draw_cards(victim, 2, &mut ev);
                    self.st[victim].penalty_cards += n as i64;
                    ev.push(json!({"e":"draw","seat":victim,"n":n,"penalty":true}));
                    ev.push(json!({"e":"skip","seat":victim}));
                    self.advance(2);
                }
            }
            D4 => {
                self.st[seat].d4 += 1;
                if self.stack && was_pending > 0 {
                    self.pending += 4;
                    self.pending_kind = D4;
                    self.advance(1);
                } else {
                    self.pending = 4;
                    self.pending_kind = D4;
                    self.ch_offender = seat;
                    self.ch_prev = prev_color;
                    self.ch_illegal = self.hands[seat].iter().any(|h| h.c == prev_color);
                    self.advance(1);
                    self.phase = Phase::Challenge;
                }
            }
            _ => {
                if self.seven_zero && card.v == 7 {
                    if let Some(o) = swap {
                        self.hands.swap(seat, o);
                        self.called[o] = false;
                        self.called[seat] = false;
                        ev.push(json!({"e":"swap","seat":seat,"with":o}));
                    }
                } else if self.seven_zero && card.v == 0 {
                    let mut new = vec![Vec::new(); self.n];
                    for s in 0..self.n {
                        new[self.step(s, 1)] = std::mem::take(&mut self.hands[s]);
                    }
                    self.hands = new;
                    for s in 0..self.n {
                        self.called[s] = false;
                    }
                    ev.push(json!({"e":"rotate","dir":self.dir}));
                }
                self.advance(1);
            }
        }
        // UNO bookkeeping for the player who just played
        let len = self.hands[seat].len();
        let was_called = self.called[seat];
        let now_called = declared && len <= 2;
        self.called[seat] = now_called;
        if now_called && (uno_flag && !was_called) {
            self.st[seat].uno_calls += 1;
            ev.push(json!({"e":"uno","seat":seat}));
        }
        if len == 1 && own_after_removal == 1 && !now_called {
            self.catch = Some(seat);
        }
        ev
    }

    fn challenge_color_prob(&self, seat: usize) -> f64 {
        // probability the offender holds >= 1 card of ch_prev colour, using only public info + own hand
        let col = self.ch_prev;
        let seen_col = self.hands[seat]
            .iter()
            .chain(self.discard.iter())
            .filter(|c| c.c == col)
            .count();
        let k = 25usize.saturating_sub(seen_col);
        let seen_all = self.hands[seat].len() + self.discard.len();
        let u = 108usize.saturating_sub(seen_all);
        let h = self.hands[self.ch_offender].len();
        if u == 0 || k == 0 || h == 0 {
            return 0.0;
        }
        let mut none = 1.0;
        for j in 0..h.min(u) {
            let num = u as f64 - k as f64 - j as f64;
            if num <= 0.0 {
                return 1.0;
            }
            none *= num / (u - j) as f64;
        }
        1.0 - none
    }

    fn best_color(&self, hand: &[Card], skip_idx: Option<usize>) -> u8 {
        let mut cnt = [0u32; 4];
        for (i, c) in hand.iter().enumerate() {
            if Some(i) != skip_idx && c.c < 4 {
                cnt[c.c as usize] += 1;
            }
        }
        let mx = *cnt.iter().max().unwrap_or(&0);
        if mx == 0 {
            return 0;
        }
        cnt.iter().position(|&x| x == mx).unwrap_or(0) as u8
    }

    fn rand_other(&mut self, seat: usize) -> usize {
        let o = self.ai_rng.below(self.n - 1);
        if o >= seat {
            o + 1
        } else {
            o
        }
    }

    fn play_action(&mut self, seat: usize, i: usize, lvl: u8) -> Value {
        let hand = self.hands[seat].clone();
        let card = hand[i];
        let mut a = json!({"t":"play","i":i});
        if card.is_wild() {
            let col = if lvl == 1 {
                self.ai_rng.below(4) as u8
            } else {
                let b = self.best_color(&hand, Some(i));
                if hand.len() <= 1 {
                    self.ai_rng.below(4) as u8
                } else {
                    b
                }
            };
            a["color"] = json!(COLORS[col as usize].to_string());
        }
        if self.seven_zero && card.v == 7 && hand.len() > 1 {
            let o = if lvl == 1 {
                self.rand_other(seat)
            } else {
                (0..self.n)
                    .filter(|&s| s != seat)
                    .min_by_key(|&s| self.hands[s].len())
                    .unwrap_or((seat + 1) % self.n)
            };
            a["swap"] = json!(o);
        }
        if lvl >= 2 && hand.len() == 2 {
            a["uno"] = json!(true);
        }
        a
    }

    fn score_card(&self, seat: usize, i: usize, lvl: u8) -> i32 {
        let hand = &self.hands[seat];
        let c = hand[i];
        let min_opp = (0..self.n)
            .filter(|&s| s != seat)
            .map(|s| self.hands[s].len())
            .min()
            .unwrap_or(7);
        let threat = min_opp <= 2;
        let same_col = hand.iter().filter(|h| h.c == c.c).count() as i32;
        let mut sc = 0;
        match c.v {
            0..=9 => {
                sc += 10 + same_col;
                if self.seven_zero && c.v == 7 {
                    sc += if min_opp + 1 < hand.len() { 6 } else { -6 };
                }
                if self.seven_zero && c.v == 0 {
                    sc -= 2;
                }
            }
            SKIP | REV | D2 => sc += if threat { 25 } else { 8 },
            WILD => sc += if threat || hand.len() <= 3 { 12 } else { -5 },
            _ => {
                sc += if threat {
                    22
                } else if hand.len() <= 3 {
                    10
                } else {
                    -8
                }
            }
        }
        if lvl < 3 && c.is_wild() {
            sc -= 15;
        }
        sc
    }

    fn ai_action(&mut self, level: u8) -> Value {
        let seat = self.turn;
        let lvl = level.clamp(1, 3);
        if lvl >= 2 {
            if let Some(t) = self.catch {
                if t != seat {
                    return json!({"t":"catch","target":t});
                }
            }
        }
        match self.phase {
            Phase::Challenge => {
                if lvl >= 3 && self.stack {
                    if let Some(i) = self.playable(seat).first().copied() {
                        return self.play_action(seat, i, lvl);
                    }
                }
                if lvl >= 3 && self.challenge_color_prob(seat) > 0.25 {
                    return json!({"t":"challenge"});
                }
                json!({"t":"accept"})
            }
            Phase::Drawn => {
                let Some(i) = self.drawn_idx else {
                    return json!({"t":"pass"});
                };
                if lvl >= 3 {
                    let c = self.hands[seat][i];
                    let threat = (0..self.n)
                        .filter(|&s| s != seat)
                        .any(|s| self.hands[s].len() <= 2);
                    if c.is_wild() && self.hands[seat].len() > 3 && !threat {
                        return json!({"t":"pass"});
                    }
                }
                self.play_action(seat, i, lvl)
            }
            Phase::Play => {
                let pl = self.playable(seat);
                if pl.is_empty() {
                    return json!({"t":"draw"});
                }
                let pick = match lvl {
                    1 => pl[0],
                    _ => {
                        let mut best = pl[0];
                        let mut bs = i32::MIN;
                        for &i in &pl {
                            let s = self.score_card(seat, i, lvl);
                            if s > bs {
                                bs = s;
                                best = i;
                            }
                        }
                        best
                    }
                };
                self.play_action(seat, pick, lvl)
            }
        }
    }
}

fn card_name(c: Card, color: u8) -> String {
    if c.is_wild() {
        format!("{} ({})", VNAMES[c.v as usize], COLORS[color as usize])
    } else {
        format!("{}{}", COLORS[c.c as usize], VNAMES[c.v as usize])
    }
}

impl Engine for Uno {
    fn id(&self) -> &'static str {
        "uno"
    }
    fn seats(&self) -> usize {
        self.n
    }
    fn current(&self) -> Option<usize> {
        if self.over {
            None
        } else {
            Some(self.turn)
        }
    }

    fn act(&mut self, seat: usize, action: &Value) -> Result<Vec<Value>, String> {
        if !action.is_object() {
            return Err("action must be an object".into());
        }
        let t = action
            .get("t")
            .and_then(|v| v.as_str())
            .ok_or("missing action type")?;
        if self.over {
            return Err("game is over".into());
        }
        if seat >= self.n {
            return Err("bad seat".into());
        }
        match t {
            "uno" => {
                let len = self.hands[seat].len();
                if len == 0 || len > 2 {
                    return Err("Last Card only with 1 or 2 cards".into());
                }
                if self.called[seat] {
                    return Err("already called".into());
                }
                self.called[seat] = true;
                if self.catch == Some(seat) {
                    self.catch = None;
                }
                self.st[seat].uno_calls += 1;
                self.push_log(format!("P{} calls Last Card", seat + 1));
                return Ok(vec![json!({"e":"uno","seat":seat})]);
            }
            "catch" => {
                let target = action
                    .get("target")
                    .and_then(|v| v.as_u64())
                    .ok_or("missing target")? as usize;
                if target >= self.n || target == seat {
                    return Err("bad target".into());
                }
                if self.catch != Some(target) {
                    return Err("target cannot be caught".into());
                }
                self.catch = None;
                let mut ev = vec![json!({"e":"catch","seat":seat,"target":target})];
                let n = self.draw_cards(target, 2, &mut ev);
                self.st[seat].catches += 1;
                self.st[target].penalty_cards += n as i64;
                ev.push(json!({"e":"draw","seat":target,"n":n,"penalty":true}));
                self.push_log(format!("P{} catches P{}: +2", seat + 1, target + 1));
                return Ok(ev);
            }
            "play" | "draw" | "pass" | "challenge" | "accept" => {}
            _ => return Err("unknown action".into()),
        }
        if seat != self.turn {
            return Err("not your turn".into());
        }
        match t {
            "play" => {
                let i = action
                    .get("i")
                    .and_then(|v| v.as_u64())
                    .ok_or("missing card index")? as usize;
                if i >= self.hands[seat].len() {
                    return Err("card index out of range".into());
                }
                if !self.playable(seat).contains(&i) {
                    return Err("card not playable".into());
                }
                let card = self.hands[seat][i];
                let chosen = if card.is_wild() {
                    let s = action
                        .get("color")
                        .and_then(|v| v.as_str())
                        .ok_or("wild needs a colour")?;
                    color_idx(s).ok_or("bad colour")?
                } else {
                    card.c
                };
                let swap = if self.seven_zero && card.v == 7 && self.hands[seat].len() > 1 {
                    let o = action
                        .get("swap")
                        .and_then(|v| v.as_u64())
                        .ok_or("7 needs a swap seat")? as usize;
                    if o >= self.n || o == seat {
                        return Err("bad swap seat".into());
                    }
                    Some(o)
                } else {
                    None
                };
                let uno_flag = match action.get("uno") {
                    None | Some(Value::Null) => false,
                    Some(Value::Bool(b)) => *b,
                    _ => return Err("uno must be a boolean".into()),
                };
                Ok(self.do_play(seat, i, chosen, swap, uno_flag))
            }
            "draw" => {
                if self.phase != Phase::Play {
                    return Err("cannot draw now".into());
                }
                self.catch = None;
                let mut ev = Vec::new();
                if self.pending > 0 {
                    let k = self.pending as usize;
                    let n = self.draw_cards(seat, k, &mut ev);
                    self.st[seat].penalty_cards += n as i64;
                    self.pending = 0;
                    self.pending_kind = 0;
                    ev.push(json!({"e":"draw","seat":seat,"n":n,"penalty":true}));
                    self.push_log(format!("P{} draws {}", seat + 1, n));
                    self.advance(1);
                    return Ok(ev);
                }
                let n = self.draw_cards(seat, 1, &mut ev);
                self.st[seat].draws += 1;
                ev.push(json!({"e":"draw","seat":seat,"n":n}));
                self.push_log(format!("P{} draws a card", seat + 1));
                let last = self.hands[seat].len().saturating_sub(1);
                if n == 1 && self.card_ok(&self.hands[seat], self.hands[seat][last]) {
                    self.phase = Phase::Drawn;
                    self.drawn_idx = Some(last);
                } else {
                    self.advance(1);
                }
                Ok(ev)
            }
            "pass" => {
                if self.phase != Phase::Drawn {
                    return Err("can only pass after drawing".into());
                }
                self.catch = None;
                self.advance(1);
                Ok(vec![json!({"e":"pass","seat":seat})])
            }
            "challenge" | "accept" => {
                if self.phase != Phase::Challenge {
                    return Err("nothing to challenge".into());
                }
                self.catch = None;
                let mut ev = Vec::new();
                if t == "accept" {
                    let k = self.pending as usize;
                    let n = self.draw_cards(seat, k, &mut ev);
                    self.st[seat].penalty_cards += n as i64;
                    self.pending = 0;
                    self.pending_kind = 0;
                    ev.push(json!({"e":"accept","seat":seat}));
                    ev.push(json!({"e":"draw","seat":seat,"n":n,"penalty":true}));
                    self.push_log(format!("P{} accepts +{}", seat + 1, n));
                    self.advance(1);
                } else {
                    let off = self.ch_offender;
                    let ok = self.ch_illegal;
                    ev.push(json!({"e":"challenge","seat":seat,"target":off,"success":ok}));
                    self.pending = 0;
                    self.pending_kind = 0;
                    if ok {
                        let n = self.draw_cards(off, 4, &mut ev);
                        self.st[off].penalty_cards += n as i64;
                        ev.push(json!({"e":"draw","seat":off,"n":n,"penalty":true}));
                        self.push_log(format!("Challenge won: P{} draws {}", off + 1, n));
                        self.phase = Phase::Play;
                    } else {
                        let n = self.draw_cards(seat, 6, &mut ev);
                        self.st[seat].penalty_cards += n as i64;
                        ev.push(json!({"e":"draw","seat":seat,"n":n,"penalty":true}));
                        self.push_log(format!("Challenge failed: P{} draws {}", seat + 1, n));
                        self.advance(1);
                    }
                }
                Ok(ev)
            }
            _ => Err("unknown action".into()),
        }
    }

    fn view(&self, seat: i32) -> Value {
        let s = if seat >= 0 && (seat as usize) < self.n {
            Some(seat as usize)
        } else {
            None
        };
        let is_turn = s == Some(self.turn) && !self.over;
        let playable = if is_turn {
            self.playable(self.turn)
        } else {
            vec![]
        };
        let mut legal: Vec<&str> = vec![];
        if is_turn {
            match self.phase {
                Phase::Play => {
                    if !playable.is_empty() {
                        legal.push("play");
                    }
                    legal.push("draw");
                }
                Phase::Drawn => legal.extend(["play", "pass"]),
                Phase::Challenge => {
                    legal.extend(["challenge", "accept"]);
                    if !playable.is_empty() {
                        legal.push("play");
                    }
                }
            }
        }
        if let Some(me) = s {
            if !self.over {
                let l = self.hands[me].len();
                if (1..=2).contains(&l) && !self.called[me] {
                    legal.push("uno");
                }
                if self.catch.is_some_and(|t| t != me) {
                    legal.push("catch");
                }
            }
        }
        let phase = if self.over {
            "over"
        } else {
            match self.phase {
                Phase::Play => "play",
                Phase::Drawn => "drawn",
                Phase::Challenge => "challenge",
            }
        };
        let mut v = json!({
            "over": self.over,
            "winner": self.winner,
            "turn": self.current(),
            "seats": self.n,
            "phase": phase,
            "mode": if self.house {"house"} else {"classic"},
            "stack": self.stack,
            "seven_zero": self.seven_zero,
            "counts": self.hands.iter().map(|h| h.len()).collect::<Vec<_>>(),
            "called": self.called,
            "catchable": if self.over { vec![] } else { self.catch.into_iter().collect::<Vec<_>>() },
            "top": self.top().json(),
            "color": COLORS[self.color as usize].to_string(),
            "dir": self.dir,
            "draw_left": self.draw.len(),
            "discard_left": self.discard.len(),
            "pending_draw": self.pending,
            "playable": playable,
            "drawn_idx": if is_turn && self.phase == Phase::Drawn { json!(self.drawn_idx) } else { Value::Null },
            "challenge": if !self.over && self.phase == Phase::Challenge {
                json!({"offender": self.ch_offender, "prev_color": COLORS[self.ch_prev as usize].to_string()})
            } else { Value::Null },
            "legal": legal,
            "points": if self.over { self.win_points } else { 0 },
            "log": self.log,
        });
        if let Some(me) = s {
            v["hand"] = Value::Array(self.hands[me].iter().map(|c| c.json()).collect());
        }
        v
    }

    fn ai(&mut self, level: u8) -> Option<Value> {
        if self.over {
            return None;
        }
        Some(self.ai_action(level))
    }

    fn winner(&self) -> Option<usize> {
        self.winner
    }

    fn geometry(&self) -> Value {
        json!({
            "colors": ["R","Y","G","B"],
            "values": ["0","1","2","3","4","5","6","7","8","9","skip","rev","d2"],
            "wilds": ["wild","d4"],
            "deck": 108,
        })
    }

    fn rules(&self) -> Vec<String> {
        let mut r = vec![
            "108-card deck, 7 cards each. Empty your hand to win.".to_string(),
            "Match colour or value; Wilds always playable.".into(),
            "Wild Draw Four only with no card of the current colour.".into(),
            "Challenge a +4: if illegal they draw 4, else you draw 6.".into(),
            "Say Last Card at 1 card, or get caught: +2 cards.".into(),
            "Two players: Reverse acts as Skip.".into(),
        ];
        if self.house {
            if self.stack {
                r.push("House: +2 on +2, +4 on +4 stack up.".into());
            }
            if self.seven_zero {
                r.push("House: 7 swaps hands, 0 rotates all hands.".into());
            }
        }
        r
    }

    fn stats(&self, seat: usize) -> Value {
        match self.st.get(seat) {
            Some(s) => {
                json!({"cards_played":s.cards_played,"draws":s.draws,"uno_calls":s.uno_calls,
                "catches":s.catches,"d4":s.d4,"won":s.won,"points":s.points,"penalty_cards":s.penalty_cards})
            }
            None => json!({}),
        }
    }
}

#[cfg(test)]
mod tests;
