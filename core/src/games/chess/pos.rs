//! Position, legal move generation, FEN, SAN. Mailbox board, copy-make (simple and robust).
//! Squares: a1 = 0 … h8 = 63 (file = sq % 8, rank = sq / 8). Pieces: 1 P, 2 N, 3 B, 4 R, 5 Q, 6 K; black = negative.

use std::sync::OnceLock;

pub const START_FEN: &str = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1";

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Move {
    pub from: u8,
    pub to: u8,
    /// 0 = none, else 2..5 (N B R Q)
    pub promo: u8,
}

impl Move {
    pub fn uci(&self) -> String {
        let mut s = format!("{}{}", sq_name(self.from), sq_name(self.to));
        if self.promo != 0 {
            s.push(piece_char(self.promo));
        }
        s
    }
}

pub fn sq_name(s: u8) -> String {
    format!("{}{}", (b'a' + s % 8) as char, (b'1' + s / 8) as char)
}

fn piece_char(p: u8) -> char {
    match p {
        2 => 'n',
        3 => 'b',
        4 => 'r',
        5 => 'q',
        _ => '?',
    }
}

pub fn parse_sq(s: &str) -> Option<u8> {
    let b = s.as_bytes();
    if b.len() != 2 || !(b'a'..=b'h').contains(&b[0]) || !(b'1'..=b'8').contains(&b[1]) {
        return None;
    }
    Some((b[1] - b'1') * 8 + (b[0] - b'a'))
}

pub fn parse_uci(s: &str) -> Option<Move> {
    if s.len() < 4 || s.len() > 5 {
        return None;
    }
    let from = parse_sq(s.get(0..2)?)?;
    let to = parse_sq(s.get(2..4)?)?;
    let promo = match s.as_bytes().get(4) {
        None => 0,
        Some(b'n') => 2,
        Some(b'b') => 3,
        Some(b'r') => 4,
        Some(b'q') => 5,
        _ => return None,
    };
    Some(Move { from, to, promo })
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Position {
    pub board: [i8; 64],
    pub white: bool,
    /// bit0 K, bit1 Q, bit2 k, bit3 q
    pub castling: u8,
    pub ep: i8,
    pub halfmove: u32,
    pub fullmove: u32,
}

impl Default for Position {
    fn default() -> Self {
        Position::from_fen(START_FEN).expect("start fen")
    }
}

const KNIGHT: [(i32, i32); 8] = [
    (1, 2),
    (2, 1),
    (2, -1),
    (1, -2),
    (-1, -2),
    (-2, -1),
    (-2, 1),
    (-1, 2),
];
const KING: [(i32, i32); 8] = [
    (1, 0),
    (1, 1),
    (0, 1),
    (-1, 1),
    (-1, 0),
    (-1, -1),
    (0, -1),
    (1, -1),
];
const DIAG: [(i32, i32); 4] = [(1, 1), (-1, 1), (-1, -1), (1, -1)];
const ORTHO: [(i32, i32); 4] = [(1, 0), (0, 1), (-1, 0), (0, -1)];

fn on(f: i32, r: i32) -> bool {
    (0..8).contains(&f) && (0..8).contains(&r)
}

impl Position {
    pub fn from_fen(fen: &str) -> Option<Position> {
        let mut it = fen.split_whitespace();
        let rows = it.next()?;
        let mut board = [0i8; 64];
        let mut rank = 7i32;
        let mut file = 0i32;
        for ch in rows.chars() {
            match ch {
                '/' => {
                    rank -= 1;
                    file = 0;
                }
                '1'..='8' => file += ch as i32 - '0' as i32,
                _ => {
                    let p = match ch.to_ascii_lowercase() {
                        'p' => 1,
                        'n' => 2,
                        'b' => 3,
                        'r' => 4,
                        'q' => 5,
                        'k' => 6,
                        _ => return None,
                    };
                    if !on(file, rank) {
                        return None;
                    }
                    board[(rank * 8 + file) as usize] =
                        if ch.is_ascii_uppercase() { p } else { -p };
                    file += 1;
                }
            }
        }
        let white = it.next()? == "w";
        let mut castling = 0;
        for ch in it.next().unwrap_or("-").chars() {
            castling |= match ch {
                'K' => 1,
                'Q' => 2,
                'k' => 4,
                'q' => 8,
                _ => 0,
            };
        }
        let ep = match it.next() {
            Some(s) if s != "-" => parse_sq(s)? as i8,
            _ => -1,
        };
        let halfmove = it.next().and_then(|s| s.parse().ok()).unwrap_or(0);
        let fullmove = it.next().and_then(|s| s.parse().ok()).unwrap_or(1);
        let p = Position {
            board,
            white,
            castling,
            ep,
            halfmove,
            fullmove,
        };
        if p.board.iter().filter(|&&x| x == 6).count() != 1
            || p.board.iter().filter(|&&x| x == -6).count() != 1
        {
            return None;
        }
        Some(p)
    }

    pub fn to_fen(&self) -> String {
        let mut s = String::new();
        for rank in (0..8).rev() {
            let mut empty = 0;
            for file in 0..8 {
                let p = self.board[rank * 8 + file];
                if p == 0 {
                    empty += 1;
                } else {
                    if empty > 0 {
                        s.push_str(&empty.to_string());
                        empty = 0;
                    }
                    let c = ['p', 'n', 'b', 'r', 'q', 'k'][(p.abs() - 1) as usize];
                    s.push(if p > 0 { c.to_ascii_uppercase() } else { c });
                }
            }
            if empty > 0 {
                s.push_str(&empty.to_string());
            }
            if rank > 0 {
                s.push('/');
            }
        }
        s.push(' ');
        s.push(if self.white { 'w' } else { 'b' });
        s.push(' ');
        if self.castling == 0 {
            s.push('-');
        } else {
            for (bit, c) in [(1, 'K'), (2, 'Q'), (4, 'k'), (8, 'q')] {
                if self.castling & bit != 0 {
                    s.push(c);
                }
            }
        }
        s.push(' ');
        if self.ep >= 0 {
            s.push_str(&sq_name(self.ep as u8));
        } else {
            s.push('-');
        }
        format!("{} {} {}", s, self.halfmove, self.fullmove)
    }

    fn sign(&self) -> i8 {
        if self.white {
            1
        } else {
            -1
        }
    }

    pub fn king_sq(&self, white: bool) -> usize {
        let k = if white { 6 } else { -6 };
        self.board.iter().position(|&p| p == k).unwrap_or(0)
    }

    /// Is `sq` attacked by the given colour?
    pub fn attacked(&self, sq: usize, by_white: bool) -> bool {
        let s = if by_white { 1i8 } else { -1 };
        let f = (sq % 8) as i32;
        let r = (sq / 8) as i32;
        let pr = if by_white { r - 1 } else { r + 1 };
        for df in [-1, 1] {
            if on(f + df, pr) && self.board[(pr * 8 + f + df) as usize] == s {
                return true;
            }
        }
        for (df, dr) in KNIGHT {
            if on(f + df, r + dr) && self.board[((r + dr) * 8 + f + df) as usize] == 2 * s {
                return true;
            }
        }
        for (df, dr) in KING {
            if on(f + df, r + dr) && self.board[((r + dr) * 8 + f + df) as usize] == 6 * s {
                return true;
            }
        }
        for (dirs, a, b) in [(&DIAG, 3i8, 5i8), (&ORTHO, 4i8, 5i8)] {
            for &(df, dr) in dirs.iter() {
                let (mut cf, mut cr) = (f + df, r + dr);
                while on(cf, cr) {
                    let p = self.board[(cr * 8 + cf) as usize];
                    if p != 0 {
                        if p == a * s || p == b * s {
                            return true;
                        }
                        break;
                    }
                    cf += df;
                    cr += dr;
                }
            }
        }
        false
    }

    pub fn in_check(&self) -> bool {
        self.attacked(self.king_sq(self.white), !self.white)
    }

    fn push_pawn(&self, out: &mut Vec<Move>, from: usize, to: usize) {
        let last = if self.white { 7 } else { 0 };
        if to / 8 == last {
            for promo in [5u8, 4, 3, 2] {
                out.push(Move {
                    from: from as u8,
                    to: to as u8,
                    promo,
                });
            }
        } else {
            out.push(Move {
                from: from as u8,
                to: to as u8,
                promo: 0,
            });
        }
    }

    pub fn pseudo_moves(&self) -> Vec<Move> {
        let mut out = Vec::with_capacity(48);
        let me = self.sign();
        for sq in 0..64usize {
            let p = self.board[sq];
            if p == 0 || p.signum() != me {
                continue;
            }
            let f = (sq % 8) as i32;
            let r = (sq / 8) as i32;
            match p.abs() {
                1 => {
                    let dir = if self.white { 1 } else { -1 };
                    let start = if self.white { 1 } else { 6 };
                    let nr = r + dir;
                    if on(f, nr) && self.board[(nr * 8 + f) as usize] == 0 {
                        self.push_pawn(&mut out, sq, (nr * 8 + f) as usize);
                        if r == start && self.board[((r + 2 * dir) * 8 + f) as usize] == 0 {
                            out.push(Move {
                                from: sq as u8,
                                to: ((r + 2 * dir) * 8 + f) as u8,
                                promo: 0,
                            });
                        }
                    }
                    for df in [-1, 1] {
                        if !on(f + df, nr) {
                            continue;
                        }
                        let t = (nr * 8 + f + df) as usize;
                        let tp = self.board[t];
                        if (tp != 0 && tp.signum() != me) || (tp == 0 && self.ep == t as i8) {
                            self.push_pawn(&mut out, sq, t);
                        }
                    }
                }
                2 | 6 => {
                    let dirs: &[(i32, i32); 8] = if p.abs() == 2 { &KNIGHT } else { &KING };
                    for &(df, dr) in dirs {
                        if on(f + df, r + dr) {
                            let t = ((r + dr) * 8 + f + df) as usize;
                            if self.board[t].signum() != me {
                                out.push(Move {
                                    from: sq as u8,
                                    to: t as u8,
                                    promo: 0,
                                });
                            }
                        }
                    }
                    if p.abs() == 6 {
                        self.castling_moves(&mut out, sq);
                    }
                }
                kind => {
                    let mut dirs: Vec<(i32, i32)> = Vec::new();
                    if kind == 3 || kind == 5 {
                        dirs.extend_from_slice(&DIAG);
                    }
                    if kind == 4 || kind == 5 {
                        dirs.extend_from_slice(&ORTHO);
                    }
                    for (df, dr) in dirs {
                        let (mut cf, mut cr) = (f + df, r + dr);
                        while on(cf, cr) {
                            let t = (cr * 8 + cf) as usize;
                            let tp = self.board[t];
                            if tp.signum() == me {
                                break;
                            }
                            out.push(Move {
                                from: sq as u8,
                                to: t as u8,
                                promo: 0,
                            });
                            if tp != 0 {
                                break;
                            }
                            cf += df;
                            cr += dr;
                        }
                    }
                }
            }
        }
        out
    }

    fn castling_moves(&self, out: &mut Vec<Move>, sq: usize) {
        let (home, ks, qs, rook) = if self.white {
            (4usize, 1u8, 2u8, 4i8)
        } else {
            (60usize, 4u8, 8u8, -4i8)
        };
        if sq != home || self.in_check() {
            return;
        }
        let enemy_white = !self.white;
        if self.castling & ks != 0
            && self.board[home + 3] == rook
            && self.board[home + 1] == 0
            && self.board[home + 2] == 0
            && !self.attacked(home + 1, enemy_white)
        {
            out.push(Move {
                from: home as u8,
                to: (home + 2) as u8,
                promo: 0,
            });
        }
        if self.castling & qs != 0
            && self.board[home - 4] == rook
            && self.board[home - 1] == 0
            && self.board[home - 2] == 0
            && self.board[home - 3] == 0
            && !self.attacked(home - 1, enemy_white)
        {
            out.push(Move {
                from: home as u8,
                to: (home - 2) as u8,
                promo: 0,
            });
        }
    }

    /// Plays a (pseudo-)legal move and returns the new position.
    pub fn make(&self, m: Move) -> Position {
        let mut n = self.clone();
        let from = m.from as usize;
        let to = m.to as usize;
        let p = n.board[from];
        let captured = n.board[to];
        n.board[from] = 0;
        n.board[to] = p;
        n.ep = -1;
        if p.abs() == 1 {
            if to as i8 == self.ep && captured == 0 && from % 8 != to % 8 {
                let victim = if self.white { to - 8 } else { to + 8 };
                n.board[victim] = 0;
            }
            if (to as i32 - from as i32).abs() == 16 {
                n.ep = ((from + to) / 2) as i8;
            }
            if m.promo != 0 {
                n.board[to] = m.promo as i8 * p.signum();
            }
        }
        if p.abs() == 6 {
            if to as i32 - from as i32 == 2 {
                n.board[to - 1] = n.board[to + 1];
                n.board[to + 1] = 0;
            } else if from as i32 - to as i32 == 2 {
                n.board[to + 1] = n.board[to - 2];
                n.board[to - 2] = 0;
            }
        }
        // castling rights
        for (sq, mask) in [(4usize, 3u8), (60, 12), (0, 2), (7, 1), (56, 8), (63, 4)] {
            if from == sq || to == sq {
                n.castling &= !mask;
            }
        }
        n.halfmove = if p.abs() == 1 || captured != 0 {
            0
        } else {
            self.halfmove + 1
        };
        if !self.white {
            n.fullmove += 1;
        }
        n.white = !self.white;
        n
    }

    pub fn legal_moves(&self) -> Vec<Move> {
        let me_white = self.white;
        self.pseudo_moves()
            .into_iter()
            .filter(|&m| {
                let n = self.make(m);
                !n.attacked(n.king_sq(me_white), !me_white)
            })
            .collect()
    }

    /// Repetition key: board + side + castling + en-passant (only if an en-passant capture is legal).
    pub fn key(&self) -> u64 {
        let z = zobrist();
        let mut h = 0u64;
        for (i, &p) in self.board.iter().enumerate() {
            if p != 0 {
                h ^= z[i * 13 + (p + 6) as usize];
            }
        }
        if !self.white {
            h ^= z[64 * 13];
        }
        h ^= z[64 * 13 + 1 + self.castling as usize];
        if self.ep >= 0
            && self
                .legal_moves()
                .iter()
                .any(|m| m.to as i8 == self.ep && self.board[m.from as usize].abs() == 1)
        {
            h ^= z[64 * 13 + 20 + (self.ep as usize % 8)];
        }
        h
    }

    pub fn is_checkmate(&self) -> bool {
        self.in_check() && self.legal_moves().is_empty()
    }

    pub fn is_stalemate(&self) -> bool {
        !self.in_check() && self.legal_moves().is_empty()
    }

    /// Dead position (no sequence of legal moves can mate): K v K, K+minor v K, same-colour bishops only.
    pub fn insufficient_material(&self) -> bool {
        let mut minors = Vec::new();
        for (sq, &p) in self.board.iter().enumerate() {
            match p.abs() {
                0 | 6 => {}
                2 | 3 => minors.push((p.abs(), sq)),
                _ => return false,
            }
        }
        match minors.len() {
            0 | 1 => true,
            _ => {
                let colour = |sq: usize| (sq % 8 + sq / 8) % 2;
                minors.iter().all(|&(k, _)| k == 3)
                    && minors
                        .iter()
                        .all(|&(_, sq)| colour(sq) == colour(minors[0].1))
            }
        }
    }

    /// Can this side (alone) ever deliver mate? Used for the timeout rule.
    pub fn has_mating_material(&self, white: bool) -> bool {
        let s = if white { 1i8 } else { -1 };
        let mut minors = 0;
        for &p in self.board.iter() {
            if p.signum() != s {
                continue;
            }
            match p.abs() {
                1 | 4 | 5 => return true,
                2 | 3 => minors += 1,
                _ => {}
            }
        }
        minors >= 2
    }

    /// Standard algebraic notation for a legal move in this position.
    pub fn san(&self, m: Move) -> String {
        let p = self.board[m.from as usize];
        let kind = p.abs();
        let capture = self.board[m.to as usize] != 0 || (kind == 1 && m.from % 8 != m.to % 8);
        let mut s = String::new();
        if kind == 6 && (m.to as i32 - m.from as i32).abs() == 2 {
            s.push_str(if m.to > m.from { "O-O" } else { "O-O-O" });
        } else if kind == 1 {
            if capture {
                s.push((b'a' + m.from % 8) as char);
                s.push('x');
            }
            s.push_str(&sq_name(m.to));
            if m.promo != 0 {
                s.push('=');
                s.push(piece_char(m.promo).to_ascii_uppercase());
            }
        } else {
            s.push(['N', 'B', 'R', 'Q', 'K'][(kind - 2) as usize]);
            let others: Vec<Move> = self
                .legal_moves()
                .into_iter()
                .filter(|o| o.to == m.to && o.from != m.from && self.board[o.from as usize] == p)
                .collect();
            if !others.is_empty() {
                let same_file = others.iter().any(|o| o.from % 8 == m.from % 8);
                let same_rank = others.iter().any(|o| o.from / 8 == m.from / 8);
                if !same_file {
                    s.push((b'a' + m.from % 8) as char);
                } else if !same_rank {
                    s.push((b'1' + m.from / 8) as char);
                } else {
                    s.push_str(&sq_name(m.from));
                }
            }
            if capture {
                s.push('x');
            }
            s.push_str(&sq_name(m.to));
        }
        let n = self.make(m);
        if n.in_check() {
            s.push(if n.legal_moves().is_empty() { '#' } else { '+' });
        }
        s
    }
}

fn zobrist() -> &'static [u64] {
    static Z: OnceLock<Vec<u64>> = OnceLock::new();
    Z.get_or_init(|| {
        let mut x = 0x9e37_79b9_7f4a_7c15u64;
        (0..64 * 13 + 40)
            .map(|_| {
                x = x.wrapping_add(0x9e37_79b9_7f4a_7c15);
                let mut z = x;
                z = (z ^ (z >> 30)).wrapping_mul(0xbf58_476d_1ce4_e5b9);
                z = (z ^ (z >> 27)).wrapping_mul(0x94d0_49bb_1331_11eb);
                z ^ (z >> 31)
            })
            .collect()
    })
}

pub fn perft(p: &Position, depth: u32) -> u64 {
    if depth == 0 {
        return 1;
    }
    let moves = p.legal_moves();
    if depth == 1 {
        return moves.len() as u64;
    }
    moves.iter().map(|&m| perft(&p.make(m), depth - 1)).sum()
}
