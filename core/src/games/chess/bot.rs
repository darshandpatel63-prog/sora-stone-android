//! On-device bot: iterative deepening negamax + alpha-beta, quiescence, MVV-LVA ordering and a
//! bounded transposition table. Strength is limited by depth / node / time budgets and (for the two
//! weakest levels) by choosing among LEGAL moves with noise – the bot never plays an illegal move.

use super::pos::{Move, Position};
use crate::rng::Rng;
use std::collections::HashMap;
use std::time::{Duration, Instant};

const VAL: [i32; 7] = [0, 100, 320, 330, 500, 900, 0];
const MATE: i32 = 30_000;

pub struct Budget {
    pub depth: u32,
    pub nodes: u64,
    pub millis: u64,
    pub noise: i32,
    pub blunder_pct: usize,
}

pub fn budget(level: u8) -> Budget {
    match level {
        0 => Budget {
            depth: 1,
            nodes: 2_000,
            millis: 300,
            noise: 120,
            blunder_pct: 25,
        },
        1 => Budget {
            depth: 2,
            nodes: 20_000,
            millis: 500,
            noise: 45,
            blunder_pct: 5,
        },
        2 => Budget {
            depth: 3,
            nodes: 90_000,
            millis: 900,
            noise: 0,
            blunder_pct: 0,
        },
        3 => Budget {
            depth: 5,
            nodes: 350_000,
            millis: 1_600,
            noise: 0,
            blunder_pct: 0,
        },
        _ => Budget {
            depth: 7,
            nodes: 900_000,
            millis: 2_600,
            noise: 0,
            blunder_pct: 0,
        },
    }
}

pub fn evaluate(p: &Position) -> i32 {
    let mut score = 0i32;
    let (mut wb, mut bb) = (0, 0);
    for (sq, &pc) in p.board.iter().enumerate() {
        if pc == 0 {
            continue;
        }
        let white = pc > 0;
        let kind = pc.unsigned_abs() as usize;
        let f = (sq % 8) as f32;
        let r = (sq / 8) as i32;
        let rel_r = if white { r } else { 7 - r };
        let cd = ((f - 3.5).abs()).max((r as f32 - 3.5).abs());
        let mut v = VAL[kind];
        match kind {
            1 => {
                v += rel_r * 6 + if (2.0..=5.0).contains(&f) { 5 } else { 0 };
            }
            2 | 3 => {
                v += ((3.5 - cd) * 10.0) as i32;
                if kind == 3 {
                    if white {
                        wb += 1
                    } else {
                        bb += 1
                    }
                }
            }
            4 => {
                if rel_r == 6 {
                    v += 12;
                }
            }
            5 => v += ((3.5 - cd) * 3.0) as i32,
            _ => {
                if rel_r == 0 && ([1.0, 2.0, 6.0].contains(&f)) {
                    v += 22;
                }
                v -= rel_r * 8;
            }
        }
        if white {
            score += v;
        } else {
            score -= v;
        }
    }
    if wb >= 2 {
        score += 30;
    }
    if bb >= 2 {
        score -= 30;
    }
    if p.white {
        score
    } else {
        -score
    }
}

struct Search {
    nodes: u64,
    max_nodes: u64,
    deadline: Instant,
    stop: bool,
    tt: HashMap<u64, (i32, i32, u8, Option<Move>)>,
}

impl Search {
    fn check(&mut self) {
        self.nodes += 1;
        if self.nodes >= self.max_nodes
            || (self.nodes & 1023 == 0 && Instant::now() >= self.deadline)
        {
            self.stop = true;
        }
    }

    fn order(&self, p: &Position, moves: &mut [Move], tt_move: Option<Move>) {
        moves.sort_by_key(|m| {
            let mut s = 0i32;
            if Some(*m) == tt_move {
                s += 10_000;
            }
            let victim = p.board[m.to as usize].unsigned_abs() as usize;
            if victim != 0 {
                s +=
                    1000 + VAL[victim] * 10 - VAL[p.board[m.from as usize].unsigned_abs() as usize];
            }
            if m.promo != 0 {
                s += 900;
            }
            -s
        });
    }

    fn quiesce(&mut self, p: &Position, mut alpha: i32, beta: i32, qd: u32) -> i32 {
        self.check();
        let stand = evaluate(p);
        if self.stop || qd == 0 {
            return stand;
        }
        if stand >= beta {
            return stand;
        }
        alpha = alpha.max(stand);
        let mut caps: Vec<Move> = p
            .legal_moves()
            .into_iter()
            .filter(|m| p.board[m.to as usize] != 0 || m.promo != 0)
            .collect();
        self.order(p, &mut caps, None);
        for m in caps {
            let s = -self.quiesce(&p.make(m), -beta, -alpha, qd - 1);
            if self.stop {
                return alpha;
            }
            if s >= beta {
                return s;
            }
            alpha = alpha.max(s);
        }
        alpha
    }

    fn negamax(&mut self, p: &Position, depth: u32, mut alpha: i32, beta: i32, ply: i32) -> i32 {
        self.check();
        if self.stop {
            return 0;
        }
        if p.halfmove >= 100 || p.insufficient_material() {
            return 0;
        }
        let moves = p.legal_moves();
        if moves.is_empty() {
            return if p.in_check() { -MATE + ply } else { 0 };
        }
        if depth == 0 {
            return self.quiesce(p, alpha, beta, 6);
        }
        let key = p.key();
        let alpha0 = alpha;
        let mut tt_move = None;
        if let Some(&(d, s, flag, mv)) = self.tt.get(&key) {
            tt_move = mv;
            if d >= depth as i32 {
                match flag {
                    0 => return s,
                    1 if s >= beta => return s,
                    2 if s <= alpha => return s,
                    _ => {}
                }
            }
        }
        let mut moves = moves;
        self.order(p, &mut moves, tt_move);
        let mut best = -MATE * 2;
        let mut best_move = None;
        for m in moves {
            let s = -self.negamax(&p.make(m), depth - 1, -beta, -alpha, ply + 1);
            if self.stop {
                return 0;
            }
            if s > best {
                best = s;
                best_move = Some(m);
            }
            alpha = alpha.max(s);
            if alpha >= beta {
                break;
            }
        }
        let flag = if best <= alpha0 {
            2
        } else if best >= beta {
            1
        } else {
            0
        };
        if self.tt.len() > 150_000 {
            self.tt.clear();
        }
        self.tt.insert(key, (depth as i32, best, flag, best_move));
        best
    }
}

/// Picks a move for the side to move. Returns UCI, or None if there is no legal move.
pub fn choose(fen: &str, level: u8, seed: u32) -> Option<String> {
    let pos = Position::from_fen(fen)?;
    let legal = pos.legal_moves();
    if legal.is_empty() {
        return None;
    }
    if legal.len() == 1 {
        return Some(legal[0].uci());
    }
    let b = budget(level);
    let mut rng = Rng::new(seed);
    let mut s = Search {
        nodes: 0,
        max_nodes: b.nodes,
        deadline: Instant::now() + Duration::from_millis(b.millis),
        stop: false,
        tt: HashMap::new(),
    };

    if b.noise > 0 {
        if b.blunder_pct > 0 && rng.below(100) < b.blunder_pct {
            return Some(legal[rng.below(legal.len())].uci());
        }
        let mut best: Option<(i32, Move)> = None;
        for &m in &legal {
            let child = pos.make(m);
            let sc = if child.legal_moves().is_empty() {
                if child.in_check() {
                    MATE
                } else {
                    0
                }
            } else {
                s.stop = false;
                -s.negamax(&child, b.depth - 1, -MATE * 2, MATE * 2, 1)
            };
            let noisy = sc + (rng.below((b.noise * 2 + 1) as usize) as i32 - b.noise);
            if best.is_none_or(|(bs, _)| noisy > bs) {
                best = Some((noisy, m));
            }
        }
        return best.map(|(_, m)| m.uci());
    }

    let mut best_move = legal[0];
    let mut ordered = legal.clone();
    s.order(&pos, &mut ordered, None);
    best_move = ordered.first().copied().unwrap_or(best_move);
    for depth in 1..=b.depth {
        let mut alpha = -MATE * 2;
        let mut iter_best: Option<(i32, Move)> = None;
        for &m in &ordered {
            let sc = -s.negamax(&pos.make(m), depth - 1, -MATE * 2, -alpha, 1);
            if s.stop {
                break;
            }
            if iter_best.is_none_or(|(bs, _)| sc > bs) {
                iter_best = Some((sc, m));
                alpha = alpha.max(sc);
            }
        }
        if s.stop {
            break;
        }
        if let Some((sc, m)) = iter_best {
            best_move = m;
            // search the best move first next iteration
            if let Some(i) = ordered.iter().position(|&x| x == m) {
                ordered.remove(i);
                ordered.insert(0, m);
            }
            if sc.abs() > MATE - 100 {
                break;
            }
        }
    }
    Some(best_move.uci())
}
