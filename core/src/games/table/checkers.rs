//! Checkers (draughts) for two players.
//! `american`: 8x8, men capture forward only, short kings (flying kings optional).
//! `international`: 10x10, men also capture backwards, flying kings, and (when capture is forced)
//! the longest capture must be taken.
//! A multi-jump is played one hop per action; jumped pieces leave the board when the move ends.
use super::Engine;
use crate::rng::Rng;
use serde_json::{json, Value};

/// 0 empty · 1 man, 2 king of seat 0 (moves up) · 3 man, 4 king of seat 1 (moves down)
type Board = Vec<u8>;

const DIAG: [(i32, i32); 4] = [(-1, -1), (-1, 1), (1, -1), (1, 1)];
/// Plies without a capture or a man move before the game is drawn.
const QUIET_LIMIT: u32 = 80;
const PLY_LIMIT: u32 = 800;

#[derive(Clone, Copy)]
struct Rules {
    n: i32,
    international: bool,
    forced: bool,
    flying: bool,
}

#[derive(Clone, Debug)]
struct Move {
    path: Vec<usize>,
    caps: Vec<usize>,
}

fn owner(p: u8) -> Option<usize> {
    match p {
        1 | 2 => Some(0),
        3 | 4 => Some(1),
        _ => None,
    }
}
fn is_king(p: u8) -> bool {
    p == 2 || p == 4
}

impl Rules {
    fn at(&self, r: i32, c: i32) -> Option<usize> {
        (r >= 0 && c >= 0 && r < self.n && c < self.n).then(|| (r * self.n + c) as usize)
    }
    fn king_row(&self, seat: usize) -> i32 {
        if seat == 0 {
            0
        } else {
            self.n - 1
        }
    }
    fn forward(seat: usize, dr: i32) -> bool {
        (seat == 0 && dr < 0) || (seat == 1 && dr > 0)
    }

    /// Extends the capture that started with the piece `p`, now standing on `from`.
    /// `b` has the moving piece removed from its origin.
    fn jumps(&self, b: &Board, p: u8, from: usize, so_far: &mut Move, out: &mut Vec<Move>) {
        let seat = owner(p).unwrap_or(0);
        let king = is_king(p);
        let fly = king && self.flying;
        let (r, c) = (from as i32 / self.n, from as i32 % self.n);
        let mut extended = false;
        for (dr, dc) in DIAG {
            if !king && !self.international && !Self::forward(seat, dr) {
                continue;
            }
            let mut k = 1;
            if fly {
                while self.at(r + dr * k, c + dc * k).is_some_and(|i| b[i] == 0) {
                    k += 1;
                }
            }
            let Some(mid) = self.at(r + dr * k, c + dc * k) else {
                continue;
            };
            if owner(b[mid]) != Some(1 - seat) || so_far.caps.contains(&mid) {
                continue;
            }
            let mut m = k + 1;
            while let Some(to) = self.at(r + dr * m, c + dc * m) {
                if b[to] != 0 {
                    break;
                }
                extended = true;
                so_far.path.push(to);
                so_far.caps.push(mid);
                // American rule: a man that reaches the king row stops there.
                if !king && !self.international && to as i32 / self.n == self.king_row(seat) {
                    out.push(so_far.clone());
                } else {
                    self.jumps(b, p, to, so_far, out);
                }
                so_far.path.pop();
                so_far.caps.pop();
                if !fly {
                    break;
                }
                m += 1;
            }
        }
        if !extended && !so_far.caps.is_empty() {
            out.push(so_far.clone());
        }
    }

    fn moves(&self, b: &Board, seat: usize) -> Vec<Move> {
        let mut caps = vec![];
        let mut quiet = vec![];
        for from in 0..b.len() {
            let p = b[from];
            if owner(p) != Some(seat) {
                continue;
            }
            let mut lifted = b.clone();
            lifted[from] = 0;
            let mut start = Move {
                path: vec![from],
                caps: vec![],
            };
            self.jumps(&lifted, p, from, &mut start, &mut caps);
            let (r, c) = (from as i32 / self.n, from as i32 % self.n);
            for (dr, dc) in DIAG {
                if !is_king(p) && !Self::forward(seat, dr) {
                    continue;
                }
                let mut k = 1;
                while let Some(to) = self.at(r + dr * k, c + dc * k) {
                    if b[to] != 0 {
                        break;
                    }
                    quiet.push(Move {
                        path: vec![from, to],
                        caps: vec![],
                    });
                    if !(is_king(p) && self.flying) {
                        break;
                    }
                    k += 1;
                }
            }
        }
        if !self.forced {
            caps.extend(quiet);
            return caps;
        }
        if caps.is_empty() {
            return quiet;
        }
        if self.international {
            let most = caps.iter().map(|m| m.caps.len()).max().unwrap_or(0);
            caps.retain(|m| m.caps.len() == most);
        }
        caps
    }

    /// Plays a complete move on a copy of `b`. `from` of the path may already be empty.
    fn apply(&self, b: &Board, m: &Move, p: u8) -> Board {
        let mut n = b.clone();
        n[m.path[0]] = 0;
        for &x in &m.caps {
            n[x] = 0;
        }
        let to = *m.path.last().unwrap_or(&m.path[0]);
        let seat = owner(p).unwrap_or(0);
        let crowned = !is_king(p) && to as i32 / self.n == self.king_row(seat);
        n[to] = if crowned { p + 1 } else { p };
        n
    }

    fn eval(&self, b: &Board, seat: usize) -> i32 {
        let mut score = 0;
        for (i, &p) in b.iter().enumerate() {
            let Some(o) = owner(p) else { continue };
            let (r, c) = (i as i32 / self.n, i as i32 % self.n);
            let mut v = if is_king(p) {
                if self.flying {
                    380
                } else {
                    240
                }
            } else {
                let advance = if o == 0 { self.n - 1 - r } else { r };
                100 + advance * 4
                    + if r == self.n - 1 - self.king_row(o) {
                        8
                    } else {
                        0
                    }
            };
            if c > 1 && c < self.n - 2 {
                v += 4;
            }
            score += if o == seat { v } else { -v };
        }
        score
    }

    fn search(&self, b: &Board, seat: usize, depth: u8, mut alpha: i32, beta: i32) -> i32 {
        let moves = self.moves(b, seat);
        if moves.is_empty() {
            return -100_000 - depth as i32;
        }
        // Do not stop in the middle of an exchange.
        if depth == 0 && moves[0].caps.is_empty() {
            return self.eval(b, seat);
        }
        for m in &moves {
            let next = self.apply(b, m, b[m.path[0]]);
            let v = -self.search(&next, 1 - seat, depth.saturating_sub(1), -beta, -alpha);
            if v > alpha {
                alpha = v;
                if alpha >= beta {
                    break;
                }
            }
        }
        alpha
    }
}

#[derive(Clone)]
struct State {
    board: Board,
    turn: usize,
    /// Legal moves of the side to move (narrowed while a multi-jump is in progress).
    legal: Vec<Move>,
    /// Hops already made in this turn.
    step: usize,
    piece: u8,
    last: Vec<usize>,
    quiet: u32,
    plies: u32,
    captured: [u32; 2],
    crowned: [u32; 2],
    winner: Option<usize>,
    draw: bool,
}

pub struct Checkers {
    rules: Rules,
    undo_on: bool,
    used_undo: bool,
    st: State,
    hist: Vec<State>,
    rng: Rng,
}

impl Checkers {
    pub fn new(cfg: &Value) -> Result<Self, String> {
        let international = cfg.get("mode").and_then(|x| x.as_str()) == Some("international");
        let n: i32 = if international { 10 } else { 8 };
        let forced = cfg
            .get("opts")
            .and_then(|o| o.get("forced"))
            .and_then(|x| x.as_bool())
            .unwrap_or(true);
        let rules = Rules {
            n,
            international,
            forced,
            flying: international || super::opt_bool(cfg, "flying"),
        };
        let rows = if international { 4 } else { 3 };
        let mut board = vec![0u8; (n * n) as usize];
        for r in 0..n {
            for c in 0..n {
                if (r + c) % 2 == 1 {
                    if r < rows {
                        board[(r * n + c) as usize] = 3;
                    } else if r >= n - rows {
                        board[(r * n + c) as usize] = 1;
                    }
                }
            }
        }
        let legal = rules.moves(&board, 0);
        Ok(Checkers {
            rules,
            undo_on: super::opt_bool(cfg, "undo"),
            used_undo: false,
            st: State {
                board,
                turn: 0,
                legal,
                step: 0,
                piece: 0,
                last: vec![],
                quiet: 0,
                plies: 0,
                captured: [0, 0],
                crowned: [0, 0],
                winner: None,
                draw: false,
            },
            hist: vec![],
            rng: Rng::new(super::seed(cfg)),
        })
    }

    fn end_turn(&mut self, m: &Move) {
        let seat = self.st.turn;
        let p = self.st.piece;
        let to = *m.path.last().unwrap_or(&m.path[0]);
        for &x in &m.caps {
            self.st.board[x] = 0;
        }
        self.st.captured[seat] += m.caps.len() as u32;
        if !is_king(p) && to as i32 / self.rules.n == self.rules.king_row(seat) {
            self.st.board[to] = p + 1;
            self.st.crowned[seat] += 1;
        }
        self.st.plies += 1;
        if m.caps.is_empty() && is_king(p) {
            self.st.quiet += 1;
        } else {
            self.st.quiet = 0;
        }
        self.st.step = 0;
        self.st.turn = 1 - seat;
        self.st.legal = self.rules.moves(&self.st.board, self.st.turn);
        if self.st.legal.is_empty() {
            self.st.winner = Some(seat);
        } else if self.st.quiet >= QUIET_LIMIT || self.st.plies >= PLY_LIMIT {
            self.st.draw = true;
        }
    }
}

impl Engine for Checkers {
    fn id(&self) -> &'static str {
        "checkers"
    }
    fn seats(&self) -> usize {
        2
    }
    fn current(&self) -> Option<usize> {
        (self.st.winner.is_none() && !self.st.draw).then_some(self.st.turn)
    }
    fn act(&mut self, seat: usize, a: &Value) -> Result<Vec<Value>, String> {
        if self.current() != Some(seat) {
            return Err("Not your turn".into());
        }
        match a.get("t").and_then(|x| x.as_str()).unwrap_or("") {
            "move" => {
                let len = self.st.board.len();
                let from = super::arg_index(a, "from", len)?;
                let to = super::arg_index(a, "to", len)?;
                let k = self.st.step;
                let fit: Vec<Move> = self
                    .st
                    .legal
                    .iter()
                    .filter(|m| m.path.get(k) == Some(&from) && m.path.get(k + 1) == Some(&to))
                    .cloned()
                    .collect();
                let Some(m) = fit.first().cloned() else {
                    return Err(
                        if self.rules.forced && self.st.legal.iter().any(|m| !m.caps.is_empty()) {
                            "You must capture".into()
                        } else {
                            "That move is not allowed".into()
                        },
                    );
                };
                if k == 0 {
                    super::remember(&mut self.hist, &self.st);
                    self.st.piece = self.st.board[from];
                    self.st.last = vec![from];
                }
                self.st.board[from] = 0;
                self.st.board[to] = self.st.piece;
                self.st.last.push(to);
                let jumped = !m.caps.is_empty();
                self.st.legal = fit;
                self.st.step += 1;
                if m.path.len() == self.st.step + 1 {
                    self.end_turn(&m);
                }
                let e = if jumped { "capture" } else { "place" };
                Ok(vec![json!({"e": e, "seat": seat})])
            }
            "undo" => {
                if !self.undo_on {
                    return Err("Undo is off".into());
                }
                let k = self
                    .hist
                    .iter()
                    .rposition(|s| s.turn == seat)
                    .ok_or("Nothing to undo")?;
                self.st = self.hist[k].clone();
                self.hist.truncate(k);
                self.used_undo = true;
                Ok(vec![json!({"e": "undo", "seat": seat})])
            }
            _ => Err("unknown action".into()),
        }
    }
    fn view(&self, seat: i32) -> Value {
        let k = self.st.step;
        let mut steps: Vec<(usize, usize)> = if self.current().is_some() {
            self.st
                .legal
                .iter()
                .filter_map(|m| Some((*m.path.get(k)?, *m.path.get(k + 1)?)))
                .collect()
        } else {
            vec![]
        };
        steps.sort_unstable();
        steps.dedup();
        let count = |s: usize| {
            self.st
                .board
                .iter()
                .filter(|&&p| owner(p) == Some(s))
                .count()
        };
        let locked = (k > 0).then(|| steps.first().map(|s| s.0)).flatten();
        let can_undo = self.undo_on
            && self.current().map(|c| c as i32) == Some(seat)
            && self.hist.iter().any(|s| s.turn as i32 == seat);
        json!({"game": "checkers", "seats": 2, "n": self.rules.n, "board": self.st.board,
               "turn": self.current(), "moves": steps, "locked": locked, "last": self.st.last,
               "counts": [count(0), count(1)], "winner": self.st.winner,
               "over": self.current().is_none(), "draw": self.st.draw, "can_undo": can_undo})
    }
    fn ai(&mut self, level: u8) -> Option<Value> {
        let seat = self.current()?;
        let k = self.st.step;
        let depth = match level {
            1 => 1,
            2 => 3,
            // the big board is searched one ply less so a phone answers quickly
            _ if self.rules.international => 4,
            _ => 5,
        };
        let mut pick = self.rng.below(self.st.legal.len());
        if !(level == 1 && self.rng.below(2) == 0) {
            let mut best = i32::MIN;
            let mut base = self.st.board.clone();
            let p = if k == 0 {
                None
            } else {
                // put the travelling piece back on its square for the search
                let here = *self.st.legal[0].path.get(k)?;
                base[here] = 0;
                Some(self.st.piece)
            };
            for (i, m) in self.st.legal.iter().enumerate() {
                let piece = p.unwrap_or_else(|| self.st.board[m.path[0]]);
                let next = self.rules.apply(&base, m, piece);
                let v = -self.rules.search(&next, 1 - seat, depth, -200_000, 200_000)
                    + self.rng.below(5) as i32;
                if v > best {
                    best = v;
                    pick = i;
                }
            }
        }
        let m = &self.st.legal[pick];
        Some(json!({"t": "move", "from": m.path[k], "to": m.path[k + 1]}))
    }
    fn winner(&self) -> Option<usize> {
        self.st.winner
    }
    fn assisted(&self) -> bool {
        self.used_undo
    }
    fn geometry(&self) -> Value {
        json!({})
    }
    fn rules(&self) -> Vec<String> {
        let r = self.rules;
        let mut v = vec![format!("{0}x{0} board, pieces move diagonally", r.n)];
        v.push(if r.international {
            "Men move forward but capture both ways".into()
        } else {
            "Men move and capture forward only".into()
        });
        v.push(if r.flying {
            "Flying kings slide any distance".into()
        } else {
            "Kings move one square, both ways".into()
        });
        v.push(if !r.forced {
            "Capturing is optional".into()
        } else if r.international {
            "You must take the longest capture".into()
        } else {
            "If you can capture, you must".into()
        });
        v.push("No pieces or no move = loss".into());
        v.push("40 quiet moves each = draw".into());
        v
    }
    fn stats(&self, seat: usize) -> Value {
        let s = seat.min(1);
        json!({"won": u8::from(self.st.winner == Some(seat)),
               "captures": self.st.captured[s], "kings": self.st.crowned[s]})
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn g(mode: &str) -> Checkers {
        Checkers::new(&json!({"mode": mode, "seed": 11, "opts": {"undo": true}})).unwrap()
    }
    /// Empty board with the given pieces, seat 0 to move.
    fn setup(e: &mut Checkers, pieces: &[(i32, i32, u8)]) {
        e.st.board.iter_mut().for_each(|p| *p = 0);
        for &(r, c, p) in pieces {
            e.st.board[(r * e.rules.n + c) as usize] = p;
        }
        e.st.legal = e.rules.moves(&e.st.board, 0);
    }
    fn mv(e: &mut Checkers, f: i32, t: i32) -> Result<Vec<Value>, String> {
        e.act(0, &json!({"t": "move", "from": f, "to": t}))
    }

    #[test]
    fn opening_has_seven_american_and_nine_international_moves() {
        assert_eq!(g("american").st.legal.len(), 7);
        assert_eq!(g("international").st.legal.len(), 9);
    }

    #[test]
    fn capture_is_forced_and_a_double_jump_keeps_the_turn() {
        let mut e = g("american");
        setup(
            &mut e,
            &[(7, 0, 1), (7, 6, 1), (6, 1, 3), (4, 3, 3), (0, 1, 3)],
        );
        assert!(mv(&mut e, 7 * 8 + 6, 6 * 8 + 5).is_err());
        mv(&mut e, 7 * 8, 5 * 8 + 2).unwrap();
        assert_eq!(e.current(), Some(0));
        assert_eq!(e.view(0)["locked"], 5 * 8 + 2);
        mv(&mut e, 5 * 8 + 2, 3 * 8 + 4).unwrap();
        assert_eq!(e.current(), Some(1));
        assert_eq!(e.st.captured[0], 2);
    }

    #[test]
    fn international_takes_the_longest_capture() {
        let mut e = g("international");
        // one man can take 1 piece, the other 2
        setup(
            &mut e,
            &[
                (9, 0, 1),
                (8, 1, 3),
                (9, 8, 1),
                (8, 7, 3),
                (6, 5, 3),
                (0, 1, 3),
            ],
        );
        assert!(e.st.legal.iter().all(|m| m.caps.len() == 2));
    }

    #[test]
    fn crowning_and_winning() {
        let mut e = g("american");
        setup(&mut e, &[(2, 3, 1), (1, 4, 3)]);
        mv(&mut e, 2 * 8 + 3, 5).unwrap();
        assert_eq!(e.winner(), Some(0));
        assert_eq!(e.st.board[5], 2);
    }

    #[test]
    fn full_games_end_in_every_variant() {
        for mode in ["american", "international"] {
            for level in 1..=2 {
                let mut e = g(mode);
                let mut steps = 0;
                while let Some(s) = e.current() {
                    let a = e.ai(level).unwrap();
                    e.act(s, &a).unwrap();
                    steps += 1;
                    assert!(steps < 3000);
                }
            }
        }
    }
}
